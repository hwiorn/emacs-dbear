package org.dbear.surrealdb;

import com.fasterxml.jackson.databind.JsonNode;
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

import static org.dbear.surrealdb.SurrealDocuments.*;

@Extension
public final class SurrealDbProvider implements DocumentProvider {
    @Override
    public String getDriverId() { return "surrealdb"; }

    @Override
    public String getDriverName() { return "SurrealDB"; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 8000; }

    @Override
    public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        var connection = new SurrealDbConnection(url, user, password, properties);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private static SurrealDbConnection connection(NoSqlConnection conn) throws NoSqlException {
        if (conn instanceof SurrealDbConnection surreal) return surreal;
        throw invalid("A SurrealDB connection is required");
    }

    private static List<String> catalog(NoSqlConnection conn, String database, String sql, String field)
            throws NoSqlException {
        var entries = connection(conn).query(database, sql, JSON.createObjectNode()).path(field);
        if (!entries.isObject()) throw malformed();
        return entries.properties().stream().map(Map.Entry::getKey).sorted().toList();
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        return catalog(conn, null, "INFO FOR NS;", "databases");
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        return catalog(conn, database, "INFO FOR DB;", "tables").stream()
            .map(name -> CollectionInfo.of(name, "table")).toList();
    }

    private static JsonNode rows(NoSqlConnection conn, String db, String sql, ObjectNode variables)
            throws NoSqlException {
        JsonNode rows = connection(conn).query(db, sql, variables);
        if (!rows.isArray()) throw malformed();
        return rows;
    }

    private static String recordId(JsonNode row) throws NoSqlException {
        String id = row.path("id").textValue();
        if (id == null || id.isBlank()) throw malformed();
        return id;
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection,
                               String filterJson, String projectionJson, int skip, int limit) throws NoSqlException {
        if (skip < 0 || limit < 0 || limit == Integer.MAX_VALUE) throw invalid("Invalid page bounds");
        int size = limit == 0 ? 100 : limit;
        ObjectNode vars = JSON.createObjectNode().put("skip", skip).put("limit", size + 1);
        String sql = "SELECT " + projection(projectionJson) + " FROM " + quoted(collection)
            + where(collection, filterJson, vars, false) + " ORDER BY id LIMIT $limit START $skip;";
        var rows = rows(conn, database, sql, vars);
        List<Document> documents = new ArrayList<>();
        for (JsonNode row : rows) {
            if (documents.size() == size) break;
            documents.add(Document.of(recordId(row), row.toString()));
        }
        boolean more = rows.size() > size;
        long total = more || (skip > 0 && rows.isEmpty()) ? -1 : (long) skip + rows.size();
        return DocumentResult.of(documents, total, more, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        String filter = JSON.createObjectNode().put("id", id).toString();
        var docs = find(conn, database, collection, filter, null, 0, 1).documents();
        return docs.isEmpty() ? null : docs.getFirst();
    }

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        if (documentJson == null) throw invalid("Expected a JSON object");
        return insertMany(conn, database, collection, List.of(documentJson));
    }

    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection,
                                   List<String> documentsJson) throws NoSqlException {
        if (documentsJson == null || documentsJson.isEmpty()) throw invalid("Expected documents to insert");
        String sql = "INSERT INTO " + quoted(collection) + " $docs RETURN AFTER;";
        ObjectNode vars = JSON.createObjectNode();
        var docs = vars.putArray("docs");
        for (String json : documentsJson) docs.add(document(collection, json));
        JsonNode rows = rows(conn, database, sql, vars);
        if (rows.size() != docs.size()) throw malformed();
        List<String> ids = new ArrayList<>();
        for (JsonNode row : rows) ids.add(recordId(row));
        return InsertResult.of(ids.size(), ids);
    }

    private static String target(String table, String filter, ObjectNode vars, boolean many, String clause)
            throws NoSqlException {
        String name = quoted(table);
        String predicate = where(table, filter, vars, true);
        if (many) return name + clause + predicate;
        // Keep selection and mutation in one statement; never broaden a single write.
        return "(SELECT VALUE id FROM " + name + predicate + " LIMIT 1)" + clause;
    }

    private UpdateResult update(NoSqlConnection conn, String db, String table, String filter,
                                String update, boolean many) throws NoSqlException {
        ObjectNode vars = JSON.createObjectNode();
        vars.set("patch", patch(update));
        String sql = "UPDATE " + target(table, filter, vars, many, " MERGE $patch") + " RETURN DIFF;";
        var rows = rows(conn, db, sql, vars);
        if (!many && rows.size() > 1) throw malformed();
        long changed = 0;
        for (var diff : rows) {
            if (!diff.isArray()) throw malformed();
            if (!diff.isEmpty()) changed++;
        }
        return UpdateResult.of(rows.size(), changed);
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        return update(conn, database, collection, filterJson, updateJson, false);
    }

    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                   String filterJson, String updateJson) throws NoSqlException {
        return update(conn, database, collection, filterJson, updateJson, true);
    }

    private DeleteResult delete(NoSqlConnection conn, String db, String table, String filter, boolean many)
            throws NoSqlException {
        ObjectNode vars = JSON.createObjectNode();
        String sql = "DELETE " + target(table, filter, vars, many, "") + " RETURN BEFORE;";
        var rows = rows(conn, db, sql, vars);
        if (!many && rows.size() > 1) throw malformed();
        for (var row : rows) recordId(row);
        return DeleteResult.of(rows.size());
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        return delete(conn, database, collection, filterJson, false);
    }

    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        return delete(conn, database, collection, filterJson, true);
    }
}
