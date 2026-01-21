package org.dbear.plugin;

import org.pf4j.DefaultPluginManager;
import org.pf4j.PluginManager;
import org.pf4j.PluginClassLoader;
import org.pf4j.PluginDescriptor;
import org.pf4j.ClassLoadingStrategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

public class PluginManagerFactory {
    private static final Logger log = LoggerFactory.getLogger(PluginManagerFactory.class);
    
    private static PluginManager instance;
    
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
        
        DefaultPluginManager manager = new DefaultPluginManager(pluginPath) {
            @Override
            protected PluginClassLoader createPluginClassLoader(Path pluginPath, PluginDescriptor pluginDescriptor) {
                return new PluginClassLoader(
                    this,
                    pluginDescriptor,
                    getClass().getClassLoader(),
                    ClassLoadingStrategy.APD
                );
            }
        };
        
        return manager;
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
    
    private static Path getDefaultPluginPath() {
        String pluginPath = System.getenv("DBEAR_PLUGIN_PATH");
        if (pluginPath != null && !pluginPath.isEmpty()) {
            return Paths.get(pluginPath);
        }
        
        String userDir = System.getProperty("user.dir");
        return Paths.get(userDir, "plugins");
    }
}
