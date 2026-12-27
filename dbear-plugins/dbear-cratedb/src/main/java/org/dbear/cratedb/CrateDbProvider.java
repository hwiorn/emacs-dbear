package org.dbear.cratedb;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.dbear.cratedb.CrateDbCatalog.*;
import static org.dbear.cratedb.CrateDbConnection.*;

@Extension
public final class CrateDbProvider implements DocumentProvider {
    @Override
    public String getDriverId() { return DRIVER; }

    @Override
    public String getDriverName() { return "CrateDB (HTTP)"; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 4200; }

    @Override
    public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        if (properties != null) database(properties.get("database"));
        var connection = new CrateDbConnection(url, user, password);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private static CrateDbConnection connection(NoSqlConnection conn, String schema) throws NoSqlException {
        if (!(conn instanceof CrateDbConnection crate)) throw invalid("Expected a CrateDB connection");
        crate.requireOpen();
        database(schema);
        return crate;
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        connection(conn, null);
        return List.of("doc");
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        return tables(connection(conn, database), null).stream().map(name -> CollectionInfo.of(name, "table")).toList();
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

    private record Filter(String id, String title) {
        String where(List<Object> args) {
            var clauses = new ArrayList<String>();
            if (id != null) {
                args.add(id);
                clauses.add("id = ?");
            }
            if (title != null) {
                args.add(title);
                clauses.add("title = ?");
            }
            return clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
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
        String title = node.path("title").textValue();
        if (node.size() != (id == null ? 0 : 1) + (title == null ? 0 : 1)) {
            throw invalid("Expected only text fields id and title");
        }
        return new Filter(id, title);
    }

    private static String patch(String json) throws NoSqlException {
        var node = object(json);
        if (node.size() == 1 && node.get("$set") instanceof ObjectNode fields) node = fields;
        if (node.size() != 1 || !node.path("title").isTextual()) throw invalid("Expected only a text title update");
        return node.get("title").textValue();
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection, String filterJson,
                               String projectionJson, int skip, int limit) throws NoSqlException {
        if (projectionJson != null && !projectionJson.isBlank() && !object(projectionJson).isEmpty()) {
            throw new NoSqlException("UNSUPPORTED", "CrateDB projection is not supported");
        }
        if (skip < 0 || limit < 0 || limit > 1000) throw invalid("Expected a non-negative offset and limit up to 1000");
        return read(connection(conn, database), collection, filter(filterJson, false), skip, limit == 0 ? 100 : limit);
    }

    private static DocumentResult read(CrateDbConnection conn, String collection, Filter filter, int skip, int size)
            throws NoSqlException {
        String table = target(conn, collection);
        List<Object> args = new ArrayList<>();
        String sql = "SELECT id, title FROM " + table + filter.where(args) + " ORDER BY id LIMIT ? OFFSET ?";
        args.add(size + 1);
        args.add(skip);
        var rows = conn.rows(sql, args, "id", "title");
        if (rows.size() > size + 1 || filter.id != null && rows.size() > 1) throw malformed();
        List<Document> docs = new ArrayList<>();
        for (var row : rows) {
            String id = row.get(0).textValue();
            if (id == null || id.isBlank() || !(row.get(1).isTextual() || row.get(1).isNull())
                    || filter.id != null && !filter.id.equals(id)
                    || filter.title != null && !filter.title.equals(row.get(1).textValue())) throw malformed();
            if (docs.size() == size) break;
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

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        var crate = connection(conn, database);
        var doc = filter(documentJson, true);
        if (doc.title == null) throw invalid("Expected a text title");
        String table = target(crate, collection);
        String sql = "INSERT INTO " + table + " (id, title) VALUES (?, ?)";
        if (crate.write(table, sql, List.of(doc.id, doc.title)) != 1) throw malformed();
        return InsertResult.of(doc.id);
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        var crate = connection(conn, database);
        var filter = filter(filterJson, true);
        List<Object> args = new ArrayList<>();
        args.add(patch(updateJson));
        String table = target(crate, collection);
        int count = crate.write(table, "UPDATE " + table + " SET title = ?" + filter.where(args), args);
        return UpdateResult.of(count, count);
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        var crate = connection(conn, database);
        var filter = filter(filterJson, true);
        String table = target(crate, collection);
        List<Object> args = new ArrayList<>();
        return DeleteResult.of(crate.write(table, "DELETE FROM " + table + filter.where(args), args));
    }

    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection, List<String> documents)
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Use insertOne with a single CrateDB id");
    }

    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                   String filterJson, String updateJson) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Use updateOne with a single CrateDB id");
    }

    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Use deleteOne with a single CrateDB id");
    }
}
