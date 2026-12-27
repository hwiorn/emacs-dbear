package org.dbear.influxdb;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.dbear.influxdb.InfluxPoints.*;

@Extension
public final class InfluxDbProvider implements DocumentProvider {
    @Override
    public String getDriverId() { return "influxdb2"; }

    @Override
    public String getDriverName() { return "InfluxDB 2"; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() { return List.of(); }

    @Override
    public int getDefaultPort() { return 8086; }

    @Override
    public String getUrlTemplate() { return "http://{host}:{port}"; }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        var connection = new InfluxDbConnection(url, user, password, properties);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private static InfluxDbConnection scope(NoSqlConnection conn, String database) throws NoSqlException {
        if (!(conn instanceof InfluxDbConnection influx)) throw invalid("Expected an InfluxDB connection");
        if (!influx.isConnected()) throw new NoSqlException("CONNECTION_CLOSED", "InfluxDB connection closed");
        if (database != null && !database.isEmpty() && !influx.bucket.equals(database)) {
            throw invalid("Database must match the connected InfluxDB bucket");
        }
        return influx;
    }

    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        return List.of(scope(conn, null).bucket);
    }

    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        var influx = scope(conn, database);
        String flux = "from(bucket: \"" + influx.bucket + "\") |> range(start: 0)"
            + " |> filter(fn: (r) => r.dbear == \"point\")"
            + " |> keep(columns: [\"_measurement\"]) |> group() |> unique(column: \"_measurement\")"
            + " |> sort(columns: [\"_measurement\"]) |> limit(n: 1001)";
        var collections = new ArrayList<CollectionInfo>();
        for (var row : rows(influx.query(flux), Set.of("_measurement"), 1000)) {
            collections.add(CollectionInfo.of(identifier(row.get("_measurement")), "measurement"));
        }
        return collections;
    }

    private static List<Point> select(InfluxDbConnection influx, String collection, Key key, int skip, int count)
            throws NoSqlException {
        String flux = "from(bucket: \"" + influx.bucket + "\") |> " + key.range()
            + " |> filter(fn: (r) => r._measurement == \"" + identifier(collection) + "\" and r.dbear == \"point\""
            + (key.id() == null ? "" : " and r.dbear_id == \"" + key.id() + "\"") + ")"
            + " |> pivot(rowKey: [\"_time\"], columnKey: [\"_field\"], valueColumn: \"_value\")"
            // Keep unexpected fields and tags visible: a delete operates on an entire point.
            + " |> drop(columns: [\"_start\", \"_stop\", \"_measurement\", \"dbear\"])"
            + " |> group() |> sort(columns: [\"_time\", \"dbear_id\"])"
            + " |> limit(n: " + count + ", offset: " + skip + ")";
        var results = points(influx.query(flux), key, count);
        if (key.time() != null && results.size() > 1) throw malformed();
        return results;
    }

    private static Point lookup(InfluxDbConnection influx, String collection, Key key) throws NoSqlException {
        var matches = select(influx, collection, key, 0, 2);
        return matches.isEmpty() ? null : matches.getFirst();
    }

    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection,
                               String filterJson, String projectionJson, int skip, int limit) throws NoSqlException {
        if (skip < 0 || limit < 0 || limit > 1000) throw invalid("Invalid InfluxDB page bounds");
        if (!empty(projectionJson)) throw new NoSqlException("UNSUPPORTED", "Projections are not supported");
        int size = limit == 0 ? 100 : limit;
        var matches = select(scope(conn, database), collection, filter(filterJson, false), skip, size + 1);
        boolean more = matches.size() > size;
        long total = more || (skip > 0 && matches.isEmpty()) ? -1 : (long) skip + matches.size();
        return DocumentResult.of(matches.stream().limit(size).map(Point::document).toList(), total, more, null);
    }

    @Override
    public Document findById(NoSqlConnection conn, String database, String collection, String id)
            throws NoSqlException {
        var result = lookup(scope(conn, database), collection, documentId(id));
        return result == null ? null : result.document();
    }

    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection, String documentJson)
            throws NoSqlException {
        var influx = scope(conn, database);
        Point point = point(documentJson);
        synchronized (influx) {
            if (lookup(influx, collection, point.key()) != null) {
                throw new NoSqlException("DUPLICATE_KEY", "InfluxDB point already exists");
            }
            influx.write(point.line(collection));
        }
        return InsertResult.of(point.key().documentId());
    }

    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        var influx = scope(conn, database);
        var key = filter(filterJson, true);
        double value = patch(updateJson);
        synchronized (influx) {
            var current = lookup(influx, collection, key);
            if (current == null) return UpdateResult.of(0, 0);
            if (current.value() == value) return UpdateResult.of(1, 0);
            influx.write(new Point(key, value).line(collection));
        }
        return UpdateResult.of(1, 1);
    }

    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        var influx = scope(conn, database);
        var key = filter(filterJson, true);
        synchronized (influx) {
            if (lookup(influx, collection, key) == null) return DeleteResult.of(0);
            influx.delete(key.deletePayload(collection));
            if (lookup(influx, collection, key) != null) {
                throw new NoSqlException("DELETE_NOT_CONFIRMED", "InfluxDB point still present after deletion");
            }
        }
        return DeleteResult.of(1);
    }

    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection, List<String> documentsJson)
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Insert one InfluxDB point at a time");
    }

    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Update one InfluxDB point at a time");
    }

    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection, String filterJson)
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Delete one InfluxDB point at a time");
    }
}
