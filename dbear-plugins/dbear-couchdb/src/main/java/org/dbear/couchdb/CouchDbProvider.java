package org.dbear.couchdb;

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

import static org.dbear.couchdb.CouchDbConnection.path;
import static org.dbear.couchdb.CouchDocuments.*;

@Extension
public final class CouchDbProvider implements DocumentProvider {
    @Override
    public String getDriverId() { return "couchdb"; }

    @Override
    public String getDriverName() { return "CouchDB"; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 5984; }

    @Override
    public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        var connection = new CouchDbConnection(url, user, password, properties);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private static CouchDbConnection connection(NoSqlConnection conn) throws NoSqlException {
        if (conn instanceof CouchDbConnection couch) return couch;
        throw invalid("A CouchDB connection is required");
    }

    private static String collectionPath(CouchDbConnection conn, String database, String collection)
            throws NoSqlException {
        if (!COLLECTION.equals(collection)) throw invalid("CouchDB exposes one collection named documents");
        return path(conn.database(database));
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        var names = connection(conn).request("/_all_dbs", null, 200);
        if (!names.isArray()) throw malformed();
        List<String> databases = new ArrayList<>();
        for (var name : names) {
            if (!name.isTextual()) throw malformed();
            if (!name.textValue().startsWith("_")) databases.add(databaseName(name.textValue()));
        }
        return databases;
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        var couch = connection(conn);
        var name = couch.database(database);
        var metadata = couch.request(path(name), null, 200);
        if (!name.equals(metadata.path("db_name").textValue())) throw malformed();
        return List.of(CollectionInfo.of(COLLECTION, "collection", metadata.path("doc_count").asLong(-1),
            metadata.at("/sizes/active").asLong(-1)));
    }

    private static List<ObjectNode> findRows(CouchDbConnection conn, String path, ObjectNode filter,
                                             String projection, int skip, int limit) throws NoSqlException {
        ObjectNode query = JSON.createObjectNode().put("limit", limit).put("skip", skip);
        query.set("selector", filter);
        project(query, projection);
        var rows = conn.request(path + "/_find", query, 200).path("docs");
        if (!rows.isArray() || rows.size() > limit) throw malformed();
        List<ObjectNode> docs = new ArrayList<>();
        for (JsonNode row : rows) {
            if (!(row instanceof ObjectNode doc) || !doc.path("_id").isTextual()
                    || doc.path("_id").textValue().isBlank() || !doc.path("_rev").isTextual()
                    || doc.path("_rev").textValue().isBlank()) throw malformed();
            docs.add(doc);
        }
        return docs;
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection, String filterJson,
                               String projectionJson, int skip, int limit) throws NoSqlException {
        if (skip < 0 || limit < 0 || limit == Integer.MAX_VALUE) throw invalid("Invalid CouchDB page bounds");
        var couch = connection(conn);
        String path = collectionPath(couch, database, collection);
        int size = limit == 0 ? 100 : limit;
        var rows = findRows(couch, path, selector(filterJson, false), projectionJson, skip, size + 1);
        boolean more = rows.size() > size;
        var documents = rows.stream().limit(size)
            .map(doc -> Document.of(doc.get("_id").textValue(), doc.toString())).toList();
        long total = more || (skip > 0 && rows.isEmpty()) ? -1 : (long) skip + rows.size();
        return DocumentResult.of(documents, total, more, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        String filter = JSON.createObjectNode().put("_id", id).toString();
        var docs = find(conn, database, collection, filter, null, 0, 1).documents();
        if (docs.isEmpty()) return null;
        if (!docs.getFirst().id().equals(id)) throw malformed();
        return docs.getFirst();
    }

    private static List<String> save(CouchDbConnection conn, String path, List<ObjectNode> docs)
            throws NoSqlException {
        if (docs.isEmpty()) return List.of();
        var ids = docs.stream().map(doc -> doc.get("_id").textValue()).toList();
        var remaining = new HashSet<>(ids);
        if (remaining.size() != ids.size()) throw invalid("Duplicate CouchDB document IDs");
        ObjectNode body = JSON.createObjectNode();
        body.putArray("docs").addAll(docs);
        JsonNode results = conn.request(path + "/_bulk_docs", body, 201);
        if (!results.isArray() || results.size() != docs.size()) throw malformed();

        // A 201 response is not atomic; never retry or report a partial batch as success.
        int applied = 0;
        boolean conflict = false;
        for (var result : results) {
            if (!remaining.remove(result.path("id").textValue())) throw malformed();
            if (result.has("error")) {
                conflict |= "conflict".equals(result.get("error").textValue());
            } else {
                if (!result.path("ok").booleanValue() || !result.path("rev").isTextual()
                        || result.path("rev").textValue().isBlank()) throw malformed();
                applied++;
            }
        }
        if (applied != docs.size()) {
            throw new NoSqlException(conflict ? "CONFLICT" : "WRITE_ERROR",
                "CouchDB " + (conflict ? "revision conflict" : "write failed") + ": " + applied
                + " of " + docs.size() + " applied; refresh before retrying");
        }
        return ids;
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
        var couch = connection(conn);
        String path = collectionPath(couch, database, collection);
        if (documentsJson == null || documentsJson.isEmpty() || documentsJson.size() > MAX_WRITES) {
            throw invalid("Expected 1 to " + MAX_WRITES + " CouchDB documents");
        }
        var docs = new ArrayList<ObjectNode>();
        for (String json : documentsJson) docs.add(document(json));
        var ids = save(couch, path, docs);
        return InsertResult.of(ids.size(), ids);
    }

    private static List<ObjectNode> targets(CouchDbConnection conn, String path, String filterJson, boolean many)
            throws NoSqlException {
        var filter = selector(filterJson, true);
        JsonNode expectedRevision = filter.remove("_rev");
        var docs = findRows(conn, path, filter, null, 0, many ? MAX_WRITES + 1 : 1);
        if (docs.size() > MAX_WRITES) throw invalid("Narrow the filter to at most " + MAX_WRITES + " documents");
        for (var doc : docs) checkMatch(doc, filter, expectedRevision);
        return docs;
    }

    private UpdateResult update(NoSqlConnection conn, String database, String collection, String filterJson,
                                String updateJson, boolean many) throws NoSqlException {
        var couch = connection(conn);
        String path = collectionPath(couch, database, collection);
        var fields = patch(updateJson);
        var matches = targets(couch, path, filterJson, many);
        var changed = new ArrayList<ObjectNode>();
        for (var doc : matches) {
            ObjectNode merged = doc.deepCopy().setAll(fields);
            if (!merged.equals(doc)) changed.add(merged);
        }
        return UpdateResult.of(matches.size(), save(couch, path, changed).size());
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

    private DeleteResult delete(NoSqlConnection conn, String database, String collection, String filterJson,
                                boolean many) throws NoSqlException {
        var couch = connection(conn);
        String path = collectionPath(couch, database, collection);
        var tombstones = targets(couch, path, filterJson, many).stream()
            .map(doc -> JSON.createObjectNode().put("_id", doc.get("_id").textValue())
                .put("_rev", doc.get("_rev").textValue()).put("_deleted", true))
            .toList();
        return DeleteResult.of(save(couch, path, tombstones).size());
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
