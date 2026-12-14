package org.dbear.redis;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.dbear.plugin.api.nosql.redis.RedisExtendedProvider;
import org.dbear.plugin.api.nosql.redis.model.*;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import redis.clients.jedis.*;
import redis.clients.jedis.args.GeoUnit;
import redis.clients.jedis.params.*;
import redis.clients.jedis.resps.*;

import java.net.URI;
import java.util.*;
import java.util.stream.Collectors;

@Extension
public class RedisProvider implements RedisExtendedProvider {
    private static final Logger log = LoggerFactory.getLogger(RedisProvider.class);
    
    @Override
    public String getDriverId() {
        return "redis";
    }
    
    @Override
    public String getDriverName() {
        return "Redis";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("redis.clients", "jedis", "5.2.0")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 6379;
    }
    
    @Override
    public String getUrlTemplate() {
        return "redis://{host}:{port}";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) 
            throws NoSqlException {
        try {
            URI uri = new URI(url);
            JedisPoolConfig poolConfig = new JedisPoolConfig();
            poolConfig.setMaxTotal(10);
            poolConfig.setMaxIdle(5);
            poolConfig.setMinIdle(1);
            
            int db = parseRedisDatabase(uri);
            int port = uri.getPort() > 0 ? uri.getPort() : getDefaultPort();
            boolean useSsl = "rediss".equalsIgnoreCase(uri.getScheme());
            String usr = (user != null && !user.isEmpty()) ? user : null;
            String pwd = (password != null && !password.isEmpty()) ? password : null;
            JedisPool pool = (usr != null)
                ? new JedisPool(poolConfig, uri.getHost(), port, 2000, 2000, usr, pwd, db, null, useSsl)
                : new JedisPool(poolConfig, uri.getHost(), port, 2000, pwd, db, useSsl);
            
            try (Jedis jedis = pool.getResource()) {
                jedis.ping();
            } catch (Exception pingErr) {
                pool.close();
                throw pingErr;
            }
            
            String connectionId = UUID.randomUUID().toString();
            return new RedisConnection(connectionId, getDriverId(), pool);
            
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Redis: " + e.getMessage());
        }
    }
    
