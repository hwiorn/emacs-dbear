package org.dbear.infinity;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.dbear.plugin.api.nosql.model.VectorCollectionInfo;
import org.dbear.plugin.api.nosql.model.VectorSearchResult;
import org.pf4j.Extension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.dbear.infinity.InfinityConnection.*;
import static org.dbear.infinity.InfinityRow.*;

@Extension
public final class InfinityProvider implements VectorProvider {
    @Override
    public String getDriverId() { return "infinity"; }

    @Override
    public String getDriverName() { return "Infinity"; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 23820; }

    @Override
    public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        var connection = new InfinityConnection(url, user, password, properties);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private static InfinityConnection connection(NoSqlConnection conn) throws NoSqlException {
        if (conn instanceof InfinityConnection infinity) return infinity;
        throw invalid("An Infinity connection is required");
    }

    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection conn) throws NoSqlException {
        var infinity = connection(conn);
        var result = new ArrayList<VectorCollectionInfo>();
        var names = InfinityTable.names(infinity);
        if (names.size() > 256) throw invalid("Infinity catalog exceeds 256 tables");
        for (String name : names) {
            if (!name.matches("[a-z][a-z0-9_]{0,127}")) continue;
            var table = InfinityTable.inspect(infinity, name);
            if (table != null) result.add(table.info(infinity));
        }
        return result;
    }

    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection conn, String name) throws NoSqlException {
        var infinity = connection(conn);
        return InfinityTable.resolve(infinity, name).info(infinity);
    }

    @Override
    public void createCollection(NoSqlConnection conn, String name, int dimension, MetricType metricType)
            throws NoSqlException {
        var infinity = connection(conn);
        var table = InfinityTable.define(name, dimension, metricType);
        infinity.request("POST", table.path(), table.definition());
        if (!table.equals(InfinityTable.resolve(infinity, name))) throw unverified();
    }

    @Override
    public void dropCollection(NoSqlConnection conn, String name) throws NoSqlException {
        var infinity = connection(conn);
        var table = InfinityTable.resolve(infinity, name);
        infinity.request("DELETE", table.path(), JSON.createObjectNode().put("drop_option", "error"));
        if (InfinityTable.names(infinity).contains(name)) throw unverified();
    }

    private static NoSqlException unverified() {
        return new NoSqlException("WRITE_NOT_VERIFIED", "Infinity write not confirmed; refresh before retrying");
    }

    private static Map<String, InfinityRow> lookup(InfinityConnection conn, InfinityTable table, List<String> ids)
            throws NoSqlException {
        var query = query(table).put("filter", filter(ids)).put("limit", Integer.toString(ids.size() + 1));
        var found = new HashMap<String, InfinityRow>();
        for (var data : read(conn, table, query, ids.size() + 1)) {
            var row = decode(table, data);
            if (!ids.contains(row.id()) || found.put(row.id(), row) != null) {
                throw new NoSqlException("CONFLICT", "Infinity returned ambiguous vector IDs");
            }
        }
        return found;
    }

    @Override
    public void insert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        insertBatch(conn, collection, Collections.singletonList(id), Collections.singletonList(vector),
            Collections.singletonList(metadata));
    }

    @Override
    public void insertBatch(NoSqlConnection conn, String collection, List<String> ids, List<float[]> vectors,
                            List<Map<String, Object>> metadata) throws NoSqlException {
        var infinity = connection(conn);
        var keys = validateIds(ids);
        if (vectors == null || vectors.size() != keys.size() || (metadata != null && metadata.size() != keys.size())) {
            throw invalid("Expected matching numbers of vector IDs, embeddings and metadata");
        }
        var rows = new ArrayList<InfinityRow>();
        for (int i = 0; i < keys.size(); i++) {
            rows.add(create(keys.get(i), vectors.get(i), metadata == null ? null : metadata.get(i)));
        }
        synchronized (infinity) {
            var table = InfinityTable.resolve(infinity, collection);
            var body = JSON.createArrayNode();
            for (var row : rows) body.add(row.fields(table).put("dbear_id", row.id()));
            if (!lookup(infinity, table, keys).isEmpty()) {
                throw new NoSqlException("CONFLICT", "Infinity vector already exists");
            }
            infinity.request("POST", table.path() + "/docs", body);
            var saved = lookup(infinity, table, keys);
            for (var row : rows) {
                if (!row.sameValues(saved.get(row.id()))) throw unverified();
            }
        }
    }

    @Override
    public void upsert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata)
            throws NoSqlException {
        var infinity = connection(conn);
        var ids = validateIds(Collections.singletonList(id));
        var row = create(id, vector, metadata);
        synchronized (infinity) {
            var table = InfinityTable.resolve(infinity, collection);
            // Infinity's forward-only JSON parser reads update before looking for filter.
            var body = JSON.createObjectNode();
            body.set("update", row.fields(table));
            body.put("filter", filter(ids));
            // Infinity only has a native scoped UPDATE; never emulate upsert by deleting first.
            if (lookup(infinity, table, ids).isEmpty()) {
                throw new NoSqlException("NOT_FOUND", "Infinity vector not found; insert it explicitly");
            }
            var result = infinity.request("PUT", table.path() + "/docs", body);
            if (result.has("update_row_count") && result.get("update_row_count").asInt(-1) != 1) {
                throw unverified();
            }
            if (!row.sameValues(lookup(infinity, table, ids).get(id))) throw unverified();
        }
    }

    @Override
    public VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK)
            throws NoSqlException {
        return search(conn, collection, queryVector, topK, null);
    }

    @Override
    public VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK,
                                     String filterJson) throws NoSqlException {
        var infinity = connection(conn);
        if (topK < 1 || topK > 1000) throw invalid("Expected an Infinity top K from 1 to 1000");
        float[] vector = vector(queryVector);
        if (filterJson != null && !filterJson.isBlank()) {
            try {
                var filter = JSON.readTree(filterJson);
                if (!filter.isObject() || !filter.isEmpty()) {
                    throw new NoSqlException("UNSUPPORTED", "Infinity metadata filters are unsupported");
                }
            } catch (JsonProcessingException e) {
                throw invalid("Invalid Infinity filter");
            }
        }
        var table = InfinityTable.resolve(infinity, collection);
        table.check(vector);
        var query = query(table);
        query.withArray("output").add(table.scoreField());
        var match = query.putArray("search").addObject();
        match.put("match_method", "dense").put("fields", table.vectorField()).put("element_type", "float")
            .put("metric_type", table.metricName()).put("topn", topK);
        match.set("query_vector", JSON.valueToTree(vector));
        var matches = new ArrayList<VectorSearchResult.VectorMatch>();
        for (var row : read(infinity, table, query, topK)) {
            matches.add(decode(table, row).match(table, row));
        }
        return VectorSearchResult.of(matches);
    }

    @Override
    public void delete(NoSqlConnection conn, String collection, String id) throws NoSqlException {
        delete(conn, collection, Collections.singletonList(id));
    }

    @Override
    public void delete(NoSqlConnection conn, String collection, List<String> ids) throws NoSqlException {
        var infinity = connection(conn);
        var keys = validateIds(ids);
        synchronized (infinity) {
            var table = InfinityTable.resolve(infinity, collection);
            if (lookup(infinity, table, keys).size() != keys.size()) {
                throw new NoSqlException("NOT_FOUND", "One or more Infinity vectors not found");
            }
            var body = JSON.createObjectNode().put("filter", filter(keys));
            var result = infinity.request("DELETE", table.path() + "/docs", body);
            if (result.path("deleted_rows").asInt(-1) != keys.size()
                    || !lookup(infinity, table, keys).isEmpty()) throw unverified();
        }
    }
}
