package org.dbear.plugin;

import org.pf4j.DefaultPluginManager;
import org.pf4j.PluginManager;
import org.pf4j.PluginState;
import org.pf4j.PluginWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

public class PluginManagerFactory {
    private static final Logger log = LoggerFactory.getLogger(PluginManagerFactory.class);
    
    private static PluginManager instance;
    private static Path currentPluginPath;
    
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
        
        log.info("Starting plugins...");
        manager.startPlugins();
        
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
    
    /**
     * Reload a plugin by unloading and loading it again.
     * Used after reinstalling a plugin.
     * 
     * @param pluginPath Path to the plugin JAR file
     * @return The plugin ID if successful, null otherwise
     */
    public static synchronized String reloadPlugin(Path pluginPath) {
        try {
            // Extract plugin ID from filename (dbear-plugin-{id}-{version}.jar)
            String fileName = pluginPath.getFileName().toString();
            String pluginId = extractPluginIdFromFilename(fileName);
            
            if (pluginId != null) {
                // Try to unload existing plugin first
                unloadPlugin(pluginId);
            }
            
            // Load the new version
            return loadPlugin(pluginPath);
            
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
            
            // Load and start all plugins
            manager.loadPlugins();
            manager.startPlugins();
            
            List<DatabasePlugin> dbPlugins = manager.getExtensions(DatabasePlugin.class);
            log.info("Reloaded {} database plugins", dbPlugins.size());
            
        } catch (Exception e) {
            log.error("Error reloading all plugins: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Get the current plugin path.
     */
    public static Path getPluginPath() {
        return currentPluginPath != null ? currentPluginPath : getDefaultPluginPath();
    }
    
    /**
     * Extract plugin ID from filename.
     * Format: dbear-plugin-{id}-{version}.jar
     */
    private static String extractPluginIdFromFilename(String fileName) {
        if (!fileName.startsWith("dbear-plugin-") || !fileName.endsWith(".jar")) {
            return null;
        }
        
        String name = fileName.substring("dbear-plugin-".length(), fileName.length() - 4);
        int lastDash = name.lastIndexOf('-');
        if (lastDash > 0) {
            // Check if what follows is a version number
            String possibleVersion = name.substring(lastDash + 1);
            if (!possibleVersion.isEmpty() && Character.isDigit(possibleVersion.charAt(0))) {
                return name.substring(0, lastDash);
            }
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
