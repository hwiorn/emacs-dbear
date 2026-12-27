package org.dbear.weaviate;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.dbear.plugin.api.nosql.model.VectorCollectionInfo;
import org.dbear.plugin.api.nosql.model.VectorSearchResult;
import org.pf4j.Extension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.dbear.weaviate.WeaviateConnection.JSON;
import static org.dbear.weaviate.WeaviateConnection.invalidResponse;

@Extension
public final class WeaviateProvider implements VectorProvider {
    static final int PORT = 8080;
    private static final String DIMENSION = "DBear vector dimension: ";

    @Override public String getDriverId() { return "weaviate"; }
    @Override public String getDriverName() { return "Weaviate"; }
    @Override public int getDefaultPort() { return PORT; }
    @Override public String getUrlTemplate() { return "http://{host}:{port}"; }
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        return new WeaviateConnection(url, password, properties);
    }

    private static WeaviateConnection client(NoSqlConnection connection) throws NoSqlException {
        if (connection instanceof WeaviateConnection client) return client;
        throw new NoSqlException("INVALID_CONNECTION", "Expected a Weaviate connection");
    }

    private static void validateName(String name) throws NoSqlException {
        if (name == null || !name.matches("[A-Z][_0-9A-Za-z]*")) {
            throw new NoSqlException("INVALID_NAME", "Expected a Weaviate collection name starting with A-Z");
        }
    }

    private static boolean isUuid(String id) {
        if (id == null || id.length() != 36) return false;
        try {
            return UUID.fromString(id).toString().equalsIgnoreCase(id);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static void validateIds(List<String> ids) throws NoSqlException {
        if (ids == null || ids.isEmpty()) throw new NoSqlException("INVALID_BATCH", "Empty Weaviate ID list");
        var seen = new HashSet<String>();
        for (String id : ids) {
            if (!isUuid(id)) throw new NoSqlException("INVALID_ID", "Weaviate object IDs must be UUIDs");
            if (!seen.add(id.toLowerCase(Locale.ROOT))) {
                throw new NoSqlException("INVALID_BATCH", "Duplicate Weaviate object ID");
            }
        }
    }

    private static void validateVector(float[] vector) throws NoSqlException {
        if (vector == null || vector.length == 0) throw new NoSqlException("INVALID_VECTOR", "Empty Weaviate vector");
        for (float value : vector) {
            if (!Float.isFinite(value)) throw new NoSqlException("INVALID_VECTOR", "Non-finite Weaviate vector");
        }
    }

    private static JsonNode schema(WeaviateConnection client, String name) throws NoSqlException {
        validateName(name);
        JsonNode schema = client.get("/schema/" + name);
        if (!name.equals(schema.path("class").textValue())) throw invalidResponse("collection name");
        return schema;
    }

    private static int dimension(JsonNode schema) throws NoSqlException {
        // Weaviate otherwise learns the dimension on first insertion.
        String description = schema.path("description").asText("");
        if (!description.startsWith(DIMENSION)) return 0;
        try {
            int size = Integer.parseInt(description.substring(DIMENSION.length()));
            if (size <= 0) throw invalidResponse("collection dimension");
            return size;
        } catch (NumberFormatException e) {
            throw invalidResponse("collection dimension");
        }
    }

    private static void checkDimension(JsonNode schema, int size) throws NoSqlException {
        if (!schema.path("vectorConfig").isEmpty()) {
            throw new NoSqlException("UNSUPPORTED", "Named Weaviate vectors require a target vector");
        }
        int expected = dimension(schema);
        if (expected != 0 && size != expected) {
            throw new NoSqlException("INVALID_VECTOR", "Weaviate expects a vector of dimension " + expected);
        }
    }

    private static VectorCollectionInfo info(JsonNode schema, long count) throws NoSqlException {
        String name = schema.path("class").textValue();
        if (name == null || name.isBlank()) throw invalidResponse("collection name");
        String distance = schema.at("/vectorIndexConfig/distance").asText("unknown");
        String metric = switch (distance) {
            case "cosine" -> "COSINE";
            case "l2-squared" -> "L2";
            case "dot" -> "INNER_PRODUCT";
            default -> distance;
        };
        return VectorCollectionInfo.of(name, dimension(schema), metric, count,
                schema.path("vectorIndexType").asText("unknown").toUpperCase(Locale.ROOT));
    }

    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection connection) throws NoSqlException {
        var collections = new ArrayList<VectorCollectionInfo>();
        for (JsonNode schema : client(connection).schema()) collections.add(info(schema, -1));
        return collections;
    }

    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection connection, String name) throws NoSqlException {
        var client = client(connection);
        JsonNode schema = schema(client, name);
        JsonNode count = client.post("/aggregate/" + name, Map.of()).path("count");
        if (!count.isIntegralNumber() || !count.canConvertToLong() || count.longValue() < 0) {
            throw invalidResponse("object count");
        }
        return info(schema, count.longValue());
    }

    @Override
    public void createCollection(NoSqlConnection connection, String name, int dimension, MetricType metric)
            throws NoSqlException {
        validateName(name);
        if (dimension < 1) throw new NoSqlException("INVALID_VECTOR", "Dimension must be positive");
        String distance = switch (metric) {
            case L2 -> "l2-squared";
            case COSINE -> "cosine";
            case INNER_PRODUCT -> "dot";
            case null, default -> throw new NoSqlException("UNSUPPORTED_METRIC", "Weaviate supports L2, COSINE and INNER_PRODUCT");
        };
        client(connection).post("/schema", Map.of("class", name, "description", DIMENSION + dimension,
                "vectorizer", "none", "vectorIndexType", "hnsw", "vectorIndexConfig", Map.of("distance", distance)));
    }

    @Override
    public void dropCollection(NoSqlConnection connection, String name) throws NoSqlException {
        validateName(name);
        client(connection).delete("/schema/" + name);
    }

    private static Map<String, Object> object(String name, String id, float[] vector, Map<String, Object> metadata) {
        return Map.of("class", name, "id", id, "vector", vector, "properties", metadata == null ? Map.of() : metadata);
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
        validateIds(ids);
        if (vectors == null || vectors.size() != ids.size() || (metadata != null && metadata.size() != ids.size())) {
            throw new NoSqlException("INVALID_BATCH", "Weaviate ID, vector and metadata counts must match");
        }
        for (float[] vector : vectors) {
            validateVector(vector);
            if (vector.length != vectors.getFirst().length) {
                throw new NoSqlException("INVALID_VECTOR", "Weaviate batch vectors must have the same dimension");
            }
        }
        var client = client(connection);
        checkDimension(schema(client, name), vectors.getFirst().length);
        // /batch/objects overwrites existing UUIDs; use create-only requests for inserts.
        for (int i = 0; i < ids.size(); i++) {
            var row = object(name, ids.get(i), vectors.get(i), metadata == null ? null : metadata.get(i));
            try {
                JsonNode result = client.post("/objects", row);
                if (!ids.get(i).equalsIgnoreCase(result.path("id").textValue())) throw invalidResponse("inserted UUID");
            } catch (NoSqlException e) {
                if (i == 0) throw e;
                throw new NoSqlException("PARTIAL_INSERT", "Inserted " + i + " objects before " + e.getErrorCode());
            }
        }
    }

    @Override
    public void upsert(NoSqlConnection connection, String name, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        validateIds(Collections.singletonList(id));
        validateVector(vector);
        var client = client(connection);
        checkDimension(schema(client, name), vector.length);
        JsonNode rows = client.post("/batch/objects", Map.of("objects", List.of(object(name, id, vector, metadata))));
        if (!rows.isArray() || rows.size() != 1) throw invalidResponse("batch result");
        JsonNode result = rows.get(0).path("result");
        if (!"SUCCESS".equals(result.path("status").textValue()) || result.hasNonNull("errors")) {
            throw new NoSqlException("UPSERT_FAILED", "Weaviate rejected the object in the batch");
        }
        if (!id.equalsIgnoreCase(rows.get(0).path("id").textValue())) throw invalidResponse("upsert UUID");
    }

    @Override
    public void delete(NoSqlConnection connection, String name, String id) throws NoSqlException {
        delete(connection, name, Collections.singletonList(id));
    }

    @Override
    public void delete(NoSqlConnection connection, String name, List<String> ids) throws NoSqlException {
        validateName(name);
        validateIds(ids);
        var client = client(connection);
        for (int i = 0; i < ids.size(); i++) {
            try {
                client.delete("/objects/" + name + "/" + ids.get(i));
            } catch (NoSqlException e) {
                if (i == 0) throw e;
                throw new NoSqlException("PARTIAL_DELETE", "Deleted " + i + " objects before " + e.getErrorCode());
            }
        }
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
            throw new NoSqlException("UNSUPPORTED", "Weaviate vector filters are not supported");
        }
        validateVector(vector);
        if (topK < 1) throw new NoSqlException("INVALID_LIMIT", "Weaviate topK must be positive");
        var client = client(connection);
        checkDimension(schema(client, name), vector.length);
        JsonNode hits = client.post("/search/" + name + "/near-vector", Map.of("vector", vector, "limit", topK,
                "returnMetadata", List.of("distance"))).path("results");
        if (!hits.isArray()) throw invalidResponse("search results");
        var matches = new ArrayList<VectorSearchResult.VectorMatch>();
        for (JsonNode hit : hits) {
            String id = hit.path("id").textValue();
            JsonNode distance = hit.at("/metadata/distance");
            if (!isUuid(id) || !distance.isNumber() || !Double.isFinite(distance.doubleValue())) {
                throw invalidResponse("search UUID or distance");
            }
            JsonNode properties = hit.path("properties");
            if (!properties.isObject()) throw invalidResponse("object properties");
            Map<String, Object> values = JSON.convertValue(properties, new TypeReference<>() {});
            // Native distances are lower-is-closer, including negative dot products.
            matches.add(VectorSearchResult.VectorMatch.of(id, distance.doubleValue(), values));
        }
        return VectorSearchResult.of(matches);
    }
}
