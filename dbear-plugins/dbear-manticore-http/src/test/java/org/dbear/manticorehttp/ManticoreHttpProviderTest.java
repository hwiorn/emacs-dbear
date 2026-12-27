package org.dbear.manticorehttp;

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

class ManticoreHttpProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROOT = "{\"version\":{\"number\":\"7.4.1\"}}";
    private static final String FILTER = "{\"_id\":101}";
    private static final String DOC = "{\"_id\":101,\"title\":\"hello\",\"rankvalue\":1}";
    private static final String PATCH = "{\"$set\":{\"rankvalue\":2}}";
    private static final String ABSENT = "{\"hits\":{\"total\":0,\"hits\":[]}}";
    private static final String SEARCH = """
        {"table":"books","query":{"equals":{"id":101}},"limit":2}
        """;

    private record Request(String path, String auth, JsonNode json) {}
    private record Reply(int status, String body) {}
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private DocumentProvider db;
    private HttpServer server;
    private String endpoint;

    @BeforeEach
    void start() throws Exception {
        db = ServiceLoader.load(NoSqlDriverProvider.class).stream().map(ServiceLoader.Provider::get)
            .filter(p -> p.getDriverId().equals("manticore-http")).map(DocumentProvider.class::cast)
            .findFirst().orElseThrow(() -> new AssertionError("Missing Manticore HTTP provider"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                var body = JSON.readTree(exchange.getRequestBody());
                requests.add(new Request(exchange.getRequestMethod() + " " + exchange.getRequestURI(),
                    exchange.getRequestHeaders().getFirst("Authorization"), body));
                Reply reply = replies.poll();
                if (reply == null) reply = new Reply(500, "Unexpected request");
                if (reply.status == 307) exchange.getResponseHeaders().set("Location", endpoint + "/sql");
                // Manticore may report a lower bound when the result fills the requested page.
                String response = body.path("limit").asInt() == 1
                    ? reply.body.replace("\"total_relation\":\"eq\"", "\"total_relation\":\"gte\"")
                    : reply.body;
                byte[] bytes = response.getBytes(UTF_8);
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

    private void reply(int status, String json) {
        replies.add(new Reply(status, json));
    }

    private void hit(int rank) {
        reply(200, """
            {"timed_out":false,"hits":{"total":1,"total_relation":"eq","hits":[
              {"_id":101,"_source":{"title":"hello","rankvalue":%d}}
            ]}}
            """.formatted(rank));
    }

    private void expect(String path, String body) throws Exception {
        var request = requests.remove();
        assertEquals(path, request.path);
        assertNull(request.auth);
        if (body != null) assertEquals(JSON.readTree(body), request.json);
    }

    private NoSqlConnection connect() throws Exception {
        reply(200, ROOT);
        var conn = db.connect(endpoint, "", "", Map.of("table", "books"));
        expect("GET /", null);
        return conn;
    }

    @Test
    void usesHttpNotMysqlAndOnlyExposesConfiguredScope() throws Exception {
        assertEquals(NoSqlCategory.DOCUMENT, db.getCategory());
        assertEquals("http://localhost:9308", db.buildUrl(Map.of()));
        assertTrue(db.getMavenArtifacts().isEmpty());
        var conn = connect();
        try (conn) {
            assertEquals("manticore-http", conn.getDriverId());
            assertEquals(List.of("default"), db.listDatabases(conn));
            assertEquals("books", db.listCollections(conn, "default").getFirst().name());
            hit(1);
            var result = db.find(conn, "default", "books", FILTER, null, 0, 1);
            assertEquals(1, result.totalCount());
            assertEquals("101", result.documents().getFirst().id());
            assertEquals(JSON.readTree(DOC), JSON.readTree(result.documents().getFirst().json()));
            expect("POST /search", SEARCH);
        }
        assertFalse(conn.isConnected());
        assertThrows(NoSqlException.class, conn::ping);
        assertTrue(requests.isEmpty());
    }

    @Test
    void rejectsCredentialsOnPlaintextAndDisallowsRedirectsAndUnsafeUrls() throws Exception {
        for (String url : List.of(endpoint + "/sql", endpoint + "?secret", endpoint + "#secret",
                "http://user:secret@localhost", "file:///etc", "http://host:0", "https://host:99999")) {
            var failure = assertThrows(NoSqlException.class, () -> db.connect(url, null, null, null));
            assertFalse(failure.getMessage().contains("secret"));
        }
        var auth = assertThrows(NoSqlException.class, () -> db.connect(endpoint, "reader", "secret", null));
        assertFalse(auth.getMessage().contains("secret"));
        assertThrows(NoSqlException.class, () -> db.connect(endpoint, null, null, Map.of("table", "a,b")));
        assertTrue(requests.isEmpty());
        reply(307, ROOT);
        assertThrows(NoSqlException.class, () -> db.connect(endpoint, "", "", null));
        expect("GET /", null);
        reply(200, "{\"status\":\"ok\"}");
        assertThrows(NoSqlException.class, () -> db.connect(endpoint, "", "", null));
        expect("GET /", null);
        assertTrue(requests.isEmpty());
    }

    @Test
    void insertsOnlyAfterAnExactMissAndNeverReplaces() throws Exception {
        try (var conn = connect()) {
            reply(200, ABSENT);
            reply(201, "{\"table\":\"books\",\"id\":101,\"created\":true,\"result\":\"created\"}");
            hit(1);
            assertEquals(List.of("101"), db.insertOne(conn, "default", "books", DOC).insertedIds());
            expect("POST /search", SEARCH);
            expect("POST /insert", """
                {"table":"books","id":101,"doc":{"title":"hello","rankvalue":1}}
                """);
            expect("POST /search", SEARCH);
            hit(1);
            var conflict = assertThrows(NoSqlException.class, () -> db.insertOne(conn, "default", "books", DOC));
            assertEquals("CONFLICT", conflict.getErrorCode());
            expect("POST /search", SEARCH);
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void updatesOneIntegerAttributeAndChecksReadBack() throws Exception {
        try (var conn = connect()) {
            hit(1);
            reply(200, "{\"_index\":\"books\",\"_id\":101,\"result\":\"updated\"}");
            hit(2);
            assertEquals(1, db.updateOne(conn, "default", "books", FILTER, PATCH).modifiedCount());
            expect("POST /search", SEARCH);
            expect("POST /update", "{\"table\":\"books\",\"id\":101,\"doc\":{\"rankvalue\":2}}");
            expect("POST /search", SEARCH);
            hit(2);
            assertEquals(0, db.updateOne(conn, "default", "books", FILTER, PATCH).modifiedCount());
            expect("POST /search", SEARCH);
            reply(200, ABSENT);
            assertEquals(0, db.updateOne(conn, "default", "books", FILTER, PATCH).matchedCount());
            expect("POST /search", SEARCH);
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void deletesByNumericIdAndConfirmsAbsence() throws Exception {
        try (var conn = connect()) {
            hit(2);
            reply(200, "{\"table\":\"books\",\"_id\":101,\"found\":true,\"result\":\"deleted\"}");
            reply(200, ABSENT);
            assertEquals(1, db.deleteOne(conn, "default", "books", FILTER).deletedCount());
            expect("POST /search", SEARCH);
            expect("POST /delete", "{\"table\":\"books\",\"id\":101}");
            expect("POST /search", SEARCH);
            reply(200, ABSENT);
            assertEquals(0, db.deleteOne(conn, "default", "books", FILTER).deletedCount());
            expect("POST /search", SEARCH);
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void rejectsAmbiguousInputsAndBroadMutationsBeforeHttp() throws Exception {
        try (var conn = connect()) {
            for (String filter : List.of("{}", "{\"_id\":0}", "{\"_id\":-1}", "{\"_id\":1.0}",
                    "{\"_id\":\"1 OR 1\"}", "{\"_id\":101,\"title\":\"x\"}", "{\"_id\":1,\"_id\":2}",
                    "{\"_id\":9223372036854775808}", FILTER + "{}")) {
                assertThrows(NoSqlException.class, () -> db.deleteOne(conn, "default", "books", filter));
            }
            for (String patch : List.of("{\"$set\":{\"id\":102}}", "{\"$set\":{\"_id\":102}}",
                    "{\"$set\":{\"title\":\"other\"}}", "{\"$set\":{}}", "{\"$inc\":{\"rankvalue\":2}}")) {
                assertThrows(NoSqlException.class, () -> db.updateOne(conn, "default", "books", FILTER, patch));
            }
            assertThrows(NoSqlException.class, () -> db.insertOne(conn, "default", "books", "{\"title\":\"no id\"}"));
            assertThrows(NoSqlException.class, () -> db.insertOne(conn, "default", "books", "x".repeat(1_048_577)));
            assertThrows(NoSqlException.class, () -> db.findById(conn, "other", "books", "101"));
            assertThrows(NoSqlException.class, () -> db.findById(conn, "default", "books,other", "101"));
            assertThrows(NoSqlException.class, () -> db.findById(conn, "default", "other", "101"));
            assertThrows(NoSqlException.class, () -> db.insertMany(conn, "default", "books", List.of(DOC)));
            assertThrows(NoSqlException.class, () -> db.updateMany(conn, "default", "books", FILTER, PATCH));
            assertThrows(NoSqlException.class, () -> db.deleteMany(conn, "default", "books", FILTER));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void refusesAmbiguousSearchesBeforeMutating() throws Exception {
        try (var conn = connect()) {
            reply(200, """
                {"hits":{"total":1,"total_relation":"gte","hits":[{"_id":101,"_source":{}}]}}
                """);
            reply(200, """
                {"hits":{"total":2,"total_relation":"eq","hits":[
                  {"_id":101,"_source":{}},{"_id":102,"_source":{}}
                ]}}
                """);
            for (int i = 0; i < 2; i++) {
                var error = assertThrows(NoSqlException.class, () -> db.deleteOne(conn, "default", "books", FILTER));
                assertEquals("INVALID_RESPONSE", error.getErrorCode());
                expect("POST /search", SEARCH);
            }
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void verifiesInsertedIdAndTitleEvenWhenTheRankMatches() throws Exception {
        try (var conn = connect()) {
            for (var hit : List.of(
                    "{\"_id\":102,\"_source\":{\"title\":\"hello\",\"rankvalue\":1}}",
                    "{\"_id\":101,\"_source\":{\"title\":\"wrong\",\"rankvalue\":1}}")) {
                reply(200, ABSENT);
                reply(201, "{\"id\":101,\"result\":\"created\",\"created\":true,\"table\":\"books\",\"status\":201}");
                reply(200, "{\"hits\":{\"total\":1,\"total_relation\":\"eq\",\"hits\":[" + hit + "]}}");
                assertThrows(NoSqlException.class, () -> db.insertOne(conn, "default", "books", DOC));
                expect("POST /search", SEARCH);
                expect("POST /insert", null);
                expect("POST /search", SEARCH);
            }
        }
    }

    @Test
    void rejectsFalseSuccessAndWrongDocumentAcks() throws Exception {
        try (var conn = connect()) {
            hit(1);
            reply(200, "{\"table\":\"books\",\"_id\":102,\"result\":\"updated\"}");
            assertThrows(NoSqlException.class, () -> db.updateOne(conn, "default", "books", FILTER, PATCH));
            expect("POST /search", SEARCH);
            expect("POST /update", null);
            hit(1);
            reply(200, "{\"table\":\"books\",\"_id\":101,\"result\":\"deleted\"}");
            hit(1);
            var failed = assertThrows(NoSqlException.class, () -> db.deleteOne(conn, "default", "books", FILTER));
            assertEquals("WRITE_UNVERIFIED", failed.getErrorCode());
        }
    }

    @Test
    void preservesErrorsWithoutReturningSensitiveBodies() throws Exception {
        try (var conn = connect()) {
            reply(401, "{\"error\":\"secret\"}");
            reply(409, "{\"error\":\"secret\"}");
            reply(200, "{\"error\":\"secret\"}");
            reply(200, "{\"hits\":{\"total\":1,\"hits\":[{\"_id\":102,\"_source\":{}}]}}");
            reply(200, "{\"timed_out\":true,\"hits\":{\"total\":0,\"hits\":[]}}");
            for (String code : List.of("AUTH_FAILED", "CONFLICT", "QUERY_ERROR", "INVALID_RESPONSE", "TIMEOUT")) {
                var failure = assertThrows(NoSqlException.class, () -> db.findById(conn, "default", "books", "101"));
                assertEquals(code, failure.getErrorCode());
                assertFalse(failure.getMessage().contains("secret"));
            }
            reply(200, "x".repeat(1_048_577));
            assertThrows(NoSqlException.class, () -> db.findById(conn, "default", "books", "101"));
        }
    }
}
