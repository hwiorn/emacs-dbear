package org.dbear.duckdbhttp;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

// POST /query is the observed Neb service contract, not a DuckDB server API.
final class DuckDbHttpConnection implements NoSqlConnection {
    static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();
    static final String DRIVER = "duckdb-http";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final String id = UUID.randomUUID().toString();
    private final URI endpoint;
    private final String authorization;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    DuckDbHttpConnection(String url, String password) throws NoSqlException {
        endpoint = endpoint(url);
        if (password == null || !password.matches("[a-zA-Z0-9._~+/-]+=*")) {
            throw invalid("A Bearer token is required as the password");
        }
        authorization = "Bearer " + password;
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected Neb DuckDB query response");
    }

    private static URI endpoint(String url) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Malformed Neb DuckDB URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected a Neb DuckDB HTTPS origin without credentials or path");
        }
        return uri.resolve("/query");
    }

    @Override
    public String getConnectionId() { return id; }

    @Override
    public String getDriverId() { return DRIVER; }

    @Override
    public boolean isConnected() { return !closed.get(); }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) client.shutdownNow();
    }

    void requireOpen() throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "Neb DuckDB connection closed");
    }

    @Override
    public void ping() throws NoSqlException {
        var result = rows("SELECT 42 AS dbearprobe", "dbearprobe");
        if (result.size() != 1 || !result.at("/0/0").isInt() || result.at("/0/0").intValue() != 42) {
            throw malformed();
        }
    }

    private HttpResponse<byte[]> post(HttpRequest request) throws NoSqlException {
        var future = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Neb DuckDB request interrupted");
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new NoSqlException("TIMEOUT", "Neb DuckDB request timed out");
        } catch (ExecutionException | CancellationException e) {
            requireOpen();
            if (e.getCause() instanceof HttpTimeoutException) {
                throw new NoSqlException("TIMEOUT", "Neb DuckDB request timed out");
            }
            throw new NoSqlException("CONNECTION_FAILED", "Neb DuckDB HTTPS request failed");
        }
    }

    JsonNode rows(String statement, String... columns) throws NoSqlException {
        requireOpen();
        var payload = JSON.createObjectNode().put("sql", statement);
        var request = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
            .header("Content-Type", "application/json").header("Accept", "application/json")
            .header("Authorization", authorization)
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        var response = post(request);
        int status = response.statusCode();
        // The service can echo a complete SQL statement or token in an error response.
        if (status != 200) {
            String code = switch (status) {
                case 401, 403 -> "AUTH_FAILED";
                case 409 -> "CONFLICT";
                case 400, 422 -> "QUERY_ERROR";
                default -> "HTTP_ERROR";
            };
            throw new NoSqlException(code, "Neb DuckDB returned HTTP " + status);
        }
        JsonNode body;
        try {
            body = JSON.readTree(response.body());
        } catch (IOException e) {
            throw malformed();
        }
        if (body.hasNonNull("error")) throw new NoSqlException("QUERY_ERROR", "Neb DuckDB rejected the query");
        var rows = body.path("rows");
        if (!body.path("columns").equals(JSON.valueToTree(columns)) || !rows.isArray()) throw malformed();
        for (var row : rows) {
            if (!row.isArray() || row.size() != columns.length) throw malformed();
        }
        return rows;
    }
}