    @Override
    public String get(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.get(key);
        } catch (Exception e) {
            throw new NoSqlException("GET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void set(NoSqlConnection conn, String key, String value) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            jedis.set(key, value);
        } catch (Exception e) {
            throw new NoSqlException("SET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void set(NoSqlConnection conn, String key, String value, long ttlSeconds) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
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
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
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
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            String res = jedis.set(key, value, redis.clients.jedis.params.SetParams.setParams().nx());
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
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.del(key) > 0;
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long delete(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.del(keys.toArray(new String[0]));
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public boolean exists(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.exists(key);
        } catch (Exception e) {
            throw new NoSqlException("EXISTS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.plugin.api.nosql.model.ScanResult scan(NoSqlConnection conn, String cursor, 
                                                             String pattern, int count) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            ScanParams params = new ScanParams();
            if (pattern != null) {
                params.match(pattern);
            }
            params.count(count);
            
            redis.clients.jedis.resps.ScanResult<String> result = jedis.scan(cursor, params);
            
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
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.ttl(key);
        } catch (Exception e) {
            throw new NoSqlException("TTL_FAILED", e.getMessage());
        }
    }
    
    @Override
    public boolean expire(NoSqlConnection conn, String key, long seconds) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.expire(key, seconds) == 1;
        } catch (Exception e) {
            throw new NoSqlException("EXPIRE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String type(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.type(key);
        } catch (Exception e) {
            throw new NoSqlException("TYPE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, String> mget(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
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
    public long exists(NoSqlConnection conn, List<String> keys) throws NoSqlException {
        if (keys == null || keys.isEmpty()) return 0L;
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.exists(keys.toArray(new String[0]));
        } catch (Exception e) {
            throw new NoSqlException("EXISTS_FAILED", e.getMessage());
        }
    }

    @Override
    public KeyValueEntry getEntry(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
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
    public void mset(NoSqlConnection conn, Map<String, String> keyValues) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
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
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.hgetAll(key);
        } catch (Exception e) {
            throw new NoSqlException("HGETALL_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void hset(NoSqlConnection conn, String key, String field, String value) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            jedis.hset(key, field, value);
        } catch (Exception e) {
            throw new NoSqlException("HSET_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<String> lrange(NoSqlConnection conn, String key, long start, long stop) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.lrange(key, start, stop);
        } catch (Exception e) {
            throw new NoSqlException("LRANGE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long lpush(NoSqlConnection conn, String key, String... values) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.lpush(key, values);
        } catch (Exception e) {
            throw new NoSqlException("LPUSH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<String> smembers(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return new ArrayList<>(jedis.smembers(key));
        } catch (Exception e) {
            throw new NoSqlException("SMEMBERS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long sadd(NoSqlConnection conn, String key, String... members) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.sadd(key, members);
        } catch (Exception e) {
            throw new NoSqlException("SADD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long publishCount(NoSqlConnection conn, String channel, String message) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.publish(channel, message);
        } catch (Exception e) {
            throw new NoSqlException("PUBLISH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void publish(NoSqlConnection conn, String channel, String message) throws NoSqlException {
        publishCount(conn, channel, message);
    }
    
    @Override
    public String xadd(NoSqlConnection conn, String stream, Map<String, String> fields) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            StreamEntryID id = jedis.xadd(stream, StreamEntryID.NEW_ENTRY, fields);
            return id.toString();
        } catch (Exception e) {
            throw new NoSqlException("XADD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String xadd(NoSqlConnection conn, String stream, String id, Map<String, String> fields) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            StreamEntryID entryId = new StreamEntryID(id);
            StreamEntryID result = jedis.xadd(stream, entryId, fields);
            return result.toString();
        } catch (Exception e) {
            throw new NoSqlException("XADD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<RedisStreamEntry> xrange(NoSqlConnection conn, String stream, String start, String end, int count) 
            throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            List<StreamEntry> entries = jedis.xrange(stream, 
                start == null ? (StreamEntryID) null : new StreamEntryID(start),
                end == null ? (StreamEntryID) null : new StreamEntryID(end),
                count);
            
            return entries.stream()
                .map(e -> RedisStreamEntry.of(stream, e.getID().toString(), e.getFields()))
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw new NoSqlException("XRANGE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<RedisStreamEntry> xread(NoSqlConnection conn, int count, long blockMs, 
            Map<String, String> streams) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            XReadParams params = XReadParams.xReadParams().count(count);
            if (blockMs > 0) {
                params.block((int) blockMs);
            }
            
            Map<String, StreamEntryID> streamMap = new HashMap<>();
            for (Map.Entry<String, String> entry : streams.entrySet()) {
                streamMap.put(entry.getKey(), new StreamEntryID(entry.getValue()));
            }
            
            List<Map.Entry<String, List<StreamEntry>>> result = jedis.xread(params, streamMap);
            if (result == null) {
                return Collections.emptyList();
            }
            
            List<RedisStreamEntry> entries = new ArrayList<>();
            for (Map.Entry<String, List<StreamEntry>> streamResult : result) {
                String streamName = streamResult.getKey();
                for (StreamEntry entry : streamResult.getValue()) {
                    entries.add(RedisStreamEntry.of(streamName, entry.getID().toString(), entry.getFields()));
                }
            }
            return entries;
        } catch (Exception e) {
            throw new NoSqlException("XREAD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void xgroupCreate(NoSqlConnection conn, String stream, String group, String id, boolean mkstream) 
            throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            StreamEntryID entryId = "$".equals(id) ? StreamEntryID.LAST_ENTRY : new StreamEntryID(id);
            jedis.xgroupCreate(stream, group, entryId, mkstream);
        } catch (Exception e) {
            throw new NoSqlException("XGROUP_CREATE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<RedisStreamEntry> xreadGroup(NoSqlConnection conn, String group, String consumer, 
            int count, long blockMs, Map<String, String> streams) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            XReadGroupParams params = XReadGroupParams.xReadGroupParams().count(count);
            if (blockMs > 0) {
                params.block((int) blockMs);
            }
            
            Map<String, StreamEntryID> streamMap = new HashMap<>();
            for (Map.Entry<String, String> entry : streams.entrySet()) {
                streamMap.put(entry.getKey(), ">".equals(entry.getValue()) ? 
                    StreamEntryID.UNRECEIVED_ENTRY : new StreamEntryID(entry.getValue()));
            }
            
            List<Map.Entry<String, List<StreamEntry>>> result = jedis.xreadGroup(group, consumer, params, streamMap);
            if (result == null) {
                return Collections.emptyList();
            }
            
            List<RedisStreamEntry> entries = new ArrayList<>();
            for (Map.Entry<String, List<StreamEntry>> streamResult : result) {
                String streamName = streamResult.getKey();
                for (StreamEntry entry : streamResult.getValue()) {
                    entries.add(RedisStreamEntry.of(streamName, entry.getID().toString(), entry.getFields()));
                }
            }
            return entries;
        } catch (Exception e) {
            throw new NoSqlException("XREADGROUP_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long xack(NoSqlConnection conn, String stream, String group, String... ids) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            StreamEntryID[] entryIds = Arrays.stream(ids)
                .map(StreamEntryID::new)
                .toArray(StreamEntryID[]::new);
            return jedis.xack(stream, group, entryIds);
        } catch (Exception e) {
            throw new NoSqlException("XACK_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long xlen(NoSqlConnection conn, String stream) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.xlen(stream);
        } catch (Exception e) {
            throw new NoSqlException("XLEN_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Object eval(NoSqlConnection conn, String script, List<String> keys, List<String> args) 
            throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.eval(script, keys, args);
        } catch (Exception e) {
            throw new NoSqlException("EVAL_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String scriptLoad(NoSqlConnection conn, String script) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.scriptLoad(script);
        } catch (Exception e) {
            throw new NoSqlException("SCRIPT_LOAD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Object evalsha(NoSqlConnection conn, String sha, List<String> keys, List<String> args) 
            throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.evalsha(sha, keys, args);
        } catch (Exception e) {
            throw new NoSqlException("EVALSHA_FAILED", e.getMessage());
        }
    }
    
    @Override
    public boolean scriptExists(NoSqlConnection conn, String sha) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.scriptExists(sha);
        } catch (Exception e) {
            throw new NoSqlException("SCRIPT_EXISTS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<RedisScoredValue> zrangeWithScores(NoSqlConnection conn, String key, long start, long stop) 
            throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            List<Tuple> tuples = jedis.zrangeWithScores(key, start, stop);
            return tuples.stream()
                .map(t -> RedisScoredValue.of(t.getElement(), t.getScore()))
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw new NoSqlException("ZRANGE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<RedisScoredValue> zrangeByScore(NoSqlConnection conn, String key, double min, double max, 
            int offset, int count) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            List<Tuple> tuples = jedis.zrangeByScoreWithScores(key, min, max, offset, count);
            return tuples.stream()
                .map(t -> RedisScoredValue.of(t.getElement(), t.getScore()))
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw new NoSqlException("ZRANGEBYSCORE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Long zrank(NoSqlConnection conn, String key, String member) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.zrank(key, member);
        } catch (Exception e) {
            throw new NoSqlException("ZRANK_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Double zscore(NoSqlConnection conn, String key, String member) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.zscore(key, member);
        } catch (Exception e) {
            throw new NoSqlException("ZSCORE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long zcard(NoSqlConnection conn, String key) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.zcard(key);
        } catch (Exception e) {
            throw new NoSqlException("ZCARD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long zrem(NoSqlConnection conn, String key, String... members) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.zrem(key, members);
        } catch (Exception e) {
            throw new NoSqlException("ZREM_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long pfadd(NoSqlConnection conn, String key, String... elements) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.pfadd(key, elements);
        } catch (Exception e) {
            throw new NoSqlException("PFADD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long pfcount(NoSqlConnection conn, String... keys) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.pfcount(keys);
        } catch (Exception e) {
            throw new NoSqlException("PFCOUNT_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void pfmerge(NoSqlConnection conn, String destKey, String... sourceKeys) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            jedis.pfmerge(destKey, sourceKeys);
        } catch (Exception e) {
            throw new NoSqlException("PFMERGE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long geoadd(NoSqlConnection conn, String key, double longitude, double latitude, String member) 
            throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.geoadd(key, longitude, latitude, member);
        } catch (Exception e) {
            throw new NoSqlException("GEOADD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<RedisGeoResult> geosearch(NoSqlConnection conn, String key, double longitude, double latitude, 
            double radius, String unit, int count) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            GeoUnit geoUnit = switch (unit.toLowerCase()) {
                case "km" -> GeoUnit.KM;
                case "mi" -> GeoUnit.MI;
                case "ft" -> GeoUnit.FT;
                default -> GeoUnit.M;
            };
            
            List<GeoRadiusResponse> responses = jedis.georadius(
                key, longitude, latitude, radius, geoUnit,
                GeoRadiusParam.geoRadiusParam().count(count).withDist());
            
            if (responses == null) {
                return Collections.emptyList();
            }
            
            return responses.stream()
                .map(r -> RedisGeoResult.of(r.getMemberByString(), r.getDistance()))
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw new NoSqlException("GEOSEARCH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Double geodist(NoSqlConnection conn, String key, String member1, String member2, String unit) 
            throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            GeoUnit geoUnit = switch (unit.toLowerCase()) {
                case "km" -> GeoUnit.KM;
                case "mi" -> GeoUnit.MI;
                case "ft" -> GeoUnit.FT;
                default -> GeoUnit.M;
            };
            return jedis.geodist(key, member1, member2, geoUnit);
        } catch (Exception e) {
            throw new NoSqlException("GEODIST_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<String> geohash(NoSqlConnection conn, String key, String... members) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.geohash(key, members);
        } catch (Exception e) {
            throw new NoSqlException("GEOHASH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, String> info(NoSqlConnection conn) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return parseInfo(jedis.info());
        } catch (Exception e) {
            throw new NoSqlException("INFO_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, String> info(NoSqlConnection conn, String section) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return parseInfo(jedis.info(section));
        } catch (Exception e) {
            throw new NoSqlException("INFO_FAILED", e.getMessage());
        }
    }
    
    private Map<String, String> parseInfo(String info) {
        Map<String, String> result = new HashMap<>();
        for (String line : info.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int idx = line.indexOf(':');
            if (idx > 0) {
                result.put(line.substring(0, idx), line.substring(idx + 1));
            }
        }
        return result;
    }
    
    @Override
    public long dbsize(NoSqlConnection conn) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            return jedis.dbSize();
        } catch (Exception e) {
            throw new NoSqlException("DBSIZE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void flushdb(NoSqlConnection conn) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            jedis.flushDB();
        } catch (Exception e) {
            throw new NoSqlException("FLUSHDB_FAILED", e.getMessage());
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
    public void rename(NoSqlConnection conn, String oldKey, String newKey) throws NoSqlException {
        try (Jedis jedis = ((RedisConnection) conn).getPool().getResource()) {
            jedis.rename(oldKey, newKey);
        } catch (Exception e) {
            throw new NoSqlException("RENAME_FAILED", e.getMessage());
        }
    }
}
