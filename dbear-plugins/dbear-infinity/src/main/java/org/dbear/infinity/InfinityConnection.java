package org.dbear.infinity;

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
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;

final class InfinityConnection implements NoSqlConnection {
    static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private final String id = UUID.randomUUID().toString();
    private final URI database;
    private final String authorization;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    InfinityConnection(String url, String user, String password, Map<String, String> settings)
            throws NoSqlException {
        String db = settings == null ? "default_db" : settings.getOrDefault("database", "default_db");
        database = origin(url).resolve("/databases/" + identifier(db));
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty()) || (!anonymous && user.contains(":"))) {
            throw invalid("Supply both HTTP username and password, or neither");
        }
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    static String identifier(String value) throws NoSqlException {
        if (value == null || !value.matches("[a-z][a-z0-9_]{0,127}")) {
            throw invalid("Expected a lowercase Infinity identifier");
        }
        return value;
    }

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected Infinity response");
    }

    private static URI origin(String url) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid Infinity URL");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected an Infinity HTTP(S) origin without credentials or path");
        }
        return uri;
    }

    @Override
    public String getConnectionId() { return id; }

    @Override
    public String getDriverId() { return "infinity"; }

    @Override
    public boolean isConnected() { return !closed.get(); }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) client.close();
    }

    @Override
    public void ping() throws NoSqlException {
        var result = request("GET", "", null);
        if (result.has("database_name") && !database.getPath().equals("/databases/" + result.path("database_name").asText())) {
            throw malformed();
        }
    }

    JsonNode request(String method, String path, JsonNode body) throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "Infinity connection closed");
        var request = HttpRequest.newBuilder(URI.create(database + path))
            .timeout(Duration.ofSeconds(20)).header("Accept", "application/json");
        if (authorization != null) request.header("Authorization", authorization);
        var publisher = HttpRequest.BodyPublishers.noBody();
        if (body != null) {
            byte[] encoded = body.toString().getBytes(UTF_8);
            if (encoded.length > MAX_BYTES) throw invalid("Infinity request exceeds 4 MiB");
            request.header("Content-Type", "application/json");
            publisher = HttpRequest.BodyPublishers.ofByteArray(encoded);
        }
        HttpResponse<byte[]> response;
        try {
            response = client.send(request.method(method, publisher).build(), info -> new LimitedBody());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "Infinity request interrupted");
        } catch (IOException e) {
            throw new NoSqlException("CONNECTION_FAILED", "Infinity HTTP request failed");
        }
        if (response.statusCode() != 200) {
            throw new NoSqlException("HTTP_ERROR", "Infinity returned HTTP " + response.statusCode());
        }
        JsonNode result;
        try {
            result = JSON.readTree(response.body());
        } catch (IOException e) {
            throw malformed();
        }
        var error = result.path("error_code");
        if (!error.isInt()) throw malformed();
        if (error.intValue() != 0) {
            throw new NoSqlException("INFINITY_ERROR", "Infinity returned error " + error.intValue());
        }
        return result;
    }

    // Enforce the limit even when the server uses chunked transfer without Content-Length.
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining = MAX_BYTES;

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            delegate.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> chunks) {
            for (ByteBuffer chunk : chunks) {
                remaining -= chunk.remaining();
                if (remaining < 0) {
                    subscription.cancel();
                    onError(new IOException("Infinity response exceeds 4 MiB"));
                    return;
                }
            }
            delegate.onNext(chunks);
        }

        @Override
        public CompletionStage<byte[]> getBody() { return delegate.getBody(); }

        @Override
        public void onError(Throwable cause) { delegate.onError(cause); }

        @Override
        public void onComplete() { delegate.onComplete(); }
    }
}
