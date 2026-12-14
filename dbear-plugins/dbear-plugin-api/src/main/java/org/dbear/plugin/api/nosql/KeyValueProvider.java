package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;

import java.util.List;
import java.util.Map;

public interface KeyValueProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.KEY_VALUE;
    }
    
    record KeyValueEntry(String value, String type, long ttl) {}

    String get(NoSqlConnection conn, String key) throws NoSqlException;

    default KeyValueEntry getEntry(NoSqlConnection conn, String key) throws NoSqlException {
        String value = get(conn, key);
        if (value == null) return null;
        String keyType = null;
        try {
            keyType = type(conn, key);
        } catch (Exception ignored) {}
        if ("none".equalsIgnoreCase(keyType)) return null;
        long ttl = ttl(conn, key);
        if (ttl == -2L) return null;
        return new KeyValueEntry(value, keyType, ttl);
    }
    
    void set(NoSqlConnection conn, String key, String value) throws NoSqlException;
    
    void set(NoSqlConnection conn, String key, String value, long ttlSeconds) throws NoSqlException;

    /**
     * Atomically update an existing key while preserving its current TTL.
     * Refuses to recreate a key that does not exist or has already expired.
     */
    default void updateExistingKeepTtl(NoSqlConnection conn, String key, String value) throws NoSqlException {
        if (!exists(conn, key)) {
            throw new NoSqlException("KEY_NOT_FOUND",
                "Key does not exist or has expired (refusing to recreate): " + key);
        }
        long remaining = ttl(conn, key);
        if (remaining == -2L) {
            throw new NoSqlException("KEY_NOT_FOUND",
                "Key expired before update (refusing to recreate): " + key);
        } else if (remaining > 0) {
            set(conn, key, value, remaining);
        } else if (remaining == 0) {
            set(conn, key, value, 1L);
        } else {
            set(conn, key, value);
        }
    }

    /**
     * Atomically create a new key only if it does not already exist (NX).
     * Throws KEY_ALREADY_EXISTS if the key already exists so callers never
     * silently overwrite existing keys (including non-string types or keys with TTL).
     */
    default void createIfAbsent(NoSqlConnection conn, String key, String value) throws NoSqlException {
        if (exists(conn, key)) {
            throw new NoSqlException("KEY_ALREADY_EXISTS",
                "Key already exists (refusing to overwrite): " + key);
        }
        set(conn, key, value);
    }
    
    boolean delete(NoSqlConnection conn, String key) throws NoSqlException;
    
    long delete(NoSqlConnection conn, List<String> keys) throws NoSqlException;
    
    boolean exists(NoSqlConnection conn, String key) throws NoSqlException;

    default long exists(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        if (keys == null || keys.isEmpty()) return 0L;
        long count = 0L;
        for (String key : keys) {
            if (exists(conn, key)) count++;
        }
        return count;
    }

    default void rename(NoSqlConnection conn, String oldKey, String newKey) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED_KV_COMMAND",
            "Atomic RENAME is not supported by " + getDriverId());
    }
    
    ScanResult scan(NoSqlConnection conn, String cursor, String pattern, int count) throws NoSqlException;
    
    long ttl(NoSqlConnection conn, String key) throws NoSqlException;
    
    boolean expire(NoSqlConnection conn, String key, long seconds) throws NoSqlException;
    
    String type(NoSqlConnection conn, String key) throws NoSqlException;
    
    default Map<String, String> mget(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "MGET not supported by this driver");
    }
    
    default void mset(NoSqlConnection conn, Map<String, String> keyValues) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "MSET not supported by this driver");
    }
    
    default Map<String, String> hgetall(NoSqlConnection conn, String key) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Hash operations not supported by this driver");
    }
    
    default void hset(NoSqlConnection conn, String key, String field, String value) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Hash operations not supported by this driver");
    }
    
    default List<String> lrange(NoSqlConnection conn, String key, long start, long stop) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "List operations not supported by this driver");
    }
    
    default long lpush(NoSqlConnection conn, String key, String... values) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "List operations not supported by this driver");
    }
    
    default List<String> smembers(NoSqlConnection conn, String key) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Set operations not supported by this driver");
    }
    
    default long sadd(NoSqlConnection conn, String key, String... members) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Set operations not supported by this driver");
    }
    
    default List<KeyValue> zrange(NoSqlConnection conn, String key, long start, long stop, boolean withScores) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted set operations not supported by this driver");
    }
    
    default long zadd(NoSqlConnection conn, String key, double score, String member) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Sorted set operations not supported by this driver");
    }
}
