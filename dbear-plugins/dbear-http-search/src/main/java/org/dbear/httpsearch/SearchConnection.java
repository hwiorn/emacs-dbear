package org.dbear.httpsearch;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static org.dbear.httpsearch.SearchDocuments.*;

final class SearchConnection implements NoSqlConnection {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private final String id = UUID.randomUUID().toString();
    private final SearchProvider provider;
    private final URI origin;
    private final String key;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    SearchConnection(SearchProvider provider, String url, String key) throws NoSqlException {
        this.provider = provider;
        this.origin = origin(url);
        if (key != null && !key.isEmpty() && !key.matches("[!-~]+")) throw invalid("Invalid API key");
        this.key = key;
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();
    }

    private static URI origin(String address) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(address == null ? "" : address);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid search URL");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected an HTTP(S) origin without credentials, path or query");
        }
        return uri;
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return provider.getDriverId(); }
    @Override public boolean isConnected() { return !closed.get(); }
    @Override public void ping() throws NoSqlException { provider.catalog(this, true); }
    @Override public void close() {
        if (closed.compareAndSet(false, true)) client.shutdownNow();
    }

    JsonNode get(String path) throws NoSqlException {
        return send("GET", path, null, false);
    }

    JsonNode send(String method, String path, JsonNode payload, boolean allowMissing) throws NoSqlException {
        return send(method, path, payload, allowMissing ? provider::missing : error -> false);
    }

    JsonNode send(String method, String path, JsonNode payload, Predicate<JsonNode> missing) throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "Search connection closed");
        var request = HttpRequest.newBuilder(origin.resolve(path)).timeout(TIMEOUT)
            .header("Accept", "application/json");
        if (key != null && !key.isEmpty()) provider.authenticate(request, key);
        if (payload != null) request.header("Content-Type", "application/json");
        request.method(method, payload == null ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(payload.toString()));
        var pending = client.sendAsync(request.build(), ignored -> new LimitedBody());
        HttpResponse<byte[]> response;
        try {
            response = pending.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Search request interrupted");
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new NoSqlException("TIMEOUT", "Search request timed out");
        } catch (ExecutionException | CancellationException e) {
            throw new NoSqlException("CONNECTION_FAILED", "Search HTTP request failed");
        }
        // Never forward response text or parser exceptions: servers may echo API keys.
        int status = response.statusCode();
        if (status == 404 && missing.test(parse(response.body()))) return null;
        if (status == 409) throw new NoSqlException("CONFLICT", "Search operation conflicted with existing data (HTTP 409)");
        if (status < 200 || status >= 300) {
            String code = status == 401 || status == 403 ? "AUTH_FAILED" : "HTTP_ERROR";
            throw new NoSqlException(code, "Search server returned HTTP " + status);
        }
        return parse(response.body());
    }

    private static JsonNode parse(byte[] bytes) throws NoSqlException {
        try {
            JsonNode value = JSON.readTree(bytes);
            if (value != null && (value.isObject() || value.isArray())) return value;
        } catch (IOException e) {
            throw malformed();
        }
        throw malformed();
    }

    // Bound chunked bodies as well as responses with a declared Content-Length.
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long remaining = 8 * 1024 * 1024;

        @Override public CompletionStage<byte[]> getBody() { return body.getBody(); }
        @Override public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            body.onSubscribe(subscription);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                remaining -= buffer.remaining();
                if (remaining < 0) {
                    subscription.cancel();
                    onError(new IOException("Search response exceeds 8 MiB"));
                    return;
                }
            }
            body.onNext(buffers);
        }
        @Override public void onError(Throwable failure) { body.onError(failure); }
        @Override public void onComplete() { body.onComplete(); }
    }
}
