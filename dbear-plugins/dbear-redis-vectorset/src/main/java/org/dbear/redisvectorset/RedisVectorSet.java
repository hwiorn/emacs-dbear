package org.dbear.redisvectorset;

import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.VectorCollectionInfo;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.redisvectorset.RedisVectorSetConnection.invalidResponse;
import static org.dbear.redisvectorset.RedisVectorSetConnection.text;

record RedisVectorSet(String name, String token, int dimension) {
    private static final Pattern SCHEMA = Pattern.compile("dbear:vs:v1:([a-f0-9]{32}):([1-9][0-9]{0,4}):COSINE");
    private static final Pattern MARKER = Pattern.compile("dbear:vs:\\{([a-zA-Z0-9_-]+)}:marker");
    private static final String CREATE = """
            if redis.call('EXISTS', KEYS[2]) ~= 0 then return -2 end
            if redis.call('SETNX', KEYS[1], ARGV[1]) == 0 then return -3 end
            return 1
            """;
    private static final String GUARD = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return -2 end
            """;
    // VREM removes the vector-set key when the final member is deleted.
    private static final String DROP = GUARD + """
            if redis.call('EXISTS', KEYS[2]) ~= 0 then return -5 end
            return redis.call('DEL', KEYS[1])
            """;
    // Check every id before writing. VADD alone would overwrite an existing member.
    private static final String MUTATE = GUARD + """
            local op = ARGV[3]
            local step = op == 'delete' and 1 or 3
            for i = 4, #ARGV, step do
                local id = ARGV[i]
                if redis.call('VISMEMBER', KEYS[2], id) == 1 then
                    if op == 'insert' then return -3 end
                    local raw = redis.call('VGETATTR', KEYS[2], id)
                    if not raw then return -2 end
                    local ok, attrs = pcall(cjson.decode, raw)
                    if not ok or type(attrs) ~= 'table' or attrs.owner ~= ARGV[2] then return -2 end
                elseif op == 'delete' then
                    return -1
                end
            end
            local count = 0
            for i = 4, #ARGV, step do
                local id = ARGV[i]
                if op == 'delete' then
                    if redis.call('VREM', KEYS[2], id) ~= 1 then return -4 end
                else
                    local added = redis.call('VADD', KEYS[2], 'FP32', ARGV[i+1], id, 'NOQUANT', 'SETATTR', ARGV[i+2])
                    if op == 'insert' and added ~= 1 then return -4 end
                    if redis.call('VGETATTR', KEYS[2], id) ~= ARGV[i+2] then return -4 end
                end
                count = count + 1
            end
            return count
            """;

    private static String tag(String name) {
        return "dbear:vs:{" + Base64.getUrlEncoder().withoutPadding().encodeToString(name.getBytes(UTF_8)) + "}:";
    }

    private String marker() { return tag(name) + "marker"; }
    String data() { return tag(name) + token + ":data"; }
    private String schema() { return "dbear:vs:v1:" + token + ":" + dimension + ":COSINE"; }

    static void checkName(String value) throws NoSqlException {
        if (value == null || value.isBlank() || value.length() > 1024 || !UTF_8.newEncoder().canEncode(value)) {
            throw new NoSqlException("INVALID_NAME", "Expected a nonempty UTF-8 collection name or member id");
        }
    }

    static void checkDimension(int dimension) throws NoSqlException {
        if (dimension < 1 || dimension > 65536) {
            throw new NoSqlException("INVALID_DIMENSION", "Expected a vector dimension from 1 to 65536");
        }
    }

    static void create(RedisVectorSetConnection db, String name, int dimension) throws NoSqlException {
        checkName(name);
        checkDimension(dimension);
        var set = new RedisVectorSet(name, UUID.randomUUID().toString().replace("-", ""), dimension);
        set.eval(db, CREATE, List.of(), 1);
    }

    static RedisVectorSet resolve(RedisVectorSetConnection db, String name) throws NoSqlException {
        checkName(name);
        Object raw = db.send("GET", tag(name) + "marker");
        if (raw == null) throw new NoSqlException("NOT_FOUND", "Redis Vector Set collection not found");
        var schema = SCHEMA.matcher(text(raw));
        if (!schema.matches()) throw new NoSqlException("NOT_OWNED", "Unrecognized Redis Vector Set marker");
        int dimension = Integer.parseInt(schema.group(2));
        checkDimension(dimension);
        return new RedisVectorSet(name, schema.group(1), dimension);
    }

    static List<VectorCollectionInfo> list(RedisVectorSetConnection db) throws NoSqlException {
        var result = new ArrayList<VectorCollectionInfo>();
        var names = new HashSet<String>();
        String cursor = "0";
        int pages = 0;
        do {
            if (++pages > 10000) throw new NoSqlException("SCAN_LIMIT", "Redis Vector Set catalog scan exceeded limit");
            var page = db.send("SCAN", cursor, "MATCH", "dbear:vs:{*}:marker", "COUNT", 128);
            if (!(page instanceof List<?> pair) || pair.size() != 2 || !(pair.get(1) instanceof List<?> keys)) {
                throw invalidResponse("SCAN");
            }
            cursor = text(pair.getFirst());
            if (!cursor.matches("[0-9]{1,20}")) throw invalidResponse("SCAN cursor");
            for (var raw : keys) {
                String key = text(raw);
                var marker = MARKER.matcher(key);
                if (!marker.matches()) continue;
                String name;
                try {
                    name = new String(Base64.getUrlDecoder().decode(marker.group(1)), UTF_8);
                } catch (IllegalArgumentException e) {
                    continue; // Foreign key matching the broad SCAN glob.
                }
                if (!(tag(name) + "marker").equals(key) || !names.add(name)) continue;
                try {
                    result.add(resolve(db, name).info(db));
                } catch (NoSqlException e) {
                    // SCAN may also return foreign keys or a marker concurrently removed.
                    if (!e.getErrorCode().equals("NOT_FOUND") && !e.getErrorCode().equals("NOT_OWNED")) throw e;
                }
            }
        } while (!cursor.equals("0"));
        return result;
    }

    VectorCollectionInfo info(RedisVectorSetConnection db) throws NoSqlException {
        if (!(db.send("VCARD", data()) instanceof Long count) || count < 0) throw invalidResponse("VCARD");
        if (count > 0 && !Long.valueOf(dimension).equals(db.send("VDIM", data()))) {
            throw invalidResponse("VDIM");
        }
        return VectorCollectionInfo.of(name, dimension, "COSINE", count, "HNSW");
    }

    void drop(RedisVectorSetConnection db) throws NoSqlException {
        eval(db, DROP, List.of(), 1);
    }

    void mutate(RedisVectorSetConnection db, String operation, List<Object> members, int count) throws NoSqlException {
        var args = new ArrayList<Object>();
        args.add(token);
        args.add(operation);
        args.addAll(members);
        eval(db, MUTATE, args, count);
    }

    private void eval(RedisVectorSetConnection db, String script, List<Object> args, int expected) throws NoSqlException {
        var params = new ArrayList<Object>(List.of(script, 2, marker(), data(), schema()));
        params.addAll(args);
        if (!(db.send("EVAL", params.toArray()) instanceof Long reply)) throw invalidResponse("EVAL");
        if (reply == expected) return;
        if (reply == -1) throw new NoSqlException("NOT_FOUND", "Redis vector member not found");
        if (reply == -2) throw new NoSqlException("NOT_OWNED", "Redis Vector Set owner mismatch");
        if (reply == -3) throw new NoSqlException("CONFLICT", "Redis Vector Set collection or id already exists");
        if (reply == -5) throw new NoSqlException("NOT_EMPTY", "Delete remaining vectors before dropping the collection");
        throw invalidResponse("vector mutation");
    }
}
