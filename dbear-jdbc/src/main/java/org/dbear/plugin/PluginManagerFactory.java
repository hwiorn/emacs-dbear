package org.dbear.plugin;

import org.pf4j.DefaultPluginManager;
import org.pf4j.ManifestPluginDescriptorFinder;
import org.pf4j.PluginManager;
import org.pf4j.PluginState;
import org.pf4j.PluginWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class PluginManagerFactory {
    private static final Logger log = LoggerFactory.getLogger(PluginManagerFactory.class);
    
    private static PluginManager instance;
    private static Path currentPluginPath;
    private static final Map<String, Long> pluginLastUsedMillis = new ConcurrentHashMap<>();
    
    public static synchronized PluginManager getInstance() {
        if (instance == null) {
            instance = createPluginManager(getDefaultPluginPath());
        }
        return instance;
    }
    
    public static synchronized PluginManager getInstance(Path pluginPath) {
        if (instance == null) {
            instance = createPluginManager(pluginPath);
        }
        return instance;
    }
    
    public static PluginManager createPluginManager(Path pluginPath) {
        log.info("Creating PluginManager with plugin path: {}", pluginPath);
        currentPluginPath = pluginPath;
        return new DefaultPluginManager(pluginPath);
    }
    
    public static void initialize(Path pluginPath) {
        PluginManager manager = getInstance(pluginPath);
        
        log.info("Loading plugins from: {}", pluginPath);
        manager.loadPlugins();

        // Respect disabled.txt before starting plugins
        Set<String> disabled = getDisabledPlugins();
        for (String disabledId : disabled) {
            if (manager.getPlugin(disabledId) != null) {
                log.info("Skipping disabled plugin on startup: {}", disabledId);
                manager.disablePlugin(disabledId);
                manager.unloadPlugin(disabledId);
            }
        }

        log.info("Starting plugins...");
        manager.startPlugins();
        long now = System.currentTimeMillis();
        for (PluginWrapper wrapper : manager.getPlugins()) {
            pluginLastUsedMillis.put(wrapper.getPluginId(), now);
        }
        
        List<DatabasePlugin> plugins = manager.getExtensions(DatabasePlugin.class);
        log.info("Loaded {} database plugins:", plugins.size());
        for (DatabasePlugin plugin : plugins) {
            log.info("  - {} ({})", plugin.getName(), plugin.getId());
        }
    }
    
    public static void shutdown() {
        if (instance != null) {
            log.info("Stopping plugins...");
            instance.stopPlugins();
            instance = null;
        }
    }
    
    public static List<DatabasePlugin> getDatabasePlugins() {
        return getInstance().getExtensions(DatabasePlugin.class);
    }
    
    public static DatabasePlugin getPluginById(String id) {
        return getDatabasePlugins().stream()
            .filter(p -> p.getId().equals(id))
            .findFirst()
            .orElse(null);
    }
    
    public static DatabasePlugin getPluginForUrl(String jdbcUrl) {
        return getDatabasePlugins().stream()
            .filter(p -> p.acceptsUrl(jdbcUrl))
            .max((a, b) -> Integer.compare(a.getPriority(), b.getPriority()))
            .orElse(null);
    }
    
    // ========================================================================
    // Hot Reload API
    // ========================================================================
    
    /**
     * Load and start a single plugin from a JAR file path.
     * Used after downloading a new plugin.
     * 
     * @param pluginPath Path to the plugin JAR file
     * @return The plugin ID if successful, null otherwise
     */
    public static synchronized String loadPlugin(Path pluginPath) {
        try {
            PluginManager manager = getInstance();
            
            // Load the plugin
            String pluginId = manager.loadPlugin(pluginPath);
            if (pluginId == null) {
                log.error("Failed to load plugin from: {}", pluginPath);
                return null;
            }
            
            log.info("Loaded plugin: {} from {}", pluginId, pluginPath);
            
            // Start the plugin
            PluginState state = manager.startPlugin(pluginId);
            if (state != PluginState.STARTED) {
                log.error("Failed to start plugin {}, state: {}", pluginId, state);
                return null;
            }
            
            log.info("Started plugin: {}", pluginId);
            
            // Log the extensions
            List<DatabasePlugin> newExtensions = manager.getExtensions(DatabasePlugin.class, pluginId);
            log.info("Plugin {} provides {} database extensions", pluginId, newExtensions.size());
            for (DatabasePlugin ext : newExtensions) {
                log.info("  - {} ({})", ext.getName(), ext.getId());
            }
            
            return pluginId;
            
        } catch (Exception e) {
            log.error("Error loading plugin from {}: {}", pluginPath, e.getMessage(), e);
            return null;
        }
    }
    
    /**
     * Unload a plugin by its ID.
     * Used before uninstalling a plugin.
     * 
     * @param pluginId The plugin ID to unload
     * @return true if successful
     */
    public static synchronized boolean unloadPlugin(String pluginId) {
        try {
            PluginManager manager = getInstance();
            
            PluginWrapper wrapper = manager.getPlugin(pluginId);
            if (wrapper == null) {
                log.warn("Plugin not found: {}", pluginId);
                return true; // Already unloaded
            }
            
            // Stop the plugin first if running
            if (wrapper.getPluginState() == PluginState.STARTED) {
                PluginState state = manager.stopPlugin(pluginId);
                log.info("Stopped plugin {}, state: {}", pluginId, state);
            }
            
            // Unload the plugin
            boolean unloaded = manager.unloadPlugin(pluginId);
            if (unloaded) {
                log.info("Unloaded plugin: {}", pluginId);
            } else {
                log.error("Failed to unload plugin: {}", pluginId);
            }
            
            return unloaded;
            
        } catch (Exception e) {
            log.error("Error unloading plugin {}: {}", pluginId, e.getMessage(), e);
            return false;
        }
    }
    
    private static final java.util.List<Runnable> reloadListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void addReloadListener(Runnable listener) {
        if (listener != null) {
            reloadListeners.add(listener);
        }
    }

    private static void notifyReloadListeners() {
        for (Runnable listener : reloadListeners) {
            try {
                listener.run();
            } catch (Exception e) {
                log.warn("Plugin reload listener failed: {}", e.getMessage());
            }
        }
    }

    /**
     * Reload a plugin by unloading and loading it again.
     * Used after reinstalling a plugin.
     * 
     * @param pluginPath Path to the plugin JAR file
     * @return The plugin ID if successful, null otherwise
     */
    public static synchronized String reloadPlugin(Path pluginPath) {
        try {
            // Installed JARs may be renamed; use PF4J's ID before guessing from a new version's filename.
            Path target = pluginPath.toAbsolutePath().normalize();
            String pluginId = getInstance().getPlugins().stream()
                    .filter(wrapper -> wrapper.getPluginPath().toAbsolutePath().normalize().equals(target))
                    .map(PluginWrapper::getPluginId)
                    .findFirst()
                    .orElseGet(() -> extractPluginIdFromFilename(pluginPath.getFileName().toString()));

            if (pluginId != null) {
                // Try to unload existing plugin first
                unloadPlugin(pluginId);
            }
            
            // Load the new version
            String loaded = loadPlugin(pluginPath);
            notifyReloadListeners();
            return loaded;
            
        } catch (Exception e) {
            log.error("Error reloading plugin from {}: {}", pluginPath, e.getMessage(), e);
            return null;
        }
    }
    
    /**
     * Reload all plugins from the plugin directory.
     * This stops all plugins, unloads them, and reloads from disk.
     */
    public static synchronized void reloadAllPlugins() {
        try {
            PluginManager manager = getInstance();
            
            log.info("Reloading all plugins...");
            
            // Stop all plugins
            manager.stopPlugins();
            
            // Unload all plugins
            List<PluginWrapper> plugins = manager.getPlugins();
            for (PluginWrapper wrapper : plugins) {
                manager.unloadPlugin(wrapper.getPluginId());
            }
            
            // Load and start all plugins (excluding disabled.txt)
            manager.loadPlugins();
            for (String disabledId : getDisabledPlugins()) {
                if (manager.getPlugin(disabledId) != null) {
                    manager.disablePlugin(disabledId);
                    manager.unloadPlugin(disabledId);
                }
            }
            manager.startPlugins();
            
            List<DatabasePlugin> dbPlugins = manager.getExtensions(DatabasePlugin.class);
            log.info("Reloaded {} database plugins", dbPlugins.size());
            notifyReloadListeners();
            
        } catch (Exception e) {
            log.error("Error reloading all plugins: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to reload all plugins: " + e.getMessage(), e);
        }
    }
    
    /**
     * Get the current plugin path.
     */
    public static Path getPluginPath() {
        return currentPluginPath != null ? currentPluginPath : getDefaultPluginPath();
    }

    private static Path getDisabledFilePath() {
        return getPluginPath().resolve("disabled.txt");
    }

    /**
     * Return the set of persisted disabled plugin IDs from disabled.txt.
     */
    public static synchronized Set<String> getDisabledPlugins() {
        Set<String> disabled = new LinkedHashSet<>();
        Path file = getDisabledFilePath();
        if (!Files.isRegularFile(file)) {
            return disabled;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    disabled.add(trimmed);
                }
            }
        } catch (IOException e) {
            log.warn("Failed to read {}: {}", file, e.getMessage());
        }
        return disabled;
    }

    private static synchronized void saveDisabledPlugins(Set<String> disabled) throws IOException {
        Path pluginDir = getPluginPath();
        Files.createDirectories(pluginDir);
        Path file = getDisabledFilePath();
        if (disabled.isEmpty()) {
            Files.deleteIfExists(file);
        } else {
            Files.write(file, disabled, StandardCharsets.UTF_8);
        }
    }

    /**
     * Return currently loaded plugin IDs in PF4J.
     */
    public static synchronized List<String> getLoadedPluginIds() {
        List<String> ids = new ArrayList<>();
        PluginManager manager = getInstance();
        for (PluginWrapper wrapper : manager.getPlugins()) {
            ids.add(wrapper.getPluginId());
        }
        return ids;
    }

    /**
     * Disable and unload a plugin from JVM without deleting its JAR.
     * Persists the disabled state in disabled.txt so it stays unloaded across restarts.
     */
    public static synchronized boolean disablePlugin(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return false;
        }
        try {
            PluginManager manager = getInstance();
            PluginWrapper existing = manager.getPlugin(pluginId);
            if (existing != null) {
                if (existing.getPluginState() == PluginState.STARTED) {
                    manager.stopPlugin(pluginId);
                }
                manager.disablePlugin(pluginId);
                manager.unloadPlugin(pluginId);
            }
            Set<String> disabled = getDisabledPlugins();
            disabled.add(pluginId);
            saveDisabledPlugins(disabled);
            notifyReloadListeners();
            log.info("Disabled and unloaded plugin (JAR retained): {}", pluginId);
            return true;
        } catch (Exception e) {
            log.error("Error disabling plugin {}: {}", pluginId, e.getMessage(), e);
            return false;
        }
    }

    /**
     * Re-enable a disabled plugin and hot-load its JAR from the plugin directory.
     */
    public static synchronized boolean enablePlugin(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return false;
        }
        try {
            PluginManager manager = getInstance();
            PluginWrapper existing = manager.getPlugin(pluginId);
            Path jarPath = existing == null ? findPluginJar(pluginId) : null;
            if (jarPath != null) {
                String declaredId = new ManifestPluginDescriptorFinder().find(jarPath).getPluginId();
                if (!pluginId.equals(declaredId)) {
                    log.warn("Refusing to enable {}: {} declares a different plugin ID", pluginId, jarPath);
                    return false;
                }
            }

            Set<String> disabled = getDisabledPlugins();
            disabled.remove(pluginId);
            saveDisabledPlugins(disabled);

            if (existing != null) {
                manager.enablePlugin(pluginId);
                manager.startPlugin(pluginId);
                notifyReloadListeners();
                return true;
            }

            if (jarPath != null) {
                String loadedId = loadPlugin(jarPath);
                if (!pluginId.equals(loadedId)) {
                    log.warn("Failed to enable the requested plugin: {}", pluginId);
                    return false;
                }
                notifyReloadListeners();
                log.info("Enabled and hot-loaded plugin: {} ({})", loadedId, jarPath);
                return true;
            }
            log.warn("Enabled plugin {} in disabled.txt, but no JAR found in {}", pluginId, getPluginPath());
            return true;
        } catch (Exception e) {
            log.error("Error enabling plugin {}: {}", pluginId, e.getMessage(), e);
            return false;
        }
    }

    public static void touchPlugin(String pluginId) {
        if (pluginId != null && !pluginId.isBlank()) {
            pluginLastUsedMillis.put(pluginId, System.currentTimeMillis());
        }
    }

    public static void setPluginLastUsedMillisForTest(String pluginId, long epochMillis) {
        if (pluginId != null && !pluginId.isBlank()) {
            pluginLastUsedMillis.put(pluginId, epochMillis);
        }
    }

    public static long getPluginIdleSeconds(String pluginId) {
        Long lastUsed = pluginLastUsedMillis.get(pluginId);
        if (lastUsed == null) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, (System.currentTimeMillis() - lastUsed) / 1000L);
    }

    /**
     * Unload currently loaded plugins that are not in activePluginIds to free JVM memory.
     * Does NOT delete JARs and does NOT persist them to disabled.txt.
     */
    public static synchronized List<String> unloadUnusedPlugins(Set<String> activePluginIds) {
        return unloadUnusedPlugins(activePluginIds, 0L);
    }

    public static synchronized List<String> unloadUnusedPlugins(Set<String> activePluginIds, long minIdleSeconds) {
        Set<String> active = activePluginIds != null ? activePluginIds : Set.of();
        long now = System.currentTimeMillis();
        long thresholdMillis = Math.max(0L, minIdleSeconds) * 1000L;
        List<String> unloaded = new ArrayList<>();
        PluginManager manager = getInstance();
        List<PluginWrapper> snapshot = new ArrayList<>(manager.getPlugins());
        for (PluginWrapper wrapper : snapshot) {
            String pid = wrapper.getPluginId();
            if (active.contains(pid)) {
                pluginLastUsedMillis.put(pid, now);
                continue;
            }
            if (thresholdMillis > 0L) {
                long lastUsed = pluginLastUsedMillis.getOrDefault(pid, 0L);
                if (now - lastUsed < thresholdMillis) {
                    continue;
                }
            }
            try {
                if (wrapper.getPluginState() == PluginState.STARTED) {
                    manager.stopPlugin(pid);
                }
                if (manager.unloadPlugin(pid)) {
                    pluginLastUsedMillis.remove(pid);
                    unloaded.add(pid);
                }
            } catch (Exception e) {
                log.warn("Failed to unload unused plugin {}: {}", pid, e.getMessage());
            }
        }
        if (!unloaded.isEmpty()) {
            notifyReloadListeners();
            log.info("Unloaded {} unused plugins (minIdleSeconds={}): {}", unloaded.size(), minIdleSeconds, unloaded);
        }
        return unloaded;
    }

    private static Path findPluginJar(String pluginId) {
        Path pluginDir = getPluginPath();
        if (!Files.isDirectory(pluginDir)) {
            return null;
        }
        try (var stream = Files.list(pluginDir)) {
            return stream
                .filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(".jar"))
                .filter(p -> pluginId.equals(extractPluginIdFromFilename(p.getFileName().toString())))
                .findFirst()
                .orElse(null);
        } catch (IOException e) {
            log.warn("Failed to scan plugin directory {}: {}", pluginDir, e.getMessage());
            return null;
        }
    }
    
    private static String extractPluginIdFromFilename(String fileName) {
        if (!fileName.startsWith("dbear-") || !fileName.endsWith(".jar")) {
            return null;
        }
        String name = fileName.substring(0, fileName.length() - 4);
        if (name.startsWith("dbear-plugin-")) {
            name = name.substring("dbear-plugin-".length());
        } else {
            name = name.substring("dbear-".length());
        }
        
        java.util.regex.Pattern versionPattern = java.util.regex.Pattern.compile(
            "-\\d+\\.\\d+.*$"
        );
        java.util.regex.Matcher matcher = versionPattern.matcher(name);
        if (matcher.find()) {
            return name.substring(0, matcher.start());
        }
        return name;
    }
    
    private static Path getDefaultPluginPath() {
        String pluginPath = System.getenv("DBEAR_PLUGIN_PATH");
        if (pluginPath != null && !pluginPath.isEmpty()) {
            return Paths.get(pluginPath);
        }
        
        String userDir = System.getProperty("user.dir");
        return Paths.get(userDir, "plugins");
    }
}
