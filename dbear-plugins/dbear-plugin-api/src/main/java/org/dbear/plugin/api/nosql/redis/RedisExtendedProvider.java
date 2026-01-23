package org.dbear.plugin.api.nosql.redis;

import org.dbear.plugin.api.nosql.KeyValueProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.redis.model.*;

import java.util.List;
import java.util.Map;

public interface RedisExtendedProvider extends KeyValueProvider {
    
    // Pub/Sub
    default void publish(NoSqlConnection conn, String channel, String message) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Pub/Sub not supported by this driver");
    }
    
    default long publishCount(NoSqlConnection conn, String channel, String message) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Pub/Sub not supported by this driver");
    }
    
    // Streams
    default String xadd(NoSqlConnection conn, String stream, Map<String, String> fields) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    default String xadd(NoSqlConnection conn, String stream, String id, Map<String, String> fields) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    default List<RedisStreamEntry> xrange(NoSqlConnection conn, String stream, String start, String end, int count) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    default List<RedisStreamEntry> xread(NoSqlConnection conn, int count, long blockMs, 
            Map<String, String> streams) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    default void xgroupCreate(NoSqlConnection conn, String stream, String group, String id, boolean mkstream) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    default List<RedisStreamEntry> xreadGroup(NoSqlConnection conn, String group, String consumer, 
            int count, long blockMs, Map<String, String> streams) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    default long xack(NoSqlConnection conn, String stream, String group, String... ids) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    default long xlen(NoSqlConnection conn, String stream) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Streams not supported by this driver");
    }
    
    // Lua Scripting
    default Object eval(NoSqlConnection conn, String script, List<String> keys, List<String> args) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Lua scripting not supported by this driver");
    }
    
    default String scriptLoad(NoSqlConnection conn, String script) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Lua scripting not supported by this driver");
    }
    
    default Object evalsha(NoSqlConnection conn, String sha, List<String> keys, List<String> args) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Lua scripting not supported by this driver");
    }
    
    default boolean scriptExists(NoSqlConnection conn, String sha) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Lua scripting not supported by this driver");
    }
    
    // Transactions
    default String multi(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default List<Object> exec(NoSqlConnection conn, String txId) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default void discard(NoSqlConnection conn, String txId) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default void watch(NoSqlConnection conn, String... keys) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default void unwatch(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    // Sorted Sets (extended)
    default List<RedisScoredValue> zrangeWithScores(NoSqlConnection conn, String key, long start, long stop) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted sets not supported by this driver");
    }
    
    default List<RedisScoredValue> zrangeByScore(NoSqlConnection conn, String key, double min, double max, 
            int offset, int count) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted sets not supported by this driver");
    }
    
    default Long zrank(NoSqlConnection conn, String key, String member) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted sets not supported by this driver");
    }
    
    default Double zscore(NoSqlConnection conn, String key, String member) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted sets not supported by this driver");
    }
    
    default long zcard(NoSqlConnection conn, String key) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted sets not supported by this driver");
    }
    
    default long zrem(NoSqlConnection conn, String key, String... members) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted sets not supported by this driver");
    }
    
    // HyperLogLog
    default long pfadd(NoSqlConnection conn, String key, String... elements) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "HyperLogLog not supported by this driver");
    }
    
    default long pfcount(NoSqlConnection conn, String... keys) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "HyperLogLog not supported by this driver");
    }
    
    default void pfmerge(NoSqlConnection conn, String destKey, String... sourceKeys) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "HyperLogLog not supported by this driver");
    }
    
    // Geospatial
    default long geoadd(NoSqlConnection conn, String key, double longitude, double latitude, String member) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Geospatial not supported by this driver");
    }
    
    default List<RedisGeoResult> geosearch(NoSqlConnection conn, String key, double longitude, double latitude, 
            double radius, String unit, int count) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Geospatial not supported by this driver");
    }
    
    default Double geodist(NoSqlConnection conn, String key, String member1, String member2, String unit) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Geospatial not supported by this driver");
    }
    
    default List<String> geohash(NoSqlConnection conn, String key, String... members) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Geospatial not supported by this driver");
    }
    
    // Server Info
    default Map<String, String> info(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Server info not supported by this driver");
    }
    
    default Map<String, String> info(NoSqlConnection conn, String section) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Server info not supported by this driver");
    }
    
    default long dbsize(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "DBSIZE not supported by this driver");
    }
    
    default void flushdb(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "FLUSHDB not supported by this driver");
    }
}
