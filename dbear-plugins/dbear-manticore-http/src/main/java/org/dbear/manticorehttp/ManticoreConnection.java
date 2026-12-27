package org.dbear.manticorehttp;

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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Base64;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.manticorehttp.ManticoreDocuments.*;

final class ManticoreConnection implements NoSqlConnection {
    private final String id = UUID.randomUUID().toString();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final HttpClient client;
    private final URI origin;
    private final String table;
    private final String authorization;

    ManticoreConnection(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        try {
            origin = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid Manticore HTTP endpoint");
        }
        boolean secure = "https".equalsIgnoreCase(origin.getScheme());
        if (!(secure || "http".equalsIgnoreCase(origin.getScheme()))
                || origin.getHost() == null || origin.getUserInfo() != null || origin.getQuery() != null
                || origin.getFragment() != null || origin.getPort() == 0 || origin.getPort() > 65535
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))) {
            throw invalid("Expected an HTTP(S) origin without credentials, path or query");
        }
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty()) || (!anonymous && (!secure || user.contains(":")))) {
            throw invalid("Manticore Basic authentication requires HTTPS and a username and password");
        }
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        table = properties == null ? null : properties.get("table");
        if (table != null) table("default", table);
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return "manticore-http"; }
    @Override public boolean isConnected() { return !closed.get(); }
    @Override public void close() {
        if (closed.compareAndSet(false, true)) client.shutdownNow();
    }

    void ensureOpen() throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "Manticore connection is closed");
    }

    @Override
    public void ping() throws NoSqlException {
        if (request("/", null).at("/version/number").asText("").isBlank()) {
            throw new NoSqlException("INVALID_RESPONSE", "Manticore version unavailable");
        }
    }

    String table(String database, String collection) throws NoSqlException {
        if (database != null && !database.isEmpty() && !"default".equals(database)) {
            throw invalid("Manticore HTTP supports only the default database");
        }
        var name = collection == null || collection.isEmpty() ? table : collection;
        if (name == null || !name.matches("[a-zA-Z_][a-zA-Z0-9_]{0,127}") || (table != null && !table.equals(name))) {
            throw invalid("Provide a single valid Manticore table within the configured scope");
        }
        return name;
    }

    ObjectNode request(String path, ObjectNode body) throws NoSqlException {
        ensureOpen();
        var builder = HttpRequest.newBuilder(origin.resolve(path)).timeout(Duration.ofSeconds(10))
            .header("Accept", "application/json");
        if (authorization != null) builder.header("Authorization", authorization);
        if (body != null) {
            byte[] bytes = body.toString().getBytes(UTF_8);
            if (bytes.length > MAX_BYTES) throw invalid("Manticore requests must not exceed 1 MiB");
            builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(bytes));
        }
        var response = send(builder.build());
        int status = response.statusCode();
        if (status != 200 && !(status == 201 && "/insert".equals(path))) {
            var code = switch (status) {
                case 401, 403 -> "AUTH_FAILED";
                case 404 -> "NOT_FOUND";
                case 409 -> "CONFLICT";
                case 408, 504 -> "TIMEOUT";
                case 429 -> "RATE_LIMITED";
                default -> "HTTP_ERROR";
            };
            throw new NoSqlException(code, "Manticore returned HTTP " + status);
        }
        try {
            if (!(JSON.readTree(response.body()) instanceof ObjectNode result)) throw malformed();
            if (result.hasNonNull("error") || result.path("errors").asBoolean()) {
                throw new NoSqlException("QUERY_ERROR", "Manticore rejected the document operation");
            }
            if (result.path("timed_out").asBoolean()) {
                throw new NoSqlException("TIMEOUT", "Manticore search timed out");
            }
            return result;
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
            throw new NoSqlException("INTERRUPTED", "Manticore request interrupted");
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new NoSqlException("TIMEOUT", "Manticore request timed out");
        } catch (ExecutionException | CancellationException e) {
            throw new NoSqlException("CONNECTION_FAILED", "Manticore request failed or response exceeded 1 MiB");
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
                    delegate.onError(new IOException("Manticore response limit exceeded"));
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
