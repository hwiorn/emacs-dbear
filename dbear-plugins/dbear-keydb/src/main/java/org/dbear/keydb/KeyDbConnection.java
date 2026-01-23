package org.dbear.keydb;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

public class KeyDbConnection implements NoSqlConnection {
    
    private final String connectionId;
    private final String driverId;
    private final JedisPool pool;
    private volatile boolean connected = true;
    
    public KeyDbConnection(String connectionId, String driverId, JedisPool pool) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.pool = pool;
    }
    
    public JedisPool getPool() {
        return pool;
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
        return connected && !pool.isClosed();
    }
    
    @Override
    public void ping() throws NoSqlException {
        try (Jedis jedis = pool.getResource()) {
            String response = jedis.ping();
            if (!"PONG".equals(response)) {
                throw new NoSqlException("PING_FAILED", "Unexpected ping response: " + response);
            }
        } catch (Exception e) {
            throw new NoSqlException("PING_FAILED", "Failed to ping KeyDB: " + e.getMessage());
        }
    }
    
    @Override
    public void close() {
        if (connected) {
            pool.close();
            connected = false;
        }
    }
}
