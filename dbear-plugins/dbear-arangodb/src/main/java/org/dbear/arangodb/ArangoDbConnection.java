package org.dbear.arangodb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.arangodb.ArangoDocuments.*;

final class ArangoDbConnection implements NoSqlConnection {
    private final String id = UUID.randomUUID().toString();
    private final URI origin;
    private final String defaultDatabase;
    private final String authorization;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    ArangoDbConnection(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        origin = origin(url);
        String db = properties == null ? null : properties.get("database");
        defaultDatabase = db == null || db.isBlank() ? "_system" : databaseName(db);
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty())
                || (!anonymous && (user.isBlank() || user.contains(":")))) {
            throw invalid("Supply both ArangoDB username and password, or neither");
        }
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    private static URI origin(String url) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid ArangoDB URL");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected an ArangoDB HTTP(S) origin without credentials or path");
        }
        return uri;
    }

    @Override
    public String getConnectionId() { return id; }

    @Override
    public String getDriverId() { return "arangodb"; }

    @Override
    public boolean isConnected() { return !closed.get(); }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) client.shutdownNow();
    }

    @Override
    public void ping() throws NoSqlException {
        var current = request(null, "GET", "database/current", null);
        if (!defaultDatabase.equals(current.at("/result/name").textValue())) throw malformed();
    }

    JsonNode catalog(String database, String path) throws NoSqlException {
        var entries = request(database, "GET", path, null).path("result");
        if (!entries.isArray()) throw malformed();
        return entries;
    }

    JsonNode query(String database, String aql, ObjectNode vars, int batchSize) throws NoSqlException {
        var body = JSON.createObjectNode().put("query", aql).put("batchSize", batchSize).put("ttl", 30);
        body.set("bindVars", vars);
        body.putObject("options").put("maxRuntime", 15).put("failOnWarning", true);
        var envelope = request(database, "POST", "cursor", body);
        if (!envelope.path("hasMore").isBoolean()) throw malformed();
        // All queries bound their result to a single batch, including the lookahead row.
        if (envelope.path("hasMore").booleanValue()) {
            String cursor = envelope.path("id").textValue();
            if (cursor == null || !cursor.matches("[0-9]{1,20}")) throw malformed();
            request(database, "DELETE", "cursor/" + cursor, null);
            throw new NoSqlException("INCOMPLETE_RESULT", "ArangoDB unexpectedly returned multiple batches");
        }
        var rows = envelope.path("result");
        if (!rows.isArray() || rows.size() > batchSize) throw malformed();
        return rows;
    }

    private JsonNode request(String database, String method, String path, ObjectNode body) throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "ArangoDB connection closed");
        String db = database == null || database.isBlank() ? defaultDatabase : databaseName(database);
        var request = HttpRequest.newBuilder(origin.resolve("/_db/" + db + "/_api/" + path))
            .timeout(Duration.ofSeconds(20))
            .header("Accept", "application/json");
        if (authorization != null) request.header("Authorization", authorization);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                                            : HttpRequest.BodyPublishers.ofString(body.toString()));
        var pending = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            response = pending.get(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "ArangoDB request interrupted");
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new NoSqlException("TIMEOUT", "ArangoDB request timed out");
        } catch (ExecutionException e) {
            throw new NoSqlException("CONNECTION_FAILED", "ArangoDB HTTP request failed");
        }
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            String code = status == 401 || status == 403 ? "AUTH_FAILED" : "HTTP_ERROR";
            throw new NoSqlException(code, "ArangoDB returned HTTP " + status);
        }
        // Error bodies can contain data values or credentials; never forward them.
        JsonNode result;
        try {
            result = JSON.readTree(response.body());
        } catch (IOException e) {
            throw malformed();
        }
        if (!result.path("error").isBoolean()) throw malformed();
        if (result.get("error").booleanValue()) {
            throw new NoSqlException("QUERY_ERROR", "ArangoDB rejected the request");
        }
        return result;
    }
}
