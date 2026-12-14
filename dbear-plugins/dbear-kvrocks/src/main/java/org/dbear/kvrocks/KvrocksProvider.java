package org.dbear.kvrocks;

import org.dbear.plugin.api.nosql.*;
import org.pf4j.Extension;
import redis.clients.jedis.*;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.resps.ScanResult;
import java.net.URI;
import java.util.*;

@Extension
public class KvrocksProvider extends RedisCompatibleProvider {
    @Override public String getDriverId() { return "kvrocks"; }
    @Override public String getDriverName() { return "Apache Kvrocks"; }
    @Override public int getDefaultPort() { return 6666; }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        try {
            URI uri = new URI(url.replace("kvrocks://", "redis://"));
            JedisPoolConfig cfg = new JedisPoolConfig();
            cfg.setMaxTotal(10); cfg.setMaxIdle(5); cfg.setMinIdle(1);
            int port = uri.getPort() > 0 ? uri.getPort() : 6666;
            int db = parseRedisDatabase(uri);
            int resolvedPort = uri.getPort() > 0 ? uri.getPort() : getDefaultPort();
            String pwd = (password != null && !password.isEmpty()) ? password : null;
            JedisPool pool = new JedisPool(cfg, uri.getHost(), resolvedPort, 2000, pwd, db);
            try (Jedis j = pool.getResource()) { j.ping(); }
            return new KvrocksConnection(UUID.randomUUID().toString(), getDriverId(), pool);
        } catch (Exception e) { throw new NoSqlException("CONNECTION_FAILED", e.getMessage()); }
    }
    
    @Override public String get(NoSqlConnection c, String k) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.get(k); }
        catch (Exception e) { throw new NoSqlException("GET_FAILED", e.getMessage()); }
    }
    @Override public void set(NoSqlConnection c, String k, String v) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { j.set(k, v); }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
    }
    @Override public void set(NoSqlConnection c, String k, String v, long ttl) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { j.setex(k, ttl, v); }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
    }
    private static final String UPDATE_STRING_KEEP_TTL_LUA =
        "local t = redis.call('TYPE', KEYS[1]).ok\n" +
        "if t == 'none' then return -1 end\n" +
        "if t ~= 'string' then return -2 end\n" +
        "redis.call('SET', KEYS[1], ARGV[1], 'XX', 'KEEPTTL')\n" +
        "return 1";

    @Override public void updateExistingKeepTtl(NoSqlConnection c, String k, String v) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) {
            Object res = j.eval(UPDATE_STRING_KEEP_TTL_LUA,
                Collections.singletonList(k), Collections.singletonList(v));
            long code = (res instanceof Number) ? ((Number) res).longValue() : -1L;
            if (code == -1L) {
                throw new NoSqlException("KEY_NOT_FOUND",
                    "Key does not exist or has expired (refusing to recreate): " + k);
            } else if (code == -2L) {
                throw new NoSqlException("WRONGTYPE",
                    "Key type changed and is no longer a string (refusing to overwrite): " + k);
            }
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
    }
    @Override public void createIfAbsent(NoSqlConnection c, String k, String v) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) {
            String res = j.set(k, v, redis.clients.jedis.params.SetParams.setParams().nx());
            if (res == null) {
                throw new NoSqlException("KEY_ALREADY_EXISTS",
                    "Key already exists (refusing to overwrite): " + k);
            }
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
    }
    @Override public boolean delete(NoSqlConnection c, String k) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.del(k) > 0; }
        catch (Exception e) { throw new NoSqlException("DELETE_FAILED", e.getMessage()); }
    }
    @Override public long delete(NoSqlConnection c, List<String> keys) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.del(keys.toArray(new String[0])); }
        catch (Exception e) { throw new NoSqlException("DELETE_FAILED", e.getMessage()); }
    }
    @Override public boolean exists(NoSqlConnection c, String k) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.exists(k); }
        catch (Exception e) { throw new NoSqlException("EXISTS_FAILED", e.getMessage()); }
    }
    @Override public org.dbear.plugin.api.nosql.model.ScanResult scan(NoSqlConnection c, String cursor, String pattern, int count) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) {
            ScanParams p = new ScanParams(); if (pattern != null) p.match(pattern); p.count(count);
            ScanResult<String> r = j.scan(cursor, p);
            return org.dbear.plugin.api.nosql.model.ScanResult.of(r.getResult(), r.getCursor(), !"0".equals(r.getCursor()));
        } catch (Exception e) { throw new NoSqlException("SCAN_FAILED", e.getMessage()); }
    }
    @Override public long ttl(NoSqlConnection c, String k) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.ttl(k); }
        catch (Exception e) { throw new NoSqlException("TTL_FAILED", e.getMessage()); }
    }
    @Override public boolean expire(NoSqlConnection c, String k, long s) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.expire(k, s) == 1; }
        catch (Exception e) { throw new NoSqlException("EXPIRE_FAILED", e.getMessage()); }
    }
    @Override public String type(NoSqlConnection c, String k) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.type(k); }
        catch (Exception e) { throw new NoSqlException("TYPE_FAILED", e.getMessage()); }
    }
    @Override public Map<String, String> mget(NoSqlConnection c, List<String> keys) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) {
            List<String> vals = j.mget(keys.toArray(new String[0]));
            Map<String, String> r = new HashMap<>();
            for (int i = 0; i < keys.size(); i++) if (vals.get(i) != null) r.put(keys.get(i), vals.get(i));
            return r;
        } catch (Exception e) { throw new NoSqlException("MGET_FAILED", e.getMessage()); }
    }
    @Override public void mset(NoSqlConnection c, Map<String, String> kv) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) {
            String[] arr = new String[kv.size() * 2]; int i = 0;
            for (var e : kv.entrySet()) { arr[i++] = e.getKey(); arr[i++] = e.getValue(); }
            j.mset(arr);
        } catch (Exception e) { throw new NoSqlException("MSET_FAILED", e.getMessage()); }
    }
    @Override public Map<String, String> hgetall(NoSqlConnection c, String k) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.hgetAll(k); }
        catch (Exception e) { throw new NoSqlException("HGETALL_FAILED", e.getMessage()); }
    }
    @Override public void hset(NoSqlConnection c, String k, String f, String v) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { j.hset(k, f, v); }
        catch (Exception e) { throw new NoSqlException("HSET_FAILED", e.getMessage()); }
    }
    @Override public List<String> lrange(NoSqlConnection c, String k, long start, long stop) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.lrange(k, start, stop); }
        catch (Exception e) { throw new NoSqlException("LRANGE_FAILED", e.getMessage()); }
    }
    @Override public long lpush(NoSqlConnection c, String k, String... v) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.lpush(k, v); }
        catch (Exception e) { throw new NoSqlException("LPUSH_FAILED", e.getMessage()); }
    }
    @Override public List<String> smembers(NoSqlConnection c, String k) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return new ArrayList<>(j.smembers(k)); }
        catch (Exception e) { throw new NoSqlException("SMEMBERS_FAILED", e.getMessage()); }
    }
    @Override public long sadd(NoSqlConnection c, String k, String... m) throws NoSqlException {
        try (Jedis j = ((KvrocksConnection)c).getPool().getResource()) { return j.sadd(k, m); }
        catch (Exception e) { throw new NoSqlException("SADD_FAILED", e.getMessage()); }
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
        try (Jedis jedis = ((KvrocksConnection) conn).getPool().getResource()) {
            return jedis.exists(keys.toArray(new String[0]));
        } catch (Exception e) {
            throw new NoSqlException("EXISTS_FAILED", e.getMessage());
        }
    }

    @Override
    public KeyValueEntry getEntry(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((KvrocksConnection) conn).getPool().getResource()) {
            redis.clients.jedis.Transaction tx = jedis.multi();
            redis.clients.jedis.Response<String> valResp = tx.get(key);
            redis.clients.jedis.Response<String> typeResp = tx.type(key);
            redis.clients.jedis.Response<Long> ttlResp = tx.ttl(key);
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
        try (Jedis jedis = ((KvrocksConnection) conn).getPool().getResource()) {
            jedis.rename(oldKey, newKey);
        } catch (Exception e) {
            throw new NoSqlException("RENAME_FAILED", e.getMessage());
        }
    }
}
