package org.dbear.cassandra;

import com.datastax.oss.driver.api.core.CqlSession;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

public class CassandraConnection implements NoSqlConnection {
    
    private final String connectionId;
    private final String driverId;
    private final CqlSession session;
    private volatile boolean connected = true;
    
    public CassandraConnection(String connectionId, String driverId, CqlSession session) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.session = session;
    }
    
    public CqlSession getSession() {
        return session;
    }
    
    @Override
    public String getConnectionId() {
        return connectionId;
    }
    
    @Override
    public String getDriverId() {
        return driverId;
    }
    
    @Override
    public boolean isConnected() {
        return connected && !session.isClosed();
    }
    
    @Override
    public void ping() throws NoSqlException {
        try {
            session.execute("SELECT release_version FROM system.local");
        } catch (Exception e) {
            throw new NoSqlException("PING_FAILED", "Failed to ping Cassandra: " + e.getMessage());
        }
    }
    
    @Override
    public void close() {
        if (connected) {
            session.close();
            connected = false;
        }
    }
}
