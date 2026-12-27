package org.dbear.qdrant;

import io.grpc.Status;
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
            throw rpcError("PING_FAILED", e);
        }
    }
    
    static NoSqlException rpcError(String code, Exception failure) {
        if (failure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            return new NoSqlException("INTERRUPTED", "Qdrant request interrupted");
        }
        // Never forward descriptions: a server or intermediary may echo authentication metadata.
        Status.Code status = Status.fromThrowable(failure).getCode();
        return new NoSqlException(code, "Qdrant request failed (" + status + ")");
    }

    @Override
    public void close() {
        if (connected) {
            client.close();
            connected = false;
        }
    }
}
