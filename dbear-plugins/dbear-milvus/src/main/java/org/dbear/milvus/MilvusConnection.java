package org.dbear.milvus;

import io.milvus.v2.client.MilvusClientV2;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

public class MilvusConnection implements NoSqlConnection {
    private final String connectionId;
    private final String driverId;
    private final MilvusClientV2 client;
    private volatile boolean connected = true;
    
    public MilvusConnection(String connectionId, String driverId, MilvusClientV2 client) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.client = client;
    }
    
    public MilvusClientV2 getClient() { return client; }
    @Override public String getConnectionId() { return connectionId; }
    @Override public String getDriverId() { return driverId; }
    @Override public boolean isConnected() { return connected; }
    
    @Override
    public void ping() throws NoSqlException {
        try {
            client.listCollections();
        } catch (Exception e) {
            throw new NoSqlException("PING_FAILED", "Milvus not available: " + e.getMessage());
        }
    }
    
    @Override
    public void close() {
        if (connected) {
            client.close();
            connected = false;
        }
    }
}
