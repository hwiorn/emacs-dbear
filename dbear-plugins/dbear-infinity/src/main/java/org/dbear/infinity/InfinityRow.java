package org.dbear.infinity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.VectorSearchResult.VectorMatch;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

import static org.dbear.infinity.InfinityConnection.*;

record InfinityRow(String id, float[] vector, JsonNode metadata) {
    static List<String> validateIds(List<String> ids) throws NoSqlException {
        if (ids == null || ids.isEmpty() || ids.size() > 100 || new HashSet<>(ids).size() != ids.size()) {
            throw invalid("Expected 1 to 100 distinct Infinity vector IDs");
        }
        for (String id : ids) {
            if (id == null || !id.matches("[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}")) {
                throw invalid("Invalid Infinity vector ID");
            }
        }
        return List.copyOf(ids);
    }

    static float[] vector(float[] input) throws NoSqlException {
        if (input == null || input.length == 0 || input.length > 16384) throw invalid("Invalid vector length");
        float[] copy = input.clone();
        for (float value : copy) {
            if (!Float.isFinite(value)) throw invalid("Infinity requires finite vector components");
        }
        return copy;
    }

    static InfinityRow create(String id, float[] data, Map<String, Object> metadata) throws NoSqlException {
        try {
            JsonNode values = metadata == null ? JSON.createObjectNode() : JSON.valueToTree(metadata);
            if (!values.isObject() || values.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 8192) {
                throw invalid("Infinity metadata must be an object no larger than 8 KiB");
            }
            return new InfinityRow(id, vector(data), values);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid Infinity metadata");
        }
    }

    ObjectNode fields(InfinityTable table) throws NoSqlException {
        table.check(vector);
        var result = JSON.createObjectNode().put("dbear_meta", metadata.toString());
        result.set(table.vectorField(), JSON.valueToTree(vector));
        return result;
    }

    static String filter(List<String> ids) {
        // Only validateIds output reaches this expression; user-supplied filter text is never accepted.
        var predicate = new StringJoiner(" OR ");
        for (String id : ids) predicate.add("dbear_id = '" + id + "'");
        return predicate.toString();
    }

    static ObjectNode query(InfinityTable table) {
        var query = JSON.createObjectNode();
        query.putArray("output").add("dbear_id").add("dbear_meta").add(table.vectorField());
        return query;
    }

    static List<ObjectNode> read(InfinityConnection conn, InfinityTable table, ObjectNode query, int limit)
            throws NoSqlException {
        var response = conn.request("GET", table.path() + "/docs", query);
        if (!response.has("output")) return List.of();
        var output = response.get("output");
        if (!output.isArray() || output.size() > limit) throw malformed();
        var rows = new ArrayList<ObjectNode>();
        for (var row : output) {
            if (row instanceof ObjectNode object) {
                rows.add(object);
            } else if (row.isArray()) {
                // Infinity v0.7.5 emits an array of single-cell objects for each result.
                var fields = JSON.createObjectNode();
                for (var cell : row) {
                    if (!cell.isObject() || cell.size() != 1) throw malformed();
                    var field = cell.properties().iterator().next();
                    if (fields.has(field.getKey())) throw malformed();
                    fields.set(field.getKey(), field.getValue());
                }
                rows.add(fields);
            } else {
                throw malformed();
            }
        }
        return rows;
    }

    static InfinityRow decode(InfinityTable table, ObjectNode data) throws NoSqlException {
        try {
            String id = data.path("dbear_id").textValue();
            JsonNode meta = data.path("dbear_meta");
            if (meta.isTextual()) meta = JSON.readTree(meta.textValue());
            JsonNode values = data.path(table.vectorField());
            if (values.isTextual()) values = JSON.readTree(values.textValue());
            if (id == null || id.isBlank() || !meta.isObject() || !values.isArray()
                    || values.size() != table.dimension()) throw malformed();
            float[] vector = new float[values.size()];
            for (int i = 0; i < values.size(); i++) {
                var value = values.get(i);
                if (!value.isNumber() || !Float.isFinite(value.floatValue())) throw malformed();
                vector[i] = value.floatValue();
            }
            return new InfinityRow(id, vector, meta);
        } catch (JsonProcessingException e) {
            throw malformed();
        }
    }

    VectorMatch match(InfinityTable table, ObjectNode row) throws NoSqlException {
        String scoreName = table.scoreField().substring(1);
        for (var entry : row.properties()) {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            if (key.equals(scoreName) || key.equals("_" + scoreName) || key.equals(scoreName + "()")) {
                double score = entry.getValue().asDouble(Double.NaN);
                if (!Double.isFinite(score)) throw malformed();
                var map = JSON.convertValue(metadata, new TypeReference<Map<String, Object>>() {});
                return VectorMatch.of(id, score, vector, map);
            }
        }
        throw malformed();
    }

    boolean sameValues(InfinityRow other) {
        if (other == null || !metadata.equals(other.metadata)) return false;
        for (int i = 0; i < vector.length; i++) {
            if (Math.abs(vector[i] - other.vector[i]) > 1e-6 * Math.max(1, Math.abs(vector[i]))) return false;
        }
        return true;
    }
}
