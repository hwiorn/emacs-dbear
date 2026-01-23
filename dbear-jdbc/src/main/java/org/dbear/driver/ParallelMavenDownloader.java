package org.dbear.driver;

import org.dbear.thrift.ArtifactProgress;
import org.dbear.thrift.DownloadProgress;
import org.dbear.thrift.DownloadStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

public class ParallelMavenDownloader {
    private static final Logger log = LoggerFactory.getLogger(ParallelMavenDownloader.class);
    
    private static final String MAVEN_CENTRAL = "https://repo1.maven.org/maven2";
    private static final int DEFAULT_MAX_CONCURRENT = 4;
    private static final int CONNECT_TIMEOUT_MS = 30000;
    private static final int READ_TIMEOUT_MS = 60000;
    private static final int BUFFER_SIZE = 8192;
    private static final int PROGRESS_REPORT_INTERVAL_MS = 100;
    
    private final Path downloadDir;
    private final Map<String, DownloadTask> activeTasks = new ConcurrentHashMap<>();
    
    public ParallelMavenDownloader(Path downloadDir) {
        this.downloadDir = downloadDir;
        try {
            Files.createDirectories(downloadDir);
        } catch (IOException e) {
            log.warn("Failed to create download directory: {}", downloadDir, e);
        }
    }
    
    public record MavenArtifact(String groupId, String artifactId, String version, String classifier) {
        public MavenArtifact(String groupId, String artifactId, String version) {
            this(groupId, artifactId, version, null);
        }
        
        public static MavenArtifact parse(String coordinate) {
            String[] parts = coordinate.split(":");
            if (parts.length < 3) {
                throw new IllegalArgumentException("Invalid Maven coordinate: " + coordinate);
            }
            String version = parts[2];
            if (version.contains("[")) {
                version = version.substring(version.indexOf('[') + 1, version.indexOf(']'));
            }
            String classifier = parts.length > 3 ? parts[3] : null;
            return new MavenArtifact(parts[0], parts[1], version, classifier);
        }
        
        public String toPath() {
            String basePath = groupId.replace('.', '/') + "/" + artifactId + "/" + version + "/";
            if (classifier != null && !classifier.isEmpty()) {
                return basePath + artifactId + "-" + version + "-" + classifier + ".jar";
            }
            return basePath + artifactId + "-" + version + ".jar";
        }
        
        public String fileName() {
            if (classifier != null && !classifier.isEmpty()) {
                return artifactId + "-" + version + "-" + classifier + ".jar";
            }
            return artifactId + "-" + version + ".jar";
        }
        
        public String toCoordinate() {
            if (classifier != null && !classifier.isEmpty()) {
                return groupId + ":" + artifactId + ":" + version + ":" + classifier;
            }
            return groupId + ":" + artifactId + ":" + version;
        }
    }
    
    public CompletableFuture<List<Path>> downloadAll(
            String downloadId,
            List<String> coordinates,
            int maxConcurrent,
            Consumer<DownloadProgress> progressCallback) {
        
        if (maxConcurrent <= 0) {
            maxConcurrent = DEFAULT_MAX_CONCURRENT;
        }
        
        List<MavenArtifact> artifacts = coordinates.stream()
            .map(MavenArtifact::parse)
            .toList();
        
        DownloadTask task = new DownloadTask(downloadId, artifacts, maxConcurrent, progressCallback);
        activeTasks.put(downloadId, task);
        
        return task.start().whenComplete((result, error) -> activeTasks.remove(downloadId));
    }
    
    public void cancel(String downloadId) {
        DownloadTask task = activeTasks.get(downloadId);
        if (task != null) {
            task.cancel();
        }
    }
    
    public DownloadProgress getProgress(String downloadId) {
        DownloadTask task = activeTasks.get(downloadId);
        if (task != null) {
            return task.getCurrentProgress();
        }
        return null;
    }
    
    private class DownloadTask {
        private final String downloadId;
        private final List<MavenArtifact> artifacts;
        private final int maxConcurrent;
        private final Consumer<DownloadProgress> progressCallback;
        private final ExecutorService executor;
        private final Semaphore semaphore;
        private final Map<String, ArtifactState> states = new ConcurrentHashMap<>();
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicInteger completedCount = new AtomicInteger(0);
        private final AtomicInteger failedCount = new AtomicInteger(0);
        private volatile long lastProgressReport = 0;
        
        DownloadTask(String downloadId, List<MavenArtifact> artifacts, int maxConcurrent, 
                     Consumer<DownloadProgress> progressCallback) {
            this.downloadId = downloadId;
            this.artifacts = artifacts;
            this.maxConcurrent = maxConcurrent;
            this.progressCallback = progressCallback;
            this.executor = Executors.newFixedThreadPool(maxConcurrent);
            this.semaphore = new Semaphore(maxConcurrent);
            
            for (MavenArtifact artifact : artifacts) {
                states.put(artifact.toCoordinate(), new ArtifactState(artifact));
            }
        }
        
