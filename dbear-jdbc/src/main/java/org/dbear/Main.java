package org.dbear;

import org.dbear.ipc.StdioTransport;
import org.dbear.ipc.UnixSocketHandler;
import org.dbear.driver.DriverRegistry;
import org.dbear.handler.ConnectionRegistry;
import org.dbear.handler.RequestHandler;
import org.dbear.plugin.PluginManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;

public class Main {
    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) throws Exception {
        log.info("DBear JDBC Bridge starting...");

        String driverPath = "drivers/";
        String socketPath = null;
        String dbeaverPluginsPath = null;
        String pluginPath = null;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--driver-path" -> { if (i + 1 < args.length) driverPath = args[++i]; }
                case "--socket-path" -> { if (i + 1 < args.length) socketPath = args[++i]; }
                case "--dbeaver-plugins" -> { if (i + 1 < args.length) dbeaverPluginsPath = args[++i]; }
                case "--plugin-path" -> { if (i + 1 < args.length) pluginPath = args[++i]; }
            }
        }

        if (pluginPath != null) {
            log.info("Initializing PF4J plugins from: {}", pluginPath);
            PluginManagerFactory.initialize(Paths.get(pluginPath));
        }

        DriverRegistry driverRegistry = new DriverRegistry();
        driverRegistry.loadDriverDefinitions(driverPath);
        
        if (dbeaverPluginsPath != null) {
            driverRegistry.loadDBeaverPlugins(dbeaverPluginsPath);
        }

        ConnectionRegistry connectionRegistry = new ConnectionRegistry(driverRegistry);
        RequestHandler requestHandler = new RequestHandler(connectionRegistry);

        UnixSocketHandler socketHandler = null;
        Thread socketThread = null;
        
        if (socketPath != null) {
            log.info("Starting Unix socket handler on: {}", socketPath);
            socketHandler = new UnixSocketHandler(Paths.get(socketPath), requestHandler);
            
            final UnixSocketHandler handler = socketHandler;
            socketThread = new Thread(() -> {
                try {
                    handler.run();
                } catch (Exception e) {
                    log.error("Unix socket handler error", e);
                }
            }, "UnixSocket-Handler");
            socketThread.start();
            
            Thread.sleep(200);
        }

        StdioTransport transport = new StdioTransport(connectionRegistry, socketPath);
        
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutdown hook triggered");
            connectionRegistry.closeAll();
            PluginManagerFactory.shutdown();
        }));
        
        transport.run();
        
        if (socketHandler != null) {
            socketHandler.close();
        }

        log.info("DBear JDBC Bridge shutdown complete");
    }
}
