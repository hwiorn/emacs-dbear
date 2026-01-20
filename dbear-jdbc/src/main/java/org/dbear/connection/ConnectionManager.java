package org.dbear.connection;

import org.dbear.driver.DriverDescriptor;
import org.dbear.driver.DriverRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ConnectionManager {
    private static final Logger log = LoggerFactory.getLogger(ConnectionManager.class);

    private final DriverRegistry driverRegistry;
    private final Map<String, ConnectionWrapper> connections = new ConcurrentHashMap<>();

    public ConnectionManager(DriverRegistry driverRegistry) {
        this.driverRegistry = driverRegistry;
    }

    public String connect(String id, String driverId, String host, int port, String database,
                          String user, String password, Map<String, String> properties) throws SQLException {
        DriverDescriptor descriptor = driverRegistry.get(driverId);
        if (descriptor == null) {
            throw new SQLException("Unknown driver: " + driverId);
        }

        String url = buildUrl(descriptor, host, port, database);
        Properties props = new Properties();
        if (user != null) props.setProperty("user", user);
        if (password != null) props.setProperty("password", password);
        if (properties != null) props.putAll(properties);

        try {
            driverRegistry.loadDriver(driverId);
        } catch (Exception e) {
            throw new SQLException("Failed to load driver: " + driverId, e);
        }

        Connection conn = DriverManager.getConnection(url, props);
        ConnectionWrapper wrapper = new ConnectionWrapper(id, conn, descriptor);
        connections.put(id, wrapper);

        log.info("Connected: {} -> {}", id, url);
        return id;
    }

    public void disconnect(String connectionId) throws SQLException {
        ConnectionWrapper wrapper = connections.remove(connectionId);
        if (wrapper != null) {
            wrapper.close();
            log.info("Disconnected: {}", connectionId);
        }
    }

    public Connection getConnection(String connectionId) {
        ConnectionWrapper wrapper = connections.get(connectionId);
        return wrapper != null ? wrapper.connection() : null;
    }

    public ResultSet getCurrentResultSet(String connectionId) {
        ConnectionWrapper wrapper = connections.get(connectionId);
        return wrapper != null ? wrapper.currentResultSet() : null;
    }

    public void setCurrentResultSet(String connectionId, ResultSet rs) {
        ConnectionWrapper wrapper = connections.get(connectionId);
        if (wrapper != null) {
            wrapper.setCurrentResultSet(rs);
        }
    }

    private String buildUrl(DriverDescriptor descriptor, String host, int port, String database) {
        String url = descriptor.urlTemplate();
        url = url.replace("{host}", host != null ? host : "localhost");
        url = url.replace("{port}", String.valueOf(port > 0 ? port : descriptor.defaultPort()));
        url = url.replace("{database}", database != null ? database : "");
        return url;
    }

    public void closeAll() {
        for (ConnectionWrapper wrapper : connections.values()) {
            try {
                wrapper.close();
            } catch (SQLException e) {
                log.error("Error closing connection", e);
            }
        }
        connections.clear();
    }
}
