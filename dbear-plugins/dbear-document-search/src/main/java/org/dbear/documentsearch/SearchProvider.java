package org.dbear.documentsearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.dbear.documentsearch.SearchDocuments.*;

abstract class SearchProvider implements DocumentProvider {
    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 9200; }

    @Override
    public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        if (properties != null) database(properties.get("database"));
        var conn = new SearchConnection(getDriverId(), url, user, password);
        try {
            conn.ping();
            return conn;
        } catch (NoSqlException e) {
            conn.close();
            throw e;
        }
    }

    private SearchConnection connection(NoSqlConnection conn, String db) throws NoSqlException {
        if (!(conn instanceof SearchConnection search) || !getDriverId().equals(search.getDriverId())) {
            throw invalid("A matching document search connection is required");
        }
        search.requireOpen();
        database(db);
        return search;
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        connection(conn, null);
        return List.of("default");
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        var catalog = connection(conn, database).get("/_alias");
        for (var entry : catalog.properties()) {
            if (!entry.getValue().path("aliases").isObject()) throw malformed();
        }
        return catalog.properties().stream().map(Map.Entry::getKey).filter(SearchDocuments::supportedIndex)
            .sorted().map(name -> CollectionInfo.of(name, "index")).toList();
    }

    private static ObjectNode lookup(SearchConnection conn, String index, String id, ObjectNode filter)
            throws NoSqlException {
        var row = conn.get(indexPath(index) + "/_doc/" + key(id));
        checkIdentity(row, index, id);
        return row.get("found").booleanValue() && matches(source(row), filter) ? row : null;
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        var row = lookup(connection(conn, database), collection, id, JSON.createObjectNode());
        return row == null ? null : document(row, JSON.createObjectNode());
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection,
                               String filterJson, String projectionJson, int skip, int limit) throws NoSqlException {
        var search = connection(conn, database);
        int size = limit == 0 ? 100 : limit;
        if (skip < 0 || size < 0 || (long) skip + size > 10_000) throw invalid("Invalid search page bounds");
        var filter = filter(filterJson);
        var fields = projection(projectionJson);
        if (filter.has("_id")) {
            var row = lookup(search, collection, filter.get("_id").textValue(), filter);
            if (row == null) return DocumentResult.of(List.of());
            return DocumentResult.of(skip > 0 ? List.of() : List.of(document(row, fields)), 1, false, null);
        }

        String path = indexPath(collection);
        var body = JSON.createObjectNode().put("from", skip).put("size", size).put("track_total_hits", true);
        var query = body.putObject("query");
        if (filter.isEmpty()) {
            query.putObject("match_all");
        } else {
            var clauses = query.putObject("bool").putArray("filter");
            JsonNode mapping = null;
            for (var entry : filter.properties()) {
                String name = entry.getKey();
                var value = entry.getValue();
                if (value.isTextual()) {
                    if (mapping == null) {
                        mapping = search.get(path + "/_mapping").path(collection).at("/mappings/properties");
                        if (!mapping.isObject()) throw malformed();
                    }
                    name = keyword(mapping, name, value.textValue());
                }
                clauses.addObject().putObject("term").set(name, value);
            }
        }
        var response = search.request("POST", path + "/_search", body);
        if (!response.path("timed_out").isBoolean()) throw malformed();
        if (response.get("timed_out").booleanValue() || count(response.at("/_shards/failed")) > 0) {
            throw new NoSqlException("INCOMPLETE_SEARCH", "Search timed out or a shard failed");
        }
        var hits = response.path("hits");
        var rows = hits.path("hits");
        long total = count(hits.at("/total/value"));
        if (!"eq".equals(hits.at("/total/relation").textValue()) || !rows.isArray()
                || rows.size() != Math.min(size, Math.max(0, total - skip))) throw malformed();
        List<Document> documents = new ArrayList<>();
        for (var row : rows) {
            if (!collection.equals(row.path("_index").textValue())) throw malformed();
            if (!matches(source(row), filter)) throw unsupported("Indexed terms differ from document values");
            documents.add(document(row, fields));
        }
        return DocumentResult.of(documents, total, skip + rows.size() < total, null);
    }

    // A term on analyzed text matches tokens, not the original JSON string.
    private static String keyword(JsonNode mapping, String field, String value) throws NoSqlException {
        var definition = mapping.path(field);
        if ("text".equals(definition.path("type").textValue())) {
            definition = definition.at("/fields/keyword");
            field += ".keyword";
        }
        if (!"keyword".equals(definition.path("type").textValue()) || definition.has("normalizer")
                || !definition.path("index").asBoolean(true)
                || definition.path("ignore_above").asInt(Integer.MAX_VALUE) < value.length()) {
            throw unsupported("String equality requires an indexed, unnormalized keyword field");
        }
        return field;
    }

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        var search = connection(conn, database);
        var doc = object(documentJson);
        String id = key(doc.path("_id").textValue());
        doc.remove("_id");
        String path = indexPath(collection);
        // An alias can silently route a write to another collection. Check before creating.
        var target = search.get(path + "/_alias");
        if (target.size() != 1 || !target.path(collection).path("aliases").isObject()) {
            throw invalid("Insert requires a single existing concrete index");
        }
        var result = search.request("PUT", path + "/_create/" + id + "?refresh=wait_for", doc);
        checkIdentity(result, collection, id);
        if (!"created".equals(result.path("result").textValue())) throw malformed();
        return InsertResult.of(id);
    }

    private static String condition(ObjectNode row) throws NoSqlException {
        long sequence = count(row.path("_seq_no"));
        long term = count(row.path("_primary_term"));
        if (term == 0) throw malformed();
        return "?if_seq_no=" + sequence + "&if_primary_term=" + term + "&refresh=wait_for";
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        var search = connection(conn, database);
        var filter = filter(filterJson);
        String id = key(filter.path("_id").textValue());
        var body = JSON.createObjectNode();
        body.set("doc", patch(updateJson));
        var row = lookup(search, collection, id, filter);
        if (row == null) return UpdateResult.of(0, 0);
        var result = search.request("POST", indexPath(collection) + "/_update/" + id + condition(row), body);
        checkIdentity(result, collection, id);
        return switch (result.path("result").asText()) {
            case "updated" -> UpdateResult.of(1, 1);
            case "noop" -> UpdateResult.of(1, 0);
            default -> throw malformed();
        };
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        var search = connection(conn, database);
        var filter = filter(filterJson);
        String id = key(filter.path("_id").textValue());
        var row = lookup(search, collection, id, filter);
        if (row == null) return DeleteResult.of(0);
        var result = search.request("DELETE", indexPath(collection) + "/_doc/" + id + condition(row), null);
        checkIdentity(result, collection, id);
        if (!"deleted".equals(result.path("result").textValue())) throw malformed();
        return DeleteResult.of(1);
    }

    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection, List<String> documents)
            throws NoSqlException {
        throw unsupported("Use insertOne with an explicit _id; bulk writes are not supported");
    }

    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                   String filterJson, String updateJson) throws NoSqlException {
        throw unsupported("Use updateOne with an explicit _id; bulk writes are not supported");
    }

    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        throw unsupported("Use deleteOne with an explicit _id; bulk writes are not supported");
    }
}
