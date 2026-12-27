package org.dbear.manticorehttp;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.List;
import java.util.Map;

import static org.dbear.manticorehttp.ManticoreDocuments.*;

@Extension
public final class ManticoreHttpProvider implements DocumentProvider {
    @Override public String getDriverId() { return "manticore-http"; }
    @Override public String getDriverName() { return "Manticore Search (HTTP)"; }
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }
    @Override public int getDefaultPort() { return 9308; }
    @Override public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        var connection = new ManticoreConnection(url, user, password, properties);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    private static ManticoreConnection connection(NoSqlConnection conn) throws NoSqlException {
        if (!(conn instanceof ManticoreConnection manticore)) throw invalid("Expected a Manticore connection");
        manticore.ensureOpen();
        return manticore;
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        connection(conn);
        return List.of("default");
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        return List.of(CollectionInfo.of(connection(conn).table(database, null), "table"));
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection, String filterJson,
                               String projectionJson, int skip, int limit) throws NoSqlException {
        if (skip < 0 || limit < 0) throw invalid("Negative pagination is not supported");
        if (projectionJson != null && !projectionJson.isBlank() && !object(projectionJson).isEmpty()) {
            throw unsupported();
        }
        var document = findById(conn, database, collection, Long.toString(exactId(filterJson)));
        if (document == null) return DocumentResult.of(List.of());
        return DocumentResult.of(skip == 0 ? List.of(document) : List.of(), 1, false, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        var http = connection(conn);
        if (id == null || !id.matches("[1-9][0-9]{0,18}")) throw invalid("Expected a positive numeric ID");
        long number;
        try {
            number = Long.parseLong(id);
        } catch (NumberFormatException e) {
            throw invalid("ID must fit in a positive signed long");
        }
        var fields = new Key(http.table(database, collection), number).read(http);
        return fields == null ? null : Document.of(id, fields.put("_id", number).toString());
    }

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        var http = connection(conn);
        var doc = object(documentJson);
        var key = new Key(http.table(database, collection), positiveId(doc.path("_id")));
        doc.remove("_id");
        fields(doc, false);
        if (key.read(http) != null) throw new NoSqlException("CONFLICT", "Manticore document already exists");
        key.mutate(http, "/insert", "created", doc);
        return InsertResult.of(Long.toString(key.id()));
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        var http = connection(conn);
        var key = new Key(http.table(database, collection), exactId(filterJson));
        var changed = patch(updateJson);
        var current = key.read(http);
        if (current == null) return UpdateResult.of(0, 0);
        if (matches(current, changed)) return UpdateResult.of(1, 0);
        key.mutate(http, "/update", "updated", changed);
        return UpdateResult.of(1, 1);
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        var http = connection(conn);
        var key = new Key(http.table(database, collection), exactId(filterJson));
        if (key.read(http) == null) return DeleteResult.of(0);
        key.mutate(http, "/delete", "deleted", null);
        return DeleteResult.of(1);
    }

    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection, List<String> documents)
            throws NoSqlException {
        throw unsupported();
    }

    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                   String filterJson, String updateJson) throws NoSqlException {
        throw unsupported();
    }

    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        throw unsupported();
    }
}
