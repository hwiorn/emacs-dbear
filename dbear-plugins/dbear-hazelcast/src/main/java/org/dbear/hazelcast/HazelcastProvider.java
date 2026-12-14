package org.dbear.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.pf4j.Extension;

import java.util.*;
import java.util.stream.Collectors;

@Extension
public class HazelcastProvider implements KeyValueProvider {
    @Override public String getDriverId() { return "hazelcast"; }
    @Override public String getDriverName() { return "Hazelcast"; }
    @Override public NoSqlCategory getCategory() { return NoSqlCategory.KEY_VALUE; }
    @Override public int getDefaultPort() { return 5701; }
    @Override public String getUrlTemplate() { return "hazelcast://{host}:{port}"; }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(new MavenArtifact("com.hazelcast", "hazelcast", "5.5.0"));
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        try {
            String trimmedUrl = url != null ? url.trim() : "";
            if ("embedded".equalsIgnoreCase(trimmedUrl)
                    || "hazelcast://embedded".equalsIgnoreCase(trimmedUrl)
                    || "hazelcast://embedded/".equalsIgnoreCase(trimmedUrl)) {
                Config config = new Config();
                config.setClusterName("dbear-" + UUID.randomUUID().toString().substring(0, 8));
                config.getNetworkConfig().getJoin().getMulticastConfig().setEnabled(false);
                HazelcastInstance instance = Hazelcast.newHazelcastInstance(config);
                return new HazelcastConnection(UUID.randomUUID().toString(), getDriverId(), instance);
            }

            String host = "127.0.0.1";
            int port = 5701;
            if (url != null && !url.isBlank()) {
                String cleaned = url.trim().replace("hazelcast://", "");
                int slash = cleaned.indexOf('/');
                if (slash >= 0) cleaned = cleaned.substring(0, slash);
                int colon = cleaned.lastIndexOf(':');
                if (colon >= 0) {
                    host = cleaned.substring(0, colon).trim();
                    String portStr = cleaned.substring(colon + 1).trim();
                    if (host.isEmpty()) {
                        throw new NoSqlException("INVALID_URL", "Missing host in Hazelcast URL: " + url);
                    }
                    try {
                        port = Integer.parseInt(portStr);
                    } catch (NumberFormatException nfe) {
                        throw new NoSqlException("INVALID_URL", "Invalid port in Hazelcast URL: " + portStr);
                    }
                    if (port < 1 || port > 65535) {
                        throw new NoSqlException("INVALID_URL", "Hazelcast port out of range (1-65535): " + port);
                    }
                } else if (!cleaned.isEmpty()) {
                    host = cleaned.trim();
                }
            }

            com.hazelcast.client.config.ClientConfig clientConfig = new com.hazelcast.client.config.ClientConfig();
            if (properties != null && properties.get("clusterName") != null && !properties.get("clusterName").isBlank()) {
                clientConfig.setClusterName(properties.get("clusterName"));
            }
            if ((user != null && !user.isBlank()) || (password != null && !password.isBlank())) {
                clientConfig.getSecurityConfig().setUsernamePasswordIdentityConfig(
                    user != null ? user : "",
                    password != null ? password : ""
                );
            }
            clientConfig.getNetworkConfig().addAddress(host + ":" + port);
            HazelcastInstance client = com.hazelcast.client.HazelcastClient.newHazelcastClient(clientConfig);
            return new HazelcastConnection(UUID.randomUUID().toString(), getDriverId(), client);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Hazelcast: " + e.getMessage());
        }
    }
    
    private IMap<String, String> getMap(NoSqlConnection conn, String mapName) {
        String name = mapName != null ? mapName : "default";
        return ((HazelcastConnection) conn).getInstance().getMap(name);
    }
    
    @Override public String get(NoSqlConnection c, String k) throws NoSqlException {
        try { return getMap(c, "default").get(k); }
        catch (Exception e) { throw new NoSqlException("GET_FAILED", e.getMessage()); }
    }

    @Override public KeyValueEntry getEntry(NoSqlConnection c, String k) throws NoSqlException {
        try {
            var entry = getMap(c, "default").getEntryView(k);
            if (entry == null || entry.getValue() == null) {
                return null;
            }
            long expTime = entry.getExpirationTime();
            long ttlVal;
            if (expTime <= 0 || expTime == Long.MAX_VALUE) {
                ttlVal = -1L;
            } else {
                long remainingMs = expTime - System.currentTimeMillis();
                ttlVal = remainingMs <= 0 ? 0L : Math.max(1L, (remainingMs + 999L) / 1000L);
            }
            return new KeyValueEntry(entry.getValue(), "string", ttlVal);
        } catch (Exception e) { throw new NoSqlException("GET_FAILED", e.getMessage()); }
    }
    
    @Override public void set(NoSqlConnection c, String k, String v) throws NoSqlException {
        try { getMap(c, "default").put(k, v); }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
    }
    
    @Override public void set(NoSqlConnection c, String k, String v, long ttl) throws NoSqlException {
        try { getMap(c, "default").put(k, v, ttl, java.util.concurrent.TimeUnit.SECONDS); }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
    }

    @Override public void updateExistingKeepTtl(NoSqlConnection c, String k, String v) throws NoSqlException {
        IMap<String, String> map = null;
        boolean locked = false;
        try {
            map = getMap(c, "default");
            map.lock(k);
            locked = true;
            com.hazelcast.core.EntryView<String, String> entry = map.getEntryView(k);
            if (entry == null) {
                throw new NoSqlException("KEY_NOT_FOUND",
                    "Key does not exist or has expired (refusing to recreate): " + k);
            }
            long expirationTime = entry.getExpirationTime();
            if (expirationTime > 0 && expirationTime != Long.MAX_VALUE) {
                long remainingMs = expirationTime - System.currentTimeMillis();
                if (remainingMs <= 0) {
                    map.remove(k);
                    throw new NoSqlException("KEY_NOT_FOUND",
                        "Key has expired (refusing to recreate): " + k);
                }
                map.put(k, v, remainingMs, java.util.concurrent.TimeUnit.MILLISECONDS);
            } else {
                map.put(k, v);
            }
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
        finally { if (locked && map != null) map.unlock(k); }
    }

    @Override public void createIfAbsent(NoSqlConnection c, String k, String v) throws NoSqlException {
        try {
            if (getMap(c, "default").putIfAbsent(k, v) != null) {
                throw new NoSqlException("KEY_ALREADY_EXISTS",
                    "Key already exists (refusing to overwrite): " + k);
            }
        } catch (NoSqlException e) { throw e; }
        catch (Exception e) { throw new NoSqlException("SET_FAILED", e.getMessage()); }
    }
    
    @Override public boolean delete(NoSqlConnection c, String k) throws NoSqlException {
        try { return getMap(c, "default").remove(k) != null; }
        catch (Exception e) { throw new NoSqlException("DELETE_FAILED", e.getMessage()); }
    }
    
    @Override public long delete(NoSqlConnection c, List<String> keys) throws NoSqlException {
        try {
            IMap<String, String> map = getMap(c, "default");
            long count = 0;
            for (String k : keys) if (map.remove(k) != null) count++;
            return count;
        } catch (Exception e) { throw new NoSqlException("DELETE_FAILED", e.getMessage()); }
    }
    
    @Override public boolean exists(NoSqlConnection c, String k) throws NoSqlException {
        try { return getMap(c, "default").containsKey(k); }
        catch (Exception e) { throw new NoSqlException("EXISTS_FAILED", e.getMessage()); }
    }

    @Override public long exists(NoSqlConnection c, List<String> keys) throws NoSqlException {
        if (keys == null || keys.isEmpty()) return 0L;
        try {
            Map<String, String> found = getMap(c, "default").getAll(new HashSet<>(keys));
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
            IMap<String, String> map = getMap(c, "default");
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
            List<String> matched = map.keySet().stream()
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
        try {
            var entry = getMap(c, "default").getEntryView(k);
            if (entry == null) return -2;
            long expTime = entry.getExpirationTime();
            if (expTime <= 0 || expTime == Long.MAX_VALUE) return -1;
            long remainingMs = expTime - System.currentTimeMillis();
            return remainingMs > 0 ? remainingMs / 1000L : 0;
        } catch (Exception e) { throw new NoSqlException("TTL_FAILED", e.getMessage()); }
    }
    
    @Override public boolean expire(NoSqlConnection c, String k, long s) throws NoSqlException {
        try {
            IMap<String, String> map = getMap(c, "default");
            if (s <= 0) {
                return map.remove(k) != null;
            }
            return map.setTtl(k, s, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) { throw new NoSqlException("EXPIRE_FAILED", e.getMessage()); }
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
        try { return getMap(c, "default").containsKey(k) ? "string" : "none"; }
        catch (Exception e) { throw new NoSqlException("TYPE_FAILED", e.getMessage()); }
    }
    
    @Override public Map<String, String> mget(NoSqlConnection c, List<String> keys) throws NoSqlException {
        try {
            IMap<String, String> map = getMap(c, "default");
            Map<String, String> result = new HashMap<>();
            for (String k : keys) {
                String v = map.get(k);
                if (v != null) result.put(k, v);
            }
            return result;
        } catch (Exception e) { throw new NoSqlException("MGET_FAILED", e.getMessage()); }
    }
    
    @Override public void mset(NoSqlConnection c, Map<String, String> kv) throws NoSqlException {
        try { getMap(c, "default").putAll(kv); }
        catch (Exception e) { throw new NoSqlException("MSET_FAILED", e.getMessage()); }
    }
    
    @Override public Map<String, String> hgetall(NoSqlConnection c, String k) throws NoSqlException {
        try {
            IMap<String, String> map = ((HazelcastConnection) c).getInstance().getMap(k);
            return new HashMap<>(map);
        } catch (Exception e) { throw new NoSqlException("HGETALL_FAILED", e.getMessage()); }
    }
    
    @Override public void hset(NoSqlConnection c, String k, String f, String v) throws NoSqlException {
        try {
            IMap<String, String> map = ((HazelcastConnection) c).getInstance().getMap(k);
            map.put(f, v);
        } catch (Exception e) { throw new NoSqlException("HSET_FAILED", e.getMessage()); }
    }
    
    @Override public List<String> lrange(NoSqlConnection c, String k, long start, long stop) throws NoSqlException {
        try {
            com.hazelcast.collection.IList<String> list = ((HazelcastConnection) c).getInstance().getList(k);
            int size = list.size();
            if (size == 0) return List.of();
            long s = start < 0 ? size + start : start;
            long e = stop < 0 ? size + stop : stop;
            if (s < 0) s = 0;
            if (e >= size) e = size - 1;
            if (s > e || s >= size || e < 0) return List.of();
            return new ArrayList<>(list.subList((int) s, (int) e + 1));
        } catch (Exception e) { throw new NoSqlException("LRANGE_FAILED", e.getMessage()); }
    }
    
    @Override public long lpush(NoSqlConnection c, String k, String... values) throws NoSqlException {
        try {
            com.hazelcast.collection.IList<String> list = ((HazelcastConnection) c).getInstance().getList(k);
            for (String v : values) list.add(0, v);
            return list.size();
        } catch (Exception e) { throw new NoSqlException("LPUSH_FAILED", e.getMessage()); }
    }
    
    @Override public List<String> smembers(NoSqlConnection c, String k) throws NoSqlException {
        try {
            com.hazelcast.collection.ISet<String> set = ((HazelcastConnection) c).getInstance().getSet(k);
            return new ArrayList<>(set);
        } catch (Exception e) { throw new NoSqlException("SMEMBERS_FAILED", e.getMessage()); }
    }
    
    @Override public long sadd(NoSqlConnection c, String k, String... members) throws NoSqlException {
        try {
            com.hazelcast.collection.ISet<String> set = ((HazelcastConnection) c).getInstance().getSet(k);
            long added = 0;
            for (String m : members) if (set.add(m)) added++;
            return added;
        } catch (Exception e) { throw new NoSqlException("SADD_FAILED", e.getMessage()); }
    }
}
