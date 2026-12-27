package org.dbear.vearch;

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

import static org.dbear.vearch.VearchConnection.JSON;
import static org.dbear.vearch.VearchConnection.invalidResponse;

@Extension
public final class VearchProvider implements VectorProvider {
    static final int PORT = 9001;
    private static final String METADATA = "dbear_metadata";

    @Override public String getDriverId() { return "vearch"; }
    @Override public String getDriverName() { return "Vearch"; }
    @Override public int getDefaultPort() { return PORT; }
    @Override public String getUrlTemplate() { return "http://{host}:{port}"; }
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        return new VearchConnection(url, user, password, properties);
    }

    private static VearchConnection client(NoSqlConnection connection) throws NoSqlException {
        if (connection instanceof VearchConnection client) return client;
        throw new NoSqlException("INVALID_CONNECTION", "Expected a Vearch connection");
    }

    private static void validateName(String name) throws NoSqlException {
        if (!VearchConnection.validName(name)) throw new NoSqlException("INVALID_NAME", "Invalid Vearch space name");
    }

    private record Space(VectorCollectionInfo info, String vectorField, boolean hasMetadata) {
        void checkVector(int dimension) throws NoSqlException {
            if (vectorField == null) throw new NoSqlException("UNSUPPORTED", "Expected one vector field in Vearch space");
            if (info.dimension() != dimension) throw new NoSqlException("INVALID_VECTOR", "Vearch dimension mismatch");
        }
    }

    private static Space parse(VearchConnection client, JsonNode row) throws NoSqlException {
        String name = row.path("space_name").asText(row.path("name").textValue());
        if (!VearchConnection.validName(name) || !client.database.equals(row.path("db_name").asText(client.database))) {
            throw invalidResponse("space or database name");
        }
        JsonNode fields = row.path("schema").has("fields") ? row.at("/schema/fields") : row.path("fields");
        JsonNode vector = null;
        boolean metadata = false;
        int vectorCount = 0;
        for (JsonNode field : fields) {
            String type = field.path("type").asText();
            if ("vector".equals(type)) {
                vector = field;
                vectorCount++;
            }
            if ("string".equals(type) && METADATA.equals(field.path("name").textValue())) metadata = true;
        }
        long count = row.path("doc_num").asLong(-1);
        if (vectorCount != 1) {
            return new Space(VectorCollectionInfo.of(name, 0, "unknown", count, null), null, metadata);
        }
        String field = vector.path("name").textValue();
        int dimension = vector.path("dimension").asInt();
        if (field == null || field.isBlank() || field.startsWith("_") || dimension < 1) {
            throw invalidResponse("vector field");
        }
        JsonNode index = vector.has("index") ? vector.get("index") : row.at("/schema/index");
        String metric = switch (index.at("/params/metric_type").asText()) {
            case "L2" -> "L2";
            case "InnerProduct" -> "INNER_PRODUCT";
            default -> "unknown";
        };
        return new Space(VectorCollectionInfo.of(name, dimension, metric, count, index.path("type").textValue()),
                field, metadata);
    }

    private static Space resolve(VearchConnection client, String name) throws NoSqlException {
        validateName(name);
        Space space = parse(client, client.get(client.spaces + "/" + name));
        if (!name.equals(space.info.name())) throw invalidResponse("space name mismatch");
        return space;
    }

    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection connection) throws NoSqlException {
        var client = client(connection);
        var collections = new ArrayList<VectorCollectionInfo>();
        for (JsonNode row : client.listSpaces()) collections.add(parse(client, row).info);
        return collections;
    }

    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection connection, String name) throws NoSqlException {
        return resolve(client(connection), name).info;
    }

    @Override
    public void createCollection(NoSqlConnection connection, String name, int dimension, MetricType metric)
            throws NoSqlException {
        validateName(name);
        if (dimension <= 0) throw new NoSqlException("INVALID_VECTOR", "Dimension must be positive");
        String distance = switch (metric) {
            case L2 -> "L2";
            case INNER_PRODUCT -> "InnerProduct";
            case null, default -> throw new NoSqlException("UNSUPPORTED_METRIC", "Vearch supports L2 and INNER_PRODUCT");
        };
        var client = client(connection);
        var index = Map.of("name", "gamma", "type", "FLAT", "params", Map.of("metric_type", distance));
        var fields = List.of(Map.of("name", METADATA, "type", "string"),
                Map.of("name", "embedding", "type", "vector", "dimension", dimension, "index", index));
        client.post(client.spaces, Map.of("name", name, "partition_num", 1, "replica_num", 1, "fields", fields));
    }

    @Override
    public void dropCollection(NoSqlConnection connection, String name) throws NoSqlException {
        validateName(name);
        var client = client(connection);
        client.delete(client.spaces + "/" + name);
    }

    private static void validateIds(List<String> ids) throws NoSqlException {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(id -> id == null || id.isBlank())
                || new HashSet<>(ids).size() != ids.size()) {
            throw new NoSqlException("INVALID_BATCH", "Vearch requires unique non-empty IDs");
        }
    }

    private static void validateVector(float[] vector) throws NoSqlException {
        if (vector == null || vector.length == 0) throw new NoSqlException("INVALID_VECTOR", "Empty Vearch vector");
        for (float value : vector) {
            if (!Float.isFinite(value)) throw new NoSqlException("INVALID_VECTOR", "Non-finite Vearch vector");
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
        write(client(connection), name, ids, vectors, metadata, false);
    }

    @Override
    public void upsert(NoSqlConnection connection, String name, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        write(client(connection), name, Collections.singletonList(id), Collections.singletonList(vector),
                Collections.singletonList(metadata), true);
    }

    private static void write(VearchConnection client, String name, List<String> ids, List<float[]> vectors,
                              List<Map<String, Object>> metadata, boolean replace) throws NoSqlException {
        validateIds(ids);
        if (vectors == null || vectors.size() != ids.size() || (metadata != null && metadata.size() != ids.size())) {
            throw new NoSqlException("INVALID_BATCH", "Vearch ID, vector and metadata counts must match");
        }
        for (float[] vector : vectors) validateVector(vector);
        Space space = resolve(client, name);
        var documents = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < ids.size(); i++) {
            float[] vector = vectors.get(i);
            space.checkVector(vector.length);
            var doc = new HashMap<String, Object>();
            doc.put("_id", ids.get(i));
            doc.put(space.vectorField, vector);
            Map<String, Object> values = metadata == null ? null : metadata.get(i);
            if (values != null && !values.isEmpty() && !space.hasMetadata) {
                throw new NoSqlException("UNSUPPORTED", "Vearch space lacks a dbear_metadata string field");
            }
            if (space.hasMetadata) {
                try {
                    doc.put(METADATA, values == null ? "{}" : JSON.writeValueAsString(values));
                } catch (JsonProcessingException e) {
                    throw new NoSqlException("INVALID_METADATA", "Invalid Vearch metadata JSON");
                }
            }
            documents.add(doc);
        }
        // Vearch only provides upsert. Preflight IDs before a create-only request; this is not atomic.
        if (!replace) {
            JsonNode existing = client.post("/document/query", Map.of("db_name", client.database,
                    "space_name", name, "document_ids", ids));
            if (existing.path("total").asLong(-1) < 0) throw invalidResponse("query count");
            if (existing.path("total").asLong() != 0 || !existing.path("documents").isEmpty()) {
                throw new NoSqlException("CONFLICT", "Vearch document ID already exists");
            }
        }
        JsonNode result = client.post("/document/upsert", Map.of("db_name", client.database,
                "space_name", name, "documents", documents));
        checkWrite(result, ids);
    }

    private static void checkWrite(JsonNode result, List<String> ids) throws NoSqlException {
        var remaining = new HashSet<>(ids);
        JsonNode written = result.path("document_ids");
        if (result.path("total").asLong(-1) != ids.size() || !written.isArray() || written.size() != ids.size()) {
            throw new NoSqlException("WRITE_FAILED", "Vearch did not confirm all requested documents");
        }
        for (JsonNode item : written) {
            String id = item.isTextual() ? item.textValue() : item.path("_id").textValue();
            if (!remaining.remove(id) || (item.has("status") && item.path("status").asInt() != 200)) {
                throw new NoSqlException("WRITE_FAILED", "Vearch returned an unsuccessful or unexpected document ID");
            }
        }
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
        JsonNode result = client.post("/document/delete", Map.of("db_name", client.database,
                "space_name", name, "document_ids", ids));
        checkWrite(result, ids);
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK)
            throws NoSqlException {
        return search(connection, name, vector, topK, null);
    }

    @Override
    public VectorSearchResult search(NoSqlConnection connection, String name, float[] vector, int topK, String filter)
            throws NoSqlException {
        if (filter != null && !filter.isBlank()) throw new NoSqlException("UNSUPPORTED", "Vearch filters are not supported");
        validateVector(vector);
        if (topK < 1) throw new NoSqlException("INVALID_LIMIT", "Vearch topK must be positive");
        var client = client(connection);
        Space space = resolve(client, name);
        space.checkVector(vector.length);
        JsonNode batches = client.post("/document/search", Map.of("db_name", client.database, "space_name", name,
                "vectors", List.of(Map.of("field", space.vectorField, "feature", vector)), "limit", topK))
                .path("documents");
        if (!batches.isArray() || batches.size() != 1 || !batches.get(0).isArray()) throw invalidResponse("search batch");
        var matches = new ArrayList<VectorSearchResult.VectorMatch>();
        for (JsonNode hit : batches.get(0)) {
            String id = hit.path("_id").textValue();
            JsonNode score = hit.path("_score");
            if (id == null || id.isBlank() || !score.isNumber() || !Double.isFinite(score.doubleValue())) {
                throw invalidResponse("document ID or score");
            }
            Map<String, Object> metadata;
            if (space.hasMetadata) {
                try {
                    JsonNode value = JSON.readTree(hit.path(METADATA).asText("{}"));
                    if (!value.isObject()) throw invalidResponse("metadata object");
                    metadata = JSON.convertValue(value, new TypeReference<>() {});
                } catch (JsonProcessingException e) {
                    throw invalidResponse("metadata JSON");
                }
            } else {
                metadata = JSON.convertValue(hit, new TypeReference<>() {});
                metadata.remove("_id");
                metadata.remove("_score");
                metadata.remove(space.vectorField);
            }
            matches.add(VectorSearchResult.VectorMatch.of(id, score.doubleValue(), metadata));
        }
        return VectorSearchResult.of(matches);
    }
}
