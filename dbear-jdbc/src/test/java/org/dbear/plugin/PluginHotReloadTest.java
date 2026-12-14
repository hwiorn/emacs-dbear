package org.dbear.plugin;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.pf4j.PluginWrapper;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class PluginHotReloadTest {

    @TempDir
    static Path tempPluginDir;

    private static final String BUILT_PLUGINS_DIR = System.getProperty("user.dir") + "/../dbear-plugins";

    @BeforeAll
    static void setup() throws IOException {
        Path targetDir = Paths.get(BUILT_PLUGINS_DIR, "dbear-plugin-generic/target");
        Path genericPlugin = targetDir.resolve("dbear-plugin-generic-0.2.4.jar");
        if (Files.isDirectory(targetDir)) {
            try (var stream = Files.list(targetDir)) {
                genericPlugin = stream
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.startsWith("dbear-plugin-generic-") && n.endsWith(".jar") && !n.contains("sources");
                    })
                    .findFirst()
                    .orElse(genericPlugin);
            }
        }
        if (Files.exists(genericPlugin)) {
            Files.copy(genericPlugin, tempPluginDir.resolve(genericPlugin.getFileName()));
            System.out.println("Copied: " + genericPlugin.getFileName());
        }
        
        System.out.println("Test plugin dir: " + tempPluginDir);
    }

    @Test
    @Order(1)
    void testInitializeAndLoadPlugins() {
        PluginManagerFactory.initialize(tempPluginDir);
        
        List<PluginWrapper> wrappers = PluginManagerFactory.getInstance().getPlugins();
        System.out.println("Loaded " + wrappers.size() + " plugin wrappers:");
        for (PluginWrapper w : wrappers) {
            System.out.println("  - " + w.getPluginId() + " (" + w.getPluginState() + ")");
        }
        
        assertTrue(wrappers.size() > 0, "Should load at least one plugin");
    }

    @Test
    @Order(2)
    void testReloadAllPlugins() {
        int beforeCount = PluginManagerFactory.getInstance().getPlugins().size();
        System.out.println("Before reload: " + beforeCount + " plugins");
        
        PluginManagerFactory.reloadAllPlugins();
        
        int afterCount = PluginManagerFactory.getInstance().getPlugins().size();
        System.out.println("After reload: " + afterCount + " plugins");
        
        assertEquals(beforeCount, afterCount, "Plugin count should remain same after reload");
    }

    @Test
    @Order(3)
    void testUnloadAndLoadPlugin() {
        List<PluginWrapper> plugins = PluginManagerFactory.getInstance().getPlugins();
        if (plugins.isEmpty()) {
            System.out.println("No plugins to test");
            return;
        }

        String pluginId = plugins.get(0).getPluginId();
        Path pluginPath = plugins.get(0).getPluginPath();
        int beforeCount = plugins.size();
        
        System.out.println("Testing unload/load for: " + pluginId);
        System.out.println("Plugin path: " + pluginPath);
        
        boolean unloaded = PluginManagerFactory.unloadPlugin(pluginId);
        assertTrue(unloaded, "Unload should succeed");
        
        int afterUnload = PluginManagerFactory.getInstance().getPlugins().size();
        assertEquals(beforeCount - 1, afterUnload, "Plugin count should decrease by 1");
        System.out.println("After unload: " + afterUnload + " plugins");
        
        String loadedId = PluginManagerFactory.loadPlugin(pluginPath);
        assertNotNull(loadedId, "Load should return plugin ID");
        assertEquals(pluginId, loadedId, "Loaded plugin ID should match");
        
        int afterLoad = PluginManagerFactory.getInstance().getPlugins().size();
        assertEquals(beforeCount, afterLoad, "Plugin count should be restored");
        System.out.println("After load: " + afterLoad + " plugins");
    }

    @Test
    @Order(4)
    void testReloadPlugin() throws IOException {
        List<PluginWrapper> plugins = PluginManagerFactory.getInstance().getPlugins();
        if (plugins.isEmpty()) {
            System.out.println("No plugins to test reload");
            return;
        }

        Path pluginPath = plugins.get(0).getPluginPath();
        String originalId = plugins.get(0).getPluginId();
        
        System.out.println("Reloading plugin from: " + pluginPath);
        
        String reloadedId = PluginManagerFactory.reloadPlugin(pluginPath);
        
        assertNotNull(reloadedId, "Reload should return plugin ID");
        assertEquals(originalId, reloadedId, "Reloaded plugin ID should match original");
        System.out.println("Reloaded plugin ID: " + reloadedId);
        
        PluginWrapper reloaded = PluginManagerFactory.getInstance().getPlugin(reloadedId);
        assertNotNull(reloaded, "Reloaded plugin should exist");
        assertEquals(org.pf4j.PluginState.STARTED, reloaded.getPluginState(), "Plugin should be started");
    }

    @AfterAll
    static void cleanup() {
        PluginManagerFactory.shutdown();
        System.out.println("Plugin manager shutdown complete");
    }
}
