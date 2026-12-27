package org.dbear.vespa;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;

import static java.nio.charset.StandardCharsets.UTF_8;

final class VespaDocuments {
    static final int MAX_BYTES = 1_048_576;
    static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).build()).build())
        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private VespaDocuments() {}

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("INVALID_RESPONSE", "Unexpected Vespa document response");
    }

    static NoSqlException unsupported() {
        return new NoSqlException("UNSUPPORTED", "Vespa supports single documents by exact _id only");
    }

    static ObjectNode object(String json) throws NoSqlException {
        if (json == null || json.length() > MAX_BYTES || json.getBytes(UTF_8).length > MAX_BYTES) {
            throw invalid("A JSON object of at most 1 MiB is required");
        }
        try {
            if (JSON.readTree(json) instanceof ObjectNode node) return node;
        } catch (IOException e) {
            throw invalid("Invalid Vespa JSON object");
        }
        throw invalid("Expected a JSON object");
    }

    static String exactId(String filter) throws NoSqlException {
        ObjectNode node = object(filter);
        if (node.size() != 1 || !node.has("_id")) throw unsupported();
        return node.get("_id").textValue();
    }

    static ObjectNode fields(ObjectNode node) throws NoSqlException {
        if (node.isEmpty()) throw invalid("At least one Vespa field is required");
        for (var it = node.fields(); it.hasNext();) {
            var entry = it.next();
            if (!entry.getKey().matches("[a-zA-Z_][a-zA-Z0-9_]{0,127}") || "_id".equals(entry.getKey())
                    || entry.getValue().isNull()) {
                throw invalid("Only non-null values for top-level Vespa fields are supported");
            }
        }
        return node;
    }

    static ObjectNode patch(String json) throws NoSqlException {
        var update = object(json);
        if (update.size() != 1 || !(update.get("$set") instanceof ObjectNode set)) {
            throw invalid("Expected a single $set object");
        }
        return fields(set);
    }

    static boolean matches(ObjectNode actual, ObjectNode expected) {
        if (actual == null) return false;
        for (var it = expected.fields(); it.hasNext();) {
            var entry = it.next();
            if (!entry.getValue().equals(actual.get(entry.getKey()))) return false;
        }
        return true;
    }

    record Key(String namespace, String type, String id) {
        String path() { return "/document/v1/" + namespace + "/" + type + "/docid/" + id; }
        String fullId() { return "id:" + namespace + ":" + type + "::" + id; }

        void check(JsonNode response) throws NoSqlException {
            if (!fullId().equals(response.path("id").textValue())
                    || (response.has("pathId") && !path().equals(response.get("pathId").textValue()))) {
                throw malformed();
            }
        }
    }
}
