package org.dbear.httpsearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;

import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.dbear.httpsearch.SearchDocuments.*;

abstract class SearchProvider implements DocumentProvider {
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }
    @Override public String getUrlTemplate() { return "http://{host}:{port}"; }

    private static boolean tlsRequested(Map<String, String> params) {
        return Boolean.parseBoolean(params.get("ssl")) || "https".equalsIgnoreCase(params.get("protocol"));
    }

    @Override
    public String buildUrl(Map<String, String> params) {
        String url = DocumentProvider.super.buildUrl(params);
        return tlsRequested(params) ? url.replaceFirst("^http:", "https:") : url;
    }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        if (properties != null) {
            database(properties.get("database"));
            if (tlsRequested(properties) && (url == null || !url.regionMatches(true, 0, "https://", 0, 8))) {
                throw invalid("TLS requires an HTTPS origin");
            }
        }
        var connection = new SearchConnection(this, url, password);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private SearchConnection connection(NoSqlConnection conn, String db) throws NoSqlException {
        database(db);
        if (!(conn instanceof SearchConnection search) || !getDriverId().equals(search.getDriverId())) {
            throw invalid("Wrong search connection");
        }
        if (!search.isConnected()) throw new NoSqlException("CONNECTION_CLOSED", "Search connection closed");
        return search;
    }

    String documentId(String id) throws NoSqlException { return segment(id); }

    abstract void authenticate(HttpRequest.Builder request, String key);
    abstract boolean missing(JsonNode error);
    abstract List<CollectionInfo> catalog(SearchConnection conn, boolean ping) throws NoSqlException;
    abstract String path(String collection) throws NoSqlException;
    abstract DocumentResult browse(SearchConnection conn, String path, int skip, int size) throws NoSqlException;
    abstract void create(SearchConnection conn, String path, ObjectNode doc) throws NoSqlException;
    abstract void edit(SearchConnection conn, String path, JsonNode id, ObjectNode patch) throws NoSqlException;
    abstract long remove(SearchConnection conn, String path, String id) throws NoSqlException;

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        connection(conn, null);
        return List.of("default");
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        return catalog(connection(conn, database), false);
    }

    static DocumentResult page(JsonNode rows, long total, int skip, int size, boolean hits) throws NoSqlException {
        if (!rows.isArray() || rows.size() > size
                || (rows.isEmpty() ? skip < total : (long) skip + rows.size() > total)) {
            throw malformed();
        }
        var documents = new ArrayList<Document>();
        for (var row : rows) documents.add(document(hits ? row.path("document") : row, null));
        return DocumentResult.of(documents, total, (long) skip + documents.size() < total, null);
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection, String filterJson,
                               String projectionJson, int skip, int limit) throws NoSqlException {
        var search = connection(conn, database);
        if (skip < 0 || limit < 0 || limit > 250) throw invalid("Expected offset >= 0 and limit 0..250");
        if (!empty(projectionJson)) throw new NoSqlException("UNSUPPORTED", "Projections are not supported");
        if (empty(filterJson)) return browse(search, path(collection), skip, limit == 0 ? 100 : limit);
        var row = findById(search, database, collection, filterId(filterJson));
        return DocumentResult.of(row != null && skip == 0 ? List.of(row) : List.of(), row == null ? 0 : 1, false, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        var search = connection(conn, database);
        var row = search.send("GET", path(collection) + "/" + documentId(id), null, true);
        return row == null ? null : document(row, id);
    }

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        var search = connection(conn, database);
        var doc = object(documentJson);
        String key = documentId(id(doc));
        if (doc.has("_id")) doc.set("id", doc.remove("_id"));
        create(search, path(collection), doc);
        return InsertResult.of(key);
    }

    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection, List<String> docs)
            throws NoSqlException {
        if (docs != null && docs.size() == 1) return insertOne(conn, database, collection, docs.getFirst());
        throw new NoSqlException("UNSUPPORTED", "Search inserts require a single document");
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        var search = connection(conn, database);
        String id = filterId(filterJson);
        var fields = patch(updateJson);
        var original = findById(search, database, collection, id);
        if (original == null) return UpdateResult.of(0, 0);
        var current = object(original.json());
        if (fields.properties().stream().allMatch(f -> f.getValue().equals(current.get(f.getKey())))) {
            return UpdateResult.of(1, 0);
        }
        edit(search, path(collection), current.get("id"), fields);
        return UpdateResult.of(1, 1);
    }

    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                   String filterJson, String updateJson) throws NoSqlException {
        // The only supported filter is one exact primary key, so at most one row matches.
        return updateOne(conn, database, collection, filterJson, updateJson);
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        return DeleteResult.of(remove(connection(conn, database), path(collection), documentId(filterId(filterJson))));
    }

    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        return deleteOne(conn, database, collection, filterJson);
    }
}
