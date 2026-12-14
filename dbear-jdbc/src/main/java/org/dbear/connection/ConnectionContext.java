package org.dbear.connection;

import org.dbear.driver.DriverDescriptor;

import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public class ConnectionContext implements AutoCloseable {
    
    public enum State {
        CONNECTED, BUSY, IDLE, ERROR, CLOSED
    }
    
    private final String id;
    private final Connection connection;
    private final DriverDescriptor driver;
    private final String host;
    private final int port;
    private final String database;
    private final String user;
    private final Instant connectedAt;
    
    private volatile Instant lastUsedAt;
    private final AtomicReference<State> state = new AtomicReference<>(State.CONNECTED);
    private final List<Statement> activeStatements = new ArrayList<>();
    private volatile ResultSet currentResultSet;
    private volatile String currentCursorId;
    
    public ConnectionContext(String id, Connection connection, DriverDescriptor driver,
                            String host, int port, String database, String user) {
        this.id = id;
        this.connection = connection;
        this.driver = driver;
        this.host = host;
        this.port = port;
        this.database = database;
        this.user = user;
        this.connectedAt = Instant.now();
        this.lastUsedAt = this.connectedAt;
    }
    
    public String id() { return id; }
    public Connection connection() { return connection; }
    public DriverDescriptor driver() { return driver; }
    public String host() { return host; }
    public int port() { return port; }
    public String database() { return database; }
    public String user() { return user; }
    public Instant connectedAt() { return connectedAt; }
    public Instant lastUsedAt() { return lastUsedAt; }
    public State state() { return state.get(); }
    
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
    
    public synchronized void addStatement(Statement stmt) {
        activeStatements.add(stmt);
    }
    
    public synchronized void removeStatement(Statement stmt) {
        activeStatements.remove(stmt);
    }

    public synchronized boolean cancelActiveStatements() throws SQLException {
        boolean cancelledAny = false;
        SQLException firstError = null;
        for (Statement stmt : new ArrayList<>(activeStatements)) {
            if (stmt != null && !stmt.isClosed()) {
                try {
                    stmt.cancel();
                    cancelledAny = true;
                } catch (SQLException e) {
                    if (firstError == null) firstError = e;
                }
            }
        }
        if (firstError != null && !cancelledAny) {
            throw firstError;
        }
        return cancelledAny;
    }
    
    public int activeStatementCount() {
        return activeStatements.size();
    }
    
    public boolean hasResultSet() {
        return currentResultSet != null;
    }
    
    public ConnectionInfo toInfo() throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        return new ConnectionInfo(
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
            connection.getAutoCommit(),
            getTransactionIsolationName(),
            activeStatements.size(),
            currentResultSet != null
        );
    }
    
    private String getTransactionIsolationName() throws SQLException {
        return switch (connection.getTransactionIsolation()) {
            case Connection.TRANSACTION_NONE -> "none";
            case Connection.TRANSACTION_READ_UNCOMMITTED -> "read_uncommitted";
            case Connection.TRANSACTION_READ_COMMITTED -> "read_committed";
            case Connection.TRANSACTION_REPEATABLE_READ -> "repeatable_read";
            case Connection.TRANSACTION_SERIALIZABLE -> "serializable";
            default -> "unknown";
        };
    }
    
    @Override
    public void close() throws SQLException {
        state.set(State.CLOSED);
        clearResultSet();
        for (Statement stmt : new ArrayList<>(activeStatements)) {
            try {
                stmt.close();
            } catch (SQLException ignored) {}
        }
        activeStatements.clear();
        connection.close();
    }
    
    public record ConnectionInfo(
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
        boolean hasResultSet
    ) {}
}
