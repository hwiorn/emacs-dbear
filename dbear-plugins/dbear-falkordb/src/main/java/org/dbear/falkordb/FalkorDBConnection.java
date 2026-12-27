package org.dbear.falkordb;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.GraphResult;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.commands.ProtocolCommand;
import redis.clients.jedis.exceptions.JedisDataException;
import redis.clients.jedis.exceptions.JedisException;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

final class FalkorDBConnection implements NoSqlConnection {
    private static final ProtocolCommand QUERY = () -> "GRAPH.QUERY".getBytes(StandardCharsets.US_ASCII);
    private final String id = UUID.randomUUID().toString();
    private final JedisPool pool;
    private final String graph;

    FalkorDBConnection(JedisPool pool, String graph) {
        this.pool = pool;
        this.graph = graph;
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return "falkordb"; }
    @Override public boolean isConnected() { return !pool.isClosed(); }
    @Override public void close() { pool.close(); }

    @Override
    public void ping() throws NoSqlException {
        try (var client = pool.getResource()) {
            if (!"PONG".equals(client.ping())) {
                throw new NoSqlException("PING_FAILED", "Unexpected FalkorDB ping reply");
            }
        } catch (JedisException e) {
            throw new NoSqlException("CONNECTION_ERROR", "FalkorDB connection or authentication failed", e);
        }
    }

    GraphResult query(String cypher) throws NoSqlException {
        try (var client = pool.getResource()) {
            return FalkorDBResult.decode(client.sendCommand(QUERY, graph, cypher, "--compact"));
        } catch (JedisDataException e) {
            throw new NoSqlException("QUERY_ERROR", e.getMessage(), e);
        } catch (JedisException e) {
            throw new NoSqlException("CONNECTION_ERROR", "FalkorDB transport failed; query outcome unknown", e);
        }
    }
}
