package org.dbear.couchdb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.couchdb.CouchDocuments.*;

final class CouchDbConnection implements NoSqlConnection {
    private final String id = UUID.randomUUID().toString();
    private final URI origin;
    private final String defaultDatabase;
    private final String username;
    private final String authorization;
    private final HttpClient client;
    private final AtomicBoolean closed = new AtomicBoolean();

    CouchDbConnection(String url, String user, String password, Map<String, String> settings)
            throws NoSqlException {
        origin = origin(url);
        defaultDatabase = settings == null ? null : settings.get("database");
        if (defaultDatabase != null && !defaultDatabase.isEmpty()) databaseName(defaultDatabase);
        boolean anonymous = user == null || user.isEmpty();
        if (anonymous != (password == null || password.isEmpty()) || (!anonymous && user.contains(":"))) {
            throw invalid("Supply both CouchDB username and password, or neither");
        }
        username = anonymous ? null : user;
        authorization = anonymous ? null :
            "Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(UTF_8));
        client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    private static URI origin(String url) throws NoSqlException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid CouchDB URL");
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
            throw invalid("Expected a CouchDB HTTP(S) origin without credentials or path");
        }
        return uri;
    }

    @Override
    public String getConnectionId() { return id; }

    @Override
    public String getDriverId() { return "couchdb"; }

    @Override
    public boolean isConnected() { return !closed.get(); }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) client.close();
    }

    @Override
    public void ping() throws NoSqlException {
        JsonNode session = request("/_session", null, 200);
        JsonNode user = session.path("userCtx").path("name");
        if (!session.path("ok").booleanValue() || !(user.isTextual() || user.isNull())) throw malformed();
        if (username != null && !username.equals(user.textValue())) {
            throw new NoSqlException("AUTH_FAILED", "CouchDB did not authenticate the requested user");
        }
    }

    String database(String database) throws NoSqlException {
        return databaseName(database == null || database.isEmpty() ? defaultDatabase : database);
    }

    static String path(String database) {
        return "/" + URLEncoder.encode(database, UTF_8);
    }

    JsonNode request(String path, ObjectNode body, int expected) throws NoSqlException {
        if (closed.get()) throw new NoSqlException("CONNECTION_CLOSED", "CouchDB connection closed");
        var request = HttpRequest.newBuilder(origin.resolve(path))
            .timeout(Duration.ofSeconds(30))
            .header("Accept", "application/json");
        if (authorization != null) request.header("Authorization", authorization);
        if (body != null) {
            request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        }
        HttpResponse<byte[]> response;
        try {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoSqlException("INTERRUPTED", "CouchDB request interrupted");
        } catch (IOException e) {
            throw new NoSqlException("CONNECTION_FAILED", "CouchDB HTTP request failed");
        }
        // Never forward a raw error body: it can include document contents or credentials.
        int status = response.statusCode();
        if (status != expected) {
            String code = switch (status) {
                case 401, 403 -> "AUTH_FAILED";
                case 404 -> "NOT_FOUND";
                case 409 -> "CONFLICT";
                default -> "HTTP_ERROR";
            };
            throw new NoSqlException(code, "CouchDB returned HTTP " + status);
        }
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw malformed();
        }
    }
}
