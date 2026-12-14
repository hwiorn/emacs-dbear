package org.dbear.valkey;

import io.valkey.Jedis;
import io.valkey.JedisPool;
import io.valkey.JedisPoolConfig;
import io.valkey.params.ScanParams;
import io.valkey.resps.ScanResult;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.*;

@Extension
public class ValkeyProvider implements KeyValueProvider {
    private static final Logger log = LoggerFactory.getLogger(ValkeyProvider.class);
    
    @Override
    public String getDriverId() {
        return "valkey";
    }
    
    @Override
    public String getDriverName() {
        return "Valkey";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("io.valkey", "valkey-java", "5.3.0")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 6379;
    }
    
    @Override
    public String getUrlTemplate() {
        return "valkey://{host}:{port}";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) 
            throws NoSqlException {
        try {
            URI uri = new URI(url.replace("valkey://", "redis://"));
            JedisPoolConfig poolConfig = new JedisPoolConfig();
            poolConfig.setMaxTotal(10);
            poolConfig.setMaxIdle(5);
            poolConfig.setMinIdle(1);
            
            int db = parseRedisDatabase(uri);
            int port = uri.getPort() > 0 ? uri.getPort() : getDefaultPort();
            String usr = (user != null && !user.isEmpty()) ? user : null;
            String pwd = (password != null && !password.isEmpty()) ? password : null;
            JedisPool pool = usr != null
                ? new JedisPool(poolConfig, uri.getHost(), port, 2000, usr, pwd, db)
                : new JedisPool(poolConfig, uri.getHost(), port, 2000, pwd, db);
            
            try (Jedis jedis = pool.getResource()) {
                jedis.ping();
            }
            
            String connectionId = UUID.randomUUID().toString();
            return new ValkeyConnection(connectionId, getDriverId(), pool);
            
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Valkey: " + e.getMessage());
        }
    }
    
