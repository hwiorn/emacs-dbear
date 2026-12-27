package org.dbear.redissearch;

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
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.redissearch.RedisSearchConnection.invalidResponse;
import static org.dbear.redissearch.RedisSearchConnection.text;

@Extension
public final class RedisSearchProvider implements VectorProvider {
    static final int PORT = 6379;
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    @Override public String getDriverId() { return "redis-search"; }
    @Override public String getDriverName() { return "Redis / Valkey Search"; }
    @Override public int getDefaultPort() { return PORT; }
    @Override public String getUrlTemplate() { return "redis://{host}:{port}"; }
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        return RedisSearchConnection.open(url, user, password, properties);
    }

    private static RedisSearchConnection client(NoSqlConnection connection) throws NoSqlException {
        if (connection instanceof RedisSearchConnection db) return db;
        throw new NoSqlException("INVALID_CONNECTION", "Expected a Redis Search connection");
    }

    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection connection) throws NoSqlException {
        return RedisSearchIndex.list(client(connection));
    }

    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection connection, String name) throws NoSqlException {
        var db = client(connection);
        return RedisSearchIndex.load(db, name).info(db);
    }

    @Override
    public void createCollection(NoSqlConnection connection, String name, int dimension, MetricType metric)
            throws NoSqlException {
        RedisSearchIndex.create(client(connection), name, dimension, metric);
    }

    @Override
    public void dropCollection(NoSqlConnection connection, String name) throws NoSqlException {
        var db = client(connection);
        RedisSearchIndex.load(db, name).drop(db);
    }

    private static void validateIds(List<String> ids) throws NoSqlException {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(id -> id == null || id.isBlank()
                || !UTF_8.newEncoder().canEncode(id)) || new HashSet<>(ids).size() != ids.size()) {
            throw new NoSqlException("INVALID_BATCH", "Redis Search requires unique non-empty UTF-8 IDs");
        }
    }

    private static byte[] encode(float[] vector) throws NoSqlException {
        if (vector == null || vector.length == 0 || vector.length > Integer.MAX_VALUE / Float.BYTES) {
            throw new NoSqlException("INVALID_VECTOR", "Invalid Redis Search vector length");
        }
        var bytes = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : vector) {
            if (!Float.isFinite(value)) throw new NoSqlException("INVALID_VECTOR", "Non-finite vector");
            bytes.putFloat(value);
        }
        return bytes.array();
    }

    @Override
    public void insert(NoSqlConnection connection, String name, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        insertBatch(connection, name, Collections.singletonList(id), Collections.singletonList(vector),
                Collections.singletonList(metadata));
    }

    @Override
    public void insertBatch(NoSqlConnection connection, String name, List<String> ids, List<float[]> vectors,
                            List<Map<String, Object>> metadata) throws NoSqlException {
        write(client(connection), name, "insert", ids, vectors, metadata);
    }

    @Override
    public void upsert(NoSqlConnection connection, String name, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        write(client(connection), name, "upsert", Collections.singletonList(id), Collections.singletonList(vector),
                Collections.singletonList(metadata));
    }

    private static void write(RedisSearchConnection db, String name, String operation, List<String> ids,
                              List<float[]> vectors, List<Map<String, Object>> metadata) throws NoSqlException {
        validateIds(ids);
        if (vectors == null || vectors.size() != ids.size() || (metadata != null && metadata.size() != ids.size())) {
            throw new NoSqlException("INVALID_BATCH", "ID, vector and metadata counts must match");
        }
        var data = new ArrayList<byte[]>();
        var json = new ArrayList<String>();
        for (int i = 0; i < ids.size(); i++) {
            data.add(encode(vectors.get(i)));
            Map<String, Object> values = metadata == null ? null : metadata.get(i);
            try {
                json.add(values == null ? "{}" : JSON.writeValueAsString(values));
            } catch (JsonProcessingException e) {
                throw new NoSqlException("INVALID_METADATA", "Invalid Redis Search metadata JSON");
            }
        }
        var index = RedisSearchIndex.load(db, name);
        if (vectors.stream().anyMatch(vector -> vector.length != index.dimension())) {
            throw new NoSqlException("INVALID_VECTOR", "Redis Search dimension mismatch");
        }
        index.mutate(db, operation, ids, data, json);
    }

    @Override
    public void delete(NoSqlConnection connection, String name, String id) throws NoSqlException {
        delete(connection, name, Collections.singletonList(id));
    }

    @Override
    public void delete(NoSqlConnection connection, String name, List<String> ids) throws NoSqlException {
        validateIds(ids);
        var db = client(connection);
        RedisSearchIndex.load(db, name).mutate(db, "delete", ids, null, null);
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK)
            throws NoSqlException {
        return search(connection, name, vector, topK, null);
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK, String filter)
            throws NoSqlException {
        if (filter != null && !filter.isBlank()) throw new NoSqlException("UNSUPPORTED", "Vector filters are not supported");
        if (topK < 1) throw new NoSqlException("INVALID_LIMIT", "Redis Search topK must be positive");
        byte[] blob = encode(vector);
        var db = client(connection);
        var index = RedisSearchIndex.load(db, name);
        if (vector.length != index.dimension()) throw new NoSqlException("INVALID_VECTOR", "Redis Search dimension mismatch");
        index.info(db);
        Object reply = db.send("FT.SEARCH", index.index(), "*=>[KNN " + topK + " @vector $blob AS distance]",
                "PARAMS", 2, "blob", blob, "RETURN", 4, "distance", "dbear_id", "dbear_owner", "dbear_meta",
                "LIMIT", 0, topK, "DIALECT", 2);
        if (!(reply instanceof List<?> rows) || rows.size() % 2 != 1 || !(rows.getFirst() instanceof Number)) {
            throw invalidResponse("search result");
        }
        var matches = new ArrayList<VectorSearchResult.VectorMatch>();
        for (int i = 1; i < rows.size(); i += 2) {
            var fields = RedisSearchIndex.pairs(rows.get(i + 1));
            String id = text(fields.get("dbear_id"));
            if (!index.key(id).equals(text(rows.get(i))) || !index.schema().equals(text(fields.get("dbear_owner")))) {
                throw RedisSearchIndex.notOwned();
            }
            try {
                double distance = Double.parseDouble(text(fields.get("distance")));
                if (!Double.isFinite(distance)) throw invalidResponse("non-finite distance");
                Map<String, Object> metadata = JSON.readValue(text(fields.get("dbear_meta")), new TypeReference<>() {});
                if (metadata == null) throw invalidResponse("metadata");
                matches.add(VectorSearchResult.VectorMatch.of(id, distance, metadata));
            } catch (JsonProcessingException | NumberFormatException e) {
                throw invalidResponse("metadata or distance");
            }
        }
        matches.sort(Comparator.comparingDouble(VectorSearchResult.VectorMatch::score));
        return VectorSearchResult.of(matches);
    }
}
