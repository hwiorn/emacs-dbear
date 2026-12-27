package org.dbear.handler;

import org.dbear.connection.ConnectionContext;
import org.dbear.connection.ConnectionContext.ConnectionInfo;
import org.dbear.connection.PoolConfig;
import org.dbear.connection.PooledConnectionContext;
import org.dbear.connection.SelectedDriverDataSource;
import org.dbear.driver.DriverDescriptor;
import org.dbear.driver.DriverRegistry;
import org.dbear.ssh.NetworkPath;
import org.dbear.ssh.NetworkPathManager;
import org.dbear.ssh.NetworkTunnel;
import org.dbear.ssh.SshConfig;
import org.dbear.ssh.SshTunnel;
import org.dbear.ssh.SshTunnelManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ConnectionRegistry {
    private static final Logger log = LoggerFactory.getLogger(ConnectionRegistry.class);
    
    private final DriverRegistry driverRegistry;
    private final SshTunnelManager sshTunnelManager;
    private final NetworkPathManager networkPathManager;
    private final Map<String, ConnectionContext> connections = new ConcurrentHashMap<>();
    private final Map<String, PooledConnectionContext> pooledConnections = new ConcurrentHashMap<>();
    private final Object[] idStripes = new Object[64];
    
    public ConnectionRegistry(DriverRegistry driverRegistry) {
        this.driverRegistry = driverRegistry;
        this.sshTunnelManager = new SshTunnelManager();
        this.networkPathManager = new NetworkPathManager();
        for (int i = 0; i < idStripes.length; i++) {
            idStripes[i] = new Object();
        }
    }

    private Object lockFor(String id) {
        int idx = id == null ? 0 : (id.hashCode() & 0x7fffffff) % idStripes.length;
        return idStripes[idx];
    }
    
    public DriverRegistry driverRegistry() {
        return driverRegistry;
    }

    public SshTunnelManager sshTunnelManager() {
        return sshTunnelManager;
    }

    public NetworkPathManager networkPathManager() {
        return networkPathManager;
    }
    
    public void connect(String id, String driverId, String host, int port, String database,
                       String user, String password, Map<String, String> properties) throws SQLException {
        
        DriverDescriptor descriptor = driverRegistry.get(driverId);
        if (descriptor == null) {
            throw new SQLException("Unknown driver: " + driverId);
        }
        
        String url = buildUrl(descriptor, host, port, database);
        connectWithUrl(id, driverId, url, host, port, database, user, password, properties);
    }

    public void connectWithUrl(String id, String driverId, String url, String host, int port, String database,
                               String user, String password, Map<String, String> properties) throws SQLException {
        synchronized (lockFor(id)) {
            connectWithUrlLocked(id, driverId, url, host, port, database, user, password, properties);
        }
    }

    private void connectWithUrlLocked(String id, String driverId, String url, String host, int port, String database,
                                      String user, String password, Map<String, String> properties) throws SQLException {
        
        if (connections.containsKey(id) || pooledConnections.containsKey(id)) {
            throw new SQLException("Connection already exists: " + id);
        }
        
        DriverDescriptor descriptor = driverRegistry.get(driverId);
        if (descriptor == null) {
            throw new SQLException("Unknown driver: " + driverId);
        }

        String effectiveUrl = url;
        String effectiveHost = host;
        int effectivePort = port;

        NetworkPath networkPath = NetworkPath.fromProperties(properties);
        if (networkPath != null && networkPath.hasHops()) {
            try {
                String remoteHost = host != null ? host : extractHostFromUrl(url);
                int remotePort = port > 0 ? port : extractPortFromUrl(url, descriptor.defaultPort());

                NetworkTunnel tunnel = networkPathManager.createTunnel(id, networkPath, remoteHost, remotePort);

                effectiveHost = "127.0.0.1";
                effectivePort = tunnel.getLocalPort();
                effectiveUrl = replaceHostPort(url, effectiveHost, effectivePort);

                log.info("Using network path ({} hops) on local port {}", networkPath.hopCount(), tunnel.getLocalPort());
            } catch (Exception e) {
                throw new SQLException("Failed to create network tunnel: " + e.getMessage(), e);
            }
        } else {
            SshConfig sshConfig = SshConfig.fromProperties(properties);
            if (sshConfig != null && sshConfig.isEnabled()) {
                try {
                    String remoteHost = host != null ? host : extractHostFromUrl(url);
                    int remotePort = port > 0 ? port : extractPortFromUrl(url, descriptor.defaultPort());

                    SshTunnel tunnel = sshTunnelManager.createTunnel(id, sshConfig, remoteHost, remotePort);

                    effectiveHost = "127.0.0.1";
                    effectivePort = tunnel.getLocalPort();
                    effectiveUrl = replaceHostPort(url, effectiveHost, effectivePort);

                    log.info("Using SSH tunnel on local port {}", tunnel.getLocalPort());
                } catch (Exception e) {
                    throw new SQLException("Failed to create SSH tunnel: " + e.getMessage(), e);
                }
            }
        }
        
        Properties props = new Properties();
        if (properties != null) {
            for (Map.Entry<String, String> entry : properties.entrySet()) {
                if (!entry.getKey().startsWith("ssh.")) {
                    props.setProperty(entry.getKey(), entry.getValue());
                }
            }
        }
        
        if (user != null) props.setProperty("user", user);
        if (password != null) props.setProperty("password", password);
        String effectiveUser = props.getProperty("user");

        Driver selectedDriver;
        try {
            selectedDriver = Objects.requireNonNull(driverRegistry.loadDriver(driverId), "Missing JDBC driver");
        } catch (Exception e) {
            sshTunnelManager.closeTunnel(id);
            networkPathManager.closeTunnel(id);
            throw new SQLException("Failed to load driver: " + driverId, e);
        }

        PoolConfig poolConfig = PoolConfig.fromProperties(properties);
        
        if (poolConfig != null) {
            PooledConnectionContext pooledCtx = null;
            try {
                pooledCtx = PooledConnectionContext.create(
                    id, effectiveUrl, effectiveUser, props.getProperty("password"), descriptor,
                    effectiveHost, effectivePort, database, poolConfig, props, selectedDriver
                );
                pooledCtx.markIdle();
                Connection primaryConn = pooledCtx.getConnection();
                ConnectionContext ctx = new ConnectionContext(id, primaryConn, descriptor, effectiveHost, effectivePort, database, effectiveUser);
                ctx.markIdle();
                pooledConnections.put(id, pooledCtx);
                connections.put(id, ctx);
                log.info("Connected (pooled): {} (driver: {}, pool: {}-{})",
                    id, driverId, poolConfig.minimumIdle(), poolConfig.maximumPoolSize());
            } catch (Exception e) {
                if (pooledCtx != null) {
                    try { pooledCtx.close(); } catch (Exception ignored) {}
                }
                sshTunnelManager.closeTunnel(id);
                networkPathManager.closeTunnel(id);
                throw new SQLException("Failed to create connection pool: " + e.getMessage(), e);
            }
        } else {
            Connection conn;
            try {
                conn = SelectedDriverDataSource.open(selectedDriver, effectiveUrl, props);
            } catch (SQLException | RuntimeException e) {
                sshTunnelManager.closeTunnel(id);
                networkPathManager.closeTunnel(id);
                throw e;
            }

            ConnectionContext ctx = new ConnectionContext(id, conn, descriptor, effectiveHost, effectivePort, database, effectiveUser);
            ctx.markIdle();
            connections.put(id, ctx);
            log.info("Connected: {} (driver: {})", id, driverId);
        }
    }
    
    public void disconnect(String connectionId) throws SQLException {
        synchronized (lockFor(connectionId)) {
            SQLException firstErr = null;
            ConnectionContext ctx = connections.remove(connectionId);
            if (ctx != null) {
                try {
                    ctx.close();
                    log.info("Disconnected: {}", connectionId);
                } catch (SQLException e) {
                    firstErr = e;
                }
            }
            PooledConnectionContext pooledCtx = pooledConnections.remove(connectionId);
            if (pooledCtx != null) {
                try {
                    pooledCtx.close();
                    log.info("Disconnected (pooled): {}", connectionId);
                } catch (Exception e) {
                    log.warn("Error closing pooled connection {}: {}", connectionId, e.getMessage());
                }
            }
            try { networkPathManager.closeTunnel(connectionId); } catch (Exception ignored) {}
            try { sshTunnelManager.closeTunnel(connectionId); } catch (Exception ignored) {}
            if (firstErr != null) {
                throw firstErr;
            }
        }
    }
    
    public boolean isPooled(String connectionId) {
        return pooledConnections.containsKey(connectionId);
    }
    
    public ConnectionContext getContext(String connectionId) {
        return connections.get(connectionId);
    }
    
    public PooledConnectionContext getPooledContext(String connectionId) {
        return pooledConnections.get(connectionId);
    }
    
    public Connection getConnection(String connectionId) throws SQLException {
        PooledConnectionContext pooledCtx = pooledConnections.get(connectionId);
        if (pooledCtx != null) {
            return pooledCtx.getConnection();
        }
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
    
    public List<PooledConnectionContext.PooledConnectionInfo> listPooledConnections() {
        List<PooledConnectionContext.PooledConnectionInfo> result = new ArrayList<>();
        for (PooledConnectionContext ctx : pooledConnections.values()) {
            try {
                result.add(ctx.toInfo());
            } catch (SQLException e) {
                log.warn("Failed to get info for pooled connection: {}", ctx.id(), e);
            }
        }
        return result;
    }
    
    public int connectionCount() {
        return connections.size();
    }
    
    public int pooledConnectionCount() {
        return pooledConnections.size();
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
        for (PooledConnectionContext ctx : pooledConnections.values()) {
            try {
                ctx.close();
            } catch (Exception e) {
                log.error("Error closing pooled connection: {}", ctx.id(), e);
            }
        }
        pooledConnections.clear();
        networkPathManager.closeAll();
        sshTunnelManager.closeAll();
        log.info("All connections closed");
    }
    
    private String buildUrl(DriverDescriptor descriptor, String host, int port, String database) {
        String url = descriptor.urlTemplate();
        url = url.replace("{host}", host != null ? host : "localhost");
        url = url.replace("{port}", String.valueOf(port > 0 ? port : descriptor.defaultPort()));
        url = url.replace("{database}", database != null ? database : "");
        return url;
    }

    private String extractHostFromUrl(String url) {
        Pattern pattern = Pattern.compile("//([^:/]+)");
        Matcher matcher = pattern.matcher(url);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return "localhost";
    }

    private int extractPortFromUrl(String url, int defaultPort) {
        Pattern pattern = Pattern.compile("(?:(?://|@)(?:\\[[^\\]]+\\]|[^:/@;?]+)):(\\d+)");
        Matcher matcher = pattern.matcher(url);
        if (matcher.find()) {
            return Integer.parseInt(matcher.group(1));
        }
        return defaultPort;
    }

    private String replaceHostPort(String url, String newHost, int newPort) {
        String result;
        if (url.contains("//")) {
            result = url.replaceFirst("//(?:\\[[^\\]]+\\]|[^:/;?]+)(?::\\d+)?", "//" + newHost + ":" + newPort);
        } else if (url.contains("@")) {
            result = url.replaceFirst("@(?:\\[[^\\]]+\\]|[^:/;?]+)(?::\\d+)?", "@" + newHost + ":" + newPort);
        } else {
            result = url;
        }
        return result;
    }
}