    @Override
    public String get(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.get(key);
        } catch (Exception e) {
            throw new NoSqlException("GET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void set(NoSqlConnection conn, String key, String value) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            jedis.set(key, value);
        } catch (Exception e) {
            throw new NoSqlException("SET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void set(NoSqlConnection conn, String key, String value, long ttlSeconds) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            jedis.setex(key, ttlSeconds, value);
        } catch (Exception e) {
            throw new NoSqlException("SET_FAILED", e.getMessage());
        }
    }

    private static final String UPDATE_STRING_KEEP_TTL_LUA =
        "local t = redis.call('TYPE', KEYS[1]).ok\n" +
        "if t == 'none' then return -1 end\n" +
        "if t ~= 'string' then return -2 end\n" +
        "redis.call('SET', KEYS[1], ARGV[1], 'XX', 'KEEPTTL')\n" +
        "return 1";

    @Override
    public void updateExistingKeepTtl(NoSqlConnection conn, String key, String value) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            Object res = jedis.eval(UPDATE_STRING_KEEP_TTL_LUA,
                Collections.singletonList(key), Collections.singletonList(value));
            long code = (res instanceof Number) ? ((Number) res).longValue() : -1L;
            if (code == -1L) {
                throw new NoSqlException("KEY_NOT_FOUND",
                    "Key does not exist or has expired (refusing to recreate): " + key);
            } else if (code == -2L) {
                throw new NoSqlException("WRONGTYPE",
                    "Key type changed and is no longer a string (refusing to overwrite): " + key);
            }
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("SET_FAILED", e.getMessage());
        }
    }

    @Override
    public void createIfAbsent(NoSqlConnection conn, String key, String value) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            String res = jedis.set(key, value, io.valkey.params.SetParams.setParams().nx());
            if (res == null) {
                throw new NoSqlException("KEY_ALREADY_EXISTS",
                    "Key already exists (refusing to overwrite): " + key);
            }
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("SET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public boolean delete(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.del(key) > 0;
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long delete(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.del(keys.toArray(new String[0]));
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public boolean exists(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.exists(key);
        } catch (Exception e) {
            throw new NoSqlException("EXISTS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.plugin.api.nosql.model.ScanResult scan(NoSqlConnection conn, String cursor, 
                                                             String pattern, int count) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            ScanParams params = new ScanParams();
            if (pattern != null) {
                params.match(pattern);
            }
            params.count(count);
            
            ScanResult<String> result = jedis.scan(cursor, params);
            
            return org.dbear.plugin.api.nosql.model.ScanResult.of(
                result.getResult(),
                result.getCursor(),
                !"0".equals(result.getCursor())
            );
            
        } catch (Exception e) {
            throw new NoSqlException("SCAN_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long ttl(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.ttl(key);
        } catch (Exception e) {
            throw new NoSqlException("TTL_FAILED", e.getMessage());
        }
    }
    
    @Override
    public boolean expire(NoSqlConnection conn, String key, long seconds) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.expire(key, seconds) == 1;
        } catch (Exception e) {
            throw new NoSqlException("EXPIRE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String type(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.type(key);
        } catch (Exception e) {
            throw new NoSqlException("TYPE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, String> mget(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            List<String> values = jedis.mget(keys.toArray(new String[0]));
            Map<String, String> result = new HashMap<>();
            for (int i = 0; i < keys.size(); i++) {
                if (values.get(i) != null) {
                    result.put(keys.get(i), values.get(i));
                }
            }
            return result;
        } catch (Exception e) {
            throw new NoSqlException("MGET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void mset(NoSqlConnection conn, Map<String, String> keyValues) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            String[] keysAndValues = new String[keyValues.size() * 2];
            int i = 0;
            for (Map.Entry<String, String> entry : keyValues.entrySet()) {
                keysAndValues[i++] = entry.getKey();
                keysAndValues[i++] = entry.getValue();
            }
            jedis.mset(keysAndValues);
        } catch (Exception e) {
            throw new NoSqlException("MSET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, String> hgetall(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.hgetAll(key);
        } catch (Exception e) {
            throw new NoSqlException("HGETALL_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void hset(NoSqlConnection conn, String key, String field, String value) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            jedis.hset(key, field, value);
        } catch (Exception e) {
            throw new NoSqlException("HSET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<String> lrange(NoSqlConnection conn, String key, long start, long stop) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.lrange(key, start, stop);
        } catch (Exception e) {
            throw new NoSqlException("LRANGE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long lpush(NoSqlConnection conn, String key, String... values) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.lpush(key, values);
        } catch (Exception e) {
            throw new NoSqlException("LPUSH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<String> smembers(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return new ArrayList<>(jedis.smembers(key));
        } catch (Exception e) {
            throw new NoSqlException("SMEMBERS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long sadd(NoSqlConnection conn, String key, String... members) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.sadd(key, members);
        } catch (Exception e) {
            throw new NoSqlException("SADD_FAILED", e.getMessage());
        }
    }

    private static int parseRedisDatabase(URI uri) throws NoSqlException {
        String path = uri.getPath();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            return 0;
        }
        String raw = path.startsWith("/") ? path.substring(1) : path;
        int slash = raw.indexOf('/');
        if (slash >= 0) {
            raw = raw.substring(0, slash);
        }
        if (raw.isEmpty()) {
            return 0;
        }
        try {
            int db = Integer.parseInt(raw);
            if (db < 0) {
                throw new NoSqlException("INVALID_URL", "Redis database index must be non-negative: " + raw);
            }
            return db;
        } catch (NumberFormatException e) {
            throw new NoSqlException("INVALID_URL", "Invalid Redis database index in URL: " + raw);
        }
    }


    @Override
    public long exists(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        if (keys == null || keys.isEmpty()) return 0L;
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            return jedis.exists(keys.toArray(new String[0]));
        } catch (Exception e) {
            throw new NoSqlException("EXISTS_FAILED", e.getMessage());
        }
    }

    @Override
    public KeyValueEntry getEntry(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            io.valkey.Transaction tx = jedis.multi();
            io.valkey.Response<String> valResp = tx.get(key);
            io.valkey.Response<String> typeResp = tx.type(key);
            io.valkey.Response<Long> ttlResp = tx.ttl(key);
            tx.exec();
            String value = valResp.get();
            if (value == null) return null;
            String keyType = typeResp.get();
            if ("none".equalsIgnoreCase(keyType)) return null;
            Long ttlObj = ttlResp.get();
            long ttlVal = ttlObj != null ? ttlObj : -1L;
            if (ttlVal == -2L) return null;
            return new KeyValueEntry(value, keyType, ttlVal);
        } catch (Exception e) {
            throw new NoSqlException("GET_FAILED", e.getMessage());
        }
    }

    @Override
    public void rename(NoSqlConnection conn, String oldKey, String newKey) throws NoSqlException {
        try (Jedis jedis = ((ValkeyConnection) conn).getPool().getResource()) {
            jedis.rename(oldKey, newKey);
        } catch (Exception e) {
            throw new NoSqlException("RENAME_FAILED", e.getMessage());
        }
    }
}
