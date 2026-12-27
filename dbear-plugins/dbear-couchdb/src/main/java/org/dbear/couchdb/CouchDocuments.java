package org.dbear.couchdb;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.UUID;
import java.util.regex.Pattern;

final class CouchDocuments {
    static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .build();
    static final String COLLECTION = "documents";
    static final int MAX_WRITES = 100;
    private static final Pattern DATABASE = Pattern.compile("[a-z][a-z0-9_$()+/-]*");
    private static final Pattern FIELD = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");

    private CouchDocuments() {}

    static NoSqlException invalid(String reason) {
        return new NoSqlException("INVALID_ARGUMENT", reason);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected CouchDB response");
    }

    static String databaseName(String database) throws NoSqlException {
        if (database == null || !DATABASE.matcher(database).matches()) {
            throw invalid("Expected a non-system CouchDB database name");
        }
        return database;
    }

    private static ObjectNode object(String json) throws NoSqlException {
        try {
            if (json != null && JSON.readTree(json) instanceof ObjectNode node) return node;
        } catch (JsonProcessingException e) {
            throw invalid("Invalid JSON document");
        }
        throw invalid("Expected a JSON object");
    }

    private static ObjectNode optionalObject(String json) throws NoSqlException {
        return json == null || json.isBlank() ? JSON.createObjectNode() : object(json);
    }

    private static void field(String name) throws NoSqlException {
        if (!FIELD.matcher(name).matches()) throw invalid("Expected a simple, non-reserved field name");
    }

    private static void documentId(JsonNode id) throws NoSqlException {
        if (!id.isTextual() || id.textValue().isBlank() || id.textValue().startsWith("_")) {
            throw invalid("Expected a non-system CouchDB document ID");
        }
    }

    static ObjectNode document(String json) throws NoSqlException {
        ObjectNode doc = object(json);
        if (!doc.has("_id")) doc.put("_id", UUID.randomUUID().toString());
        documentId(doc.get("_id"));
        for (var entry : doc.properties()) {
            if (!entry.getKey().equals("_id")) field(entry.getKey());
        }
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
        if (patch.isEmpty()) throw invalid("Expected an update with at least one field");
        for (var entry : patch.properties()) field(entry.getKey());
        return patch;
    }

    static ObjectNode selector(String json, boolean mutation) throws NoSqlException {
        ObjectNode filter = optionalObject(json);
        if (mutation && filter.isEmpty()) throw invalid("CouchDB writes require a nonempty filter");
        for (var entry : filter.properties()) {
            JsonNode value = entry.getValue();
            if (!value.isValueNode() || value.isNull()) throw invalid("Expected non-null scalar equality");
            switch (entry.getKey()) {
                case "_id" -> documentId(value);
                case "_rev" -> {
                    if (!filter.has("_id") || !value.isTextual() || value.textValue().isBlank()) {
                        throw invalid("Expected an _id and a nonempty _rev");
                    }
                }
                default -> field(entry.getKey());
            }
        }
        return filter;
    }

    static void project(ObjectNode query, String json) throws NoSqlException {
        ObjectNode projection = optionalObject(json);
        if (projection.isEmpty()) return;
        var fields = query.putArray("fields").add("_id").add("_rev");
        for (var entry : projection.properties()) {
            JsonNode value = entry.getValue();
            if (!(value.isInt() && value.intValue() == 1) && !value.booleanValue()) {
                throw invalid("Only inclusion projections are supported");
            }
            String key = entry.getKey();
            if (!key.equals("_id") && !key.equals("_rev")) {
                field(key);
                fields.add(key);
            }
        }
    }

    static void checkMatch(ObjectNode doc, ObjectNode filter, JsonNode expectedRevision)
            throws NoSqlException {
        documentId(doc.path("_id"));
        if (!doc.path("_rev").isTextual() || doc.path("_rev").textValue().isBlank()) throw malformed();
        if (expectedRevision != null && !expectedRevision.equals(doc.get("_rev"))) {
            throw new NoSqlException("CONFLICT", "CouchDB revision changed; refresh before editing");
        }
        // Refuse a write if the server returned a document outside the requested scope.
        for (var entry : filter.properties()) {
            JsonNode actual = doc.path(entry.getKey());
            JsonNode expected = entry.getValue();
            if (expected.isNumber() && actual.isNumber()) {
                if (actual.decimalValue().compareTo(expected.decimalValue()) != 0) throw malformed();
            } else if (!expected.equals(actual)) {
                throw malformed();
            }
        }
    }
}
