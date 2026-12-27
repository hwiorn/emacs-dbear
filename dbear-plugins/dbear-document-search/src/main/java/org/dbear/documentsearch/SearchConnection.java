package org.dbear.documentsearch;

import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.documentsearch.SearchDocuments.*;

final class SearchConnection implements NoSqlConnection {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private final String id = UUID.randomUUID().toString();
    private final String driverId;
    private final URI endpoint;
    private final String authorization;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    SearchConnection(String driverId, String url, String user, String password) throws NoSqlException {
        this.driverId = driverId;
        endpoint = origin(url);
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty()) || (!anonymous && user.contains(":"))) {
            throw invalid("Supply both username and password, or neither");
        }
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private static URI origin(String url) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Malformed document search URL");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected an HTTP(S) origin without credentials or path");
        }
        return uri;
    }

    @Override
    public String getConnectionId() { return id; }

    @Override
    public String getDriverId() { return driverId; }

    @Override
    public boolean isConnected() { return !closed.get(); }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) client.shutdownNow();
    }

    void requireOpen() throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "Document search connection closed");
    }

    @Override
    public void ping() throws NoSqlException {
        if (get("/").at("/version/number").asText().isBlank()) throw malformed();
    }

    ObjectNode get(String path) throws NoSqlException {
        return request("GET", path, null);
    }

    ObjectNode request(String method, String path, ObjectNode data) throws NoSqlException {
        requireOpen();
        var payload = data == null ? HttpRequest.BodyPublishers.noBody() :
            HttpRequest.BodyPublishers.ofString(data.toString());
        var builder = HttpRequest.newBuilder(endpoint.resolve(path)).timeout(TIMEOUT)
            .header("Accept", "application/json").method(method, payload);
        if (data != null) builder.header("Content-Type", "application/json");
        if (authorization != null) builder.header("Authorization", authorization);
        var response = send(builder.build());
        int status = response.statusCode();
        boolean lookup = method.equals("GET") && path.contains("/_doc/");
        boolean missing = lookup && status == 404;
        if (!missing && status != 200 && status != 201) throw httpError(status);

        // Errors may echo credentials, query inputs or documents. Never forward the body.
        try {
            if (JSON.readTree(response.body()) instanceof ObjectNode body && !body.hasNonNull("error")) {
                if (lookup && (!body.path("found").isBoolean() || body.get("found").booleanValue() == missing)) {
                    throw malformed();
                }
                return body;
            }
        } catch (IOException e) {
            throw malformed();
        }
        if (missing) throw httpError(status);
        throw malformed();
    }

    private HttpResponse<byte[]> send(HttpRequest request) throws NoSqlException {
        var future = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            // Bound body reads as well as the time to receive HTTP headers.
            return future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Document search request interrupted");
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new NoSqlException("TIMEOUT", "Document search request timed out");
        } catch (ExecutionException | CancellationException e) {
            requireOpen();
            if (e.getCause() instanceof HttpTimeoutException) {
                throw new NoSqlException("TIMEOUT", "Document search request timed out");
            }
            throw new NoSqlException("CONNECTION_FAILED", "Document search HTTP request failed");
        }
    }

    private static NoSqlException httpError(int status) {
        String code = switch (status) {
            case 401, 403 -> "AUTH_FAILED";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            default -> "HTTP_ERROR";
        };
        return new NoSqlException(code, "Document search returned HTTP " + status);
    }
}
