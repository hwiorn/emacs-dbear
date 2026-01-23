package org.dbear.dragonfly;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

public class DragonflyConnection implements NoSqlConnection {
    private final String connectionId;
    private final String driverId;
    private final JedisPool pool;
    private volatile boolean connected = true;
    
    public DragonflyConnection(String connectionId, String driverId, JedisPool pool) {
        this.connectionId = connectionId;
        this.driverId = driverId;
        this.pool = pool;
    }
    
    public JedisPool getPool() { return pool; }
    @Override public String getConnectionId() { return connectionId; }
    @Override public String getDriverId() { return driverId; }
    @Override public boolean isConnected() { return connected && !pool.isClosed(); }
    
    @Override
    public void ping() throws NoSqlException {
        try (Jedis jedis = pool.getResource()) {
            if (!"PONG".equals(jedis.ping())) throw new NoSqlException("PING_FAILED", "Unexpected response");
        } catch (Exception e) { throw new NoSqlException("PING_FAILED", e.getMessage()); }
    }
    
    @Override
    public void close() {
        if (connected) { pool.close(); connected = false; }
    }
}
