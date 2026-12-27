package org.dbear.documentsearch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.Document;

import java.util.regex.Pattern;

final class SearchDocuments {
    static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .build();
    private static final Pattern INDEX = Pattern.compile("[a-z0-9][a-z0-9_.-]{0,254}");
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9_.~-]{0,511}");
    private static final Pattern FIELD = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]*");

    private SearchDocuments() {}

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected document search response");
    }

    static NoSqlException unsupported(String message) {
        return new NoSqlException("UNSUPPORTED", message);
    }

    static void database(String name) throws NoSqlException {
        if (name != null && !name.isEmpty() && !"default".equals(name)) {
            throw invalid("Only the default database is supported");
        }
    }

    static boolean supportedIndex(String index) {
        return index != null && INDEX.matcher(index).matches();
    }

    static String indexPath(String index) throws NoSqlException {
        if (!supportedIndex(index)) throw invalid("Expected a single non-system index name");
        return "/" + index;
    }

    static String key(String id) throws NoSqlException {
        if (id == null || !ID.matcher(id).matches()) throw invalid("A single simple string _id is required");
        return id;
    }

    static ObjectNode object(String json) throws NoSqlException {
        try {
            if (json != null && JSON.readTree(json) instanceof ObjectNode value) return value;
        } catch (JsonProcessingException e) {
            throw invalid("Malformed JSON object");
        }
        throw invalid("Expected a JSON object");
    }

    private static ObjectNode optional(String json) throws NoSqlException {
        return json == null || json.isBlank() ? JSON.createObjectNode() : object(json);
    }

    private static void field(String name) throws NoSqlException {
        if (!FIELD.matcher(name).matches()) throw invalid("Expected a simple, non-reserved field name");
    }

    static ObjectNode filter(String json) throws NoSqlException {
        var filter = optional(json);
        for (var entry : filter.properties()) {
            if (entry.getKey().equals("_id")) {
                key(entry.getValue().textValue());
            } else {
                field(entry.getKey());
                if (!entry.getValue().isValueNode() || entry.getValue().isNull()) {
                    throw invalid("Only scalar equality filters are supported");
                }
            }
        }
        return filter;
    }

    static ObjectNode projection(String json) throws NoSqlException {
        var fields = optional(json);
        for (var entry : fields.properties()) {
            if (!entry.getKey().equals("_id")) field(entry.getKey());
            var value = entry.getValue();
            if (!(value.isInt() && value.intValue() == 1 || value.booleanValue())) {
                throw invalid("Only inclusion projections are supported");
            }
        }
        return fields;
    }

    static ObjectNode patch(String json) throws NoSqlException {
        var patch = object(json);
        if (patch.has("$set")) {
            if (patch.size() != 1 || !(patch.get("$set") instanceof ObjectNode values)) {
                throw invalid("Expected only a $set object");
            }
            patch = values;
        }
        if (patch.isEmpty()) throw invalid("Expected a non-empty document patch");
        for (var entry : patch.properties()) field(entry.getKey());
        return patch;
    }

    static void checkIdentity(JsonNode row, String index, String id) throws NoSqlException {
        if (!index.equals(row.path("_index").textValue()) || !id.equals(row.path("_id").textValue())) {
            throw malformed();
        }
    }

    static ObjectNode source(JsonNode row) throws NoSqlException {
        if (!(row.path("_source") instanceof ObjectNode source) || source.has("_id")) throw malformed();
        return source;
    }

    static boolean matches(ObjectNode source, ObjectNode filter) {
        for (var entry : filter.properties()) {
            if (entry.getKey().equals("_id")) continue;
            var actual = source.path(entry.getKey());
            var expected = entry.getValue();
            if (actual.isNumber() && expected.isNumber()) {
                if (actual.decimalValue().compareTo(expected.decimalValue()) != 0) return false;
            } else if (!actual.equals(expected)) return false;
        }
        return true;
    }

    static Document document(JsonNode row, ObjectNode fields) throws NoSqlException {
        String id = row.path("_id").textValue();
        if (id == null || id.isEmpty()) throw malformed();
        var result = JSON.createObjectNode().put("_id", id);
        for (var entry : source(row).properties()) {
            if (fields.isEmpty() || fields.has(entry.getKey())) result.set(entry.getKey(), entry.getValue());
        }
        return Document.of(id, result.toString());
    }

    static long count(JsonNode node) throws NoSqlException {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) throw malformed();
        return node.longValue();
    }
}
