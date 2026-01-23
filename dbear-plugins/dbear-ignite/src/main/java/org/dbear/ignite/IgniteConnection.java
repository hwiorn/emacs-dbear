package org.dbear.ignite;

import org.apache.ignite.Ignite;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

public class IgniteConnection implements NoSqlConnection {
    private final String connectionId;
    private final String driverId;
    private final Ignite ignite;
    private volatile boolean connected = true;
    
    public IgniteConnection(String connectionId, String driverId, Ignite ignite) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.ignite = ignite;
    }
    
    public Ignite getIgnite() { return ignite; }
    @Override public String getConnectionId() { return connectionId; }
    @Override public String getDriverId() { return driverId; }
    @Override public boolean isConnected() { return connected && !ignite.cluster().state().toString().equals("INACTIVE"); }
    
    @Override
    public void ping() throws NoSqlException {
        try {
            ignite.cluster().state();
        } catch (Exception e) {
            throw new NoSqlException("PING_FAILED", "Ignite cluster not available: " + e.getMessage());
        }
    }
    
    @Override
    public void close() {
        if (connected) {
            ignite.close();
            connected = false;
        }
    }
}
