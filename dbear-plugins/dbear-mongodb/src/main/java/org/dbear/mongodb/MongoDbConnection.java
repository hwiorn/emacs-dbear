package org.dbear.mongodb;

import com.mongodb.client.MongoClient;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

public class MongoDbConnection implements NoSqlConnection {
    
    private final String connectionId;
    private final String driverId;
    private final MongoClient client;
    private volatile boolean connected = true;
    
    public MongoDbConnection(String connectionId, String driverId, MongoClient client) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.client = client;
    }
    
    public MongoClient getClient() {
        return client;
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
        return connected;
    }
    
    @Override
    public void ping() throws NoSqlException {
        try {
            client.listDatabaseNames().first();
        } catch (Exception e) {
            throw new NoSqlException("PING_FAILED", "Failed to ping MongoDB: " + e.getMessage());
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
