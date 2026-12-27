package org.dbear.chroma;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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

final class ChromaConnection implements NoSqlConnection {
    static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final String id = UUID.randomUUID().toString();
    private final HttpClient client;
    private final String base;
    private final String collections;
    private final Duration timeout;
    private final Map<String, String> authentication;
    private volatile boolean closed;

    ChromaConnection(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        Map<String, String> options = properties == null ? Map.of() : properties;
        base = endpoint(url);
        authentication = authHeaders(base, user, password);
        collections = "/tenants/" + scope(options, "tenant") + "/databases/" + scope(options, "database")
                + "/collections";
        try {
            int millis = Integer.parseInt(options.getOrDefault("timeoutMs", "10000"));
            if (millis < 1) throw new NumberFormatException();
            timeout = Duration.ofMillis(millis);
        } catch (NumberFormatException e) {
            throw new NoSqlException("INVALID_CONFIG", "Chroma timeoutMs must be a positive integer");
        }
        client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
        try {
            ping();
            if (!get("?limit=1").isArray()) throw invalidResponse("collection list");
        } catch (NoSqlException e) {
            close();
            throw e;
        }
    }

    private static Map<String, String> authHeaders(String base, String user, String password)
            throws NoSqlException {
        boolean basic = user != null && !user.isEmpty();
        boolean noPassword = password == null || password.isEmpty();
        if (basic && (noPassword || user.isBlank() || user.contains(":")
                || user.chars().anyMatch(Character::isISOControl)
                || password.chars().anyMatch(Character::isISOControl))) {
            throw new NoSqlException("INVALID_CONFIG", "Invalid or incomplete Chroma Basic credentials");
        }
        if (noPassword) return Map.of();
        if (!base.startsWith("https://")) {
            throw new NoSqlException("TLS_REQUIRED", "Chroma credentials require HTTPS");
        }
        if (!basic) return Map.of("x-chroma-token", password);
        byte[] pair = (user + ":" + password).getBytes(StandardCharsets.UTF_8);
        return Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString(pair));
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
            int port = uri.getPort() < 0 ? (tls ? 443 : ChromaProvider.PORT) : uri.getPort();
            return (tls ? "https://" : "http://") + uri.getHost() + ":" + port + "/api/v2";
        } catch (IllegalArgumentException e) {
            throw new NoSqlException("INVALID_URL", "Chroma requires http(s)://host:port without credentials or path");
        }
    }

    private static String scope(Map<String, String> options, String key) throws NoSqlException {
        String value = options.get(key);
        if (value == null || value.isBlank()) return "default_" + key;
        if (!validSegment(value)) throw new NoSqlException("INVALID_CONFIG", "Invalid Chroma " + key);
        return encode(value);
    }

    static String collectionPath(String name) throws NoSqlException {
        if (!validSegment(name)) throw new NoSqlException("INVALID_NAME", "Invalid Chroma collection name");
        return "/" + encode(name);
    }

    private static boolean validSegment(String name) {
        return name != null && !name.isBlank() && !name.equals(".") && !name.equals("..")
                && !name.contains("/") && !name.contains("\\") && name.chars().noneMatch(Character::isISOControl);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return "chroma"; }
    @Override public boolean isConnected() { return !closed; }

    @Override
    public void close() {
        closed = true;
        client.close();
    }

    @Override
    public void ping() throws NoSqlException {
        if (!send("GET", "/heartbeat", null).path("nanosecond heartbeat").isIntegralNumber()) {
            throw invalidResponse("heartbeat");
        }
    }

    JsonNode get(String suffix) throws NoSqlException {
        return send("GET", collections + suffix, null);
    }

    JsonNode post(String suffix, Object body) throws NoSqlException {
        return send("POST", collections + suffix, body);
    }

    void drop(String name) throws NoSqlException {
        send("DELETE", collections + collectionPath(name), null);
    }

    static NoSqlException invalidResponse(String field) {
        return new NoSqlException("INVALID_RESPONSE", "Invalid Chroma response: " + field);
    }

    private JsonNode send(String method, String path, Object body) throws NoSqlException {
        if (closed) throw new NoSqlException("CONNECTION_CLOSED", "Chroma connection is closed");
        HttpResponse<byte[]> response;
        try {
            var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout);
            authentication.forEach(request::header);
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
            throw new NoSqlException("INVALID_REQUEST", "Invalid Chroma request data or headers");
        } catch (TimeoutException e) {
            throw new NoSqlException("TIMEOUT", "Chroma request timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Chroma request interrupted");
        } catch (ExecutionException | CancellationException e) {
            if (e.getCause() instanceof HttpTimeoutException) {
                throw new NoSqlException("TIMEOUT", "Chroma request timed out");
            }
            if (closed) throw new NoSqlException("CONNECTION_CLOSED", "Chroma connection is closed");
            throw new NoSqlException("CONNECTION_FAILED", "Chroma HTTP transport failed");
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
            throw new NoSqlException(code, "Chroma " + method + " failed (HTTP " + status + ")");
        }
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw invalidResponse("expected JSON");
        }
    }
}
