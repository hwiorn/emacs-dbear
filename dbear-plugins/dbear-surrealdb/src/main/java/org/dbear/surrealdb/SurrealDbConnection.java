package org.dbear.surrealdb;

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
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.surrealdb.SurrealDocuments.*;

final class SurrealDbConnection implements NoSqlConnection {
    private final String id = UUID.randomUUID().toString();
    private final URI endpoint;
    private final String namespace;
    private final String defaultDatabase;
    private final String authorization;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    SurrealDbConnection(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        Map<String, String> settings = properties == null ? Map.of() : properties;
        endpoint = endpoint(url);
        namespace = identifier(settings.getOrDefault("namespace", "test"));
        defaultDatabase = identifier(settings.getOrDefault("database", "test"));
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty()) || (!anonymous && user.contains(":"))) {
            throw invalid("Supply both SurrealDB username and password, or neither");
        }
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    private static URI endpoint(String url) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid SurrealDB URL");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected a SurrealDB HTTP(S) origin without credentials or path");
        }
        return uri.resolve("/rpc");
    }

    @Override
    public String getConnectionId() { return id; }

    @Override
    public String getDriverId() { return "surrealdb"; }

    @Override
    public boolean isConnected() { return !closed.get(); }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) client.close();
    }

    @Override
    public void ping() throws NoSqlException {
        if (!query(null, "RETURN true;", JSON.createObjectNode()).booleanValue()) throw malformed();
    }

    JsonNode query(String database, String sql, ObjectNode variables) throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "SurrealDB connection closed");
        String db = database == null || database.isBlank() ? defaultDatabase : identifier(database);
        ObjectNode rpc = JSON.createObjectNode().put("id", 1).put("method", "query");
        rpc.putArray("params").add(sql).add(variables);
        var request = HttpRequest.newBuilder(endpoint)
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("Surreal-NS", namespace)
            .header("Surreal-DB", db)
            .POST(HttpRequest.BodyPublishers.ofString(rpc.toString()));
        if (authorization != null) request.header("Authorization", authorization);

        HttpResponse<byte[]> response;
        try {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "SurrealDB request interrupted");
        } catch (IOException e) {
            throw new NoSqlException("CONNECTION_FAILED", "SurrealDB HTTP request failed");
        }
        int status = response.statusCode();
        if (status != 200) {
            String code = status == 401 || status == 403 ? "AUTH_FAILED" : "HTTP_ERROR";
            throw new NoSqlException(code, "SurrealDB returned HTTP " + status);
        }
        // The server can echo credentials or document contents in error responses.
        JsonNode body;
        try {
            body = JSON.readTree(response.body());
        } catch (IOException e) {
            throw malformed();
        }
        if (body.hasNonNull("error")) throw new NoSqlException("RPC_ERROR", "SurrealDB RPC failed");
        JsonNode statements = body.path("result");
        if (!body.path("id").isInt() || body.path("id").intValue() != 1
                || !statements.isArray() || statements.size() != 1) throw malformed();
        JsonNode statement = statements.get(0);
        String state = statement.path("status").asText();
        if (state.equals("ERR")) throw new NoSqlException("QUERY_ERROR", "SurrealDB rejected the statement");
        if (!state.equals("OK") || !statement.hasNonNull("result")) throw malformed();
        return statement.get("result");
    }
}
