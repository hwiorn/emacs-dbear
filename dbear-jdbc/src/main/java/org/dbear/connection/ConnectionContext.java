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
    public static final class ExecutionToken {
        private volatile boolean cancelled = false;
        private volatile boolean finished = false;
        private volatile Statement statement;

        public boolean isCancelled() { return cancelled; }
        public boolean isFinished() { return finished; }
    }

    private final AtomicReference<State> state = new AtomicReference<>(State.CONNECTED);
    private final List<Statement> activeStatements = new ArrayList<>();
    private final List<ExecutionToken> activeExecutions = new ArrayList<>();
    private int inFlightQueries = 0;
    private boolean cancelRequested = false;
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
    
    private static final int MAX_OPEN_CURSORS = 32;
    private final java.util.LinkedHashMap<String, ResultSet> cursors = new java.util.LinkedHashMap<>(16, 0.75f, true);

    public synchronized ResultSet currentResultSet() {
        return currentResultSet;
    }
    
    public synchronized String currentCursorId() {
        return currentCursorId;
    }

    public synchronized ResultSet getResultSet(String cursorId) {
        if (cursorId == null) {
            return currentResultSet;
        }
        return cursors.get(cursorId);
    }
    
    public synchronized void setCurrentResultSet(ResultSet rs, String cursorId) {
        if (cursorId != null && rs != null) {
            ResultSet previous = cursors.put(cursorId, rs);
            if (previous != null && previous != rs) {
                closeResultSetQuietly(previous);
            }
            while (cursors.size() > MAX_OPEN_CURSORS) {
                var it = cursors.entrySet().iterator();
                if (!it.hasNext()) break;
                var oldest = it.next();
                it.remove();
                if (oldest.getValue() != rs) {
                    closeResultSetQuietly(oldest.getValue());
                }
            }
        }
        this.currentResultSet = rs;
        this.currentCursorId = cursorId;
    }

    public synchronized void closeCursor(String cursorId) {
        if (cursorId == null) {
            return;
        }
        ResultSet rs = cursors.remove(cursorId);
        if (rs != null) {
            closeResultSetQuietly(rs);
        }
        if (cursorId.equals(this.currentCursorId)) {
            this.currentResultSet = null;
            this.currentCursorId = null;
        }
    }

    private void closeResultSetQuietly(ResultSet rs) {
        if (rs == null) {
            return;
        }
        Statement stmt = null;
        try {
            stmt = rs.getStatement();
        } catch (SQLException ignored) {}
        try {
            rs.close();
        } catch (SQLException ignored) {}
        if (stmt != null) {
            try {
                stmt.close();
            } catch (SQLException ignored) {}
            activeStatements.remove(stmt);
        }
    }
    
    public synchronized void clearResultSet() {
        for (ResultSet rs : cursors.values()) {
            closeResultSetQuietly(rs);
        }
        cursors.clear();
        if (currentResultSet != null) {
            closeResultSetQuietly(currentResultSet);
        }
        this.currentResultSet = null;
        this.currentCursorId = null;
    }
    
    public synchronized ExecutionToken beginQueryExecution() {
        inFlightQueries++;
        cancelRequested = false;
        ExecutionToken token = new ExecutionToken();
        activeExecutions.add(token);
        markBusy();
        return token;
    }

    public synchronized void endQueryExecution(ExecutionToken token) {
        if (token != null) {
            token.finished = true;
            activeExecutions.remove(token);
        }
        if (inFlightQueries > 0) {
            inFlightQueries--;
        }
        if (inFlightQueries == 0) {
            cancelRequested = false;
        }
    }

    public synchronized void endQueryExecution() {
        endQueryExecution(null);
    }

    public synchronized void registerStatementOrThrowCancelled(ExecutionToken token, Statement stmt) throws SQLException {
        if (cancelRequested || (token != null && token.cancelled)) {
            throw new SQLException("Query was cancelled before execution", "57014");
        }
        if (token != null) {
            token.statement = stmt;
        }
        activeStatements.add(stmt);
    }

    public synchronized void registerStatementOrThrowCancelled(Statement stmt) throws SQLException {
        registerStatementOrThrowCancelled(null, stmt);
    }

    public synchronized void addStatement(Statement stmt) {
        activeStatements.add(stmt);
    }
    
    public synchronized void removeStatement(Statement stmt) {
        activeStatements.remove(stmt);
    }

    public boolean cancelActiveStatements() throws SQLException {
        boolean hadInFlight;
        List<Statement> stmtsToCancel;
        List<ExecutionToken> tokensSnapshot;
        synchronized (this) {
            hadInFlight = inFlightQueries > 0 || !activeExecutions.isEmpty();
            if (hadInFlight) {
                cancelRequested = true;
            }
            tokensSnapshot = new ArrayList<>(activeExecutions);
            for (ExecutionToken t : tokensSnapshot) {
                t.cancelled = true;
            }
            stmtsToCancel = new ArrayList<>(activeStatements);
        }
        boolean cancelledAny = false;
        SQLException firstError = null;
        for (Statement stmt : stmtsToCancel) {
            if (stmt != null && !stmt.isClosed()) {
                try {
                    stmt.cancel();
                    cancelledAny = true;
                } catch (SQLException e) {
                    if (firstError == null) firstError = e;
                }
            }
        }
        // Close the microsecond race window between registerStatementOrThrowCancelled() and stmt.execute():
        // if an execution was registered just before cancel arrived, re-issue cancel() until it finishes.
        if (!tokensSnapshot.isEmpty()) {
            long[] delaysMs = {15L, 35L, 75L, 125L};
            for (long delay : delaysMs) {
                boolean anyUnfinished = false;
                for (ExecutionToken t : tokensSnapshot) {
                    if (!t.finished) {
                        anyUnfinished = true;
                        Statement s = t.statement;
                        if (s != null) {
                            try {
                                if (!s.isClosed()) {
                                    s.cancel();
                                    cancelledAny = true;
                                }
                            } catch (SQLException e) {
                                if (firstError == null) firstError = e;
                            }
                        }
                    }
                }
                if (!anyUnfinished) {
                    break;
                }
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (firstError != null && !cancelledAny && !hadInFlight) {
            throw firstError;
        }
        return cancelledAny || hadInFlight;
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
