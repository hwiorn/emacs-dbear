package org.dbear;

import org.dbear.ipc.StdioTransport;
import org.dbear.flight.FlightServer;
import org.dbear.driver.DriverRegistry;
import org.dbear.connection.ConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Main {
    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) throws Exception {
        log.info("DBear JDBC Bridge starting...");

        String driverPath = "drivers/";
        int flightPort = 0;

        for (int i = 0; i < args.length; i++) {
            if ("--driver-path".equals(args[i]) && i + 1 < args.length) {
                driverPath = args[++i];
            } else if ("--flight-port".equals(args[i]) && i + 1 < args.length) {
                flightPort = Integer.parseInt(args[++i]);
            }
        }

        DriverRegistry driverRegistry = new DriverRegistry();
        driverRegistry.loadDriverDefinitions(driverPath);

        ConnectionManager connectionManager = new ConnectionManager(driverRegistry);

        FlightServer flightServer = null;
        if (flightPort > 0) {
            flightServer = new FlightServer(flightPort, connectionManager);
            flightServer.start();
            log.info("Arrow Flight server started on port {}", flightPort);
        }

        StdioTransport transport = new StdioTransport(connectionManager);
        transport.run();

        if (flightServer != null) {
            flightServer.close();
        }

        log.info("DBear JDBC Bridge shutting down...");
    }
}
