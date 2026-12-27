package org.dbear.couchdb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.UpdateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentLinkedQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CouchDbProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String COLLECTION = "documents";
    private static final String ID = "{\"_id\":\"a\"}";
    private static final String ACTIVE = "{\"active\":true}";
    private static final String A = "{\"_id\":\"a\",\"_rev\":\"1-a\",\"active\":true,\"name\":\"first\"}";
    private static final String B = "{\"_id\":\"b\",\"_rev\":\"2-b\",\"active\":true,\"name\":\"second\"}";
    private static final String SAVED_A = "{\"ok\":true,\"id\":\"a\",\"rev\":\"2-a\"}";
    private static final String SAVED_B = "{\"ok\":true,\"id\":\"b\",\"rev\":\"3-b\"}";
    private static final String CONFLICT_B = "{\"id\":\"b\",\"error\":\"conflict\",\"reason\":\"secret\"}";

    private record Request(String path, String auth, JsonNode body) {}
    private record Response(int status, String body) {}

    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Response> responses = new ConcurrentLinkedQueue<>();
    private DocumentProvider db;
    private HttpServer server;
    private String url;

    @BeforeEach
    void start() throws Exception {
        db = ServiceLoader.load(NoSqlDriverProvider.class).stream()
            .map(ServiceLoader.Provider::get)
            .filter(driver -> driver.getDriverId().equals("couchdb"))
            .map(DocumentProvider.class::cast)
            .findFirst().orElseThrow(() -> new AssertionError("Missing CouchDB DocumentProvider"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestMethod() + " " + exchange.getRequestURI(),
                    exchange.getRequestHeaders().getFirst("Authorization"), JSON.readTree(exchange.getRequestBody())));
                Response response = responses.poll();
                if (response == null) response = new Response(500, "Unexpected request");
                if (response.status == 307) exchange.getResponseHeaders().set("Location", url + "/next");
                byte[] bytes = response.body.getBytes(UTF_8);
                exchange.sendResponseHeaders(response.status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private void ok(String body) { responses.add(new Response(200, body)); }

    private void found(String... docs) { ok("{\"docs\":[" + String.join(",", docs) + "]}"); }

    private void saved(String... results) { responses.add(new Response(201, "[" + String.join(",", results) + "]")); }

    private NoSqlConnection connect() throws Exception {
        ok("{\"ok\":true,\"userCtx\":{\"name\":null,\"roles\":[]}}");
        var c = db.connect(url, null, null, Map.of("database", "sample"));
        var req = requests.remove();
        assertEquals("GET /_session", req.path);
        assertNull(req.auth);
        return c;
    }

    @Test
    void authenticatedSessionAndRealDatabaseCatalog() throws Exception {
        assertEquals(NoSqlCategory.DOCUMENT, db.getCategory());
        assertEquals("http://localhost:5984", db.buildUrl(Map.of()));
        ok("{\"ok\":true,\"userCtx\":{\"name\":\"reader\"}}");
        try (var c = db.connect(url + "/", "reader", "secret", null)) {
            assertEquals("Basic " + Base64.getEncoder().encodeToString("reader:secret".getBytes(UTF_8)),
                requests.remove().auth);
            ok("[\"_users\",\"_replicator\",\"demo\",\"sample\"]");
            assertEquals(List.of("demo", "sample"), db.listDatabases(c));
            assertEquals("GET /_all_dbs", requests.remove().path);
            ok("{\"db_name\":\"demo\",\"doc_count\":7,\"sizes\":{\"active\":100}}");
            var collections = db.listCollections(c, "demo");
            assertEquals(1, collections.size());
            assertEquals(COLLECTION, collections.getFirst().name());
            assertEquals(7, collections.getFirst().documentCount());
            assertEquals("GET /demo", requests.remove().path);
        }
    }

    @Test
    void mangoProjectionAndPaginationPreserveRevision() throws Exception {
        try (var c = connect()) {
            found(A, B);
            var page = db.find(c, "", COLLECTION, ACTIVE, "{\"name\":1}", 3, 1);
            var request = requests.remove();
            assertEquals("POST /sample/_find", request.path);
            assertEquals(JSON.readTree(ACTIVE), request.body.path("selector"));
            assertEquals(3, request.body.path("skip").asInt());
            assertEquals(2, request.body.path("limit").asInt());
            assertEquals(JSON.readTree("[\"_id\",\"_rev\",\"name\"]"), request.body.path("fields"));
            assertTrue(page.hasMore());
            assertEquals(-1, page.totalCount());
            assertEquals("a", page.documents().getFirst().id());
            assertTrue(page.documents().getFirst().json().contains("1-a"));
            found(A);
            assertEquals("a", db.findById(c, "demo", COLLECTION, "a").id());
            assertEquals("POST /demo/_find", requests.remove().path);
            found();
            assertNull(db.findById(c, "", COLLECTION, "missing"));
        }
    }

    @Test
    void verifiesInsertIdsAndRejectsUnvalidatedBulkReplies() throws Exception {
        try (var c = connect()) {
            saved(SAVED_A, SAVED_B);
            assertEquals(List.of("a", "b"), db.insertMany(c, "", COLLECTION,
                List.of(ID, "{\"_id\":\"b\",\"name\":\"한글\"}")).insertedIds());
            var request = requests.remove();
            assertEquals("POST /sample/_bulk_docs", request.path);
            assertEquals("한글", request.body.at("/docs/1/name").textValue());
            saved(SAVED_B);
            assertThrows(NoSqlException.class, () -> db.insertOne(c, "", COLLECTION, ID));
            saved("{\"id\":\"a\",\"ok\":true}");
            assertThrows(NoSqlException.class, () -> db.insertOne(c, "", COLLECTION, ID));
            saved();
            assertThrows(NoSqlException.class, () -> db.insertOne(c, "", COLLECTION, ID));
        }
    }

    @Test
    void mergesWithCurrentRevisionAndSkipsUnchangedWrites() throws Exception {
        try (var c = connect()) {
            found(A);
            saved(SAVED_A);
            assertEquals(UpdateResult.of(1, 1),
                db.updateOne(c, "", COLLECTION, ID, "{\"$set\":{\"name\":\"changed\"}}"));
            assertEquals(1, requests.remove().body.path("limit").asInt());
            JsonNode changed = requests.remove().body.at("/docs/0");
            assertEquals("1-a", changed.path("_rev").textValue());
            assertEquals("a", changed.path("_id").textValue());
            assertTrue(changed.path("active").asBoolean());
            assertEquals("changed", changed.path("name").textValue());
            found(A, B);
            saved(SAVED_A);
            assertEquals(UpdateResult.of(2, 1),
                db.updateMany(c, "", COLLECTION, ACTIVE, "{\"name\":\"second\"}"));
            assertEquals(101, requests.remove().body.path("limit").asInt());
            assertEquals(1, requests.remove().body.path("docs").size());
            found();
            assertEquals(UpdateResult.of(0, 0), db.updateOne(c, "", COLLECTION, ID, ACTIVE));
            assertEquals(1, requests.size());
        }
    }

    @Test
    void deletesOnlyMatchingRevisionAndReportsPartialConflict() throws Exception {
        try (var c = connect()) {
            found(A);
            saved(SAVED_A);
            assertEquals(1, db.deleteOne(c, "", COLLECTION, ID).deletedCount());
            requests.remove();
            assertEquals(JSON.readTree("{\"_id\":\"a\",\"_rev\":\"1-a\",\"_deleted\":true}"),
                requests.remove().body.at("/docs/0"));
            found(A, B);
            saved(SAVED_A, CONFLICT_B);
            var failed = assertThrows(NoSqlException.class, () -> db.deleteMany(c, "", COLLECTION, ACTIVE));
            assertEquals("CONFLICT", failed.getErrorCode());
            assertTrue(failed.getMessage().contains("1 of 2"));
            assertFalse(failed.getMessage().contains("secret"));
            assertEquals(2, requests.size());
        }
    }

    @Test
    void staleEditAndMalformedMatchesNeverDispatchWrites() throws Exception {
        try (var c = connect()) {
            found(A);
            var error = assertThrows(NoSqlException.class, () -> db.updateOne(c, "", COLLECTION,
                "{\"_id\":\"a\",\"_rev\":\"0-stale\"}", ACTIVE));
            assertEquals("CONFLICT", error.getErrorCode());
            assertEquals(JSON.readTree(ID), requests.remove().body.path("selector"));
            found(B);
            assertThrows(NoSqlException.class, () -> db.deleteOne(c, "", COLLECTION, ID));
            found(ID);
            assertThrows(NoSqlException.class, () -> db.deleteOne(c, "", COLLECTION, ID));
            found(A, B);
            assertThrows(NoSqlException.class, () -> db.deleteOne(c, "", COLLECTION, ACTIVE));
            found(Collections.nCopies(101, A).toArray(String[]::new));
            assertThrows(NoSqlException.class, () -> db.deleteMany(c, "", COLLECTION, ACTIVE));
            assertEquals(4, requests.size());
            assertTrue(requests.stream().allMatch(r -> r.path.endsWith("/_find")));
        }
    }

    @Test
    void rejectsUnsafeInputsBeforeDispatch() throws Exception {
        try (var c = connect()) {
            for (var filter : List.of("", "{}", "null", "[]", "{\"x\":null}", "{\"x\":{\"$gt\":1}}",
                    "{\"$or\":[]}", "{\"_id\":\"_design/foo\"}", "{\"_rev\":\"1-a\"}",
                    "{\"x.y\":1}", "{\"x\":1,\"x\":2}", "{\"x\":true} {}")) {
                assertThrows(NoSqlException.class, () -> db.deleteMany(c, "", COLLECTION, filter), filter);
                assertThrows(NoSqlException.class, () -> db.updateOne(c, "", COLLECTION, filter, ACTIVE), filter);
            }
            for (var patch : List.of(ID, "{\"_rev\":\"1-x\"}", "{\"_deleted\":true}", "{\"$inc\":1}",
                    "{\"$set\":{\"_id\":\"b\"}}", "{\"$set\":{},\"name\":1}", "{}")) {
                assertThrows(NoSqlException.class, () -> db.updateMany(c, "", COLLECTION, ID, patch), patch);
            }
            assertThrows(NoSqlException.class, () -> db.insertOne(c, "", COLLECTION, A));
            assertThrows(NoSqlException.class, () -> db.insertMany(c, "", COLLECTION, List.of(ID, ID)));
            assertThrows(NoSqlException.class, () -> db.insertMany(c, "", COLLECTION, Collections.nCopies(101, "{}")));
            assertThrows(NoSqlException.class, () -> db.find(c, "", "typo", "{}", null, 0, 10));
            assertThrows(NoSqlException.class, () -> db.find(c, "../x", COLLECTION, "{}", null, 0, 10));
            assertThrows(NoSqlException.class, () -> db.find(c, "", COLLECTION, "{}", "{\"name\":0}", 0, 10));
            assertThrows(NoSqlException.class, () -> db.find(c, "", COLLECTION, "{}", null, -1, 10));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void connectionRejectsRedirectsAndSecretsInFailures() {
        for (var failure : List.of(new Response(307, "secret"), new Response(401, "secret"),
                new Response(200, "{\"ok\":true,\"userCtx\":{\"name\":null}}"),
                new Response(200, "{}"), new Response(200, "secret"))) {
            responses.add(failure);
            var error = assertThrows(NoSqlException.class, () -> db.connect(url, "reader", "secret", null));
            assertFalse(error.getMessage().contains("secret"));
            assertEquals(1, requests.size());
            requests.clear();
        }
    }

    @Test
    void closedConnectionsAndInvalidUrlsFailLocally() throws Exception {
        var c = connect();
        c.close();
        c.close();
        assertFalse(c.isConnected());
        assertThrows(NoSqlException.class, c::ping);
        assertThrows(NoSqlException.class, () -> db.listDatabases(c));
        for (var bad : List.of("file:///x", "http://user:secret@host", url + "/db", url + "?token=secret")) {
            var failure = assertThrows(NoSqlException.class, () -> db.connect(bad, null, null, null));
            assertFalse(failure.getMessage().contains("secret"));
        }
        assertTrue(requests.isEmpty());
    }
}
