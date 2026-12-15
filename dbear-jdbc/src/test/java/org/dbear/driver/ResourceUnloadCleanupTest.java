package org.dbear.driver;

import org.dbear.plugin.PluginDownloader;
import org.dbear.plugin.PluginManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ResourceUnloadCleanupTest {

    @Test
    void unloadDriverRefusesActiveDriver() {
        DriverRegistry registry = new DriverRegistry();
        var res = registry.unloadDriver("postgresql", Set.of("postgresql"));
        assertFalse(res.unloaded());
        assertTrue(res.inUse());
        assertEquals("postgresql", res.driverId());
    }

    @Test
    void cleanupUnusedDriverJarsRespectsActiveDriversAndDryRun(@TempDir Path tempDir) throws Exception {
        DriverRegistry registry = new DriverRegistry();
        registry.addDriverSearchPath(tempDir);

        Path pgJar = tempDir.resolve("postgresql-42.7.3.jar");
        Path mysqlJar = tempDir.resolve("mysql-connector-j-8.4.0.jar");
        Files.write(pgJar, new byte[1024]);
        Files.write(mysqlJar, new byte[2048]);

        var stats = registry.getDriverCacheStats(Set.of("postgresql"));
        assertEquals(2, stats.totalJars());
        assertEquals(3072L, stats.totalBytes());
        assertEquals(1, stats.unusedJars());
        assertEquals(2048L, stats.unusedBytes());

        var preview = registry.cleanupUnusedDriverJars(Set.of("postgresql"), true);
        assertTrue(preview.dryRun());
        assertEquals(1, preview.deletedFiles().size());
        assertEquals("mysql-connector-j-8.4.0.jar", preview.deletedFiles().get(0));
        assertEquals(2048L, preview.freedBytes());
        assertTrue(Files.exists(mysqlJar), "dryRun must not delete JAR");

        var actual = registry.cleanupUnusedDriverJars(Set.of("postgresql"), false);
        assertFalse(actual.dryRun());
        assertEquals(1, actual.deletedFiles().size());
        assertEquals(2048L, actual.freedBytes());
        assertTrue(Files.exists(pgJar), "Active driver JAR must be preserved");
        assertFalse(Files.exists(mysqlJar), "Unused driver JAR must be deleted");
    }

    @Test
    void disableAndEnablePluginPersistsDisabledTxtWithoutDeletingJar(@TempDir Path pluginDir) throws Exception {
        PluginManagerFactory.shutdown();
        PluginManagerFactory.getInstance(pluginDir);
        Path fakeJar = pluginDir.resolve("dbear-plugin-mysql-0.3.2.jar");
        Files.write(fakeJar, new byte[64]);

        assertTrue(PluginManagerFactory.disablePlugin("dbear-plugin-mysql"));
        assertTrue(PluginManagerFactory.getDisabledPlugins().contains("dbear-plugin-mysql"));
        assertTrue(Files.exists(fakeJar), "Disabling plugin must retain JAR on disk");
        assertTrue(Files.exists(pluginDir.resolve("disabled.txt")));

        // Remove dummy non-zip JAR before enablePlugin so it tests disabled.txt cleanup cleanly
        Files.deleteIfExists(fakeJar);
        assertTrue(PluginManagerFactory.enablePlugin("dbear-plugin-mysql"));
        assertFalse(PluginManagerFactory.getDisabledPlugins().contains("dbear-plugin-mysql"));
        PluginManagerFactory.shutdown();
    }

    @Test
    void cleanupBackupsDeletesOldBackupsAndReportsBytes(@TempDir Path pluginDir) throws Exception {
        PluginDownloader downloader = new PluginDownloader(pluginDir);
        Path backupDir = pluginDir.resolve("backups");
        Files.createDirectories(backupDir);
        Path b1 = backupDir.resolve("dbear-plugin-mysql-0.3.0.jar.backup-1700000000");
        Files.write(b1, new byte[512]);

        var dry = downloader.cleanupBackups(true);
        assertEquals(1, dry.deletedFiles().size());
        assertEquals(512L, dry.freedBytes());
        assertTrue(Files.exists(b1));

        var actual = downloader.cleanupBackups(false);
        assertEquals(1, actual.deletedFiles().size());
        assertEquals(512L, actual.freedBytes());
        assertFalse(Files.exists(b1));
    }

    @Test
    void idleTimeTrackingComputesElapsedSecondsForDriversAndPlugins() {
        DriverRegistry registry = new DriverRegistry();
        long tenMinutesAgo = System.currentTimeMillis() - 600_000L;
        registry.setDriverLastUsedMillisForTest("mysql", tenMinutesAgo);
        assertTrue(registry.getDriverIdleSeconds("mysql") >= 595L);

        registry.touchDriver("mysql");
        assertTrue(registry.getDriverIdleSeconds("mysql") <= 2L);

        PluginManagerFactory.setPluginLastUsedMillisForTest("dbear-plugin-mysql", tenMinutesAgo);
        assertTrue(PluginManagerFactory.getPluginIdleSeconds("dbear-plugin-mysql") >= 595L);
        PluginManagerFactory.touchPlugin("dbear-plugin-mysql");
        assertTrue(PluginManagerFactory.getPluginIdleSeconds("dbear-plugin-mysql") <= 2L);
    }
}
