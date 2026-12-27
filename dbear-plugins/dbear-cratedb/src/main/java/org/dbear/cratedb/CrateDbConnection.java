package org.dbear.cratedb;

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
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;

final class CrateDbConnection implements NoSqlConnection {
    static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();
    static final String DRIVER = "cratedb-http";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final String id = UUID.randomUUID().toString();
    private final URI endpoint;
    private final String authorization;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    CrateDbConnection(String url, String user, String password) throws NoSqlException {
        endpoint = endpoint(url);
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty()) || (!anonymous && user.contains(":"))) {
            throw invalid("Supply both CrateDB username and password, or neither");
        }
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected CrateDB SQL response");
    }

    private static URI endpoint(String url) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Malformed CrateDB URL");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected a CrateDB HTTP(S) origin without credentials or path");
        }
        return uri.resolve("/_sql");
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
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "CrateDB connection closed");
    }

    @Override
    public void ping() throws NoSqlException {
        var result = rows("SELECT 1 AS ok", List.of(), "ok");
        if (result.size() != 1 || !result.at("/0/0").isInt() || result.at("/0/0").intValue() != 1) {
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
            throw new NoSqlException("INTERRUPTED", "CrateDB request interrupted");
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new NoSqlException("TIMEOUT", "CrateDB request timed out");
        } catch (ExecutionException | CancellationException e) {
            requireOpen();
            if (e.getCause() instanceof HttpTimeoutException) {
                throw new NoSqlException("TIMEOUT", "CrateDB request timed out");
            }
            throw new NoSqlException("CONNECTION_FAILED", "CrateDB HTTP request failed");
        }
    }

    private JsonNode sql(String statement, List<?> args) throws NoSqlException {
        requireOpen();
        var payload = JSON.createObjectNode().put("stmt", statement);
        payload.set("args", JSON.valueToTree(args));
        var builder = HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
            .header("Content-Type", "application/json").header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString()));
        if (authorization != null) builder.header("Authorization", authorization);
        var response = post(builder.build());
        int status = response.statusCode();
        // Server error bodies can contain credentials, bound values or complete SQL statements.
        if (status != 200) {
            String code = switch (status) {
                case 401, 403 -> "AUTH_FAILED";
                case 409 -> "CONFLICT";
                case 400, 404 -> "SQL_ERROR";
                default -> "HTTP_ERROR";
            };
            throw new NoSqlException(code, "CrateDB returned HTTP " + status);
        }
        JsonNode body;
        try {
            body = JSON.readTree(response.body());
        } catch (IOException e) {
            throw malformed();
        }
        if (body.hasNonNull("error")) {
            String code = body.at("/error/code").asInt() == 4091 ? "CONFLICT" : "SQL_ERROR";
            throw new NoSqlException(code, "CrateDB rejected the SQL statement");
        }
        var count = body.path("rowcount");
        if (!count.isIntegralNumber() || !count.canConvertToInt()) throw malformed();
        return body;
    }

    JsonNode rows(String statement, List<?> args, String... columns) throws NoSqlException {
        var body = sql(statement, args);
        var rows = body.path("rows");
        if (!body.path("cols").equals(JSON.valueToTree(columns)) || !rows.isArray()
                || rows.size() != body.get("rowcount").intValue()) throw malformed();
        for (var row : rows) {
            if (!row.isArray() || row.size() != columns.length) throw malformed();
        }
        return rows;
    }

    int write(String target, String statement, List<?> args) throws NoSqlException {
        int count = sql(statement, args).get("rowcount").intValue();
        if (count < 0 || count > 1) throw malformed();
        if (count == 1) {
            try {
                if (sql("REFRESH TABLE " + target, List.of()).get("rowcount").intValue() < -1) throw malformed();
            } catch (NoSqlException e) {
                throw new NoSqlException("REFRESH_FAILED",
                    "CrateDB applied the write but refresh failed; verify the row before retrying");
            }
        }
        return count;
    }
}
