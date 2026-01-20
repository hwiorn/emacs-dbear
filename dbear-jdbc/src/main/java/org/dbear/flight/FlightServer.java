package org.dbear.flight;

import org.apache.arrow.flight.*;
import org.apache.arrow.flight.sql.FlightSqlProducer;
import org.apache.arrow.memory.BufferAllocator;
import org.apache.arrow.memory.RootAllocator;
import org.dbear.connection.ConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class FlightServer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(FlightServer.class);

    private final BufferAllocator allocator;
    private final org.apache.arrow.flight.FlightServer server;
    private final ConnectionManager connectionManager;

    public FlightServer(int port, ConnectionManager connectionManager) throws Exception {
        this.allocator = new RootAllocator();
        this.connectionManager = connectionManager;

        Location location = Location.forGrpcInsecure("localhost", port);
        FlightProducer producer = new DbearFlightProducer(allocator, connectionManager);

        this.server = org.apache.arrow.flight.FlightServer.builder(allocator, location, producer)
            .build();
    }

    public void start() throws Exception {
        server.start();
        log.info("Flight server started on port {}", server.getPort());
    }

    public int getPort() {
        return server.getPort();
    }

    @Override
    public void close() throws Exception {
        server.close();
        allocator.close();
    }
}
