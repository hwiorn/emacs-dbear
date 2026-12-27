package org.dbear.redissearch;

import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider.MetricType;
import org.dbear.plugin.api.nosql.model.VectorCollectionInfo;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.redissearch.RedisSearchConnection.invalidResponse;
import static org.dbear.redissearch.RedisSearchConnection.text;

record RedisSearchIndex(String name, String token, int dimension, String metric) {
    private static final Pattern INDEX = Pattern.compile("dbear_rs_([a-zA-Z0-9_-]+)_([a-f0-9]{32})");
    private static final Pattern SCHEMA = Pattern.compile("v1:([a-f0-9]{32}):([1-9][0-9]{0,8}):(COSINE|L2|IP)");
    private static final String RESERVE = """
            if redis.call('EXISTS',KEYS[1]) ~= 0 then return -3 end
            return redis.call('HSET',KEYS[1],'schema',ARGV[1])
            """;
    private static final String TRANSITION = """
            if redis.call('HGET',KEYS[1],'schema') ~= ARGV[1] then return -1 end
            if redis.call('HLEN',KEYS[1]) ~= 1 then return -5 end
            if ARGV[2] == '' then return redis.call('DEL',KEYS[1]) end
            redis.call('HSET',KEYS[1],'schema',ARGV[2])
            return 1
            """;

