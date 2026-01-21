package org.dbear.driver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.function.BiConsumer;

public class MavenDownloader {
    private static final Logger log = LoggerFactory.getLogger(MavenDownloader.class);
    
    private static final String MAVEN_CENTRAL = "https://repo1.maven.org/maven2";
    
    private final Path downloadDir;
    
    public MavenDownloader(Path downloadDir) {
        this.downloadDir = downloadDir;
        try {
            Files.createDirectories(downloadDir);
        } catch (IOException e) {
            log.warn("Failed to create download directory: {}", downloadDir, e);
        }
    }
    
    public record MavenCoordinate(String groupId, String artifactId, String version) {
        public static MavenCoordinate parse(String coordinate) {
            String[] parts = coordinate.split(":");
            if (parts.length < 3) {
                throw new IllegalArgumentException("Invalid Maven coordinate: " + coordinate);
            }
            String version = parts[2];
            if (version.contains("[")) {
                version = version.substring(version.indexOf('[') + 1, version.indexOf(']'));
            }
            return new MavenCoordinate(parts[0], parts[1], version);
        }
        
        public String toPath() {
            return groupId.replace('.', '/') + "/" + artifactId + "/" + version + "/" + 
                   artifactId + "-" + version + ".jar";
        }
        
        public String fileName() {
            return artifactId + "-" + version + ".jar";
        }
    }
    
    public record DownloadProgress(String artifact, long downloaded, long total, int percent, String status) {}
    
    public Path download(String coordinate, BiConsumer<DownloadProgress, Exception> progressCallback) {
        MavenCoordinate coord = MavenCoordinate.parse(coordinate);
        String url = MAVEN_CENTRAL + "/" + coord.toPath();
        Path targetPath = downloadDir.resolve(coord.fileName());
        
        if (Files.exists(targetPath)) {
            log.info("Artifact already exists: {}", targetPath);
            progressCallback.accept(new DownloadProgress(coordinate, 0, 0, 100, "already_exists"), null);
            return targetPath;
        }
        
        log.info("Downloading {} from {}", coordinate, url);
        progressCallback.accept(new DownloadProgress(coordinate, 0, 0, 0, "starting"), null);
        
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(30000);
            conn.setReadTimeout(60000);
            
            int responseCode = conn.getResponseCode();
            if (responseCode != 200) {
                throw new IOException("HTTP " + responseCode + " for " + url);
            }
            
            long totalSize = conn.getContentLengthLong();
            
            try (InputStream in = conn.getInputStream();
                 OutputStream out = Files.newOutputStream(targetPath)) {
                
                byte[] buffer = new byte[8192];
                long downloaded = 0;
                int bytesRead;
                int lastPercent = 0;
                
                while ((bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                    downloaded += bytesRead;
                    
                    int percent = totalSize > 0 ? (int) (downloaded * 100 / totalSize) : 0;
                    if (percent > lastPercent) {
                        lastPercent = percent;
                        progressCallback.accept(
                            new DownloadProgress(coordinate, downloaded, totalSize, percent, "downloading"),
                            null
                        );
                    }
                }
            }
            
            log.info("Downloaded {} to {}", coordinate, targetPath);
            progressCallback.accept(new DownloadProgress(coordinate, totalSize, totalSize, 100, "completed"), null);
            return targetPath;
            
        } catch (Exception e) {
            log.error("Failed to download {}", coordinate, e);
            progressCallback.accept(new DownloadProgress(coordinate, 0, 0, 0, "failed"), e);
            try {
                Files.deleteIfExists(targetPath);
            } catch (IOException ignored) {}
            return null;
        }
    }
    
    public boolean isDownloaded(String coordinate) {
        MavenCoordinate coord = MavenCoordinate.parse(coordinate);
        return Files.exists(downloadDir.resolve(coord.fileName()));
    }
}
