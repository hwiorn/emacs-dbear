package org.dbear.milvus;

import com.github.zafarkhaja.semver.Version;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pf4j.DefaultPluginManager;
import org.pf4j.PluginState;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

class MilvusTransportIT {
    @Test
    void packagedPluginResolvesTcpHosts(@TempDir Path root) throws Exception {
        // The test JVM has an unshaded SDK. Isolate the host so its providers cannot hide a broken JAR.
        URL[] host = {source(Probe.class), source(DefaultPluginManager.class), source(NoSqlDriverProvider.class),
            source(LoggerFactory.class), source(Version.class)};
        try (var loader = new URLClassLoader(host, ClassLoader.getPlatformClassLoader())) {
            Class<?> probe = loader.loadClass(Probe.class.getName());
            probe.getMethod("verify", Path.class, Path.class)
                .invoke(null, root, Path.of(System.getProperty("milvus.jar")));
        }
    }

    private static URL source(Class<?> type) {
        return type.getProtectionDomain().getCodeSource().getLocation();
    }

    public static final class Probe {
        public static void verify(Path root, Path jar) throws Exception {
            var manager = new DefaultPluginManager(root);
            var thread = Thread.currentThread();
            var previous = thread.getContextClassLoader();
            thread.setContextClassLoader(Probe.class.getClassLoader());
            try {
                String id = manager.loadPlugin(jar);
                if (!"milvus".equals(id) || manager.startPlugin(id) != PluginState.STARTED) {
                    throw new AssertionError("Milvus failed to start via PF4J");
                }
                var drivers = manager.getExtensions(NoSqlDriverProvider.class, id);
                if (drivers.size() != 1 || !"milvus".equals(drivers.getFirst().getDriverId())) {
                    throw new AssertionError("Milvus provider missing from packaged PF4J extensions");
                }
                var plugin = manager.getPluginClassLoader(id);
                var registry = plugin.loadClass("io.grpc.NameResolverRegistry");
                var instance = registry.getMethod("getDefaultRegistry").invoke(null);
                var factory = registry.getMethod("asFactory").invoke(instance);
                var scheme = plugin.loadClass("io.grpc.NameResolver$Factory")
                    .getMethod("getDefaultScheme").invoke(factory);
                if (!"dns".equals(scheme)) {
                    throw new AssertionError("Packaged Milvus gRPC default resolver expected dns, got " + scheme);
                }
                var channel = plugin.loadClass("io.grpc.ManagedChannelProvider").getMethod("provider").invoke(null);
                if (!channel.getClass().getName().endsWith(".NettyChannelProvider")) {
                    throw new AssertionError("Packaged Milvus is missing its TCP Netty channel provider");
                }
            } finally {
                thread.setContextClassLoader(previous);
                manager.stopPlugins();
                manager.unloadPlugins();
            }
        }
    }
}
