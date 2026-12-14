package org.dbear.neo4j;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;

public class Neo4jConnection implements NoSqlConnection {
    
    private final String connectionId;
    private final String driverId;
    private final Driver driver;
    private final String database;
    private Session session;
    private volatile boolean connected = true;
    
    public Neo4jConnection(String connectionId, String driverId, Driver driver, String database) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.driver = driver;
        this.database = database;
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
            driver.verifyConnectivity();
        } catch (Exception e) {
            throw new NoSqlException("PING_FAILED", "Failed to ping Neo4j: " + e.getMessage());
        }
    }
    
    @Override
    public void close() {
        if (connected) {
            if (session != null) {
                session.close();
                session = null;
            }
            driver.close();
            connected = false;
        }
    }
    
    public Driver getDriver() {
        return driver;
    }
    
    public String getDatabase() {
        return database != null ? database : "neo4j";
    }
    
    public Session newSession() {
        SessionConfig.Builder configBuilder = SessionConfig.builder();
        if (database != null && !database.isEmpty()) {
            configBuilder.withDatabase(database);
        }
        return driver.session(configBuilder.build());
    }

    public synchronized Session getSession() {
        if (session == null || !session.isOpen()) {
            session = newSession();
        }
        return session;
    }
}
