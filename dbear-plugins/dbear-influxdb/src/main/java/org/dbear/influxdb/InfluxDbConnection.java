package org.dbear.influxdb;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.influxdb.InfluxPoints.*;

final class InfluxDbConnection implements NoSqlConnection {
    private final String id = UUID.randomUUID().toString();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final HttpClient client;
    private final URI origin;
    private final String org;
    private final String token;
    final String bucket;

    InfluxDbConnection(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        Map<String, String> options = properties == null ? Map.of() : properties;
        try {
            origin = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid InfluxDB URL");
        }
        if (!("http".equalsIgnoreCase(origin.getScheme()) || "https".equalsIgnoreCase(origin.getScheme()))
                || origin.getHost() == null || origin.getUserInfo() != null || origin.getQuery() != null
                || origin.getFragment() != null || origin.getPort() == 0 || origin.getPort() > 65535
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))) {
            throw invalid("Expected an InfluxDB HTTP(S) origin without credentials or path");
        }
        String organization = options.getOrDefault("org", user);
        if (organization == null || organization.isBlank() || organization.length() > 255
                || (user != null && !user.isEmpty() && !organization.equals(user))) {
            throw invalid("Supply one InfluxDB organization name");
        }
        org = URLEncoder.encode(organization, UTF_8);
        bucket = identifier(options.get("database"));
        if (password == null || !password.matches("[!-~]{1,2048}")) {
            throw invalid("Supply the InfluxDB token as password");
        }
        token = password;
        client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public String getConnectionId() { return id; }

    @Override
    public String getDriverId() { return "influxdb2"; }

    @Override
    public boolean isConnected() { return !closed.get(); }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) client.shutdownNow();
    }

    @Override
    public void ping() throws NoSqlException {
        var body = send("buckets?org=" + org + "&name=" + bucket, null, null, 200);
        try {
            var buckets = JSON.readTree(body).path("buckets");
            if (!buckets.isArray() || buckets.size() != 1 || !bucket.equals(buckets.path(0).path("name").textValue())) {
                throw new NoSqlException("BUCKET_NOT_FOUND", "InfluxDB bucket not found or not accessible");
            }
        } catch (IOException e) {
            throw malformed();
        }
    }

    String query(String flux) throws NoSqlException {
        return send("query?org=" + org, "application/vnd.flux", flux, 200);
    }

    void write(String line) throws NoSqlException {
        send("write?org=" + org + "&bucket=" + bucket + "&precision=ns", "text/plain; charset=utf-8", line, 204);
    }

    void delete(String payload) throws NoSqlException {
        send("delete?org=" + org + "&bucket=" + bucket, "application/json", payload, 204);
    }

    private String send(String path, String type, String body, int expected) throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "InfluxDB connection closed");
        var request = HttpRequest.newBuilder(origin.resolve("/api/v2/" + path))
            .timeout(Duration.ofSeconds(15))
            .header("Authorization", "Token " + token)
            .header("Accept", path.startsWith("query?") ? "application/csv" : "application/json");
        if (body != null) request.header("Content-Type", type).POST(HttpRequest.BodyPublishers.ofString(body));
        var pending = client.sendAsync(request.build(), info -> new BoundedBody());
        try {
            var response = pending.get(15, TimeUnit.SECONDS);
            int status = response.statusCode();
            if (status != expected) {
                String code = status == 401 || status == 403 ? "AUTH_FAILED" : "HTTP_ERROR";
                throw new NoSqlException(code, "InfluxDB returned HTTP " + status);
            }
            return response.body();
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "InfluxDB request interrupted");
        } catch (TimeoutException | ExecutionException | CancellationException e) {
            pending.cancel(true);
            // The endpoint, request headers and error bodies may contain credentials.
            throw new NoSqlException("CONNECTION_FAILED", "InfluxDB HTTP request failed");
        }
    }

    // Bound chunked responses as well as those with a Content-Length.
    private static final class BoundedBody implements HttpResponse.BodySubscriber<String> {
        private final CompletableFuture<String> result = new CompletableFuture<>();
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override
        public CompletionStage<String> getBody() { return result; }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> chunks) {
            for (var chunk : chunks) {
                if (chunk.remaining() > 1_048_576 - buffer.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("InfluxDB response too large"));
                    return;
                }
                var bytes = new byte[chunk.remaining()];
                chunk.get(bytes);
                buffer.writeBytes(bytes);
            }
        }

        @Override
        public void onError(Throwable error) { result.completeExceptionally(error); }

        @Override
        public void onComplete() { result.complete(buffer.toString(UTF_8)); }
    }
}
