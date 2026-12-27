package org.dbear.plugin;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.pf4j.PluginWrapper;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class PluginHotReloadTest {

    @TempDir
    static Path tempPluginDir;

    private static final String BUILT_PLUGINS_DIR = System.getProperty("user.dir") + "/../dbear-plugins";

    @BeforeAll
    static void setup() throws IOException {
        Path targetDir = Paths.get(BUILT_PLUGINS_DIR, "dbear-plugin-generic/target");
        Path genericPlugin = targetDir.resolve("dbear-plugin-generic-0.4.0.jar");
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
        } else {
            // Standalone bridge builds may not have built the sibling plugins.
            writeFixture(tempPluginDir.resolve("test-hot-reload.jar"), "test-hot-reload");
        }
        
        // A previous suite can leave PF4J bound to its own plugin directory.
        PluginManagerFactory.shutdown();
        PluginManagerFactory.initialize(tempPluginDir);
        assertEquals(tempPluginDir, PluginManagerFactory.getPluginPath());
    }

    @Test
    @Order(1)
    void testInitializeAndLoadPlugins() {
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
        assertFalse(plugins.isEmpty(), "Expected an initialized plugin");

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
        assertFalse(plugins.isEmpty(), "Expected an initialized plugin");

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

    private static void writeFixture(Path path, String id) throws IOException {
        Manifest manifest = new Manifest();
        var attributes = manifest.getMainAttributes();
        attributes.putValue("Manifest-Version", "1.0");
        attributes.putValue("Plugin-Id", id);
        attributes.putValue("Plugin-Version", "1.0.0");
        try (var jar = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            jar.finish();
        }
    }

    @Test
    @Order(5)
    void siblingPluginNamesCannotMatchAnAbsentPlugin() throws IOException {
        writeFixture(tempPluginDir.resolve("dbear-redis-search-1.0.0.jar"), "redis-search");
        assertTrue(PluginManagerFactory.enablePlugin("redis"));
        assertNull(PluginManagerFactory.getInstance().getPlugin("redis-search"));

        writeFixture(tempPluginDir.resolve("dbear-redis-1.0.0.jar"), "redis");
        assertTrue(PluginManagerFactory.enablePlugin("redis"));
        assertNotNull(PluginManagerFactory.getInstance().getPlugin("redis"));
        assertNull(PluginManagerFactory.getInstance().getPlugin("redis-search"));
    }

    @Test
    @Order(6)
    void rejectMismatchedManifestBeforeStartingPlugin() throws IOException {
        writeFixture(tempPluginDir.resolve("dbear-redis-vectorset-1.0.0.jar"), "unexpected-id");
        assertFalse(PluginManagerFactory.enablePlugin("redis-vectorset"));
        assertNull(PluginManagerFactory.getInstance().getPlugin("unexpected-id"));
    }

    @AfterAll
    static void cleanup() {
        PluginManagerFactory.shutdown();
        System.out.println("Plugin manager shutdown complete");
    }
}
