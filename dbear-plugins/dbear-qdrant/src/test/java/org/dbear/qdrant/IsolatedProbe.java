package org.dbear.qdrant;

import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.pf4j.DefaultPluginManager;

import java.nio.file.Path;
import java.util.Map;

public final class IsolatedProbe {
    public static void run(Path directory, Path jar, int port) throws Exception {
        var manager = new DefaultPluginManager(directory);
        try {
            String id = manager.loadPlugin(jar);
            manager.startPlugin(id);
            var provider = manager.getExtensions(NoSqlDriverProvider.class, id).getFirst();
            String url = "qdrant://127.0.0.1:" + port;
            try (var connection = provider.connect(url, null, "synthetic",
                    Map.of("ssl", "false", "allowInsecureAuth", "true", "timeoutMs", "5000"))) {
                connection.ping();
                try {
                    connection.ping();
                    throw new AssertionError("Failed ping reported success");
                } catch (NoSqlException error) {
                    if (error.getMessage().contains("synthetic")) throw new AssertionError("Ping leaked server detail");
                }
                try {
                    ((VectorProvider) provider).listCollections(connection);
                    throw new AssertionError("Failed list reported success");
                } catch (NoSqlException error) {
                    if (error.getMessage().contains("synthetic")) throw new AssertionError("List leaked server detail");
                }
            }
        } finally {
            manager.stopPlugins();
            manager.unloadPlugins();
        }
    }
}
