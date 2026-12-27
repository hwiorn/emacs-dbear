package org.dbear.arangodb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.dbear.arangodb.ArangoDocuments.*;

@Extension
public final class ArangoDbProvider implements DocumentProvider {
    private static final int MAX_BATCH = 10_000;

    @Override
    public String getDriverId() { return "arangodb"; }

    @Override
    public String getDriverName() { return "ArangoDB"; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 8529; }

    @Override
    public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        var connection = new ArangoDbConnection(url, user, password, properties);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private static ArangoDbConnection connection(NoSqlConnection conn) throws NoSqlException {
        if (conn instanceof ArangoDbConnection arango) return arango;
        throw invalid("An ArangoDB connection is required");
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        var names = new ArrayList<String>();
        for (var entry : connection(conn).catalog(null, "database/user")) {
            if (!entry.isTextual() || entry.textValue().isBlank()) throw malformed();
            names.add(entry.textValue());
        }
        return names;
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        var collections = new ArrayList<CollectionInfo>();
        for (var entry : connection(conn).catalog(database, "collection?excludeSystem=true")) {
            var name = entry.path("name").textValue();
            if (name == null || name.isBlank() || !entry.path("type").isInt()) throw malformed();
            var type = switch (entry.get("type").intValue()) {
                case 2 -> "document";
                case 3 -> "edge";
                default -> throw malformed();
            };
            collections.add(CollectionInfo.of(name, type));
        }
        return collections;
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection,
                               String filterJson, String projectionJson, int skip, int limit) throws NoSqlException {
        if (skip < 0 || limit < 0 || limit > MAX_BATCH) throw invalid("Invalid page bounds (max 10000 rows)");
        int size = limit == 0 ? 100 : limit;
        var vars = bindings(collection).put("skip", skip).put("limit", size + 1);
        var aql = selection(filterJson, vars, false) + " SORT doc._key LIMIT @skip, @limit RETURN "
            + projection(projectionJson, vars);
        var rows = connection(conn).query(database, aql, vars, size + 1);
        var documents = new ArrayList<Document>();
        for (var row : rows) {
            String key = returnedKey(row.path("_key"));
            if (!(collection + "/" + key).equals(row.path("_id").textValue())) throw malformed();
            if (vars.has("key") && !vars.get("key").textValue().equals(key)) throw malformed();
            if (documents.size() < size) documents.add(Document.of(key, row.toString()));
        }
        boolean more = rows.size() > size;
        long total = more || (skip > 0 && rows.isEmpty()) ? -1 : (long) skip + rows.size();
        return DocumentResult.of(documents, total, more, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        String filter = JSON.createObjectNode().put("_key", documentKey(collection, id)).toString();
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
        if (documentsJson == null || documentsJson.isEmpty() || documentsJson.size() > MAX_BATCH) {
            throw invalid("Expected 1 to 10000 documents to insert");
        }
        var vars = bindings(collection);
        var docs = vars.putArray("docs");
        var keys = new HashSet<String>();
        for (var json : documentsJson) {
            var doc = document(json);
            if (doc.has("_key") && !keys.add(doc.get("_key").textValue())) throw invalid("Duplicate document key");
            docs.add(doc);
        }
        var aql = "FOR doc IN @docs INSERT doc INTO @@collection RETURN NEW._key";
        var rows = connection(conn).query(database, aql, vars, docs.size());
        if (rows.size() != docs.size()) throw malformed();
        var ids = new ArrayList<String>();
        for (var row : rows) ids.add(returnedKey(row));
        if (new HashSet<>(ids).size() != ids.size() || !ids.containsAll(keys)) throw malformed();
        return InsertResult.of(ids.size(), ids);
    }

    private static String target(String filter, ObjectNode vars, boolean many) throws NoSqlException {
        return selection(filter, vars, true) + (many ? "" : " SORT doc._key LIMIT 1");
    }

    private static long count(JsonNode node, boolean many) throws NoSqlException {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0
                || (!many && node.longValue() > 1)) throw malformed();
        return node.longValue();
    }

    private UpdateResult update(NoSqlConnection conn, String db, String collection, String filter,
                                String update, boolean many) throws NoSqlException {
        var vars = bindings(collection);
        vars.set("patch", patch(update));
        // A rewrite changes _rev even if every user field stayed identical.
        var aql = "LET changes = (" + target(filter, vars, many)
            + " UPDATE doc WITH @patch IN @@collection OPTIONS { mergeObjects: false, ignoreRevs: false }"
            + " RETURN UNSET(OLD, '_rev') != UNSET(NEW, '_rev'))"
            + " RETURN { matched: LENGTH(changes), modified: LENGTH(changes[* FILTER CURRENT]) }";
        var row = connection(conn).query(db, aql, vars, 1).path(0);
        long matched = count(row.path("matched"), many);
        long modified = count(row.path("modified"), many);
        if (modified > matched) throw malformed();
        return UpdateResult.of(matched, modified);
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

    private DeleteResult delete(NoSqlConnection conn, String db, String collection, String filter, boolean many)
            throws NoSqlException {
        var vars = bindings(collection);
        var aql = "LET removed = (" + target(filter, vars, many)
            + " REMOVE doc IN @@collection OPTIONS { ignoreRevs: false } RETURN 1) RETURN LENGTH(removed)";
        return DeleteResult.of(count(connection(conn).query(db, aql, vars, 1).path(0), many));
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
