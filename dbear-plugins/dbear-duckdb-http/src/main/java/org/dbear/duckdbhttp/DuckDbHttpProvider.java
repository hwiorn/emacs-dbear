package org.dbear.duckdbhttp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.duckdbhttp.DuckDbCatalog.*;
import static org.dbear.duckdbhttp.DuckDbHttpConnection.*;

@Extension
public final class DuckDbHttpProvider implements DocumentProvider {
    @Override
    public String getDriverId() { return DRIVER; }

    @Override
    public String getDriverName() { return "DuckDB (Neb HTTPS)"; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 443; }

    @Override
    public String getUrlTemplate() { return "https://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        if (properties != null) database(properties.get("database"));
        var conn = new DuckDbHttpConnection(url, password);
        try {
            conn.ping();
            return conn;
        } catch (NoSqlException e) {
            conn.close();
            throw e;
        }
    }

    private static DuckDbHttpConnection connection(NoSqlConnection conn, String schema) throws NoSqlException {
        if (!(conn instanceof DuckDbHttpConnection duck)) throw invalid("Expected a Neb DuckDB connection");
        duck.requireOpen();
        database(schema);
        return duck;
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        connection(conn, null);
        return List.of("main");
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        return tables(connection(conn, database), null).keySet().stream()
            .map(name -> CollectionInfo.of(name, "table")).toList();
    }

    private static ObjectNode object(String json) throws NoSqlException {
        try {
            if (json != null && JSON.readTree(json) instanceof ObjectNode node) return node;
        } catch (JsonProcessingException e) {
            throw invalid("Malformed JSON");
        }
        throw invalid("Expected a JSON object");
    }

    private static String key(String id) throws NoSqlException {
        if (id == null || !id.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.:-]{0,511}")) {
            throw invalid("Expected a non-wildcard text id");
        }
        return id;
    }

    private static String title(JsonNode value) throws NoSqlException {
        String title = value.textValue();
        if (title == null || title.length() > 65_536 || !UTF_8.newEncoder().canEncode(title)
                || title.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("Expected a valid text title without control characters");
        }
        return title;
    }

    // The observed /query interface has no parameter array. Only hex digits enter the SQL literal.
    private static String literal(String value) {
        return "decode(unhex('" + HexFormat.of().formatHex(value.getBytes(UTF_8)) + "'))";
    }

    private record Filter(String id, String title) {
        String where() {
            List<String> conditions = new ArrayList<>();
            if (id != null) conditions.add("id = " + literal(id));
            if (title != null) conditions.add("title = " + literal(title));
            return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        }

        void check(JsonNode row) throws NoSqlException {
            if (!row.get(0).isTextual() || row.get(0).textValue().isBlank()
                    || !(row.get(1).isTextual() || row.get(1).isNull())
                    || id != null && !id.equals(row.get(0).textValue())
                    || title != null && !title.equals(row.get(1).textValue())) throw malformed();
        }
    }

    private static Filter filter(String json, boolean requireId) throws NoSqlException {
        if (!requireId && (json == null || json.isBlank())) return new Filter(null, null);
        var node = object(json);
        if (node.has("_id")) {
            if (node.has("id")) throw invalid("Ambiguous id and _id");
            node.set("id", node.remove("_id"));
        }
        String id = requireId || node.has("id") ? key(node.path("id").textValue()) : null;
        String title = node.has("title") ? title(node.get("title")) : null;
        if (node.size() != (id == null ? 0 : 1) + (title == null ? 0 : 1)) {
            throw invalid("Expected only text fields id and title");
        }
        return new Filter(id, title);
    }

    private static String patch(String json) throws NoSqlException {
        var node = object(json);
        if (node.size() == 1 && node.get("$set") instanceof ObjectNode fields) node = fields;
        if (node.size() != 1 || !node.has("title")) throw invalid("Expected only a text title update");
        return title(node.get("title"));
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection, String filterJson,
                               String projectionJson, int skip, int limit) throws NoSqlException {
        if (projectionJson != null && !projectionJson.isBlank() && !object(projectionJson).isEmpty()) {
            throw new NoSqlException("UNSUPPORTED", "Neb DuckDB projection is not supported");
        }
        if (skip < 0 || limit < 0 || limit > 1000) throw invalid("Expected non-negative offset and limit up to 1000");
        return read(connection(conn, database), collection, filter(filterJson, false), skip, limit == 0 ? 100 : limit);
    }

    private static DocumentResult read(DuckDbHttpConnection conn, String collection, Filter filter, int skip, int size)
            throws NoSqlException {
        String table = target(conn, collection);
        String sql = "SELECT id, title FROM " + table + filter.where() + " ORDER BY id LIMIT " + (size + 1)
            + " OFFSET " + skip;
        var rows = conn.rows(sql, "id", "title");
        if (rows.size() > size + 1 || filter.id != null && rows.size() > 1) throw malformed();
        List<Document> docs = new ArrayList<>();
        for (var row : rows) {
            filter.check(row);
            if (docs.size() == size) break;
            String id = row.get(0).textValue();
            var doc = JSON.createObjectNode().put("id", id);
            doc.set("title", row.get(1));
            docs.add(Document.of(id, doc.toString()));
        }
        boolean more = rows.size() > size;
        long total = more || skip > 0 && rows.isEmpty() ? -1 : (long) skip + rows.size();
        return DocumentResult.of(docs, total, more, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        var docs = read(connection(conn, database), collection, new Filter(key(id), null), 0, 1).documents();
        return docs.isEmpty() ? null : docs.getFirst();
    }

    private static int write(DuckDbHttpConnection conn, String table, String sql, Filter expected, boolean delete)
            throws NoSqlException {
        var rows = conn.rows(sql + " RETURNING id, title", "id", "title");
        if (rows.isEmpty()) return 0;
        if (rows.size() != 1) throw malformed();
        expected.check(rows.get(0));

        // A successful mutation must also be visible through a subsequent service request.
        try {
            var check = conn.rows("SELECT id, title FROM " + table + " WHERE id = " + literal(expected.id)
                + " LIMIT 2", "id", "title");
            if (delete ? !check.isEmpty() : !rows.equals(check)) throw malformed();
        } catch (NoSqlException e) {
            throw new NoSqlException("READBACK_FAILED",
                "DuckDB returned a changed row but verification failed; check it before retrying");
        }
        return 1;
    }

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        var duck = connection(conn, database);
        var doc = filter(documentJson, true);
        if (doc.title == null) throw invalid("Expected a text title");
        String table = target(duck, collection);
        String sql = "INSERT INTO " + table + " (id, title) VALUES (" + literal(doc.id) + ", " + literal(doc.title) + ")";
        if (write(duck, table, sql, doc, false) != 1) throw malformed();
        return InsertResult.of(doc.id);
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        var duck = connection(conn, database);
        var filter = filter(filterJson, true);
        var expected = new Filter(filter.id, patch(updateJson));
        String table = target(duck, collection);
        String sql = "UPDATE " + table + " SET title = " + literal(expected.title) + filter.where();
        int count = write(duck, table, sql, expected, false);
        return UpdateResult.of(count, count);
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        var duck = connection(conn, database);
        var filter = filter(filterJson, true);
        String table = target(duck, collection);
        return DeleteResult.of(write(duck, table, "DELETE FROM " + table + filter.where(), filter, true));
    }

    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection, List<String> documents)
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Use insertOne with a single DuckDB id");
    }

    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                   String filterJson, String updateJson) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Use updateOne with a single DuckDB id");
    }

    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Use deleteOne with a single DuckDB id");
    }
}
