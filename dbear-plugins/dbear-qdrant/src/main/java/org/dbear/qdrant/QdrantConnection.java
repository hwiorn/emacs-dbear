package org.dbear.qdrant;

import io.qdrant.client.QdrantClient;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

public class QdrantConnection implements NoSqlConnection {
    private final String connectionId;
    private final String driverId;
    private final QdrantClient client;
    private volatile boolean connected = true;
    
    public QdrantConnection(String connectionId, String driverId, QdrantClient client) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.client = client;
    }
    
    public QdrantClient getClient() { return client; }
    @Override public String getConnectionId() { return connectionId; }
    @Override public String getDriverId() { return driverId; }
    @Override public boolean isConnected() { return connected; }
    
    @Override
    public void ping() throws NoSqlException {
        try {
            client.listCollectionsAsync().get();
        } catch (Exception e) {
            throw new NoSqlException("PING_FAILED", "Qdrant not available: " + e.getMessage());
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
