package org.dbear.handler;

import org.dbear.connection.ConnectionContext;
import org.dbear.connection.ConnectionContext.ConnectionInfo;
import org.dbear.driver.DriverDescriptor;
import org.dbear.driver.DriverRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ConnectionRegistry {
    private static final Logger log = LoggerFactory.getLogger(ConnectionRegistry.class);
    
    private final DriverRegistry driverRegistry;
    private final Map<String, ConnectionContext> connections = new ConcurrentHashMap<>();
    
    public ConnectionRegistry(DriverRegistry driverRegistry) {
        this.driverRegistry = driverRegistry;
    }
    
    public DriverRegistry driverRegistry() {
        return driverRegistry;
    }
    
    public void connect(String id, String driverId, String host, int port, String database,
                       String user, String password, Map<String, String> properties) throws SQLException {
        
        if (connections.containsKey(id)) {
            throw new SQLException("Connection already exists: " + id);
        }
        
        DriverDescriptor descriptor = driverRegistry.get(driverId);
        if (descriptor == null) {
            throw new SQLException("Unknown driver: " + driverId);
        }
        
        String url = buildUrl(descriptor, host, port, database);
        connectWithUrl(id, driverId, url, host, port, database, user, password, properties);
    }

    public void connectWithUrl(String id, String driverId, String url, String host, int port, String database,
                               String user, String password, Map<String, String> properties) throws SQLException {
        
        if (connections.containsKey(id)) {
            throw new SQLException("Connection already exists: " + id);
        }
        
        DriverDescriptor descriptor = driverRegistry.get(driverId);
        if (descriptor == null) {
            throw new SQLException("Unknown driver: " + driverId);
        }
        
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
        ConnectionContext ctx = new ConnectionContext(id, conn, descriptor, host, port, database, user);
        ctx.markIdle();
        connections.put(id, ctx);
        
        log.info("Connected: {} -> {} (driver: {})", id, url, driverId);
    }
    
    public void disconnect(String connectionId) throws SQLException {
        ConnectionContext ctx = connections.remove(connectionId);
        if (ctx != null) {
            ctx.close();
            log.info("Disconnected: {}", connectionId);
        }
    }
    
    public ConnectionContext getContext(String connectionId) {
        return connections.get(connectionId);
    }
    
    public Connection getConnection(String connectionId) {
        ConnectionContext ctx = connections.get(connectionId);
        return ctx != null ? ctx.connection() : null;
    }
    
    public ConnectionInfo getConnectionInfo(String connectionId) throws SQLException {
        ConnectionContext ctx = connections.get(connectionId);
        return ctx != null ? ctx.toInfo() : null;
    }
    
    public List<ConnectionInfo> listConnections() {
        List<ConnectionInfo> result = new ArrayList<>();
        for (ConnectionContext ctx : connections.values()) {
            try {
                result.add(ctx.toInfo());
            } catch (SQLException e) {
                log.warn("Failed to get info for connection: {}", ctx.id(), e);
            }
        }
        return result;
    }
    
    public int connectionCount() {
        return connections.size();
    }
    
    public void closeAll() {
        for (ConnectionContext ctx : connections.values()) {
            try {
                ctx.close();
            } catch (SQLException e) {
                log.error("Error closing connection: {}", ctx.id(), e);
            }
        }
        connections.clear();
        log.info("All connections closed");
    }
    
    private String buildUrl(DriverDescriptor descriptor, String host, int port, String database) {
        String url = descriptor.urlTemplate();
        url = url.replace("{host}", host != null ? host : "localhost");
        url = url.replace("{port}", String.valueOf(port > 0 ? port : descriptor.defaultPort()));
        url = url.replace("{database}", database != null ? database : "");
        return url;
    }
}
