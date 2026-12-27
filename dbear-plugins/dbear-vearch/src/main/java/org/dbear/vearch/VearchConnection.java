package org.dbear.vearch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class VearchConnection implements NoSqlConnection {
    static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final String id = UUID.randomUUID().toString();
    private final HttpClient client;
    private final String base;
    private final Duration timeout;
    private final String authorization;
    final String database;
    final String spaces;
    private volatile boolean closed;

    VearchConnection(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        Map<String, String> options = properties == null ? Map.of() : properties;
        base = endpoint(url);
        database = options.get("database");
        if (!validName(database)) throw new NoSqlException("INVALID_CONFIG", "Vearch requires a database name");
        spaces = "/dbs/" + database + "/spaces";
        boolean hasUser = user != null && !user.isBlank();
        boolean hasPassword = password != null && !password.isEmpty();
        if (hasUser != hasPassword || (hasUser && user.contains(":"))) {
            throw new NoSqlException("INVALID_CONFIG", "Vearch Basic authentication requires a username and password");
        }
        if (hasUser && !base.startsWith("https://")) {
            throw new NoSqlException("TLS_REQUIRED", "Vearch Basic authentication requires HTTPS");
        }
        authorization = hasUser ? "Basic " + Base64.getEncoder().encodeToString(
                (user + ":" + password).getBytes(StandardCharsets.UTF_8)) : null;
        try {
            int millis = Integer.parseInt(options.getOrDefault("timeoutMs", "10000"));
            if (millis < 1) throw new NumberFormatException();
            timeout = Duration.ofMillis(millis);
        } catch (NumberFormatException e) {
            throw new NoSqlException("INVALID_CONFIG", "Vearch timeoutMs must be a positive integer");
        }
        client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
        try {
            ping();
        } catch (NoSqlException e) {
            close();
            throw e;
        }
    }

    private static String endpoint(String url) throws NoSqlException {
        try {
            URI uri = URI.create(url == null ? "" : url);
            boolean tls = "https".equalsIgnoreCase(uri.getScheme());
            if ((!tls && !"http".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !uri.getRawPath().matches("/?") || uri.getRawAuthority().endsWith(":")
                    || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw new IllegalArgumentException();
            }
            int port = uri.getPort() < 0 ? (tls ? 443 : VearchProvider.PORT) : uri.getPort();
            return (tls ? "https://" : "http://") + uri.getHost() + ":" + port;
        } catch (IllegalArgumentException e) {
            throw new NoSqlException("INVALID_URL", "Vearch requires http(s)://host:port without credentials or path");
        }
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return "vearch"; }
    @Override public boolean isConnected() { return !closed; }

    @Override
    public void close() {
        closed = true;
        client.close();
    }

    @Override
    public void ping() throws NoSqlException {
        listSpaces();
    }

    static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z][A-Za-z0-9_-]*");
    }

    JsonNode listSpaces() throws NoSqlException {
        JsonNode data = get(spaces);
        if (!data.isArray() && !data.isNull()) throw invalidResponse("space list");
        return data;
    }

    JsonNode get(String path) throws NoSqlException {
        return send("GET", path, null);
    }

    JsonNode post(String path, Object body) throws NoSqlException {
        return send("POST", path, body);
    }

    void delete(String path) throws NoSqlException {
        send("DELETE", path, null);
    }

    static NoSqlException invalidResponse(String field) {
        return new NoSqlException("INVALID_RESPONSE", "Invalid Vearch response: " + field);
    }

    private JsonNode send(String method, String path, Object body) throws NoSqlException {
        if (closed) throw new NoSqlException("CONNECTION_CLOSED", "Vearch connection is closed");
        HttpResponse<byte[]> response;
        try {
            var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout);
            if (authorization != null) request.header("Authorization", authorization);
            if (body != null) request.header("Content-Type", "application/json");
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
            // HttpRequest.timeout alone can leave a stalled response body blocking on JDK 21.
            var pending = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            try {
                response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } finally {
                if (!pending.isDone()) pending.cancel(true);
            }
        } catch (IllegalArgumentException | JsonProcessingException e) {
            throw new NoSqlException("INVALID_REQUEST", "Invalid Vearch request data or headers");
        } catch (TimeoutException e) {
            throw new NoSqlException("TIMEOUT", "Vearch request timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Vearch request interrupted");
        } catch (ExecutionException | CancellationException e) {
            if (e.getCause() instanceof HttpTimeoutException) {
                throw new NoSqlException("TIMEOUT", "Vearch request timed out");
            }
            if (closed) throw new NoSqlException("CONNECTION_CLOSED", "Vearch connection is closed");
            throw new NoSqlException("CONNECTION_FAILED", "Vearch HTTP transport failed");
        }

        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            String code = switch (status) {
                case 400, 422 -> "INVALID_REQUEST";
                case 401 -> "AUTH_FAILED";
                case 403 -> "ACCESS_DENIED";
                case 404 -> "NOT_FOUND";
                case 409 -> "CONFLICT";
                case 429 -> "RATE_LIMITED";
                default -> "HTTP_ERROR";
            };
            // Do not surface response bodies: proxies may echo submitted credentials.
            throw new NoSqlException(code, "Vearch " + method + " failed (HTTP " + status + ")");
        }
        try {
            JsonNode envelope = JSON.readTree(response.body());
            JsonNode code = envelope.path("code");
            if (!code.isIntegralNumber() || !code.canConvertToInt()) throw invalidResponse("status code");
            if (code.intValue() != 0) {
                throw new NoSqlException("VEARCH_ERROR", "Vearch " + method + " failed (code " + code.intValue() + ")");
            }
            return envelope.path("data");
        } catch (IOException e) {
            throw invalidResponse("expected JSON");
        }
    }
}