    // Validate the whole batch before changing any document. KEYS[1] tracks only documents we created.
    private static final String MUTATE = """
            if redis.call('HGET',KEYS[1],'schema') ~= ARGV[1] then return -1 end
            for i=2,#KEYS do
              local tracked = redis.call('HEXISTS',KEYS[1],KEYS[i])
              if redis.call('EXISTS',KEYS[i]) ~= 0 then
                if tracked ~= 1 or redis.call('HGET',KEYS[i],'dbear_owner') ~= ARGV[1]
                   or redis.call('HGET',KEYS[i],'dbear_id') ~= ARGV[3*(i-1)] then return -2 end
                if ARGV[2] == 'insert' then return -3 end
              elseif ARGV[2] == 'delete' then return -4 end
            end
            for i=2,#KEYS do
              if ARGV[2] == 'delete' then
                redis.call('DEL',KEYS[i])
                redis.call('HDEL',KEYS[1],KEYS[i])
              else
                local n=3*(i-1)
                redis.call('HSET',KEYS[i],'dbear_owner',ARGV[1],'dbear_id',ARGV[n],
                           'vector',ARGV[n+1],'dbear_meta',ARGV[n+2])
                redis.call('HSET',KEYS[1],KEYS[i],'1')
              end
            end
            return #KEYS-1
            """;

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(UTF_8));
    }

    private static String marker(String name) throws NoSqlException {
        if (name == null || name.isBlank() || !UTF_8.newEncoder().canEncode(name)) {
            throw new NoSqlException("INVALID_NAME", "Expected a non-empty collection name");
        }
        return "dbear:rs:{" + encode(name) + "}:marker";
    }

    String index() { return "dbear_rs_" + encode(name) + "_" + token; }
    String schema() { return "v1:" + token + ":" + dimension + ":" + metric; }
    // Valkey rejects hash tags in index prefixes. Keep the marker's hash slot on the document keys only.
    private String prefix() { return "dbear:rs:" + token + ":doc:"; }
    String key(String id) { return prefix() + "{" + encode(name) + "}:" + encode(id); }

    static NoSqlException notOwned() {
        return new NoSqlException("NOT_OWNED", "Redis Search ownership check failed");
    }

    static Map<String, Object> pairs(Object raw) throws NoSqlException {
        if (!(raw instanceof List<?> values) || values.size() % 2 != 0) throw invalidResponse("field list");
        var result = new HashMap<String, Object>();
        for (int i = 0; i < values.size(); i += 2) result.put(text(values.get(i)), values.get(i + 1));
        return result;
    }

    static RedisSearchIndex load(RedisSearchConnection db, String name) throws NoSqlException {
        Object raw = db.send("HGET", marker(name), "schema");
        if (raw == null) throw notOwned();
        var schema = SCHEMA.matcher(text(raw));
        if (!schema.matches()) throw notOwned();
        return new RedisSearchIndex(name, schema.group(1), Integer.parseInt(schema.group(2)), schema.group(3));
    }

    VectorCollectionInfo info(RedisSearchConnection db) throws NoSqlException {
        var info = pairs(db.send("FT.INFO", index()));
        var definition = pairs(info.get("index_definition"));
        if (!index().equals(text(info.get("index_name"))) || !(definition.get("prefixes") instanceof List<?> prefixes)
                || prefixes.size() != 1 || !prefix().equals(text(prefixes.getFirst()))) throw notOwned();
        if (!(info.get("num_docs") instanceof Number count)) throw invalidResponse("document count");
        return VectorCollectionInfo.of(name, dimension, metric.equals("IP") ? "INNER_PRODUCT" : metric,
                count.longValue(), "FLAT");
    }

    static List<VectorCollectionInfo> list(RedisSearchConnection db) throws NoSqlException {
        var result = new ArrayList<VectorCollectionInfo>();
        for (Object raw : db.indexes()) {
            var index = INDEX.matcher(text(raw));
            if (!index.matches()) continue;
            try {
                String name = new String(Base64.getUrlDecoder().decode(index.group(1)), UTF_8);
                if (name.isBlank() || !encode(name).equals(index.group(1))) continue;
                var owned = load(db, name);
                if (owned.token.equals(index.group(2))) result.add(owned.info(db));
            } catch (IllegalArgumentException malformedName) {
                // A similarly named foreign index need not contain valid base64.
                continue;
            } catch (NoSqlException e) {
                if (!"NOT_OWNED".equals(e.getErrorCode())) throw e;
            }
        }
        return result;
    }

    static void create(RedisSearchConnection db, String name, int dimension, MetricType metric) throws NoSqlException {
        String distance = switch (metric) {
            case L2 -> "L2";
            case COSINE -> "COSINE";
            case INNER_PRODUCT -> "IP";
            case null, default -> throw new NoSqlException("UNSUPPORTED_METRIC", "Supported: COSINE, L2, INNER_PRODUCT");
        };
        if (dimension < 1 || dimension > 999999999) throw new NoSqlException("INVALID_VECTOR", "Invalid vector dimension");
        var owned = new RedisSearchIndex(name, UUID.randomUUID().toString().replace("-", ""), dimension, distance);
        checked(db.send("EVAL", RESERVE, 1, marker(name), owned.schema()), 1);
        try {
            Object reply = db.send("FT.CREATE", owned.index(), "ON", "HASH", "PREFIX", 1, owned.prefix(),
                    "SCHEMA", "vector", "VECTOR", "FLAT", 6, "TYPE", "FLOAT32", "DIM", dimension,
                    "DISTANCE_METRIC", distance);
            if (!"OK".equals(text(reply))) throw invalidResponse("FT.CREATE");
        } catch (NoSqlException failure) {
            owned.rollback(db, owned.schema(), "", failure);
            throw failure;
        }
    }

    void drop(RedisSearchConnection db) throws NoSqlException {
        info(db);
        String closing = "closing:" + schema();
        transition(db, schema(), closing);
        try {
            if (!"OK".equals(text(db.send("FT.DROPINDEX", index())))) throw invalidResponse("FT.DROPINDEX");
        } catch (NoSqlException failure) {
            rollback(db, closing, schema(), failure);
            throw failure;
        }
        transition(db, closing, "");
    }

    private void transition(RedisSearchConnection db, String from, String to) throws NoSqlException {
        checked(db.send("EVAL", TRANSITION, 1, marker(name), from, to), 1);
    }

    private void rollback(RedisSearchConnection db, String from, String to, NoSqlException failure) {
        try {
            transition(db, from, to);
        } catch (NoSqlException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    void mutate(RedisSearchConnection db, String operation, List<String> ids, List<byte[]> vectors, List<String> metadata)
            throws NoSqlException {
        info(db);
        var args = new ArrayList<Object>();
        args.add(MUTATE);
        args.add(ids.size() + 1);
        args.add(marker(name));
        for (String id : ids) args.add(key(id));
        args.add(schema());
        args.add(operation);
        for (int i = 0; i < ids.size(); i++) {
            args.add(ids.get(i));
            args.add(vectors == null ? "" : vectors.get(i));
            args.add(metadata == null ? "" : metadata.get(i));
        }
        checked(db.send("EVAL", args.toArray()), ids.size());
    }

    private static void checked(Object raw, int expected) throws NoSqlException {
        if (!(raw instanceof Long value)) throw invalidResponse("mutation result");
        if (value == expected) return;
        throw switch (value.intValue()) {
            case -1, -2 -> notOwned();
            case -3 -> new NoSqlException("CONFLICT", "Redis Search collection or document already exists");
            case -4 -> new NoSqlException("NOT_FOUND", "Redis Search document not found");
            case -5 -> new NoSqlException("NOT_EMPTY", "Delete owned documents before dropping the index");
            default -> invalidResponse("affected document count");
        };
    }
}
