package org.dbear.hazelcast;

import com.hazelcast.core.HazelcastInstance;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

public class HazelcastConnection implements NoSqlConnection {
    private final String connectionId;
    private final String driverId;
    private final HazelcastInstance instance;
    private volatile boolean connected = true;
    
    public HazelcastConnection(String connectionId, String driverId, HazelcastInstance instance) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.instance = instance;
    }
    
    public HazelcastInstance getInstance() { return instance; }
    @Override public String getConnectionId() { return connectionId; }
    @Override public String getDriverId() { return driverId; }
    @Override public boolean isConnected() { return connected && instance.getLifecycleService().isRunning(); }
    
    @Override
    public void ping() throws NoSqlException {
        if (!instance.getLifecycleService().isRunning()) {
            throw new NoSqlException("PING_FAILED", "Hazelcast instance is not running");
        }
    }
    
    @Override
    public void close() {
        if (connected) {
            instance.shutdown();
            connected = false;
        }
    }
}
