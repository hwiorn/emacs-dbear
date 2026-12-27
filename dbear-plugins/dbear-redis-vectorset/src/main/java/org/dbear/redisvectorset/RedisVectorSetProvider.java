package org.dbear.redisvectorset;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.dbear.plugin.api.nosql.model.VectorCollectionInfo;
import org.dbear.plugin.api.nosql.model.VectorSearchResult;
import org.pf4j.Extension;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.dbear.redisvectorset.RedisVectorSetConnection.invalidResponse;
import static org.dbear.redisvectorset.RedisVectorSetConnection.text;

@Extension
public final class RedisVectorSetProvider implements VectorProvider {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

    @Override public String getDriverId() { return "redis-vectorset"; }
    @Override public String getDriverName() { return "Redis Vector Set"; }
    @Override public int getDefaultPort() { return RedisVectorSetConnection.PORT; }
    @Override public String getUrlTemplate() { return "redis://{host}:{port}"; }
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        return RedisVectorSetConnection.open(url, user, password, properties);
    }

    private static RedisVectorSetConnection client(NoSqlConnection connection) throws NoSqlException {
        if (connection instanceof RedisVectorSetConnection db) return db;
        throw new NoSqlException("INVALID_CONNECTION", "A Redis Vector Set connection is required");
    }

    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection connection) throws NoSqlException {
        return RedisVectorSet.list(client(connection));
    }

    @Override
    public void createCollection(NoSqlConnection connection, String name, int dimension, MetricType metric)
            throws NoSqlException {
        if (metric != MetricType.COSINE) {
            throw new NoSqlException("UNSUPPORTED_METRIC", "Redis Vector Set supports COSINE only");
        }
        RedisVectorSet.create(client(connection), name, dimension);
    }

    @Override
    public void dropCollection(NoSqlConnection connection, String name) throws NoSqlException {
        var db = client(connection);
        RedisVectorSet.resolve(db, name).drop(db);
    }

    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection connection, String name) throws NoSqlException {
        var db = client(connection);
        return RedisVectorSet.resolve(db, name).info(db);
    }

    private static byte[] fp32(float[] vector) throws NoSqlException {
        if (vector == null || vector.length == 0) throw new NoSqlException("INVALID_VECTOR", "Expected a vector");
        RedisVectorSet.checkDimension(vector.length);
        var bytes = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        double norm = 0;
        for (float value : vector) {
            norm += (double) value * value;
            bytes.putFloat(value);
        }
        if (!Float.isFinite((float) norm) || (float) norm == 0) {
            throw new NoSqlException("INVALID_VECTOR", "Expected a finite, nonzero FP32 cosine vector");
        }
        return bytes.array();
    }

    private static void checkSize(RedisVectorSet set, int dimension) throws NoSqlException {
        if (set.dimension() != dimension) {
            throw new NoSqlException("INVALID_DIMENSION", "Vector dimension does not match the collection");
        }
    }

    private static void checkIds(List<String> ids) throws NoSqlException {
        if (ids == null || ids.isEmpty() || ids.size() > 1000 || new HashSet<>(ids).size() != ids.size()) {
            throw new NoSqlException("INVALID_BATCH", "Expected 1 to 1000 distinct vector ids");
        }
        for (String id : ids) RedisVectorSet.checkName(id);
    }

    @Override
    public void insert(NoSqlConnection connection, String name, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        write(connection, name, Collections.singletonList(id), Collections.singletonList(vector),
                Collections.singletonList(metadata), "insert");
    }

    @Override
    public void upsert(NoSqlConnection connection, String name, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        write(connection, name, Collections.singletonList(id), Collections.singletonList(vector),
                Collections.singletonList(metadata), "upsert");
    }

    @Override
    public void insertBatch(NoSqlConnection connection, String name, List<String> ids, List<float[]> vectors,
                            List<Map<String, Object>> metadata) throws NoSqlException {
        write(connection, name, ids, vectors, metadata, "insert");
    }

    private static void write(NoSqlConnection connection, String name, List<String> ids, List<float[]> vectors,
                              List<Map<String, Object>> metadata, String operation) throws NoSqlException {
        checkIds(ids);
        if (vectors == null || ids.size() != vectors.size() || (metadata != null && metadata.size() != ids.size())) {
            throw new NoSqlException("INVALID_BATCH", "Expected one vector and optional metadata per id");
        }
        var encoded = new ArrayList<byte[]>();
        for (var vector : vectors) encoded.add(fp32(vector));
        var db = client(connection);
        var set = RedisVectorSet.resolve(db, name);
        var members = new ArrayList<Object>();
        for (int i = 0; i < ids.size(); i++) {
            checkSize(set, vectors.get(i).length);
            members.add(ids.get(i));
            members.add(encoded.get(i));
            var attrs = JSON.createObjectNode().put("owner", set.token());
            var fields = metadata == null ? null : metadata.get(i);
            try {
                attrs.set("metadata", JSON.valueToTree(fields == null ? Map.of() : fields));
                members.add(JSON.writeValueAsString(attrs));
            } catch (IllegalArgumentException | JsonProcessingException e) {
                throw new NoSqlException("INVALID_METADATA", "Expected JSON-compatible metadata");
            }
        }
        set.mutate(db, operation, members, ids.size());
    }

    @Override
    public void delete(NoSqlConnection connection, String name, String id) throws NoSqlException {
        delete(connection, name, Collections.singletonList(id));
    }

    @Override
    public void delete(NoSqlConnection connection, String name, List<String> ids) throws NoSqlException {
        checkIds(ids);
        var db = client(connection);
        RedisVectorSet.resolve(db, name).mutate(db, "delete", new ArrayList<>(ids), ids.size());
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK)
            throws NoSqlException {
        return search(connection, name, vector, topK, null);
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK, String filter)
            throws NoSqlException {
        if (filter != null && !filter.isBlank()) {
            throw new NoSqlException("UNSUPPORTED", "Redis Vector Set JSON filters are not supported");
        }
        if (topK < 1 || topK > 10000) throw new NoSqlException("INVALID_LIMIT", "Expected topK from 1 to 10000");
        byte[] query = fp32(vector);
        var db = client(connection);
        var set = RedisVectorSet.resolve(db, name);
        checkSize(set, vector.length);
        var reply = db.send("VSIM", set.data(), "FP32", query, "WITHSCORES", "WITHATTRIBS", "COUNT", topK);
        if (!(reply instanceof List<?> rows) || rows.size() % 3 != 0 || rows.size() / 3 > topK) {
            throw invalidResponse("VSIM");
        }
        var matches = new ArrayList<VectorSearchResult.VectorMatch>();
        var ids = new HashSet<String>();
        for (int i = 0; i < rows.size(); i += 3) {
            String id = text(rows.get(i));
            if (id.isBlank() || !ids.add(id)) throw invalidResponse("VSIM id");
            try {
                double score = Double.parseDouble(text(rows.get(i + 1)));
                if (!Double.isFinite(score)) throw invalidResponse("VSIM score");
                var attrs = JSON.readTree(text(rows.get(i + 2)));
                if (!set.token().equals(attrs.path("owner").textValue())) {
                    throw new NoSqlException("NOT_OWNED", "Unexpected Redis vector member owner");
                }
                if (!attrs.path("metadata").isObject()) throw invalidResponse("VSIM metadata");
                Map<String, Object> fields = JSON.convertValue(attrs.get("metadata"), new TypeReference<>() {});
                matches.add(VectorSearchResult.VectorMatch.of(id, score, fields));
            } catch (IllegalArgumentException | JsonProcessingException e) {
                throw invalidResponse("VSIM score or metadata");
            }
        }
        return VectorSearchResult.of(matches);
    }
}
