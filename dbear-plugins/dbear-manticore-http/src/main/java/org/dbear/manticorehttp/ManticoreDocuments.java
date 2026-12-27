package org.dbear.manticorehttp;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;

import static java.nio.charset.StandardCharsets.UTF_8;

final class ManticoreDocuments {
    static final int MAX_BYTES = 1_048_576;
    static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).build()).build())
        .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private ManticoreDocuments() {}

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("INVALID_RESPONSE", "Unexpected Manticore document response");
    }

    static NoSqlException unsupported() {
        return new NoSqlException("UNSUPPORTED", "Manticore supports single documents by exact _id only");
    }

    static ObjectNode object(String json) throws NoSqlException {
        if (json == null || json.length() > MAX_BYTES || json.getBytes(UTF_8).length > MAX_BYTES) {
            throw invalid("A JSON object of at most 1 MiB is required");
        }
        try {
            if (JSON.readTree(json) instanceof ObjectNode node) return node;
        } catch (IOException e) {
            throw invalid("Invalid Manticore JSON object");
        }
        throw invalid("Expected a JSON object");
    }

    static long positiveId(JsonNode node) throws NoSqlException {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() <= 0) {
            throw invalid("A positive numeric _id fitting in a signed long is required");
        }
        return node.longValue();
    }

    static long exactId(String json) throws NoSqlException {
        var filter = object(json);
        if (filter.size() != 1 || !filter.has("_id")) throw unsupported();
        return positiveId(filter.path("_id"));
    }

    static ObjectNode fields(ObjectNode values, boolean updating) throws NoSqlException {
        if (values.isEmpty()) throw invalid("At least one attribute is required");
        for (var it = values.fields(); it.hasNext();) {
            var field = it.next();
            if (!field.getKey().matches("[a-z][a-z0-9_]{0,127}") || field.getKey().equals("id")) {
                throw invalid("Invalid or reserved Manticore attribute");
            }
            var value = field.getValue();
            if (!(value.isIntegralNumber() && value.canConvertToLong()) && (updating || !value.isTextual())) {
                throw invalid("Manticore supports integer attributes, plus text fields on insert");
            }
        }
        return values;
    }

    static ObjectNode patch(String json) throws NoSqlException {
        var update = object(json);
        if (update.size() != 1 || !(update.get("$set") instanceof ObjectNode set)) {
            throw invalid("Expected a single $set object");
        }
        return fields(set, true);
    }

    static boolean matches(ObjectNode actual, ObjectNode expected) {
        if (actual == null) return false;
        for (var it = expected.fields(); it.hasNext();) {
            var entry = it.next();
            if (!entry.getValue().equals(actual.get(entry.getKey()))) return false;
        }
        return true;
    }

    record Key(String table, long id) {
        ObjectNode read(ManticoreConnection conn) throws NoSqlException {
            // A full page can report total_relation=gte. Leave room to detect a second hit.
            var query = JSON.createObjectNode().put("table", table).put("limit", 2);
            query.putObject("query").putObject("equals").put("id", id);
            var hits = conn.request("/search", query).path("hits");
            var rows = hits.path("hits");
            var total = hits.path("total");
            if (!total.isIntegralNumber() || !total.canConvertToInt() || !rows.isArray()
                    || rows.size() != total.intValue() || rows.size() > 1
                    || !"eq".equals(hits.path("total_relation").asText("eq"))) {
                throw malformed();
            }
            if (rows.isEmpty()) return null;
            var row = rows.get(0);
            if (!Long.toString(id).equals(row.path("_id").asText()) ||
                    !(row.get("_source") instanceof ObjectNode source) || source.has("_id")) {
                throw malformed();
            }
            return source;
        }

        void mutate(ManticoreConnection conn, String path, String action, ObjectNode fields)
                throws NoSqlException {
            var request = JSON.createObjectNode().put("table", table).put("id", id);
            if (fields != null) request.set("doc", fields);
            var ack = conn.request(path, request);
            String ackTable = ack.path("table").asText(ack.path("_index").asText());
            String ackId = ack.path("id").asText(ack.path("_id").asText());
            if (!table.equals(ackTable) || !Long.toString(id).equals(ackId)
                    || !action.equals(ack.path("result").textValue())
                    || (ack.has("found") && !ack.path("found").asBoolean())
                    || (ack.has("created") && ack.path("created").asBoolean() != action.equals("created"))) {
                throw malformed();
            }
            var after = read(conn);
            if (fields == null ? after != null : !matches(after, fields)) {
                throw new NoSqlException("WRITE_UNVERIFIED", "Manticore read-back did not confirm the write");
            }
        }
    }
}
