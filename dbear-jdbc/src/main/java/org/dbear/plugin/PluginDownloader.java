package org.dbear.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public class PluginDownloader {
    private static final Logger log = LoggerFactory.getLogger(PluginDownloader.class);
    
    private static final String GITHUB_API = "https://api.github.com/repos/%s/%s/releases";
    private static final String DEFAULT_OWNER = "hwiorn";
    private static final String DEFAULT_REPO = "emacs-dbear";
    private static final String BACKUP_DIR_NAME = "backups";
    
    private final Path pluginDir;
    private final Path backupDir;
    private final ObjectMapper mapper;
    private final String owner;
    private final String repo;
    
    private List<ReleaseInfo> cachedReleases;
    private long cacheTime;
    private static final long CACHE_TTL_MS = 5 * 60 * 1000;
    
    public PluginDownloader(Path pluginDir) {
        this(pluginDir, DEFAULT_OWNER, DEFAULT_REPO);
    }
    
    public PluginDownloader(Path pluginDir, String owner, String repo) {
        this.pluginDir = pluginDir;
        this.backupDir = pluginDir.resolve(BACKUP_DIR_NAME);
        this.mapper = new ObjectMapper();
        this.owner = owner;
        this.repo = repo;
        try {
            Files.createDirectories(pluginDir);
            Files.createDirectories(backupDir);
        } catch (IOException e) {
            log.warn("Failed to create plugin directory: {}", pluginDir, e);
        }
    }
    
    public record ReleaseInfo(
        String tagName,
        String name,
        boolean prerelease,
        List<AssetInfo> assets
    ) {}
    
    public record AssetInfo(
        String name,
        String downloadUrl,
        long size,
        String contentType
    ) {}
    
    public record PluginInfo(
        String pluginId,
        String name,
        String version,
        boolean installed,
        String description,
        String downloadUrl,
        long fileSize,
        String installedVersion,
        String latestVersion,
        boolean hasUpdate,
        String installedPath
    ) {}
    
    public record DownloadResult(
        String pluginId,
        String version,
        boolean success,
        String installedPath,
        String errorMessage
    ) {}
    
    public record UninstallResult(
        String pluginId,
        boolean success,
        String errorMessage
    ) {}
    
    public record ReinstallResult(
        String pluginId,
        String version,
        boolean success,
        String installedPath,
        String errorMessage
    ) {}
    
    public record PluginUpdateInfo(
        String pluginId,
        String currentVersion,
        String newVersion,
        boolean success,
        String errorMessage
    ) {}
    
    public record UpdateAllResult(
        List<PluginUpdateInfo> updates,
        int successCount,
        int failureCount
    ) {}
    
    public record RollbackResult(
        String pluginId,
        String restoredVersion,
        boolean success,
        String errorMessage
    ) {}
    
    public record BackupInfo(
        String pluginId,
        String version,
        String backupPath,
        long backupTime,
        long fileSize
    ) {}
    
    public List<PluginInfo> listPlugins(boolean includeInstalled, boolean includeAvailable) throws IOException {
        return listPlugins(includeInstalled, includeAvailable, false);
    }

    public List<PluginInfo> listPlugins(boolean includeInstalled, boolean includeAvailable, boolean failOnFetchError) throws IOException {
        List<PluginInfo> result = new ArrayList<>();
        Map<String, InstalledPlugin> installedPlugins = new HashMap<>();
        Map<String, AssetInfo> latestVersions = new HashMap<>();
        Map<String, String> latestVersionTags = new HashMap<>();
        
        // First, fetch available versions from GitHub
        if (includeAvailable) {
            try {
                List<ReleaseInfo> releases = fetchReleases();
                for (ReleaseInfo release : releases) {
                    for (AssetInfo asset : release.assets) {
                        if (isPluginJarName(asset.name)) {
                            String pluginId = extractPluginId(asset.name);
                            // Keep only the latest (first encountered) version
                            if (!latestVersions.containsKey(pluginId)) {
                                latestVersions.put(pluginId, asset);
                                latestVersionTags.put(pluginId, release.tagName);
                            }
                        }
                    }
                }
            } catch (IOException e) {
                if (failOnFetchError) {
                    throw e;
                }
                log.warn("Failed to fetch releases from GitHub: {}", e.getMessage());
            }
        }
        
        // Collect installed plugins
        if (includeInstalled) {
            try (var stream = Files.list(pluginDir)) {
                stream.filter(p -> isPluginJarName(p.getFileName().toString()))
                      .forEach(p -> {
                          String fileName = p.getFileName().toString();
                          String pluginId = extractPluginId(fileName);
                          String version = extractVersion(fileName);
                          installedPlugins.put(pluginId, new InstalledPlugin(pluginId, version, p));
                      });
            }
        }
        
        // Build result list
        Set<String> processedPlugins = new HashSet<>();
        
        // Add installed plugins with update info
        for (InstalledPlugin installed : installedPlugins.values()) {
            String latestVersion = latestVersionTags.get(installed.pluginId);
            AssetInfo latestAsset = latestVersions.get(installed.pluginId);
            boolean hasUpdate = latestVersion != null && !latestVersion.equals(installed.version) 
                && isNewerVersion(latestVersion, installed.version);
            
            result.add(new PluginInfo(
                installed.pluginId,
                formatPluginName(installed.pluginId),
                installed.version,
                true,
                null,
                latestAsset != null ? latestAsset.downloadUrl : null,
                getFileSize(installed.path),
                installed.version,
                latestVersion,
                hasUpdate,
                installed.path.toString()
            ));
            processedPlugins.add(installed.pluginId);
        }
        
        // Add available but not installed plugins
        if (includeAvailable) {
            for (Map.Entry<String, AssetInfo> entry : latestVersions.entrySet()) {
                String pluginId = entry.getKey();
                if (!processedPlugins.contains(pluginId)) {
                    AssetInfo asset = entry.getValue();
                    String version = latestVersionTags.get(pluginId);
                    result.add(new PluginInfo(
                        pluginId,
                        formatPluginName(pluginId),
                        version,
                        false,
                        null,
                        asset.downloadUrl,
                        asset.size,
                        null,
                        version,
                        false,
                        null
                    ));
                }
            }
        }
        
        result.sort(Comparator.comparing(PluginInfo::pluginId));
        return result;
    }
    
    private record InstalledPlugin(String pluginId, String version, Path path) {}
    
    private boolean isNewerVersion(String v1, String v2) {
        // Simple version comparison - assumes semver-like format
        // v1.0.0 > v0.9.0, etc.
        try {
            String[] parts1 = v1.replaceFirst("^v", "").split("[.-]");
            String[] parts2 = v2.replaceFirst("^v", "").split("[.-]");
            
            for (int i = 0; i < Math.max(parts1.length, parts2.length); i++) {
                int n1 = i < parts1.length ? parseVersionPart(parts1[i]) : 0;
                int n2 = i < parts2.length ? parseVersionPart(parts2[i]) : 0;
                if (n1 > n2) return true;
                if (n1 < n2) return false;
            }
            return false;
        } catch (Exception e) {
            // Fallback to string comparison
            return v1.compareTo(v2) > 0;
        }
    }
    
    private int parseVersionPart(String part) {
        try {
            return Integer.parseInt(part.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
    
    public DownloadResult downloadPlugin(String pluginId, String version) {
        try {
            List<ReleaseInfo> releases = fetchReleases();
            
            AssetInfo targetAsset = null;
            String targetVersion = null;
            
            for (ReleaseInfo release : releases) {
                if (version != null && !release.tagName.equals(version)) {
                    continue;
                }
                
                for (AssetInfo asset : release.assets) {
                    if (isPluginJarName(asset.name) && extractPluginId(asset.name).equals(pluginId)) {
                        targetAsset = asset;
                        targetVersion = release.tagName;
                        break;
                    }
                }
                
                if (targetAsset != null) break;
            }
            
            if (targetAsset == null) {
                return new DownloadResult(pluginId, version, false, null, 
                    "Plugin not found in releases: " + pluginId);
            }
            
            Path targetPath = pluginDir.resolve(targetAsset.name);
            Path stagedPath = pluginDir.resolve(targetAsset.name + ".stage");
            
            log.info("Downloading plugin {} from {}", pluginId, targetAsset.downloadUrl);
            try {
                downloadFile(targetAsset.downloadUrl, stagedPath);
            } catch (Exception e) {
                Files.deleteIfExists(stagedPath);
                throw e;
            }
            
            List<Path> existingPlugins = findAllInstalledPlugins(pluginId);
            for (Path existingPlugin : existingPlugins) {
                backupPlugin(existingPlugin);
            }
            Files.move(stagedPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
            for (Path existingPlugin : existingPlugins) {
                if (!existingPlugin.equals(targetPath)) {
                    Files.deleteIfExists(existingPlugin);
                }
            }
            
            log.info("Plugin downloaded successfully: {}", targetPath);
            return new DownloadResult(pluginId, targetVersion, true, 
                targetPath.toString(), null);
            
        } catch (Exception e) {
            log.error("Failed to download plugin: {}", pluginId, e);
            return new DownloadResult(pluginId, version, false, null, e.getMessage());
        }
    }
    
    public UninstallResult uninstallPlugin(String pluginId) {
        try {
            List<Path> installedPlugins = findAllInstalledPlugins(pluginId);
            if (installedPlugins.isEmpty()) {
                return new UninstallResult(pluginId, false, "Plugin not installed: " + pluginId);
            }
            
            for (Path installedPlugin : installedPlugins) {
                backupPlugin(installedPlugin);
                Files.delete(installedPlugin);
            }
            
            log.info("Plugin uninstalled: {} ({} jar(s) removed)", pluginId, installedPlugins.size());
            return new UninstallResult(pluginId, true, null);
            
        } catch (Exception e) {
            log.error("Failed to uninstall plugin: {}", pluginId, e);
            return new UninstallResult(pluginId, false, e.getMessage());
        }
    }
    
    public ReinstallResult reinstallPlugin(String pluginId, String version) {
        try {
            // downloadPlugin downloads to a staged file first, then backs up and
            // atomically replaces the existing JAR so a failed download never loses it.
            DownloadResult downloadResult = downloadPlugin(pluginId, version);
            
            return new ReinstallResult(
                pluginId,
                downloadResult.version(),
                downloadResult.success(),
                downloadResult.installedPath(),
                downloadResult.errorMessage()
            );
            
        } catch (Exception e) {
            log.error("Failed to reinstall plugin: {}", pluginId, e);
            return new ReinstallResult(pluginId, version, false, null, e.getMessage());
        }
    }
    
    public UpdateAllResult updateAllPlugins(boolean dryRun) throws IOException {
        List<PluginUpdateInfo> updates = new ArrayList<>();
        int successCount = 0;
        int failureCount = 0;
        
        List<PluginInfo> plugins = listPlugins(true, true, true);
        
        for (PluginInfo plugin : plugins) {
            if (plugin.installed() && plugin.hasUpdate()) {
                if (dryRun) {
                    updates.add(new PluginUpdateInfo(
                        plugin.pluginId(),
                        plugin.installedVersion(),
                        plugin.latestVersion(),
                        true,
                        null
                    ));
                    successCount++;
                } else {
                    DownloadResult result = downloadPlugin(plugin.pluginId(), plugin.latestVersion());
                    updates.add(new PluginUpdateInfo(
                        plugin.pluginId(),
                        plugin.installedVersion(),
                        plugin.latestVersion(),
                        result.success(),
                        result.errorMessage()
                    ));
                    if (result.success()) {
                        successCount++;
                    } else {
                        failureCount++;
                    }
                }
            }
        }
        
        return new UpdateAllResult(updates, successCount, failureCount);
    }
    
    public RollbackResult rollbackPlugin(String pluginId) {
        try {
            List<BackupInfo> backups = listBackups(pluginId);
            if (backups.isEmpty()) {
                return new RollbackResult(pluginId, null, false, "No backup found for plugin: " + pluginId);
            }
            
            BackupInfo latestBackup = backups.get(0);
            Path backupPath = Path.of(latestBackup.backupPath());
            
            List<Path> currentPlugins = findAllInstalledPlugins(pluginId);
            Path targetPath = pluginDir.resolve(backupPath.getFileName().toString()
                .replaceFirst("\\.backup-\\d+$", ""));
            Path tempPath = Files.createTempFile(pluginDir, "rollback-", ".jar.tmp");
            try {
                Files.copy(backupPath, tempPath, StandardCopyOption.REPLACE_EXISTING);
                Files.move(tempPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception copyErr) {
                Files.deleteIfExists(tempPath);
                throw copyErr;
            }
            for (Path currentPlugin : currentPlugins) {
                if (!currentPlugin.equals(targetPath)) {
                    Files.deleteIfExists(currentPlugin);
                }
            }
            
            Files.deleteIfExists(backupPath);
            
            log.info("Plugin rolled back: {} to version {}", pluginId, latestBackup.version());
            return new RollbackResult(pluginId, latestBackup.version(), true, null);
            
        } catch (Exception e) {
            log.error("Failed to rollback plugin: {}", pluginId, e);
            return new RollbackResult(pluginId, null, false, e.getMessage());
        }
    }
    
    public List<BackupInfo> listBackups(String pluginId) {
        List<BackupInfo> backups = new ArrayList<>();
        
        try (var stream = Files.list(backupDir)) {
            stream.filter(p -> {
                      String fileName = p.getFileName().toString();
                      if (!fileName.contains(".backup-")) {
                          return false;
                      }
                      String baseJar = stripBackupSuffix(fileName);
                      return isPluginJarName(baseJar);
                  })
                  .filter(p -> pluginId == null || extractPluginId(stripBackupSuffix(p.getFileName().toString())).equals(pluginId))
                  .forEach(p -> {
                      try {
                          String fileName = p.getFileName().toString();
                          String baseJar = stripBackupSuffix(fileName);
                          String extractedPluginId = extractPluginId(baseJar);
                          String version = extractVersion(baseJar);
                          BasicFileAttributes attrs = Files.readAttributes(p, BasicFileAttributes.class);
                          
                          backups.add(new BackupInfo(
                              extractedPluginId,
                              version,
                              p.toString(),
                              attrs.creationTime().toMillis(),
                              attrs.size()
                          ));
                      } catch (IOException e) {
                          log.warn("Failed to read backup info: {}", p, e);
                      }
                  });
        } catch (IOException e) {
            log.warn("Failed to list backups", e);
        }
        
        backups.sort((a, b) -> Long.compare(b.backupTime(), a.backupTime()));
        return backups;
    }

    public record BackupCleanupResult(
        List<String> deletedFiles,
        long freedBytes,
        boolean dryRun
    ) {}

    public BackupCleanupResult cleanupBackups(boolean dryRun) {
        List<String> deletedFiles = new ArrayList<>();
        long freedBytes = 0L;
        if (!Files.isDirectory(backupDir)) {
            return new BackupCleanupResult(deletedFiles, 0L, dryRun);
        }
        try (var stream = Files.list(backupDir)) {
            List<Path> backups = stream
                .filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().contains(".backup-"))
                .toList();
            for (Path backup : backups) {
                long size = Files.size(backup);
                if (!dryRun) {
                    Files.deleteIfExists(backup);
                }
                deletedFiles.add(backup.getFileName().toString());
                freedBytes += size;
            }
        } catch (IOException e) {
            log.warn("Failed to cleanup plugin backups in {}: {}", backupDir, e.getMessage());
        }
        return new BackupCleanupResult(deletedFiles, freedBytes, dryRun);
    }
    
    private List<Path> findAllInstalledPlugins(String pluginId) throws IOException {
        if (!Files.exists(pluginDir)) {
            return List.of();
        }
        try (var stream = Files.list(pluginDir)) {
            return stream.filter(p -> isPluginJarName(p.getFileName().toString()))
                         .filter(p -> extractPluginId(p.getFileName().toString()).equals(pluginId))
                         .sorted()
                         .toList();
        }
    }

    private Path findInstalledPlugin(String pluginId) throws IOException {
        List<Path> all = findAllInstalledPlugins(pluginId);
        return all.isEmpty() ? null : all.get(0);
    }
    
    private void backupPlugin(Path pluginPath) throws IOException {
        String backupName = pluginPath.getFileName().toString() + ".backup-" + Instant.now().toEpochMilli();
        Path backupPath = backupDir.resolve(backupName);
        Files.copy(pluginPath, backupPath);
        log.info("Plugin backed up: {} -> {}", pluginPath, backupPath);
    }
    
    private List<ReleaseInfo> fetchReleases() throws IOException {
        long now = System.currentTimeMillis();
        if (cachedReleases != null && (now - cacheTime) < CACHE_TTL_MS) {
            return cachedReleases;
        }
        
        String apiUrl = String.format(GITHUB_API, owner, repo);
        log.debug("Fetching releases from: {}", apiUrl);
        
        HttpURLConnection conn = (HttpURLConnection) new URL(apiUrl).openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Accept", "application/vnd.github.v3+json");
        conn.setRequestProperty("User-Agent", "DBear-Plugin-Downloader");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(30000);
        
        int responseCode = conn.getResponseCode();
        if (responseCode != 200) {
            throw new IOException("GitHub API returned HTTP " + responseCode);
        }
        
        List<ReleaseInfo> releases = new ArrayList<>();
        
        try (InputStream in = conn.getInputStream()) {
            JsonNode root = mapper.readTree(in);
            
            for (JsonNode releaseNode : root) {
                String tagName = releaseNode.path("tag_name").asText();
                String name = releaseNode.path("name").asText();
                boolean prerelease = releaseNode.path("prerelease").asBoolean();
                
                List<AssetInfo> assets = new ArrayList<>();
                for (JsonNode assetNode : releaseNode.path("assets")) {
                    assets.add(new AssetInfo(
                        assetNode.path("name").asText(),
                        assetNode.path("browser_download_url").asText(),
                        assetNode.path("size").asLong(),
                        assetNode.path("content_type").asText()
                    ));
                }
                
                releases.add(new ReleaseInfo(tagName, name, prerelease, assets));
            }
        }
        
        cachedReleases = releases;
        cacheTime = now;
        
        log.debug("Fetched {} releases", releases.size());
        return releases;
    }
    
    private void downloadFile(String urlStr, Path targetPath) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "DBear-Plugin-Downloader");
        conn.setConnectTimeout(30000);
        conn.setReadTimeout(120000);
        conn.setInstanceFollowRedirects(true);
        
        int responseCode = conn.getResponseCode();
        if (responseCode == 302 || responseCode == 301) {
            String redirectUrl = conn.getHeaderField("Location");
            conn.disconnect();
            conn = (HttpURLConnection) new URL(redirectUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "DBear-Plugin-Downloader");
            responseCode = conn.getResponseCode();
        }
        
        if (responseCode != 200) {
            throw new IOException("HTTP " + responseCode + " for " + urlStr);
        }
        
        Path tempPath = targetPath.resolveSibling(targetPath.getFileName() + ".tmp");
        
        try (InputStream in = conn.getInputStream();
             OutputStream out = Files.newOutputStream(tempPath)) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }
        }
        
        Files.move(tempPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
    }
    
    private boolean isPluginJarName(String fileName) {
        return fileName != null
            && fileName.startsWith("dbear-")
            && fileName.endsWith(".jar")
            && !fileName.equals("dbear-jdbc.jar")
            && !fileName.startsWith("dbear-jdbc-")
            && !fileName.equals("dbear-plugin-api.jar")
            && !fileName.startsWith("dbear-plugin-api-")
            && !fileName.contains("-sources")
            && !fileName.contains("-javadoc")
            && !fileName.contains("-tests")
            && !fileName.endsWith("-original.jar");
    }

    private String stripBackupSuffix(String fileName) {
        return fileName == null ? "" : fileName.replaceFirst("\\.backup-\\d+$", "");
    }

    private String extractPluginId(String fileName) {
        String name = stripBackupSuffix(fileName).replace(".jar", "");
        if (name.startsWith("dbear-plugin-")) {
            name = name.substring("dbear-plugin-".length());
        } else if (name.startsWith("dbear-")) {
            name = name.substring("dbear-".length());
        }
        if (name.endsWith("-SNAPSHOT")) {
            name = name.substring(0, name.length() - "-SNAPSHOT".length());
        }
        int dashIndex = name.lastIndexOf('-');
        if (dashIndex > 0 && Character.isDigit(name.charAt(dashIndex + 1))) {
            name = name.substring(0, dashIndex);
        }
        return name;
    }
    
    private String extractVersion(String fileName) {
        String name = fileName.replace(".jar", "");
        int dashIndex = name.lastIndexOf('-');
        if (dashIndex > 0 && dashIndex < name.length() - 1) {
            String possibleVersion = name.substring(dashIndex + 1);
            if (Character.isDigit(possibleVersion.charAt(0))) {
                return possibleVersion;
            }
        }
        return "unknown";
    }
    
    private String formatPluginName(String pluginId) {
        return Arrays.stream(pluginId.split("[-_]"))
            .map(s -> s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1))
            .reduce((a, b) -> a + " " + b)
            .orElse(pluginId);
    }
    
    private long getFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0;
        }
    }
}
