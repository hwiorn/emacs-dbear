package org.dbear.httpsearch;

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
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_-]+");

    private SearchDocuments() {}

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected search server response");
    }

    static void database(String database) throws NoSqlException {
        if (database != null && !database.isBlank() && !database.equals("default")) {
            throw invalid("The only search database is default");
        }
    }

    static String segment(String value) throws NoSqlException {
        if (value == null || !SEGMENT.matcher(value).matches()) {
            throw invalid("Expected a simple collection name or document ID");
        }
        return value;
    }

    static long count(JsonNode node) throws NoSqlException {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) throw malformed();
        return node.longValue();
    }

    static ObjectNode object(String json) throws NoSqlException {
        try {
            if (json != null && JSON.readTree(json) instanceof ObjectNode object) return object;
        } catch (JsonProcessingException e) {
            throw invalid("Malformed JSON");
        }
        throw invalid("Expected a JSON object");
    }

    static boolean empty(String json) throws NoSqlException {
        return json == null || json.isBlank() || object(json).isEmpty();
    }

    static String filterId(String filterJson) throws NoSqlException {
        ObjectNode filter = object(filterJson);
        if (filter.size() != 1) throw invalid("Expected an exact id or _id filter");
        return id(filter);
    }

    static String id(ObjectNode doc) throws NoSqlException {
        if (doc.has("id") == doc.has("_id")) throw invalid("Specify exactly one id or _id");
        JsonNode id = doc.has("id") ? doc.get("id") : doc.get("_id");
        if (!(id.isTextual() || id.isIntegralNumber())) throw invalid("Expected a string or integer id");
        return segment(id.asText());
    }

    static ObjectNode patch(String json) throws NoSqlException {
        var patch = object(json);
        if (patch.has("$set")) {
            if (patch.size() != 1 || !(patch.get("$set") instanceof ObjectNode values)) {
                throw invalid("Expected a single $set object");
            }
            patch = values;
        }
        if (patch.isEmpty() || patch.has("id") || patch.has("_id")) {
            throw invalid("Expected nonempty fields without document IDs");
        }
        for (var field : patch.properties()) {
            if (field.getKey().isBlank() || field.getKey().startsWith("$") || field.getKey().contains(".")) {
                throw invalid("Only direct field assignments are supported");
            }
        }
        return patch;
    }

    static Document document(JsonNode row, String requestedId) throws NoSqlException {
        JsonNode id = row.path("id");
        if (!(id.isTextual() || id.isIntegralNumber()) || id.asText().isBlank()
                || (requestedId != null && !requestedId.equals(id.asText()))) throw malformed();
        return Document.of(id.asText(), row.toString());
    }
}