        CompletableFuture<List<Path>> start() {
            reportProgress();
            
            List<CompletableFuture<Path>> futures = artifacts.stream()
                .map(this::downloadArtifact)
                .toList();
            
            return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(v -> futures.stream()
                    .map(f -> {
                        try {
                            return f.join();
                        } catch (Exception e) {
                            return null;
                        }
                    })
                    .filter(Objects::nonNull)
                    .toList())
                .whenComplete((result, error) -> {
                    executor.shutdown();
                    reportProgress();
                });
        }
        
        void cancel() {
            cancelled.set(true);
            executor.shutdownNow();
        }
        
        private CompletableFuture<Path> downloadArtifact(MavenArtifact artifact) {
            return CompletableFuture.supplyAsync(() -> {
                if (cancelled.get()) {
                    return null;
                }
                
                ArtifactState state = states.get(artifact.toCoordinate());
                Path targetPath = downloadDir.resolve(artifact.fileName());
                
                if (Files.exists(targetPath)) {
                    state.status = DownloadStatus.ALREADY_EXISTS;
                    state.percent = 100;
                    completedCount.incrementAndGet();
                    reportProgress();
                    return targetPath;
                }
                
                try {
                    semaphore.acquire();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                
                try {
                    state.status = DownloadStatus.DOWNLOADING;
                    reportProgress();
                    
                    String url = MAVEN_CENTRAL + "/" + artifact.toPath();
                    return downloadFile(url, targetPath, state);
                    
                } finally {
                    semaphore.release();
                }
            }, executor);
        }
        
        private Path downloadFile(String url, Path targetPath, ArtifactState state) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                
                int responseCode = conn.getResponseCode();
                if (responseCode != 200) {
                    throw new IOException("HTTP " + responseCode);
                }
                
                state.totalBytes = conn.getContentLengthLong();
                
                Path tempPath = targetPath.resolveSibling(targetPath.getFileName() + ".tmp");
                
                try (InputStream in = conn.getInputStream();
                     OutputStream out = Files.newOutputStream(tempPath)) {
                    
                    byte[] buffer = new byte[BUFFER_SIZE];
                    int bytesRead;
                    
                    while ((bytesRead = in.read(buffer)) != -1) {
                        if (cancelled.get()) {
                            Files.deleteIfExists(tempPath);
                            return null;
                        }
                        
                        out.write(buffer, 0, bytesRead);
                        state.downloadedBytes += bytesRead;
                        
                        if (state.totalBytes > 0) {
                            state.percent = (int) (state.downloadedBytes * 100 / state.totalBytes);
                        }
                        
                        throttledProgressReport();
                    }
                }
                
                Files.move(tempPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
                
                state.status = DownloadStatus.COMPLETED;
                state.percent = 100;
                completedCount.incrementAndGet();
                reportProgress();
                
                log.info("Downloaded: {}", state.artifact.toCoordinate());
                return targetPath;
                
            } catch (Exception e) {
                state.status = DownloadStatus.FAILED;
                state.errorMessage = e.getMessage();
                failedCount.incrementAndGet();
                reportProgress();
                
                log.error("Failed to download {}: {}", state.artifact.toCoordinate(), e.getMessage());
                return null;
            }
        }
        
        private void throttledProgressReport() {
            long now = System.currentTimeMillis();
            if (now - lastProgressReport >= PROGRESS_REPORT_INTERVAL_MS) {
                lastProgressReport = now;
                reportProgress();
            }
        }
        
        private void reportProgress() {
            if (progressCallback != null) {
                progressCallback.accept(getCurrentProgress());
            }
        }
        
        DownloadProgress getCurrentProgress() {
            List<ArtifactProgress> artifactProgresses = states.values().stream()
                .map(s -> {
                    ArtifactProgress ap = new ArtifactProgress();
                    ap.setArtifact(s.artifact.toCoordinate());
                    ap.setStatus(s.status);
                    ap.setDownloadedBytes(s.downloadedBytes);
                    ap.setTotalBytes(s.totalBytes);
                    ap.setPercent(s.percent);
                    if (s.errorMessage != null) {
                        ap.setErrorMessage(s.errorMessage);
                    }
                    return ap;
                })
                .toList();
            
            int completed = completedCount.get();
            int failed = failedCount.get();
            int total = artifacts.size();
            int overallPercent = total > 0 ? (completed + failed) * 100 / total : 0;
            
            DownloadProgress progress = new DownloadProgress();
            progress.setDownloadId(downloadId);
            progress.setTotalArtifacts(total);
            progress.setCompletedArtifacts(completed);
            progress.setFailedArtifacts(failed);
            progress.setOverallPercent(overallPercent);
            progress.setArtifacts(artifactProgresses);
            progress.setIsComplete(completed + failed >= total);
            
            return progress;
        }
    }
    
    private static class ArtifactState {
        final MavenArtifact artifact;
        volatile DownloadStatus status = DownloadStatus.PENDING;
        volatile long downloadedBytes = 0;
        volatile long totalBytes = 0;
        volatile int percent = 0;
        volatile String errorMessage = null;
        
        ArtifactState(MavenArtifact artifact) {
            this.artifact = artifact;
        }
    }
}
