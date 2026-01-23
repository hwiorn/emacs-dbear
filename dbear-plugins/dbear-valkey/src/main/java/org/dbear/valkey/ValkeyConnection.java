package org.dbear.valkey;

import io.valkey.Jedis;
import io.valkey.JedisPool;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

public class ValkeyConnection implements NoSqlConnection {
    
    private final String connectionId;
    private final String driverId;
    private final JedisPool pool;
    private volatile boolean connected = true;
    
    public ValkeyConnection(String connectionId, String driverId, JedisPool pool) {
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
            throw new NoSqlException("PING_FAILED", "Failed to ping Valkey: " + e.getMessage());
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
