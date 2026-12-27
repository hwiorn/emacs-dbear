package org.dbear.vespa;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.List;
import java.util.Map;

import static org.dbear.vespa.VespaDocuments.*;

@Extension
public final class VespaProvider implements DocumentProvider {
    @Override public String getDriverId() { return "vespa"; }
    @Override public String getDriverName() { return "Vespa"; }
    @Override public List<MavenArtifact> getMavenArtifacts() { return List.of(); }
    @Override public int getDefaultPort() { return 8080; }
    @Override public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        var connection = new VespaConnection(url, user, password, properties);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    private static VespaConnection connection(NoSqlConnection conn) throws NoSqlException {
        if (!(conn instanceof VespaConnection vespa)) throw invalid("Expected a Vespa connection");
        vespa.ensureOpen();
        return vespa;
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        return List.of(connection(conn).namespace(null));
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        var vespa = connection(conn);
        vespa.namespace(database);
        return List.of(CollectionInfo.of(vespa.documentType(null), "document"));
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection, String filterJson,
                               String projectionJson, int skip, int limit) throws NoSqlException {
        if (skip < 0 || limit < 0) throw invalid("Negative pagination is not supported");
        if (projectionJson != null && !projectionJson.isBlank() && !object(projectionJson).isEmpty()) {
            throw unsupported();
        }
        var document = findById(conn, database, collection, exactId(filterJson));
        if (document == null) return DocumentResult.of(List.of());
        return DocumentResult.of(skip == 0 ? List.of(document) : List.of(), 1, false, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        var vespa = connection(conn);
        var fields = vespa.read(vespa.key(database, collection, id));
        return fields == null ? null : Document.of(id, fields.put("_id", id).toString());
    }

    private static void verify(VespaConnection vespa, Key key, ObjectNode expected) throws NoSqlException {
        var stored = vespa.read(key);
        if (expected == null ? stored != null : !matches(stored, expected)) {
            throw new NoSqlException("WRITE_UNVERIFIED", "Vespa read-back did not confirm the requested write");
        }
    }

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        var vespa = connection(conn);
        var doc = object(documentJson);
        var key = vespa.key(database, collection, doc.path("_id").textValue());
        doc.remove("_id");
        // A normal Vespa put overwrites. With create=true only an absent document skips the condition.
        var body = JSON.createObjectNode().put("condition", "false").put("create", true);
        body.set("fields", fields(doc));
        vespa.write("POST", key, body);
        verify(vespa, key, doc);
        return InsertResult.of(key.id());
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        var vespa = connection(conn);
        var key = vespa.key(database, collection, exactId(filterJson));
        var changed = patch(updateJson);
        var current = vespa.read(key);
        if (current == null) return UpdateResult.of(0, 0);
        if (matches(current, changed)) return UpdateResult.of(1, 0);
        var body = JSON.createObjectNode().put("condition", "true");
        var assignments = body.putObject("fields");
        changed.fields().forEachRemaining(entry ->
            assignments.putObject(entry.getKey()).set("assign", entry.getValue()));
        vespa.write("PUT", key, body);
        verify(vespa, key, changed);
        return UpdateResult.of(1, 1);
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        var vespa = connection(conn);
        var key = vespa.key(database, collection, exactId(filterJson));
        if (vespa.read(key) == null) return DeleteResult.of(0);
        vespa.write("DELETE", key, null);
        verify(vespa, key, null);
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
