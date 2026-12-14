package org.dbear;

import org.dbear.ipc.StdioTransport;
import org.dbear.ipc.ThriftUnixSocketHandler;
import org.dbear.driver.DriverRegistry;
import org.dbear.handler.ConnectionRegistry;
import org.dbear.handler.ThriftRequestHandler;
import org.dbear.nosql.NoSqlProviderRegistry;
import org.dbear.nosql.NoSqlRequestHandler;
import org.dbear.plugin.PluginManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Paths;

public class Main {
    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) throws Exception {
        log.info("DBear JDBC Bridge starting (Thrift mode)...");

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
        driverRegistry.loadPluginDrivers();
        PluginManagerFactory.addReloadListener(driverRegistry::loadPluginDrivers);
        
        if (dbeaverPluginsPath != null) {
            driverRegistry.loadDBeaverPlugins(dbeaverPluginsPath);
        }

        ConnectionRegistry connectionRegistry = new ConnectionRegistry(driverRegistry);
        ThriftRequestHandler thriftRequestHandler = new ThriftRequestHandler(connectionRegistry);
        
        NoSqlProviderRegistry noSqlRegistry = new NoSqlProviderRegistry();
        NoSqlRequestHandler noSqlHandler = new NoSqlRequestHandler(noSqlRegistry);

        ThriftUnixSocketHandler socketHandler = null;
        Thread socketThread = null;
        
        if (socketPath != null) {
            log.info("Starting Thrift Unix socket handler on: {}", socketPath);
            socketHandler = new ThriftUnixSocketHandler(Paths.get(socketPath), thriftRequestHandler, noSqlHandler);
            
            final ThriftUnixSocketHandler handler = socketHandler;
            socketThread = new Thread(() -> {
                try {
                    handler.run();
                } catch (Exception e) {
                    log.error("Thrift Unix socket handler error", e);
                }
            }, "ThriftUnixSocket-Handler");
            socketThread.start();
            
            Thread.sleep(200);
        }

        StdioTransport transport = new StdioTransport(connectionRegistry, socketPath);
        
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutdown hook triggered");
            connectionRegistry.closeAll();
            PluginManagerFactory.shutdown();
        }));
        
        final ThriftUnixSocketHandler finalSocketHandler = socketHandler;
        final Thread finalSocketThread = socketThread;
        
        Thread stdinThread = new Thread(() -> {
            try {
                transport.run();
            } catch (Exception e) {
                log.error("StdioTransport error", e);
            } finally {
                log.info("StdioTransport finished (parent stdin EOF), shutting down socket server...");
                if (finalSocketHandler != null) {
                    try {
                        finalSocketHandler.close();
                    } catch (Exception e) {
                        log.warn("Error closing socket handler on stdin EOF", e);
                    }
                }
            }
        }, "Stdio-Handler");
        stdinThread.start();
        
        if (socketThread != null) {
            try {
                socketThread.join();
            } catch (InterruptedException e) {
                log.warn("Socket thread interrupted");
            }
        } else {
            try {
                stdinThread.join();
            } catch (InterruptedException e) {
                log.warn("Stdin thread interrupted");
            }
        }
        
        if (socketHandler != null) {
            socketHandler.close();
        }

        log.info("DBear JDBC Bridge shutdown complete");
    }
}
