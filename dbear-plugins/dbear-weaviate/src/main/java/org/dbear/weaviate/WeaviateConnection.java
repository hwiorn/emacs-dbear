package org.dbear.weaviate;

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
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class WeaviateConnection implements NoSqlConnection {
    static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final String id = UUID.randomUUID().toString();
    private final HttpClient client;
    private final String base;
    private final Duration timeout;
    private final String token;
    private volatile boolean closed;

    WeaviateConnection(String url, String password, Map<String, String> properties) throws NoSqlException {
        Map<String, String> options = properties == null ? Map.of() : properties;
        base = endpoint(url);
        token = password == null ? "" : password;
        if (!token.isEmpty() && !base.startsWith("https://")) {
            throw new NoSqlException("TLS_REQUIRED", "Weaviate API tokens require HTTPS");
        }
        try {
            int millis = Integer.parseInt(options.getOrDefault("timeoutMs", "10000"));
            if (millis < 1) throw new NumberFormatException();
            timeout = Duration.ofMillis(millis);
        } catch (NumberFormatException e) {
            throw new NoSqlException("INVALID_CONFIG", "Weaviate timeoutMs must be a positive integer");
        }
        client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
        try {
            ping();
            schema();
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
            int port = uri.getPort() < 0 ? (tls ? 443 : WeaviateProvider.PORT) : uri.getPort();
            return (tls ? "https://" : "http://") + uri.getHost() + ":" + port + "/v1";
        } catch (IllegalArgumentException e) {
            throw new NoSqlException("INVALID_URL", "Weaviate requires http(s)://host:port without credentials or path");
        }
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return "weaviate"; }
    @Override public boolean isConnected() { return !closed; }

    @Override
    public void close() {
        closed = true;
        client.close();
    }

    @Override
    public void ping() throws NoSqlException {
        if (get("/meta").path("version").asText("").isBlank()) throw invalidResponse("server version");
    }

    JsonNode schema() throws NoSqlException {
        JsonNode schema = get("/schema");
        JsonNode classes = schema.path("classes");
        if (!schema.isObject() || (!classes.isArray() && !classes.isNull() && !classes.isMissingNode())) {
            throw invalidResponse("schema");
        }
        return classes;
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
        return new NoSqlException("INVALID_RESPONSE", "Invalid Weaviate response: " + field);
    }

    private JsonNode send(String method, String path, Object body) throws NoSqlException {
        if (closed) throw new NoSqlException("CONNECTION_CLOSED", "Weaviate connection is closed");
        HttpResponse<byte[]> response;
        try {
            var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout);
            if (!token.isEmpty()) request.header("Authorization", "Bearer " + token);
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
            throw new NoSqlException("INVALID_REQUEST", "Invalid Weaviate request data or headers");
        } catch (TimeoutException e) {
            throw new NoSqlException("TIMEOUT", "Weaviate request timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Weaviate request interrupted");
        } catch (ExecutionException | CancellationException e) {
            if (e.getCause() instanceof HttpTimeoutException) {
                throw new NoSqlException("TIMEOUT", "Weaviate request timed out");
            }
            if (closed) throw new NoSqlException("CONNECTION_CLOSED", "Weaviate connection is closed");
            throw new NoSqlException("CONNECTION_FAILED", "Weaviate HTTP transport failed");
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
            throw new NoSqlException(code, "Weaviate " + method + " failed (HTTP " + status + ")");
        }
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw invalidResponse("expected JSON");
        }
    }
}
