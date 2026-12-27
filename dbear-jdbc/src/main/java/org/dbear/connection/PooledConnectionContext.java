package org.dbear.connection;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.dbear.driver.DriverDescriptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public class PooledConnectionContext implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PooledConnectionContext.class);

    public enum State {
        CONNECTED, BUSY, IDLE, ERROR, CLOSED
    }

    private final String id;
    private final HikariDataSource dataSource;
    private final DriverDescriptor driver;
    private final String host;
    private final int port;
    private final String database;
    private final String user;
    private final PoolConfig poolConfig;
    private final Instant connectedAt;

    private volatile Instant lastUsedAt;
    private final AtomicReference<State> state = new AtomicReference<>(State.CONNECTED);
    private final List<Statement> activeStatements = new ArrayList<>();
    private volatile ResultSet currentResultSet;
    private volatile String currentCursorId;
    private volatile Connection currentConnection;

    public PooledConnectionContext(String id, HikariDataSource dataSource, DriverDescriptor driver,
                                   String host, int port, String database, String user,
                                   PoolConfig poolConfig) {
        this.id = id;
        this.dataSource = dataSource;
        this.driver = driver;
        this.host = host;
        this.port = port;
        this.database = database;
        this.user = user;
        this.poolConfig = poolConfig;
        this.connectedAt = Instant.now();
        this.lastUsedAt = this.connectedAt;
    }

    public static PooledConnectionContext create(String id, String jdbcUrl, String user, String password,
                                                  DriverDescriptor driver, String host, int port,
                                                  String database, PoolConfig poolConfig) {
        return create(id, jdbcUrl, user, password, driver, host, port, database, poolConfig, null);
    }

    public static PooledConnectionContext create(String id, String jdbcUrl, String user, String password,
                                                  DriverDescriptor driver, String host, int port,
                                                  String database, PoolConfig poolConfig,
                                                  java.util.Properties jdbcProperties) {
        return create(id, jdbcUrl, user, password, driver, host, port, database, poolConfig, jdbcProperties, null);
    }

    public static PooledConnectionContext create(String id, String jdbcUrl, String user, String password,
                                                  DriverDescriptor driver, String host, int port,
                                                  String database, PoolConfig poolConfig,
                                                  java.util.Properties jdbcProperties, Driver selectedDriver) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("dbear-pool-" + id);

        if (jdbcProperties != null) {
            for (String propName : jdbcProperties.stringPropertyNames()) {
                if (!propName.startsWith("ssh.")
                        && !propName.startsWith("pool.")
                        && !"user".equals(propName)
                        && !"password".equals(propName)) {
                    config.addDataSourceProperty(propName, jdbcProperties.getProperty(propName));
                }
            }
        }

        if (selectedDriver != null) {
            config.setDataSource(new SelectedDriverDataSource(
                selectedDriver, jdbcUrl, config.getDataSourceProperties(), user, password));
        } else {
            config.setJdbcUrl(jdbcUrl);
            if (user != null) config.setUsername(user);
            if (password != null) config.setPassword(password);
        }

        config.setMinimumIdle(poolConfig.minimumIdle());
        config.setMaximumPoolSize(poolConfig.maximumPoolSize());
        config.setConnectionTimeout(poolConfig.connectionTimeoutMs());
        config.setIdleTimeout(poolConfig.idleTimeoutMs());
        config.setMaxLifetime(poolConfig.maxLifetimeMs());
        config.setKeepaliveTime(poolConfig.keepaliveTimeMs());
        config.setValidationTimeout(poolConfig.validationTimeoutMs());
        config.setLeakDetectionThreshold(poolConfig.leakDetectionThresholdMs());
        config.setAutoCommit(poolConfig.autoCommit());

        if (poolConfig.connectionTestQuery() != null && !poolConfig.connectionTestQuery().isEmpty()) {
            config.setConnectionTestQuery(poolConfig.connectionTestQuery());
        }

        HikariDataSource ds = new HikariDataSource(config);
        return new PooledConnectionContext(id, ds, driver, host, port, database, user, poolConfig);
    }

    public String id() { return id; }
    public DriverDescriptor driver() { return driver; }
    public String host() { return host; }
    public int port() { return port; }
    public String database() { return database; }
    public String user() { return user; }
    public PoolConfig poolConfig() { return poolConfig; }
    public Instant connectedAt() { return connectedAt; }
    public Instant lastUsedAt() { return lastUsedAt; }
    public State state() { return state.get(); }

    public Connection getConnection() throws SQLException {
        touch();
        return dataSource.getConnection();
    }

    public Connection connection() throws SQLException {
        if (currentConnection == null || currentConnection.isClosed()) {
            currentConnection = getConnection();
        }
        return currentConnection;
    }

    public void touch() {
        this.lastUsedAt = Instant.now();
    }

    public void setState(State newState) {
        this.state.set(newState);
    }

    public void markBusy() {
        setState(State.BUSY);
        touch();
    }

    public void markIdle() {
        setState(State.IDLE);
        touch();
    }

    public void markError() {
        setState(State.ERROR);
    }

    public ResultSet currentResultSet() {
        return currentResultSet;
    }

    public String currentCursorId() {
        return currentCursorId;
    }

    public void setCurrentResultSet(ResultSet rs, String cursorId) {
        this.currentResultSet = rs;
        this.currentCursorId = cursorId;
    }

    public void clearResultSet() {
        if (currentResultSet != null) {
            try {
                Statement stmt = currentResultSet.getStatement();
                currentResultSet.close();
                if (stmt != null) {
                    stmt.close();
                    activeStatements.remove(stmt);
                }
            } catch (SQLException ignored) {}
        }
        this.currentResultSet = null;
        this.currentCursorId = null;
    }

    public void addStatement(Statement stmt) {
        activeStatements.add(stmt);
    }

    public void removeStatement(Statement stmt) {
        activeStatements.remove(stmt);
    }

    public int activeStatementCount() {
        return activeStatements.size();
    }

    public boolean hasResultSet() {
        return currentResultSet != null;
    }

    public PoolStats getPoolStats() {
        HikariPoolMXBean poolMXBean = dataSource.getHikariPoolMXBean();
        if (poolMXBean == null) {
            return new PoolStats(0, 0, 0, 0);
        }
        return new PoolStats(
            poolMXBean.getTotalConnections(),
            poolMXBean.getActiveConnections(),
            poolMXBean.getIdleConnections(),
            poolMXBean.getThreadsAwaitingConnection()
        );
    }

    public PooledConnectionInfo toInfo() throws SQLException {
        Connection conn = null;
        try {
            conn = getConnection();
            DatabaseMetaData meta = conn.getMetaData();
            PoolStats poolStats = getPoolStats();

            return new PooledConnectionInfo(
                id,
                driver.id(),
                database,
                host,
                port,
                user,
                state.get().name().toLowerCase(),
                connectedAt.toEpochMilli(),
                lastUsedAt.toEpochMilli(),
                meta.getDatabaseProductName(),
                meta.getDatabaseProductVersion(),
                conn.getAutoCommit(),
                getTransactionIsolationName(conn),
                activeStatements.size(),
                currentResultSet != null,
                true,
                poolConfig.minimumIdle(),
                poolConfig.maximumPoolSize(),
                poolStats.totalConnections(),
                poolStats.activeConnections(),
                poolStats.idleConnections(),
                poolStats.threadsAwaitingConnection()
            );
        } finally {
            if (conn != null) {
                try { conn.close(); } catch (SQLException ignored) {}
            }
        }
    }

    private String getTransactionIsolationName(Connection conn) throws SQLException {
        return switch (conn.getTransactionIsolation()) {
            case Connection.TRANSACTION_NONE -> "none";
            case Connection.TRANSACTION_READ_UNCOMMITTED -> "read_uncommitted";
            case Connection.TRANSACTION_READ_COMMITTED -> "read_committed";
            case Connection.TRANSACTION_REPEATABLE_READ -> "repeatable_read";
            case Connection.TRANSACTION_SERIALIZABLE -> "serializable";
            default -> "unknown";
        };
    }

    @Override
    public void close() {
        state.set(State.CLOSED);
        clearResultSet();
        for (Statement stmt : new ArrayList<>(activeStatements)) {
            try {
                stmt.close();
            } catch (SQLException ignored) {}
        }
        activeStatements.clear();
        if (currentConnection != null) {
            try { currentConnection.close(); } catch (SQLException ignored) {}
        }
        dataSource.close();
        log.info("Pooled connection closed: {}", id);
    }

    public record PoolStats(
        int totalConnections,
        int activeConnections,
        int idleConnections,
        int threadsAwaitingConnection
    ) {}

    public record PooledConnectionInfo(
        String connectionId,
        String driver,
        String database,
        String host,
        int port,
        String user,
        String state,
        long connectedAt,
        long lastUsedAt,
        String databaseProductName,
        String databaseProductVersion,
        boolean autoCommit,
        String transactionIsolation,
        int activeStatements,
        boolean hasResultSet,
        boolean pooled,
        int poolMinIdle,
        int poolMaxSize,
        int poolTotalConnections,
        int poolActiveConnections,
        int poolIdleConnections,
        int poolThreadsAwaiting
    ) {}
}
