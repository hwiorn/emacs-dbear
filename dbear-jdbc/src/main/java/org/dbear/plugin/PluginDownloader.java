package org.dbear.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

public class PluginDownloader {
    private static final Logger log = LoggerFactory.getLogger(PluginDownloader.class);
    
    private static final String GITHUB_API = "https://api.github.com/repos/%s/%s/releases";
    private static final String DEFAULT_OWNER = "hwiorn";
    private static final String DEFAULT_REPO = "emacs-dbear";
    
    private final Path pluginDir;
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
        this.mapper = new ObjectMapper();
        this.owner = owner;
        this.repo = repo;
        try {
            Files.createDirectories(pluginDir);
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
        long fileSize
    ) {}
    
    public record DownloadResult(
        String pluginId,
        String version,
        boolean success,
        String installedPath,
        String errorMessage
    ) {}
    
    public List<PluginInfo> listPlugins(boolean includeInstalled, boolean includeAvailable) throws IOException {
        List<PluginInfo> result = new ArrayList<>();
        Set<String> installedPlugins = new HashSet<>();
        
        if (includeInstalled) {
            try (var stream = Files.list(pluginDir)) {
                stream.filter(p -> p.toString().endsWith(".jar"))
                      .filter(p -> p.getFileName().toString().startsWith("dbear-plugin-"))
                      .forEach(p -> {
                          String fileName = p.getFileName().toString();
                          String pluginId = extractPluginId(fileName);
                          String version = extractVersion(fileName);
                          installedPlugins.add(pluginId);
                          result.add(new PluginInfo(
                              pluginId,
                              formatPluginName(pluginId),
                              version,
                              true,
                              null,
                              null,
                              getFileSize(p)
                          ));
                      });
            }
        }
        
        if (includeAvailable) {
            try {
                List<ReleaseInfo> releases = fetchReleases();
                for (ReleaseInfo release : releases) {
                    for (AssetInfo asset : release.assets) {
                        if (asset.name.startsWith("dbear-plugin-") && asset.name.endsWith(".jar")) {
                            String pluginId = extractPluginId(asset.name);
                            if (!installedPlugins.contains(pluginId)) {
                                result.add(new PluginInfo(
                                    pluginId,
                                    formatPluginName(pluginId),
                                    release.tagName,
                                    false,
                                    null,
                                    asset.downloadUrl,
                                    asset.size
                                ));
                                installedPlugins.add(pluginId);
                            }
                        }
                    }
                }
            } catch (IOException e) {
                log.warn("Failed to fetch releases from GitHub: {}", e.getMessage());
            }
        }
        
        result.sort(Comparator.comparing(PluginInfo::pluginId));
        return result;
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
                    if (asset.name.startsWith("dbear-plugin-" + pluginId) && asset.name.endsWith(".jar")) {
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
            
            if (Files.exists(targetPath)) {
                return new DownloadResult(pluginId, targetVersion, true, 
                    targetPath.toString(), null);
            }
            
            log.info("Downloading plugin {} from {}", pluginId, targetAsset.downloadUrl);
            downloadFile(targetAsset.downloadUrl, targetPath);
            
            log.info("Plugin downloaded successfully: {}", targetPath);
            return new DownloadResult(pluginId, targetVersion, true, 
                targetPath.toString(), null);
            
        } catch (Exception e) {
            log.error("Failed to download plugin: {}", pluginId, e);
            return new DownloadResult(pluginId, version, false, null, e.getMessage());
        }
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
    
    private String extractPluginId(String fileName) {
        String name = fileName.replace(".jar", "");
        if (name.startsWith("dbear-plugin-")) {
            name = name.substring("dbear-plugin-".length());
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
