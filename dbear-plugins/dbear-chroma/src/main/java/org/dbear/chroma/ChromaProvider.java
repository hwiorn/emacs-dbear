package org.dbear.chroma;

import com.fasterxml.jackson.core.JsonProcessingException;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.dbear.chroma.ChromaConnection.JSON;
import static org.dbear.chroma.ChromaConnection.collectionPath;
import static org.dbear.chroma.ChromaConnection.invalidResponse;

@Extension
public final class ChromaProvider implements VectorProvider {
    static final int PORT = 8000;
    private static final String DIMENSION = "dbear:dimension";

    @Override public String getDriverId() { return "chroma"; }
    @Override public String getDriverName() { return "Chroma"; }
    @Override public int getDefaultPort() { return PORT; }
    @Override public String getUrlTemplate() { return "http://{host}:{port}"; }
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        return new ChromaConnection(url, user, password, properties);
    }

    private static ChromaConnection client(NoSqlConnection connection) throws NoSqlException {
        if (connection instanceof ChromaConnection client) return client;
        throw new NoSqlException("INVALID_CONNECTION", "Expected a Chroma connection");
    }

    private record Collection(String path, String name, int dimension, String metric, String index) {
        VectorCollectionInfo info(long count) {
            return VectorCollectionInfo.of(name, dimension, metric, count, index);
        }

        void checkDimension(int size) throws NoSqlException {
            if (dimension > 0 && dimension != size) {
                throw new NoSqlException("INVALID_VECTOR", "Chroma expects a vector of dimension " + dimension);
            }
        }
    }

    private static Collection parse(JsonNode row) throws NoSqlException {
        String name = row.path("name").textValue();
        String id = row.path("id").textValue();
        if (name == null || name.isBlank() || id == null) throw invalidResponse("collection name or ID");
        try {
            if (!UUID.fromString(id).toString().equalsIgnoreCase(id)) throw invalidResponse("collection UUID");
        } catch (IllegalArgumentException e) {
            throw invalidResponse("collection UUID");
        }

        // Chroma only fixes the dimension on first insert. Retain DBear's declared size until then.
        int dimension = row.path("dimension").asInt(row.path("metadata").path(DIMENSION).asInt(0));
        JsonNode config = row.path("configuration_json");
        String index = config.path("spann").isObject() ? "spann" : "hnsw";
        String space = config.path(index).path("space").asText(row.path("metadata").path("hnsw:space").asText("l2"));
        String metric = switch (space) {
            case "l2" -> "L2";
            case "cosine" -> "COSINE";
            case "ip" -> "INNER_PRODUCT";
            default -> space;
        };
        return new Collection("/" + id, name, dimension, metric, index.toUpperCase(java.util.Locale.ROOT));
    }

    private static Collection resolve(ChromaConnection client, String name) throws NoSqlException {
        Collection collection = parse(client.get(collectionPath(name)));
        if (!collection.name.equals(name)) throw invalidResponse("collection name mismatch");
        return collection;
    }

    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection connection) throws NoSqlException {
        JsonNode rows = client(connection).get("");
        if (!rows.isArray()) throw invalidResponse("collection list");
        var collections = new ArrayList<VectorCollectionInfo>();
        for (JsonNode row : rows) collections.add(parse(row).info(-1));
        return collections;
    }

    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection connection, String name) throws NoSqlException {
        ChromaConnection client = client(connection);
        Collection collection = resolve(client, name);
        JsonNode count = client.get(collection.path + "/count");
        if (!count.isIntegralNumber() || !count.canConvertToLong() || count.longValue() < 0) {
            throw invalidResponse("collection count");
        }
        return collection.info(count.longValue());
    }

    @Override
    public void createCollection(NoSqlConnection connection, String name, int dimension, MetricType metric)
            throws NoSqlException {
        collectionPath(name);
        if (dimension < 1) throw new NoSqlException("INVALID_VECTOR", "Dimension must be positive");
        String space = switch (metric) {
            case COSINE -> "cosine";
            case INNER_PRODUCT -> "ip";
            case L2 -> "l2";
            case null, default -> throw new NoSqlException("UNSUPPORTED_METRIC", "Chroma supports L2, COSINE and INNER_PRODUCT");
        };
        client(connection).post("", Map.of("name", name, "metadata", Map.of(DIMENSION, dimension),
                "configuration", Map.of("hnsw", Map.of("space", space)), "get_or_create", false));
    }

    @Override
    public void dropCollection(NoSqlConnection connection, String name) throws NoSqlException {
        client(connection).drop(name);
    }

    private static void validateIds(List<String> ids) throws NoSqlException {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(id -> id == null || id.isBlank())
                || new HashSet<>(ids).size() != ids.size()) {
            throw new NoSqlException("INVALID_BATCH", "Chroma requires unique non-empty IDs");
        }
    }

    private static void validateVector(float[] vector) throws NoSqlException {
        if (vector == null || vector.length == 0) throw new NoSqlException("INVALID_VECTOR", "Empty Chroma vector");
        for (float value : vector) {
            if (!Float.isFinite(value)) throw new NoSqlException("INVALID_VECTOR", "Non-finite Chroma vector");
        }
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
        write(client(connection), name, "/add", ids, vectors, metadata);
    }

    @Override
    public void upsert(NoSqlConnection connection, String name, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        write(client(connection), name, "/upsert", Collections.singletonList(id), Collections.singletonList(vector),
                Collections.singletonList(metadata));
    }

    private static void write(ChromaConnection client, String name, String operation, List<String> ids,
                              List<float[]> vectors, List<Map<String, Object>> metadata) throws NoSqlException {
        validateIds(ids);
        if (vectors == null || vectors.size() != ids.size() || (metadata != null && metadata.size() != ids.size())) {
            throw new NoSqlException("INVALID_BATCH", "Chroma ID, vector and metadata counts must match");
        }
        for (float[] vector : vectors) {
            validateVector(vector);
            if (vector.length != vectors.getFirst().length) {
                throw new NoSqlException("INVALID_VECTOR", "Chroma batch vectors must have the same dimension");
            }
        }
        Collection collection = resolve(client, name);
        collection.checkDimension(vectors.getFirst().length);
        var body = new HashMap<String, Object>();
        body.put("ids", ids);
        body.put("embeddings", vectors);
        if (metadata != null && metadata.stream().anyMatch(java.util.Objects::nonNull)) {
            body.put("metadatas", metadata);
        }
        client.post(collection.path + operation, body);
    }

    @Override
    public void delete(NoSqlConnection connection, String name, String id) throws NoSqlException {
        delete(connection, name, Collections.singletonList(id));
    }

    @Override
    public void delete(NoSqlConnection connection, String name, List<String> ids) throws NoSqlException {
        validateIds(ids);
        ChromaConnection client = client(connection);
        client.post(resolve(client, name).path + "/delete", Map.of("ids", ids));
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK)
            throws NoSqlException {
        return search(connection, name, vector, topK, null);
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK, String filter)
            throws NoSqlException {
        validateVector(vector);
        if (topK < 1) throw new NoSqlException("INVALID_LIMIT", "Chroma topK must be positive");
        var body = new HashMap<String, Object>();
        body.put("query_embeddings", List.of(vector));
        body.put("n_results", topK);
        body.put("include", List.of("distances", "metadatas"));
        if (filter != null && !filter.isBlank()) {
            try {
                JsonNode where = JSON.readTree(filter);
                if (!where.isObject() || where.isEmpty()) {
                    throw new NoSqlException("INVALID_FILTER", "Expected a non-empty Chroma where object");
                }
                body.put("where", where);
            } catch (JsonProcessingException e) {
                throw new NoSqlException("INVALID_FILTER", "Invalid Chroma filter JSON");
            }
        }
        ChromaConnection client = client(connection);
        Collection collection = resolve(client, name);
        collection.checkDimension(vector.length);
        return matches(client.post(collection.path + "/query", body));
    }

    private static JsonNode batch(JsonNode response, String key) throws NoSqlException {
        JsonNode batches = response.path(key);
        if (!batches.isArray() || batches.size() != 1 || !batches.get(0).isArray()) throw invalidResponse(key);
        return batches.get(0);
    }

    private static VectorSearchResult matches(JsonNode response) throws NoSqlException {
        JsonNode ids = batch(response, "ids");
        JsonNode distances = batch(response, "distances");
        JsonNode metadata = response.hasNonNull("metadatas") ? batch(response, "metadatas") : null;
        if (ids.size() != distances.size() || (metadata != null && metadata.size() != ids.size())) {
            throw invalidResponse("inconsistent search result lengths");
        }
        var matches = new ArrayList<VectorSearchResult.VectorMatch>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i).textValue();
            JsonNode distance = distances.get(i);
            JsonNode item = metadata == null ? null : metadata.get(i);
            if (id == null || id.isBlank() || !distance.isNumber() || !Double.isFinite(distance.doubleValue())) {
                throw invalidResponse("search ID or distance");
            }
            Map<String, Object> values = null;
            if (item != null && !item.isNull()) {
                if (!item.isObject()) throw invalidResponse("search metadata");
                values = JSON.convertValue(item, new TypeReference<>() {});
            }
            // Keep native Chroma distances: lower is better, and L2 is squared.
            matches.add(VectorSearchResult.VectorMatch.of(id, distance.doubleValue(), values));
        }
        return VectorSearchResult.of(matches);
    }
}
