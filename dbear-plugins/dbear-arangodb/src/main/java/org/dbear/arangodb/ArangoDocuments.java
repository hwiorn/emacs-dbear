package org.dbear.arangodb;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.StringJoiner;
import java.util.regex.Pattern;

final class ArangoDocuments {
    static final ObjectMapper JSON = new ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Pattern KEY = Pattern.compile("[a-zA-Z0-9_@().+,=;$!*'%:-]{1,254}");

    private ArangoDocuments() {}

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("INVALID_RESPONSE", "Invalid ArangoDB response");
    }

    static String databaseName(String name) throws NoSqlException {
        if ("_system".equals(name) || (name != null && name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}"))) {
            return name;
        }
        throw invalid("Expected a traditional ArangoDB database name");
    }

    static ObjectNode bindings(String collection) throws NoSqlException {
        if (collection == null || !collection.matches("[a-zA-Z][a-zA-Z0-9_-]{0,255}")) {
            throw invalid("Expected a non-system ArangoDB collection name");
        }
        return JSON.createObjectNode().put("@collection", collection);
    }

    private static ObjectNode object(String json) throws NoSqlException {
        try {
            if (json != null && JSON.readTree(json) instanceof ObjectNode obj) return obj;
        } catch (JsonProcessingException e) {
            // Parsing errors can include the original document.
            throw invalid("Invalid JSON object");
        }
        throw invalid("Expected a JSON object");
    }

    private static ObjectNode optionalObject(String json) throws NoSqlException {
        return json == null || json.isBlank() ? JSON.createObjectNode() : object(json);
    }

    private static void fieldName(String name) throws NoSqlException {
        if (!name.matches("[a-zA-Z_][a-zA-Z0-9_-]*")) {
            throw invalid("Expected a plain top-level field name");
        }
    }

    static String key(String value) throws NoSqlException {
        if (value == null || !KEY.matcher(value).matches()) throw invalid("Invalid ArangoDB document key");
        return value;
    }

    static String documentKey(String collection, String id) throws NoSqlException {
        String prefix = collection + "/";
        return key(id != null && id.startsWith(prefix) ? id.substring(prefix.length()) : id);
    }

    static String returnedKey(JsonNode node) throws NoSqlException {
        if (!node.isTextual() || !KEY.matcher(node.textValue()).matches()) throw malformed();
        return node.textValue();
    }

    static ObjectNode document(String json) throws NoSqlException {
        var doc = object(json);
        if (doc.has("_id") || doc.has("_rev")) throw invalid("Use _key instead of _id or _rev when inserting");
        if (doc.has("_key")) key(doc.get("_key").textValue());
        return doc;
    }

    static ObjectNode patch(String json) throws NoSqlException {
        var patch = object(json);
        if (patch.has("$set")) {
            if (patch.size() != 1 || !(patch.get("$set") instanceof ObjectNode fields)) {
                throw invalid("Expected a single $set object");
            }
            patch = fields;
        }
        if (patch.isEmpty() || patch.has("_id") || patch.has("_key") || patch.has("_rev")) {
            throw invalid("Expected nonempty changes without ArangoDB identifiers");
        }
        for (var field : patch.properties()) fieldName(field.getKey());
        return patch;
    }

    static String projection(String json, ObjectNode vars) throws NoSqlException {
        var projection = optionalObject(json);
        if (projection.isEmpty()) return "doc";
        var fields = vars.putArray("fields").add("_key").add("_id");
        for (var field : projection.properties()) {
            var value = field.getValue();
            if (!(value.isInt() && value.intValue() == 1) && !value.booleanValue()) {
                throw invalid("Only inclusion projections are supported");
            }
            String name = field.getKey();
            fieldName(name);
            if (!name.equals("_key") && !name.equals("_id")) fields.add(name);
        }
        return "KEEP(doc, @fields)";
    }

    static String selection(String json, ObjectNode vars, boolean mutation) throws NoSqlException {
        var filter = optionalObject(json);
        if (filter.isEmpty()) {
            if (mutation) throw invalid("ArangoDB mutations require a nonempty filter");
            return "FOR doc IN @@collection";
        }
        if (filter.has("_key") && filter.has("_id")) throw invalid("Supply only one ArangoDB identifier");
        var terms = new StringJoiner(" AND ", "FOR doc IN @@collection FILTER ", "");
        int index = 0;
        for (var field : filter.properties()) {
            var name = field.getKey();
            var value = field.getValue();
            if (name.equals("_key") || name.equals("_id")) {
                String id = value.textValue();
                vars.put("key", name.equals("_key") ? key(id) : documentKey(vars.get("@collection").asText(), id));
                terms.add("doc._key == @key");
            } else {
                fieldName(name);
                if (!value.isValueNode() || value.isNull()) {
                    throw invalid("Only scalar non-null equality filters are supported");
                }
                vars.put("field" + index, name);
                vars.set("value" + index, value);
                terms.add("doc[@field" + index + "] == @value" + index);
                index++;
            }
        }
        return terms.toString();
    }
}
