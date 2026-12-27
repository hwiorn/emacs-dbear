package org.dbear.httpsearch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.CollectionInfo;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentLinkedQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class SearchProviderTest {
    private static final String KEY = "synthetic-key";
    private static final String OLD = "{\"id\":\"r_1\",\"title\":\"before\"}";
    private static final String NEW = "{\"id\":\"r_1\",\"title\":\"after\"}";
    private static final String ID = "{\"id\":\"r_1\"}";
    private static final String MEILI_CATALOG = "{\"results\":[{\"uid\":\"books\"}],\"total\":1}";
    private static final String TYPESENSE_CATALOG = "[{\"name\":\"books\",\"num_documents\":2}]";
    private static final String MISSING_MEILI = "{\"code\":\"document_not_found\"}";
    private static final String MISSING_TYPESENSE = "{\"message\":\"Could not find a document with id: r_1\"}";
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Reply(int status, String json) {}
    private record Call(String route, String body, String bearer, String apiKey) {}
    private final ConcurrentLinkedQueue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Call> calls = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private String origin;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                calls.add(new Call(exchange.getRequestMethod() + " " + exchange.getRequestURI(),
                    new String(exchange.getRequestBody().readAllBytes(), UTF_8),
                    headers.getFirst("Authorization"), headers.getFirst("X-TYPESENSE-API-KEY")));
                var next = replies.poll();
                if (next == null) next = new Reply(500, "{}");
                if (next.status == 302) exchange.getResponseHeaders().set("Location", origin + "/redirect");
                byte[] bytes = next.json.getBytes(UTF_8);
                exchange.sendResponseHeaders(next.status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach void stop() { server.stop(0); }

    private static DocumentProvider provider(String id) {
        return ServiceLoader.load(NoSqlDriverProvider.class).stream()
            .map(ServiceLoader.Provider::get).filter(p -> id.equals(p.getDriverId()))
            .map(DocumentProvider.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("No document driver for " + id));
    }

    private void reply(int status, String json) { replies.add(new Reply(status, json)); }

    @Test void discoverBothDocumentProviders() {
        for (var id : List.of("meilisearch", "typesense")) {
            var p = provider(id);
            assertEquals(NoSqlCategory.DOCUMENT, p.getCategory());
            assertEquals(id.equals("meilisearch") ? 7700 : 8108, p.getDefaultPort());
            assertEquals("http://localhost:" + p.getDefaultPort(), p.buildUrl(Map.of()));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"meilisearch", "typesense"})
    void listsDatabaseAndIndexesUsingOnlyTheDriversKey(String driver) throws Exception {
        var p = provider(driver);
        boolean meili = driver.equals("meilisearch");
        reply(200, meili ? MEILI_CATALOG : TYPESENSE_CATALOG);
        reply(200, meili ? MEILI_CATALOG : TYPESENSE_CATALOG);
        try (var conn = p.connect(origin + "/", "", KEY, Map.of())) {
            assertEquals(driver, conn.getDriverId());
            assertEquals(List.of("default"), p.listDatabases(conn));
            var indexes = p.listCollections(conn, "default");
            assertEquals(List.of("books"), indexes.stream().map(CollectionInfo::name).toList());
            assertEquals(2, calls.size());
            for (var call : calls) {
                assertTrue(call.route.startsWith(meili ? "GET /indexes" : "GET /collections"));
                assertEquals(meili ? "Bearer " + KEY : null, call.bearer);
                assertEquals(meili ? null : KEY, call.apiKey);
                assertFalse(call.route.contains(KEY));
            }
        }
    }

    private void task(int uid, String details) {
        reply(202, "{\"taskUid\":" + uid + ",\"status\":\"enqueued\"}");
        reply(200, "{\"uid\":" + uid + ",\"status\":\"processing\"}");
        reply(200, "{\"uid\":" + uid + ",\"status\":\"succeeded\",\"details\":" + details + "}");
    }

    @ParameterizedTest @ValueSource(strings = {"meilisearch", "typesense"})
    void insertReadPatchReadDeleteConfirmAbsence(String driver) throws Exception {
        var p = provider(driver);
        boolean meili = driver.equals("meilisearch");
        String path = (meili ? "/indexes" : "/collections") + "/books/documents";
        reply(200, meili ? MEILI_CATALOG : TYPESENSE_CATALOG);
        try (var conn = p.connect(origin, null, KEY, Map.of())) {
            calls.clear();
            if (meili) {
                reply(404, MISSING_MEILI);
                task(0, "{\"indexedDocuments\":1}");
            } else {
                reply(201, OLD);
            }
            assertEquals(List.of("r_1"), p.insertOne(conn, "default", "books", OLD).insertedIds());
            if (meili) assertEquals("GET " + path + "/r_1", calls.remove().route);
            var create = calls.remove();
            assertEquals("POST " + path + (meili ? "?primaryKey=id" : "?action=create"), create.route);
            assertEquals(JSON.readTree(meili ? "[" + OLD + "]" : OLD), JSON.readTree(create.body));
            if (meili) {
                assertEquals("GET /tasks/0", calls.remove().route);
                assertEquals("GET /tasks/0", calls.remove().route);
            }
            reply(200, OLD);
            var found = p.find(conn, "default", "books", "{\"_id\":\"r_1\"}", "{}", 0, 1);
            assertEquals(OLD, found.documents().getFirst().json());
            assertEquals("GET " + path + "/r_1", calls.remove().route);
            reply(200, OLD);
            if (meili) task(7, "{\"indexedDocuments\":1}"); else reply(200, NEW);
            var result = p.updateOne(conn, "default", "books", ID, "{\"$set\":{\"title\":\"after\"}}");
            assertEquals(1, result.matchedCount());
            assertEquals(1, result.modifiedCount());
            assertEquals("GET " + path + "/r_1", calls.remove().route);
            var patch = calls.remove();
            assertTrue(patch.route.startsWith((meili ? "PUT " : "PATCH ") + path));
            if (!meili) assertEquals("PATCH " + path + "/r_1", patch.route);
            assertEquals(JSON.readTree(meili ? "[" + NEW + "]" : "{\"title\":\"after\"}"),
                JSON.readTree(patch.body));
            reply(200, NEW);
            assertEquals(NEW, p.findById(conn, "default", "books", "r_1").json());
            calls.clear();
            if (meili) task(8, "{\"deletedDocuments\":1}"); else reply(200, NEW);
            assertEquals(1, p.deleteOne(conn, "default", "books", ID).deletedCount());
            assertEquals("DELETE " + path + "/r_1", calls.remove().route);
            reply(404, meili ? MISSING_MEILI : MISSING_TYPESENSE);
            assertTrue(p.find(conn, "default", "books", ID, null, 0, 1).documents().isEmpty());
            assertTrue(replies.isEmpty());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"meilisearch", "typesense"})
    void paginatesDocumentListAndAllowsAnonymousConnections(String driver) throws Exception {
        var p = provider(driver);
        boolean meili = driver.equals("meilisearch");
        reply(200, meili ? MEILI_CATALOG : TYPESENSE_CATALOG);
        reply(200, meili ? "{\"results\":[" + OLD + "],\"total\":3}"
            : "{\"hits\":[{\"document\":" + OLD + "}],\"found\":3}");
        try (var conn = p.connect(origin, null, null, null)) {
            var page = p.find(conn, null, "books", "{}", null, 1, 1);
            assertEquals(3, page.totalCount());
            assertTrue(page.hasMore());
            assertEquals("r_1", page.documents().getFirst().id());
            assertNull(calls.remove().bearer);
            var listing = calls.remove();
            assertNull(listing.apiKey);
            assertEquals(meili ? "GET /indexes/books/documents?offset=1&limit=1"
                : "GET /collections/books/documents/search?q=*&offset=1&limit=1", listing.route);
        }
    }

    @Test void rejectsAmbiguityBeforeMakingAnyRequest() throws Exception {
        var p = provider("meilisearch");
        reply(200, MEILI_CATALOG);
        try (var conn = p.connect(origin, "", "", Map.of())) {
            for (String filter : List.of("{}", "[]", "{\"id\":\"x\",\"id\":\"z\"}", "{\"$or\":[]}",
                    "{\"id\":{\"$gt\":4}}", "{\"id\":\"x\",\"_id\":\"y\"}", "{\"title\":\"*\"}")) {
                assertThrows(NoSqlException.class, () -> p.updateOne(conn, "", "books", filter, "{\"x\":1}"));
                assertThrows(NoSqlException.class, () -> p.deleteOne(conn, "", "books", filter));
            }
            for (String patch : List.of(ID, "{}", "{\"$inc\":{\"price\":1}}", "{\"$set\":{}}",
                    "{\"$set\":{\"id\":\"other\"}}", "{\"$set\":{\"a\":1},\"$unset\":{}}")) {
                assertThrows(NoSqlException.class, () -> p.updateOne(conn, "", "books", ID, patch));
            }
            assertThrows(NoSqlException.class, () -> p.find(conn, "", "books", "{\"x\":1}", "", 0, 10));
            assertThrows(NoSqlException.class, () -> p.find(conn, "", "books", "", "{\"x\":1}", 0, 10));
            assertThrows(NoSqlException.class, () -> p.find(conn, "", "books", "", "", -1, 1));
            assertThrows(NoSqlException.class, () -> p.findById(conn, "", "books", "../books"));
            assertThrows(NoSqlException.class, () -> p.insertOne(conn, "", "x?drop", OLD));
            assertThrows(NoSqlException.class, () -> p.insertOne(conn, "", "books", OLD + "{}"));
            assertThrows(NoSqlException.class, () -> p.deleteMany(conn, "", "books", "{}"));
            assertThrows(NoSqlException.class, () -> p.listCollections(conn, "other"));
            assertThrows(NoSqlException.class, () -> provider("typesense").listDatabases(conn));
            assertEquals(1, calls.size());
        }
    }

    @Test void neverFollowsRedirectsOrLeaksCredentials() {
        var p = provider("typesense");
        for (String input : List.of(origin + "/path", origin + "?key=" + KEY, origin + "#anchor",
                "http://" + KEY + "@localhost", "file:///etc/hosts", "http://localhost:70000")) {
            var failure = assertThrows(NoSqlException.class, () -> p.connect(input, "", KEY, Map.of()));
            assertFalse(failure.toString().contains(KEY));
        }
        assertThrows(NoSqlException.class, () -> p.connect(origin, "", KEY + "\nX: leak", null));
        assertTrue(calls.isEmpty());
        for (int status : List.of(302, 401, 403, 500, 200)) {
            reply(status, "{\"message\":\"" + KEY + "\"}");
            var failure = assertThrows(NoSqlException.class, () -> p.connect(origin, "", KEY, Map.of()));
            assertFalse(failure.toString().contains(KEY));
            if (status == 401 || status == 403) assertEquals("AUTH_FAILED", failure.getErrorCode());
            assertEquals(1, calls.size());
            calls.clear();
        }
    }

    @Test void refusesFailedMismatchedOrIncompleteMeiliTasks() throws Exception {
        var p = provider("meilisearch");
        reply(200, MEILI_CATALOG);
        try (var conn = p.connect(origin, "", KEY, Map.of())) {
            for (String result : List.of("{\"uid\":1,\"status\":\"failed\",\"error\":\"" + KEY + "\"}",
                    "{\"uid\":1,\"status\":\"canceled\"}", "{\"uid\":2,\"status\":\"succeeded\"}",
                    "{\"uid\":1,\"status\":\"unknown\"}", "{\"uid\":1,\"status\":\"succeeded\"}")) {
                reply(404, MISSING_MEILI);
                reply(202, "{\"taskUid\":1,\"status\":\"enqueued\"}");
                reply(200, result);
                var failure = assertThrows(NoSqlException.class, () -> p.insertOne(conn, "", "books", OLD));
                assertFalse(failure.toString().contains(KEY));
            }
            assertTrue(replies.isEmpty());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"meilisearch", "typesense"})
    void insertionRefusesExistingIdWithoutReplacingIt(String driver) throws Exception {
        boolean meili = driver.equals("meilisearch");
        var p = provider(driver);
        reply(200, meili ? MEILI_CATALOG : TYPESENSE_CATALOG);
        try (var conn = p.connect(origin, "", KEY, Map.of())) {
            calls.clear();
            if (meili) reply(200, OLD); else reply(409, "{\"message\":\"" + KEY + "\"}");
            var failure = assertThrows(NoSqlException.class, () ->
                p.insertOne(conn, "default", "books", "{\"_id\":\"r_1\",\"title\":\"replacement\"}"));
            assertEquals("CONFLICT", failure.getErrorCode());
            assertFalse(failure.toString().contains(KEY));
            assertEquals(meili ? "GET /indexes/books/documents/r_1"
                : "POST /collections/books/documents?action=create", calls.remove().route);
            assertTrue(calls.isEmpty());
            reply(200, OLD);
            assertEquals(OLD, p.findById(conn, "default", "books", "r_1").json());
        }
    }

    @Test void meiliPreflightDoesNotWriteOnAnAmbiguousMissOrAuthFailure() throws Exception {
        var p = provider("meilisearch");
        reply(200, MEILI_CATALOG);
        try (var conn = p.connect(origin, "", KEY, Map.of())) {
            for (int status : List.of(401, 403, 404, 500)) {
                reply(status, "{\"message\":\"" + KEY + "\"}");
                var failure = assertThrows(NoSqlException.class, () -> p.insertOne(conn, "", "books", OLD));
                assertFalse(failure.toString().contains(KEY));
            }
            assertTrue(calls.stream().allMatch(c -> c.route.startsWith("GET ")));
        }
    }

    @Test void meiliStillAcceptsTheFirstDocumentForAMissingIndex() throws Exception {
        var p = provider("meilisearch");
        reply(200, MEILI_CATALOG);
        try (var conn = p.connect(origin, "", KEY, Map.of())) {
            calls.clear();
            reply(404, "{\"code\":\"index_not_found\"}");
            task(12, "{\"indexedDocuments\":1}");
            assertEquals(1, p.insertOne(conn, "", "new_index", OLD).insertedCount());
            assertEquals("GET /indexes/new_index/documents/r_1", calls.remove().route);
            assertEquals("POST /indexes/new_index/documents?primaryKey=id", calls.remove().route);
        }
    }

    @Test void refusesPlaintextWhenTlsWasRequested() {
        var p = provider("typesense");
        assertEquals("https://localhost:8108", p.buildUrl(Map.of("ssl", "true")));
        assertEquals("https://localhost:8108", p.buildUrl(Map.of("protocol", "https")));
        for (var settings : List.of(Map.of("ssl", "true"), Map.of("protocol", "https"))) {
            var failure = assertThrows(NoSqlException.class, () -> p.connect(origin, "", KEY, settings));
            assertEquals("INVALID_ARGUMENT", failure.getErrorCode());
        }
        assertTrue(calls.isEmpty());
    }

    @Test void rejectsReservedTypesenseRoutesBeforeWritingAnUnreadableDocument() throws Exception {
        var p = provider("typesense");
        reply(200, TYPESENSE_CATALOG);
        try (var conn = p.connect(origin, "", KEY, Map.of())) {
            for (String id : List.of("search", "export", "import")) {
                String json = "{\"id\":\"" + id + "\"}";
                assertThrows(NoSqlException.class, () -> p.insertOne(conn, "", "books", json));
                assertThrows(NoSqlException.class, () -> p.findById(conn, "", "books", id));
                assertThrows(NoSqlException.class, () -> p.deleteOne(conn, "", "books", json));
            }
            assertEquals(1, calls.size());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"meilisearch", "typesense"})
    void distinguishesMissingDocumentFromMissingCollectionAndNoOp(String driver) throws Exception {
        var p = provider(driver);
        boolean meili = driver.equals("meilisearch");
        reply(200, meili ? MEILI_CATALOG : TYPESENSE_CATALOG);
        var conn = p.connect(origin, "", KEY, Map.of());
        try (conn) {
            reply(404, meili ? MISSING_MEILI : MISSING_TYPESENSE);
            assertEquals(0, p.updateOne(conn, "", "books", ID, "{\"title\":\"after\"}").matchedCount());
            reply(200, OLD);
            var unchanged = p.updateOne(conn, "", "books", ID, "{\"title\":\"before\"}");
            assertEquals(1, unchanged.matchedCount());
            assertEquals(0, unchanged.modifiedCount());
            reply(404, meili ? "{\"code\":\"index_not_found\"}" : "{\"message\":\"Collection not found\"}");
            assertThrows(NoSqlException.class, () -> p.findById(conn, "", "books", "r_1"));
            reply(200, "{\"id\":\"wrong\"}");
            assertThrows(NoSqlException.class, () -> p.findById(conn, "", "books", "r_1"));
            assertThrows(NoSqlException.class, () -> p.insertMany(conn, "", "books", List.of(OLD, NEW)));
            assertTrue(calls.stream().allMatch(call -> call.route.startsWith("GET ")));
        }
        assertFalse(conn.isConnected());
        assertThrows(NoSqlException.class, conn::ping);
        assertThrows(NoSqlException.class, () -> p.listDatabases(conn));
    }

    @Test void rejectsInconsistentServerPaginationAndInvalidQueuedTasks() throws Exception {
        var p = provider("meilisearch");
        reply(200, MEILI_CATALOG);
        try (var conn = p.connect(origin, "", KEY, Map.of())) {
            reply(200, "{\"results\":[],\"total\":3}");
            assertThrows(NoSqlException.class, () -> p.find(conn, "", "books", "{}", "", 0, 1));
            reply(404, MISSING_MEILI);
            reply(202, "{\"taskUid\":9,\"status\":\"failed\"}");
            assertThrows(NoSqlException.class, () -> p.insertOne(conn, "", "books", NEW));
            assertEquals(4, calls.size());
        }
    }
}
