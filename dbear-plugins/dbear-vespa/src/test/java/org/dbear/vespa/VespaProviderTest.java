package org.dbear.vespa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentLinkedQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class VespaProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String HEALTH = "{\"status\":{\"code\":\"up\"}}";
    private static final String PATH = "/document/v1/demo/music/docid/a-1";
    private static final String ACK = "{\"id\":\"id:demo:music::a-1\",\"pathId\":\"" + PATH + "\"}";
    private static final String FILTER = "{\"_id\":\"a-1\"}";
    private static final String DOC = "{\"_id\":\"a-1\",\"title\":\"First\",\"year\":2001}";
    private static final String PATCH = "{\"$set\":{\"title\":\"Second\"}}";
    private static final Map<String, String> SCOPE = Map.of("namespace", "demo", "documentType", "music");

    private record Request(String method, String uri, String authorization, JsonNode body) {}
    private record Reply(int status, String body, String header) {}

    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private DocumentProvider db;
    private HttpServer server;
    private String endpoint;

    @BeforeEach
    void start() throws Exception {
        db = ServiceLoader.load(NoSqlDriverProvider.class).stream().map(ServiceLoader.Provider::get)
            .filter(p -> p.getDriverId().equals("vespa")).map(DocumentProvider.class::cast)
            .findFirst().orElseThrow(() -> new AssertionError("Missing Vespa DocumentProvider"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Authorization"), JSON.readTree(exchange.getRequestBody())));
                Reply reply = replies.poll();
                if (reply == null) reply = new Reply(500, "Unexpected request", null);
                if (reply.header != null) exchange.getResponseHeaders().set(reply.header, "true");
                if (reply.status == 307) exchange.getResponseHeaders().set("Location", endpoint + "/redirect");
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                byte[] bytes = reply.body.getBytes(UTF_8);
                exchange.sendResponseHeaders(reply.status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private void reply(int status, String body) {
        replies.add(new Reply(status, body, null));
    }

    private void found(String title) {
        reply(200, "{\"id\":\"id:demo:music::a-1\",\"fields\":{\"title\":\"" + title + "\",\"year\":2001}}");
    }

    private JsonNode expect(String method, String path) {
        Request request = requests.remove();
        assertEquals(method, request.method);
        assertEquals(path, request.uri);
        assertNull(request.authorization);
        return request.body;
    }

    private NoSqlConnection connect() throws Exception {
        reply(200, HEALTH);
        var connection = db.connect(endpoint + "/", null, null, SCOPE);
        expect("GET", "/state/v1/health");
        return connection;
    }

    @Test
    void exposesConfiguredScopeAndClosesWithoutDeploying() throws Exception {
        assertEquals("Vespa", db.getDriverName());
        assertEquals(NoSqlCategory.DOCUMENT, db.getCategory());
        assertEquals("http://localhost:8080", db.buildUrl(Map.of()));
        assertTrue(db.getMavenArtifacts().isEmpty());
        var conn = connect();
        try (conn) {
            assertTrue(conn.isConnected());
            assertEquals("vespa", conn.getDriverId());
            assertEquals(List.of("demo"), db.listDatabases(conn));
            assertEquals("music", db.listCollections(conn, "demo").getFirst().name());
        }
        assertFalse(conn.isConnected());
        assertThrows(NoSqlException.class, conn::ping);
        assertThrows(NoSqlException.class, () -> db.listDatabases(conn));
        assertTrue(requests.isEmpty());
    }

    @Test
    void acceptsProxyCredentialsOnlyAsASafeCompleteHttpsPair() throws Exception {
        String https = "https://127.0.0.1:" + server.getAddress().getPort();
        for (String username : new String[]{null, "", " ", "user:name", "user\nname", "user name"}) {
            var error = assertThrows(NoSqlException.class,
                () -> new VespaConnection(https, username, "synthetic", SCOPE));
            assertEquals("INVALID_ARGUMENT", error.getErrorCode());
            assertFalse(error.getMessage().contains("synthetic"));
        }
        for (String password : new String[]{null, "", "invalid\r\nvalue"}) {
            assertThrows(NoSqlException.class, () -> new VespaConnection(https, "reader", password, SCOPE));
        }
        assertThrows(NoSqlException.class, () -> new VespaConnection(endpoint, "reader", "synthetic", SCOPE));
        try (var connection = new VespaConnection(https, "reader@example.test", "synthetic:value", SCOPE)) {
            assertTrue(connection.isConnected());
        }
        assertTrue(requests.isEmpty());
    }

    @Test
    void onlyAcceptsCleanOriginsHealthyNodesAndSupportedAuth() {
        for (String url : List.of("file:///tmp", endpoint + "/application/v2", endpoint + "?token=secret",
                "http://user:secret@localhost:8080", "http://localhost:65536", endpoint + "#secret")) {
            var error = assertThrows(NoSqlException.class, () -> db.connect(url, null, null, SCOPE));
            assertFalse(error.getMessage().contains("secret"));
        }
        assertThrows(NoSqlException.class, () -> db.connect(endpoint, "user", "secret", SCOPE));
        assertThrows(NoSqlException.class, () -> db.connect(endpoint, null, null, Map.of("namespace", "..")));
        assertTrue(requests.isEmpty());
        reply(200, "{\"status\":{\"code\":\"down\"}}");
        assertThrows(NoSqlException.class, () -> db.connect(endpoint, null, null, SCOPE));
        expect("GET", "/state/v1/health");
        reply(307, HEALTH);
        assertThrows(NoSqlException.class, () -> db.connect(endpoint, null, null, SCOPE));
        expect("GET", "/state/v1/health");
        assertTrue(requests.isEmpty());
    }

    @Test
    void usesCreateOnlyPutAndChecksTheReturnedIdAndFields() throws Exception {
        try (var conn = connect()) {
            reply(200, ACK);
            found("First");
            assertEquals(List.of("a-1"), db.insertOne(conn, "demo", "music", DOC).insertedIds());
            assertEquals(JSON.readTree("""
                {"create":true,"condition":"false","fields":{"title":"First","year":2001}}
                """), expect("POST", PATH));
            expect("GET", PATH);
            reply(412, "{\"message\":\"secret\"}");
            var failed = assertThrows(NoSqlException.class, () -> db.insertOne(conn, "demo", "music", DOC));
            assertEquals("CONFLICT", failed.getErrorCode());
            assertFalse(failed.getMessage().contains("secret"));
            expect("POST", PATH);
            assertTrue(requests.isEmpty(), "must not retry as an unconditional put");
        }
    }

    @Test
    void mapsExactIdAndOnlyUpdatesRequestedFields() throws Exception {
        try (var conn = connect()) {
            found("First");
            var result = db.find(conn, "demo", "music", FILTER, null, 0, 5);
            assertEquals(1, result.totalCount());
            assertEquals("a-1", result.documents().getFirst().id());
            assertEquals(JSON.readTree(DOC), JSON.readTree(result.documents().getFirst().json()));
            expect("GET", PATH);
            found("First");
            reply(200, ACK);
            found("Second");
            var update = db.updateOne(conn, "demo", "music", FILTER, PATCH);
            assertEquals(1, update.modifiedCount());
            expect("GET", PATH);
            assertEquals(JSON.readTree("""
                {"condition":"true","fields":{"title":{"assign":"Second"}}}
                """), expect("PUT", PATH));
            expect("GET", PATH);
            found("Second");
            assertEquals(0, db.updateOne(conn, "demo", "music", FILTER, PATCH).modifiedCount());
            expect("GET", PATH);
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void checksDeleteAndReportsMissingTargetsWithoutWriting() throws Exception {
        try (var conn = connect()) {
            found("First");
            reply(200, ACK);
            reply(404, ACK);
            assertEquals(1, db.deleteOne(conn, "demo", "music", FILTER).deletedCount());
            expect("GET", PATH);
            expect("DELETE", PATH + "?condition=true");
            expect("GET", PATH);
            reply(404, ACK);
            assertEquals(0, db.find(conn, "demo", "music", FILTER, "{}", 0, 1).totalCount());
            reply(404, ACK);
            assertEquals(0, db.deleteOne(conn, "demo", "music", FILTER).deletedCount());
            reply(404, ACK);
            assertEquals(0, db.updateOne(conn, "demo", "music", FILTER, PATCH).matchedCount());
            for (int i = 0; i < 3; i++) expect("GET", PATH);
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void doesNotMistakeIgnoredOrUnverifiedWritesForSuccess() throws Exception {
        try (var conn = connect()) {
            for (String header : List.of("X-Vespa-Ignored-Operation", "X-Vespa-Ignored-Fields")) {
                replies.add(new Reply(200, ACK, header));
                assertThrows(NoSqlException.class, () -> db.insertOne(conn, "demo", "music", DOC));
                expect("POST", PATH);
            }
            reply(200, ACK);
            found("Wrong");
            assertThrows(NoSqlException.class, () -> db.insertOne(conn, "demo", "music", DOC));
            expect("POST", PATH);
            expect("GET", PATH);
            found("First");
            reply(200, ACK);
            found("First");
            assertThrows(NoSqlException.class, () -> db.deleteOne(conn, "demo", "music", FILTER));
            expect("GET", PATH);
            expect("DELETE", PATH + "?condition=true");
            expect("GET", PATH);
        }
    }

    @Test
    void rejectsAmbiguousScopesBulkWritesAndFieldPathUpdatesBeforeHttp() throws Exception {
        try (var conn = connect()) {
            for (String bad : List.of("{}", "{\"_id\":\"..\"}", "{\"_id\":\"x/y\"}", "{\"_id\":\"x?selection=true\"}",
                    "{\"_id\":\"a-1\",\"title\":\"Second\"}", "{\"_id\":\"x\",\"_id\":\"y\"}", FILTER + "{}")) {
                assertThrows(NoSqlException.class, () -> db.deleteOne(conn, "demo", "music", bad));
            }
            assertThrows(NoSqlException.class, () -> db.findById(conn, "other", "music", "a-1"));
            assertThrows(NoSqlException.class, () -> db.findById(conn, "demo", "other", "a-1"));
            assertThrows(NoSqlException.class, () -> db.find(conn, "demo", "music", FILTER, "{\"title\":1}", 0, 1));
            assertThrows(NoSqlException.class, () -> db.insertOne(conn, "demo", "music", "{\"title\":\"X\"}"));
            assertThrows(NoSqlException.class, () -> db.insertOne(conn, "demo", "music", "x".repeat(1_048_577)));
            for (String bad : List.of("{\"$set\":{\"_id\":\"other\"}}", "{\"$set\":{\"x.a\":1}}",
                    "{\"$set\":{\"x\":null}}", "{\"$unset\":{\"title\":true}}", "{\"$set\":{}}")) {
                assertThrows(NoSqlException.class, () -> db.updateOne(conn, "demo", "music", FILTER, bad));
            }
            assertThrows(NoSqlException.class, () -> db.insertMany(conn, "demo", "music", List.of(DOC)));
            assertThrows(NoSqlException.class, () -> db.updateMany(conn, "demo", "music", FILTER, PATCH));
            assertThrows(NoSqlException.class, () -> db.deleteMany(conn, "demo", "music", FILTER));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void limitsRepliesAndRejectsBadDocumentIdsAndRawErrors() throws Exception {
        try (var conn = connect()) {
            reply(200, ACK.replace("a-1", "b"));
            reply(404, "{}");
            reply(200, "{\"id\":\"id:demo:music::a-1\",\"fields\":{\"secret\":\"" + "x".repeat(1_048_576) + "\"}}");
            reply(403, "{\"message\":\"secret\"}");
            for (int i = 0; i < 4; i++) {
                var error = assertThrows(NoSqlException.class, () -> db.findById(conn, "demo", "music", "a-1"));
                assertFalse(error.getMessage().contains("secret"));
                expect("GET", PATH);
            }
        }
    }
}
