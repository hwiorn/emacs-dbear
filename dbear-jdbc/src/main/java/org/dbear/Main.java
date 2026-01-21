package org.dbear;

import org.dbear.ipc.StdioTransport;
import org.dbear.ipc.UnixSocketHandler;
import org.dbear.driver.DriverRegistry;
import org.dbear.connection.ConnectionManager;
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

        for (int i = 0; i < args.length; i++) {
            if ("--driver-path".equals(args[i]) && i + 1 < args.length) {
                driverPath = args[++i];
            } else if ("--socket-path".equals(args[i]) && i + 1 < args.length) {
                socketPath = args[++i];
            }
        }

        DriverRegistry driverRegistry = new DriverRegistry();
        driverRegistry.loadDriverDefinitions(driverPath);

        ConnectionManager connectionManager = new ConnectionManager(driverRegistry);

        UnixSocketHandler socketHandler = null;
        Thread socketThread = null;
        
        if (socketPath != null) {
            log.info("Starting Unix socket handler on: {}", socketPath);
            socketHandler = new UnixSocketHandler(
                Paths.get(socketPath), 
                connectionManager
            );
            final UnixSocketHandler handler = socketHandler;
            socketThread = new Thread(() -> {
                try {
                    handler.run();
                } catch (Exception e) {
                    log.error("Unix socket handler error", e);
                }
            }, "UnixSocket-Handler");
            socketThread.start();
            
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        StdioTransport transport = new StdioTransport(connectionManager);
        
        if (socketThread != null) {
            final Thread st = socketThread;
            final UnixSocketHandler sh = socketHandler;
            
            Thread stdinThread = new Thread(() -> {
                try {
                    transport.run();
                } catch (Exception e) {
                    log.error("StdioTransport error", e);
                }
            }, "Stdio-Transport");
            stdinThread.start();
            
            try {
                st.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            
            if (sh != null) {
                try {
                    sh.close();
                } catch (Exception e) {
                    log.warn("Error closing socket handler", e);
                }
            }
        } else {
            transport.run();
        }

        log.info("DBear JDBC Bridge shutting down...");
    }
}
