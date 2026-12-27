package org.dbear.vespa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.vespa.VespaDocuments.*;

final class VespaConnection implements NoSqlConnection {
    private final String id = UUID.randomUUID().toString();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final HttpClient client;
    private final URI origin;
    private final String authorization;
    private final String namespace;
    private final String type;

    VespaConnection(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        try {
            origin = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid Vespa endpoint");
        }
        if (!("http".equalsIgnoreCase(origin.getScheme()) || "https".equalsIgnoreCase(origin.getScheme()))
                || origin.getHost() == null || origin.getUserInfo() != null || origin.getQuery() != null
                || origin.getFragment() != null || origin.getPort() == 0 || origin.getPort() > 65535
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))) {
            throw invalid("Expected an HTTP(S) origin without a path, query or credentials");
        }
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty())) {
            throw invalid("Supply both Vespa username and password, or neither");
        }
        if (!anonymous && (!"https".equalsIgnoreCase(origin.getScheme()) || user.contains(":")
                || user.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))
                || password.codePoints().anyMatch(Character::isISOControl))) {
            throw invalid("Vespa Basic authentication requires HTTPS and valid credentials");
        }
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        namespace = properties == null ? null : properties.get("namespace");
        type = properties == null ? null : properties.get("documentType");
        if (namespace != null) scope(namespace, null);
        if (type != null) scope(type, null);
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return "vespa"; }
    @Override public boolean isConnected() { return !closed.get(); }
    @Override public void close() {
        if (closed.compareAndSet(false, true)) client.shutdownNow();
    }

    void ensureOpen() throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "Vespa connection is closed");
    }

    @Override
    public void ping() throws NoSqlException {
        if (!"up".equals(request("GET", "/state/v1/health", null, null).at("/status/code").textValue())) {
            throw new NoSqlException("UNAVAILABLE", "Vespa did not report healthy status");
        }
    }

    private static String scope(String supplied, String configured) throws NoSqlException {
        String name = supplied == null || supplied.isEmpty() ? configured : supplied;
        if (name == null || !name.matches("[a-zA-Z0-9_][a-zA-Z0-9_-]{0,127}")
                || (configured != null && !configured.equals(name))) {
            throw invalid("Provide a valid Vespa namespace and document type within the configured scope");
        }
        return name;
    }

    String namespace(String database) throws NoSqlException { return scope(database, namespace); }
    String documentType(String collection) throws NoSqlException { return scope(collection, type); }

    Key key(String database, String collection, String id) throws NoSqlException {
        if (id == null || !id.matches("[a-zA-Z0-9_][a-zA-Z0-9_.:@-]{0,255}")) {
            throw invalid("A single URL-safe Vespa document _id is required");
        }
        return new Key(namespace(database), documentType(collection), id);
    }

    ObjectNode read(Key key) throws NoSqlException {
        JsonNode response = request("GET", key.path(), null, key);
        if (response == null) return null;
        if (!(response.get("fields") instanceof ObjectNode fields) || fields.has("_id")) throw malformed();
        return fields;
    }

    void write(String method, Key key, ObjectNode body) throws NoSqlException {
        String path = key.path() + ("DELETE".equals(method) ? "?condition=true" : "");
        request(method, path, body, key);
    }

    private JsonNode request(String method, String path, ObjectNode body, Key key) throws NoSqlException {
        ensureOpen();
        var builder = HttpRequest.newBuilder(origin.resolve(path)).timeout(Duration.ofSeconds(10))
            .header("Accept", "application/json");
        if (authorization != null) builder.header("Authorization", authorization);
        if (body != null) {
            byte[] bytes = body.toString().getBytes(UTF_8);
            if (bytes.length > MAX_BYTES) throw invalid("Vespa requests must not exceed 1 MiB");
            builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofByteArray(bytes));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<byte[]> response = send(builder.build());
        int status = response.statusCode();
        boolean missing = status == 404 && key != null && method.equals("GET");
        if (status != 200 && !missing) {
            String code = switch (status) {
                case 401, 403 -> "AUTH_FAILED";
                case 409, 412 -> "CONFLICT";
                default -> "HTTP_ERROR";
            };
            throw new NoSqlException(code, "Vespa returned HTTP " + status);
        }
        for (String header : List.of("X-Vespa-Ignored-Operation", "X-Vespa-Ignored-Fields")) {
            if (response.headers().allValues(header).stream().anyMatch(Boolean::parseBoolean)) {
                throw new NoSqlException("IGNORED_WRITE", "Vespa ignored all or part of the document operation");
            }
        }
        try {
            JsonNode result = JSON.readTree(response.body());
            if (!(result instanceof ObjectNode)) throw malformed();
            if (key != null) key.check(result);
            return missing ? null : result;
        } catch (IOException e) {
            throw malformed();
        }
    }

    private HttpResponse<byte[]> send(HttpRequest request) throws NoSqlException {
        var pending = client.sendAsync(request, response -> new BoundedBody());
        try {
            return pending.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Vespa request interrupted");
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new NoSqlException("TIMEOUT", "Vespa request timed out");
        } catch (ExecutionException | CancellationException e) {
            throw new NoSqlException("CONNECTION_FAILED", "Vespa request failed or response exceeded 1 MiB");
        }
    }

    // Count streamed bytes too: Content-Length may be absent on chunked responses.
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining = MAX_BYTES;

        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            delegate.onSubscribe(subscription);
        }
        @Override public void onNext(List<ByteBuffer> chunks) {
            for (ByteBuffer chunk : chunks) {
                if (chunk.remaining() > remaining) {
                    subscription.cancel();
                    delegate.onError(new IOException("Vespa response limit exceeded"));
                    return;
                }
                remaining -= chunk.remaining();
            }
            delegate.onNext(chunks);
        }
        @Override public void onError(Throwable error) { delegate.onError(error); }
        @Override public void onComplete() { delegate.onComplete(); }
    }
}
