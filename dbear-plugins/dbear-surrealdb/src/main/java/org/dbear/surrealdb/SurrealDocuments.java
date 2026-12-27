package org.dbear.surrealdb;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.StringJoiner;
import java.util.regex.Pattern;

final class SurrealDocuments {
    static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .build();
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private SurrealDocuments() {}

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected SurrealDB response");
    }

    static String identifier(String name) throws NoSqlException {
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw invalid("Expected a simple SurrealDB identifier");
        }
        return name;
    }

    static String quoted(String name) throws NoSqlException {
        return "`" + identifier(name) + "`";
    }

    private static ObjectNode object(String json) throws NoSqlException {
        try {
            if (json != null && JSON.readTree(json) instanceof ObjectNode value) return value;
        } catch (JsonProcessingException e) {
            throw invalid("Invalid JSON document");
        }
        throw invalid("Expected a JSON object");
    }

    private static ObjectNode optionalObject(String json) throws NoSqlException {
        return json == null || json.isBlank() ? JSON.createObjectNode() : object(json);
    }

    private static JsonNode recordKey(String table, JsonNode value) throws NoSqlException {
        if (value.isIntegralNumber() && value.canConvertToLong()) return value;
        if (!value.isTextual()) throw invalid("Expected a string or integer record key");
        String key = value.textValue();
        if (key.startsWith(table + ":")) {
            key = key.substring(table.length() + 1);
            // people:10 is a numeric key, while people:`10` is a string key.
            if (key.matches("-?(0|[1-9][0-9]*)")) {
                try {
                    return LongNode.valueOf(Long.parseLong(key));
                } catch (NumberFormatException e) {
                    throw invalid("Record number out of range");
                }
            }
            if (key.length() > 2 && key.startsWith("`") && key.endsWith("`")) {
                key = key.substring(1, key.length() - 1);
            }
        }
        if (!key.matches("[A-Za-z0-9_-]+")) throw invalid("Unsupported or cross-table record key");
        return TextNode.valueOf(key);
    }

    private static void checkId(ObjectNode object) throws NoSqlException {
        if (object.has("id") && object.has("_id")) throw invalid("Ambiguous record id and _id");
    }

    static ObjectNode document(String table, String json) throws NoSqlException {
        ObjectNode doc = object(json);
        checkId(doc);
        if (doc.has("_id")) doc.set("id", doc.remove("_id"));
        if (doc.has("id")) doc.set("id", recordKey(table, doc.get("id")));
        return doc;
    }

    static ObjectNode patch(String json) throws NoSqlException {
        ObjectNode patch = object(json);
        if (patch.has("$set")) {
            if (patch.size() != 1 || !(patch.get("$set") instanceof ObjectNode fields)) {
                throw invalid("Expected a single $set object");
            }
            patch = fields;
        }
        if (patch.isEmpty() || patch.has("id") || patch.has("_id")) {
            throw invalid("Expected nonempty updates without record keys");
        }
        for (var field : patch.properties()) identifier(field.getKey());
        return patch;
    }

    static String projection(String json) throws NoSqlException {
        ObjectNode fields = optionalObject(json);
        if (fields.isEmpty()) return "*";
        StringJoiner names = new StringJoiner(", ").add("id");
        for (var field : fields.properties()) {
            JsonNode include = field.getValue();
            if (!(include.isInt() && include.intValue() == 1) && !include.booleanValue()) {
                throw invalid("Only inclusion projections are supported");
            }
            String key = field.getKey();
            if (!key.equals("id") && !key.equals("_id")) names.add(quoted(key));
        }
        return names.toString();
    }

    static String where(String table, String json, ObjectNode variables, boolean mutation) throws NoSqlException {
        ObjectNode filter = optionalObject(json);
        if (filter.isEmpty()) {
            if (mutation) throw invalid("SurrealDB mutations require a nonempty filter");
            return "";
        }
        checkId(filter);
        StringJoiner conditions = new StringJoiner(" AND ", " WHERE ", "");
        int index = 0;
        for (var entry : filter.properties()) {
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            String parameter = "v" + index++;
            if (key.equals("_id") || key.equals("id")) {
                variables.put("table", table);
                variables.set(parameter, recordKey(table, value));
                conditions.add("id = type::record($table, $" + parameter + ")");
            } else {
                if (!value.isValueNode() || value.isNull()) {
                    throw invalid("Only equality filters with scalar non-null values are supported");
                }
                variables.set(parameter, value);
                conditions.add(quoted(key) + " = $" + parameter);
            }
        }
        return conditions.toString();
    }
}
