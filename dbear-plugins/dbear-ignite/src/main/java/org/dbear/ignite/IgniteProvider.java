package org.dbear.ignite;

import org.apache.ignite.Ignite;
import org.apache.ignite.IgniteCache;
import org.apache.ignite.Ignition;
import org.apache.ignite.configuration.IgniteConfiguration;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.pf4j.Extension;

import javax.cache.expiry.CreatedExpiryPolicy;
import javax.cache.expiry.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Extension
public class IgniteProvider implements KeyValueProvider {
    @Override public String getDriverId() { return "ignite"; }
    @Override public String getDriverName() { return "Apache Ignite"; }
    @Override public NoSqlCategory getCategory() { return NoSqlCategory.KEY_VALUE; }
    @Override public int getDefaultPort() { return 10800; }
    @Override public String getUrlTemplate() { return "ignite://{host}:{port}"; }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(new MavenArtifact("org.apache.ignite", "ignite-core", "2.16.0"));
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        try {
            String host = "127.0.0.1";
            String discoveryAddr = "127.0.0.1:47500..47509";
            if (url != null && !url.isBlank()) {
                String cleaned = url.trim();
                if (cleaned.startsWith("ignite://")) {
                    cleaned = cleaned.substring("ignite://".length());
                }
                int slashIdx = cleaned.indexOf('/');
                if (slashIdx >= 0) {
                    cleaned = cleaned.substring(0, slashIdx);
                }
                int colonIdx = cleaned.lastIndexOf(':');
                if (colonIdx > 0) {
                    host = cleaned.substring(0, colonIdx);
                    String portPart = cleaned.substring(colonIdx + 1);
                    if (!portPart.isEmpty() && !portPart.equals("10800")) {
                        discoveryAddr = host + ":" + portPart;
                    } else {
                        discoveryAddr = host + ":47500..47509";
                    }
                } else if (!cleaned.isEmpty()) {
                    host = cleaned;
                    discoveryAddr = host + ":47500..47509";
                }
            }
            if (properties != null && properties.containsKey("discoveryAddresses")) {
                discoveryAddr = properties.get("discoveryAddresses");
            }

            org.apache.ignite.spi.discovery.tcp.TcpDiscoverySpi discoverySpi =
                new org.apache.ignite.spi.discovery.tcp.TcpDiscoverySpi();
            org.apache.ignite.spi.discovery.tcp.ipfinder.vm.TcpDiscoveryVmIpFinder ipFinder =
                new org.apache.ignite.spi.discovery.tcp.ipfinder.vm.TcpDiscoveryVmIpFinder();
            ipFinder.setAddresses(Arrays.asList(discoveryAddr.split(",")));
            discoverySpi.setIpFinder(ipFinder);

            if ((user != null && !user.isBlank()) || (password != null && !password.isBlank())) {
                throw new NoSqlException("AUTH_UNSUPPORTED",
                    "Apache Ignite thick-client mode does not support username/password authentication without a security plugin");
            }

            IgniteConfiguration cfg = new IgniteConfiguration();
            cfg.setIgniteInstanceName("dbear-client-" + UUID.randomUUID().toString().substring(0, 8));
            cfg.setClientMode(true);
            cfg.setPeerClassLoadingEnabled(true);
            cfg.setDiscoverySpi(discoverySpi);
            
            Ignite ignite = Ignition.start(cfg);
            return new IgniteConnection(UUID.randomUUID().toString(), getDriverId(), ignite, discoveryAddr);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Ignite: " + e.getMessage());
        }
    }
    
    private IgniteCache<String, String> getCache(NoSqlConnection conn, String cacheName) {
        String name = cacheName != null ? cacheName : "default";
        return ((IgniteConnection) conn).getIgnite().getOrCreateCache(name);
    }
    
    @Override public String get(NoSqlConnection c, String k) throws NoSqlException {
        try { return getCache(c, "default").get(k); }
        catch (Exception e) { throw new NoSqlException("GET_FAILED", e.getMessage()); }
    }

    @Override public KeyValueEntry getEntry(NoSqlConnection c, String k) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            IgniteCache<String, String> cache = getCache(c, "default");
            String value = cache.get(k);
            if (value == null) {
                return null;
            }
            Long expAt = getTtlMetaCache(c).get(k);
            long ttlVal;
            if (expAt == null) {
                ttlVal = -1L;
            } else {
                long remMs = expAt - System.currentTimeMillis();
                ttlVal = remMs <= 0 ? 0L : Math.max(1L, (remMs + 999L) / 1000L);
            }
            return new KeyValueEntry(value, "string", ttlVal);
        } catch (Exception e) { throw new NoSqlException("GET_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }
    
    private IgniteCache<String, Long> getTtlMetaCache(NoSqlConnection conn) {
        return ((IgniteConnection) conn).getIgnite().getOrCreateCache("__dbear_ttl_meta__");
    }

    private org.apache.ignite.IgniteLock keyLock(NoSqlConnection conn, String k) {
        return ((IgniteConnection) conn).getIgnite().reentrantLock("dbear:key:" + k, true, false, true);
    }

    @Override public void set(NoSqlConnection c, String k, String v) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            getCache(c, "default").put(k, v);
            getTtlMetaCache(c).remove(k);
        } catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }
    
    @Override public void set(NoSqlConnection c, String k, String v, long ttl) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            if (ttl <= 0) {
                getTtlMetaCache(c).remove(k);
                getCache(c, "default").remove(k);
                return;
            }
            javax.cache.expiry.ExpiryPolicy policy =
                new javax.cache.expiry.ModifiedExpiryPolicy(new Duration(TimeUnit.SECONDS, ttl));
            long expireAt = System.currentTimeMillis() + ttl * 1000L;
            getCache(c, "default").withExpiryPolicy(policy).put(k, v);
            getTtlMetaCache(c).withExpiryPolicy(policy).put(k, expireAt);
        } catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }

    @Override public void updateExistingKeepTtl(NoSqlConnection c, String k, String v) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            IgniteCache<String, String> cache = getCache(c, "default");
            Long expireAt = getTtlMetaCache(c).get(k);
            if (expireAt != null) {
                long remainingMs = expireAt - System.currentTimeMillis();
                if (remainingMs <= 0) {
                    cache.remove(k);
                    getTtlMetaCache(c).remove(k);
                    throw new NoSqlException("KEY_NOT_FOUND",
                        "Key has expired (refusing to recreate): " + k);
                }
                javax.cache.expiry.ExpiryPolicy policy =
                    new javax.cache.expiry.ModifiedExpiryPolicy(new Duration(TimeUnit.MILLISECONDS, remainingMs));
                if (!cache.withExpiryPolicy(policy).replace(k, v)) {
                    getTtlMetaCache(c).remove(k);
                    throw new NoSqlException("KEY_NOT_FOUND",
                        "Key does not exist or has expired (refusing to recreate): " + k);
                }
                getTtlMetaCache(c).withExpiryPolicy(policy).put(k, expireAt);
            } else {
                // Atomic replace ensures an entry that expired concurrently with its TTL
                // metadata is never resurrected as a permanent key.
                if (!cache.replace(k, v)) {
                    throw new NoSqlException("KEY_NOT_FOUND",
                        "Key does not exist or has expired (refusing to recreate): " + k);
                }
            }
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }

    @Override public void createIfAbsent(NoSqlConnection c, String k, String v) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            if (!getCache(c, "default").putIfAbsent(k, v)) {
                throw new NoSqlException("KEY_ALREADY_EXISTS",
                    "Key already exists (refusing to overwrite): " + k);
            }
            getTtlMetaCache(c).remove(k);
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }

    @Override public boolean delete(NoSqlConnection c, String k) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            getTtlMetaCache(c).remove(k);
            return getCache(c, "default").remove(k);
        } catch (Exception e) { throw new NoSqlException("DELETE_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }
    
    @Override public long delete(NoSqlConnection c, List<String> keys) throws NoSqlException {
        try {
            IgniteCache<String, String> cache = getCache(c, "default");
            IgniteCache<String, Long> ttlMeta = getTtlMetaCache(c);
            long deleted = 0;
            for (String k : new HashSet<>(keys)) {
                org.apache.ignite.IgniteLock lock = keyLock(c, k);
                lock.lock();
                try {
                    ttlMeta.remove(k);
                    if (cache.remove(k)) {
                        deleted++;
                    }
                } finally {
                    if (lock.isHeldByCurrentThread()) lock.unlock();
                }
            }
            return deleted;
        } catch (Exception e) { throw new NoSqlException("DELETE_FAILED", e.getMessage()); }
    }
    
    @Override public boolean exists(NoSqlConnection c, String k) throws NoSqlException {
        try { return getCache(c, "default").containsKey(k); }
        catch (Exception e) { throw new NoSqlException("EXISTS_FAILED", e.getMessage()); }
    }

    @Override public long exists(NoSqlConnection c, List<String> keys) throws NoSqlException {
        if (keys == null || keys.isEmpty()) return 0L;
        try {
            Map<String, String> found = getCache(c, "default").getAll(new HashSet<>(keys));
            long count = 0L;
            for (String k : keys) {
                if (found.containsKey(k)) count++;
            }
            return count;
        } catch (Exception e) { throw new NoSqlException("EXISTS_FAILED", e.getMessage()); }
    }
    
    @Override
    public org.dbear.plugin.api.nosql.model.ScanResult scan(NoSqlConnection c, String cursor, String pattern, int count) throws NoSqlException {
        try {
            IgniteCache<String, String> cache = getCache(c, "default");
            int offset = 0;
            if (cursor != null && !cursor.isEmpty()) {
                try {
                    offset = Integer.parseInt(cursor.trim());
                } catch (NumberFormatException e) {
                    throw new NoSqlException("INVALID_CURSOR",
                        "Invalid SCAN cursor (expected non-negative integer): " + cursor);
                }
                if (offset < 0) {
                    throw new NoSqlException("INVALID_CURSOR",
                        "Invalid SCAN cursor (expected non-negative integer): " + cursor);
                }
            }
            int limit = count > 0 ? count : 100;
            String regex = (pattern == null) ? null : globToRegex(pattern);
            List<String> matched = StreamSupport.stream(cache.spliterator(), false)
                .map(e -> e.getKey())
                .filter(k -> regex == null || k.matches(regex))
                .sorted()
                .collect(Collectors.toList());
            int size = matched.size();
            int clampedOffset = Math.min(offset, size);
            int end = (int) Math.min((long) clampedOffset + (long) limit, (long) size);
            List<String> page = clampedOffset < size ? matched.subList(clampedOffset, end) : List.of();
            boolean hasMore = end < size;
            String nextCursor = hasMore ? String.valueOf(end) : "0";
            return org.dbear.plugin.api.nosql.model.ScanResult.of(page, nextCursor, hasMore);
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("SCAN_FAILED", e.getMessage()); }
    }
    
    @Override public long ttl(NoSqlConnection c, String k) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            IgniteCache<String, String> cache = getCache(c, "default");
            IgniteCache<String, Long> ttlMeta = getTtlMetaCache(c);
            if (!cache.containsKey(k)) {
                return -2;
            }
            Long expAt = ttlMeta.get(k);
            if (expAt == null) {
                return -1;
            }
            long remMs = expAt - System.currentTimeMillis();
            if (remMs <= 0) {
                return cache.containsKey(k) ? 0 : -2;
            }
            return Math.max(1L, (remMs + 999L) / 1000L);
        } catch (Exception e) { throw new NoSqlException("TTL_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }
    
    @Override public boolean expire(NoSqlConnection c, String k, long s) throws NoSqlException {
        org.apache.ignite.IgniteLock lock = null;
        try {
            lock = keyLock(c, k);
            lock.lock();
            IgniteCache<String, Long> ttlMeta = getTtlMetaCache(c);
            if (s <= 0) {
                ttlMeta.remove(k);
                return getCache(c, "default").remove(k);
            }
            javax.cache.expiry.ExpiryPolicy policy =
                new javax.cache.expiry.ModifiedExpiryPolicy(new Duration(TimeUnit.SECONDS, s));
            IgniteCache<String, String> cache = getCache(c, "default").withExpiryPolicy(policy);
            Boolean updated = cache.invoke(k, (entry, args) -> {
                if (!entry.exists()) {
                    return Boolean.FALSE;
                }
                entry.setValue(entry.getValue());
                return Boolean.TRUE;
            });
            boolean ok = Boolean.TRUE.equals(updated);
            if (ok) {
                ttlMeta.withExpiryPolicy(policy).put(k, System.currentTimeMillis() + s * 1000L);
            }
            return ok;
        } catch (Exception e) { throw new NoSqlException("EXPIRE_FAILED", e.getMessage()); }
        finally { if (lock != null && lock.isHeldByCurrentThread()) lock.unlock(); }
    }

    private static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder("(?s)^");
        int len = glob.length();
        for (int i = 0; i < len; i++) {
            char ch = glob.charAt(i);
            switch (ch) {
                case '*' -> sb.append(".*");
                case '?' -> sb.append('.');
                case '\\' -> {
                    if (i + 1 < len) {
                        sb.append(java.util.regex.Pattern.quote(String.valueOf(glob.charAt(++i))));
                    } else {
                        sb.append("\\\\");
                    }
                }
                case '[' -> {
                    int close = -1;
                    for (int k = i + 1; k < len; k++) {
                        if (glob.charAt(k) == '\\' && k + 1 < len) {
                            k++;
                        } else if (glob.charAt(k) == ']') {
                            close = k;
                            break;
                        }
                    }
                    if (close > i + 1) {
                        StringBuilder cls = new StringBuilder();
                        int j = i + 1;
                        if (glob.charAt(j) == '!' || glob.charAt(j) == '^') {
                            cls.append('^');
                            j++;
                        }
                        List<Character> chars = new ArrayList<>();
                        List<Boolean> escaped = new ArrayList<>();
                        for (; j < close; j++) {
                            char cc = glob.charAt(j);
                            if (cc == '\\' && j + 1 < close) {
                                chars.add(glob.charAt(++j));
                                escaped.add(true);
                            } else {
                                chars.add(cc);
                                escaped.add(false);
                            }
                        }
                        for (int k = 0; k < chars.size(); k++) {
                            if (k + 2 < chars.size() && chars.get(k + 1) == '-' && !escaped.get(k + 1)) {
                                char a = chars.get(k);
                                char b = chars.get(k + 2);
                                char lo = (char) Math.min(a, b);
                                char hi = (char) Math.max(a, b);
                                if (lo == '\\' || lo == '[' || lo == ']' || lo == '&' || lo == '-' || lo == '^') cls.append('\\');
                                cls.append(lo).append('-');
                                if (hi == '\\' || hi == '[' || hi == ']' || hi == '&' || hi == '-' || hi == '^') cls.append('\\');
                                cls.append(hi);
                                k += 2;
                            } else {
                                char cch = chars.get(k);
                                if (cch == '\\' || cch == '[' || cch == ']' || cch == '&' || cch == '-' || cch == '^') {
                                    cls.append('\\');
                                }
                                cls.append(cch);
                            }
                        }
                        if (cls.length() == 0 || (cls.length() == 1 && cls.charAt(0) == '^')) {
                            sb.append("\\[");
                        } else {
                            sb.append('[').append(cls).append(']');
                            i = close;
                        }
                    } else {
                        sb.append("\\[");
                    }
                }
                default -> sb.append(java.util.regex.Pattern.quote(String.valueOf(ch)));
            }
        }
        sb.append('$');
        return sb.toString();
    }
    
    @Override public String type(NoSqlConnection c, String k) throws NoSqlException {
        try { return getCache(c, "default").containsKey(k) ? "string" : "none"; }
        catch (Exception e) { throw new NoSqlException("TYPE_FAILED", e.getMessage()); }
    }
    
    @Override public Map<String, String> mget(NoSqlConnection c, List<String> keys) throws NoSqlException {
        try { return getCache(c, "default").getAll(new HashSet<>(keys)); }
        catch (Exception e) { throw new NoSqlException("MGET_FAILED", e.getMessage()); }
    }
    
    @Override public void mset(NoSqlConnection c, Map<String, String> kv) throws NoSqlException {
        try {
            if (kv == null || kv.isEmpty()) return;
            for (Map.Entry<String, String> entry : kv.entrySet()) {
                set(c, entry.getKey(), entry.getValue());
            }
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("MSET_FAILED", e.getMessage()); }
    }
    
    @Override public Map<String, String> hgetall(NoSqlConnection c, String k) throws NoSqlException {
        try {
            IgniteCache<String, String> cache = ((IgniteConnection) c).getIgnite().getOrCreateCache(k);
            Map<String, String> result = new HashMap<>();
            cache.forEach(e -> result.put(e.getKey(), e.getValue()));
            return result;
        } catch (Exception e) { throw new NoSqlException("HGETALL_FAILED", e.getMessage()); }
    }
    
    @Override public void hset(NoSqlConnection c, String k, String f, String v) throws NoSqlException {
        try {
            IgniteCache<String, String> cache = ((IgniteConnection) c).getIgnite().getOrCreateCache(k);
            cache.put(f, v);
        } catch (Exception e) { throw new NoSqlException("HSET_FAILED", e.getMessage()); }
    }
    
    @Override public List<String> lrange(NoSqlConnection c, String k, long start, long stop) throws NoSqlException {
        try {
            IgniteCache<Long, String> cache = ((IgniteConnection) c).getIgnite().getOrCreateCache(k + "_list");
            List<String> ordered = StreamSupport.stream(cache.spliterator(), false)
                .sorted(Comparator.comparingLong(javax.cache.Cache.Entry::getKey))
                .map(javax.cache.Cache.Entry::getValue)
                .collect(Collectors.toList());
            int size = ordered.size();
            if (size == 0) return List.of();
            long s = start < 0 ? size + start : start;
            long e = stop < 0 ? size + stop : stop;
            if (s < 0) s = 0;
            if (e >= size) e = size - 1;
            if (s > e || s >= size || e < 0) return List.of();
            return new ArrayList<>(ordered.subList((int) s, (int) e + 1));
        } catch (Exception e) { throw new NoSqlException("LRANGE_FAILED", e.getMessage()); }
    }
    
    @Override public long lpush(NoSqlConnection c, String k, String... values) throws NoSqlException {
        try {
            Ignite ignite = ((IgniteConnection) c).getIgnite();
            IgniteCache<Long, String> cache = ignite.getOrCreateCache(k + "_list");
            org.apache.ignite.IgniteAtomicLong headSeq = ignite.atomicLong("dbear:list:head:" + k, 0L, true);
            for (String v : values) {
                long idx = headSeq.decrementAndGet();
                cache.put(idx, v);
            }
            return cache.size();
        } catch (Exception e) { throw new NoSqlException("LPUSH_FAILED", e.getMessage()); }
    }
    
    @Override public List<String> smembers(NoSqlConnection c, String k) throws NoSqlException {
        try {
            IgniteCache<String, Boolean> cache = ((IgniteConnection) c).getIgnite().getOrCreateCache(k + "_set");
            return StreamSupport.stream(cache.spliterator(), false)
                .map(e -> e.getKey())
                .collect(Collectors.toList());
        } catch (Exception e) { throw new NoSqlException("SMEMBERS_FAILED", e.getMessage()); }
    }
    
    @Override public long sadd(NoSqlConnection c, String k, String... members) throws NoSqlException {
        try {
            IgniteCache<String, Boolean> cache = ((IgniteConnection) c).getIgnite().getOrCreateCache(k + "_set");
            long added = 0;
            for (String m : members) {
                if (cache.putIfAbsent(m, true)) { added++; }
            }
            return added;
        } catch (Exception e) { throw new NoSqlException("SADD_FAILED", e.getMessage()); }
    }
}
