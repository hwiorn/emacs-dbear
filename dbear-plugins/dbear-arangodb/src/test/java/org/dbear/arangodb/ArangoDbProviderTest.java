package org.dbear.arangodb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.CollectionInfo;
import org.dbear.plugin.api.nosql.model.UpdateResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentLinkedQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ArangoDbProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = "{\"_key\":\"a\"}";

    private record Request(String method, String path, String auth, JsonNode body) {
        String query() { return body.path("query").asText(); }
        JsonNode vars() { return body.path("bindVars"); }
    }

    private record Response(int status, String body) {}

    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Response> responses = new ConcurrentLinkedQueue<>();
    private DocumentProvider provider;
    private HttpServer server;
    private String url;

    @BeforeEach
    void setup() throws Exception {
        provider = ServiceLoader.load(NoSqlDriverProvider.class).stream()
            .map(ServiceLoader.Provider::get)
            .filter(driver -> driver.getDriverId().equals("arangodb"))
            .map(DocumentProvider.class::cast)
            .findFirst().orElseThrow(() -> new AssertionError("ArangoDB DocumentProvider not registered"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                String method = exchange.getRequestMethod();
                requests.add(new Request(method, exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    method.equals("POST") ? JSON.readTree(exchange.getRequestBody()) : null));
                var response = responses.poll();
                if (response == null) response = new Response(500, "Unexpected request");
                if (response.status == 307) exchange.getResponseHeaders().add("Location", url + "/other");
                byte[] bytes = response.body.getBytes(UTF_8);
                exchange.sendResponseHeaders(response.status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void cleanup() {
        if (server != null) server.stop(0);
    }

    private void catalog(String result) {
        responses.add(new Response(200, "{\"error\":false,\"result\":" + result + "}"));
    }

    private void rows(String result) {
        responses.add(new Response(201, "{\"error\":false,\"hasMore\":false,\"result\":" + result + "}"));
    }

    private NoSqlConnection connect() throws NoSqlException {
        catalog("{\"name\":\"_system\"}");
        var conn = provider.connect(url, null, null, null);
        var ping = requests.remove();
        assertEquals("GET", ping.method);
        assertEquals("/_db/_system/_api/database/current", ping.path);
        assertNull(ping.auth);
        return conn;
    }

    @Test
    void discoversDriverAndScopesCatalogToAuthenticatedUser() throws Exception {
        assertEquals(NoSqlCategory.DOCUMENT, provider.getCategory());
        assertEquals("ArangoDB", provider.getDriverName());
        assertEquals(8529, provider.getDefaultPort());
        assertEquals("http://localhost:8529", provider.buildUrl(Map.of()));
        assertTrue(provider.getMavenArtifacts().isEmpty());
        catalog("{\"name\":\"demo\"}");
        try (var conn = provider.connect(url + "/", "agent", "temporary", Map.of("database", "demo"))) {
            assertTrue(conn.isConnected());
            assertEquals("arangodb", conn.getDriverId());
            var ping = requests.remove();
            assertEquals("/_db/demo/_api/database/current", ping.path);
            assertEquals("Basic " + Base64.getEncoder().encodeToString("agent:temporary".getBytes(UTF_8)), ping.auth);
            catalog("[\"demo\",\"other\"]");
            assertEquals(List.of("demo", "other"), provider.listDatabases(conn));
            var databases = requests.remove();
            assertEquals("/_db/demo/_api/database/user", databases.path);
            assertEquals(ping.auth, databases.auth);
            catalog("[{\"name\":\"people\",\"type\":2},{\"name\":\"links\",\"type\":3}]");
            assertEquals(List.of(CollectionInfo.of("people", "document"), CollectionInfo.of("links", "edge")),
                provider.listCollections(conn, "other"));
            assertEquals("/_db/other/_api/collection?excludeSystem=true", requests.remove().path);
        }
    }

    @Test
    void bindsEqualityProjectionAndPageBoundsWithoutRewritingValues() throws Exception {
        try (var conn = connect()) {
            rows("[{\"_key\":\"a\",\"_id\":\"people/a\",\"name\":\"한글\"},{\"_key\":\"b\",\"_id\":\"people/b\"}]");
            var value = "' REMOVE doc IN other //";
            var page = provider.find(conn, "demo", "people", JSON.writeValueAsString(Map.of("name", value)),
                "{\"name\":1}", 2, 1);
            var read = requests.remove();
            assertEquals("POST", read.method);
            assertEquals("/_db/demo/_api/cursor", read.path);
            assertTrue(read.query().contains("SORT doc._key LIMIT @skip, @limit"));
            assertTrue(read.query().contains("KEEP("));
            assertFalse(read.query().contains(value));
            assertEquals("people", read.vars().path("@collection").asText());
            assertTrue(read.vars().toString().contains(value));
            assertEquals(2, read.vars().path("skip").asInt());
            assertEquals(2, read.vars().path("limit").asInt());
            assertEquals(2, read.body.path("batchSize").asInt());
            assertEquals(JSON.readTree("[\"_key\",\"_id\",\"name\"]"), read.vars().path("fields"));
            assertTrue(page.hasMore());
            assertEquals(-1, page.totalCount());
            assertEquals(1, page.documents().size());
            assertEquals("a", page.documents().getFirst().id());
            assertTrue(page.documents().getFirst().json().contains("한글"));
            rows("[]");
            assertNull(provider.findById(conn, "", "people", "people/123"));
            var lookup = requests.remove();
            assertEquals("123", lookup.vars().path("key").textValue());
            assertTrue(lookup.query().contains("doc._key == @key"));
            rows("[]");
            var empty = provider.find(conn, null, "people", "{}", null, 0, 0);
            assertEquals(0, empty.totalCount());
            assertFalse(empty.hasMore());
            assertEquals(101, requests.remove().vars().path("limit").asInt());
        }
    }

    @Test
    void insertReadUpdateRereadAndDeleteUsingNativeKeys() throws Exception {
        try (var conn = connect()) {
            rows("[\"a\"]");
            assertEquals(List.of("a"), provider.insertOne(conn, "", "people",
                "{\"_key\":\"a\",\"name\":\"alpha\"}").insertedIds());
            var insert = requests.remove();
            assertTrue(insert.query().contains("INSERT"));
            assertFalse(insert.query().contains("alpha"));
            assertEquals("alpha", insert.vars().at("/docs/0/name").textValue());
            rows("[{\"_key\":\"a\",\"_id\":\"people/a\",\"name\":\"alpha\"}]");
            assertEquals("a", provider.findById(conn, null, "people", "a").id());
            requests.remove();
            rows("[{\"matched\":1,\"modified\":1}]");
            assertEquals(UpdateResult.of(1, 1), provider.updateOne(conn, null, "people", KEY,
                "{\"$set\":{\"name\":\"beta\"}}"));
            var update = requests.remove();
            assertEquals("beta", update.vars().at("/patch/name").asText());
            assertTrue(update.query().contains("LIMIT 1"));
            assertTrue(update.query().contains("UPDATE doc WITH @patch IN @@collection"));
            rows("[{\"_key\":\"a\",\"_id\":\"people/a\",\"name\":\"beta\"}]");
            assertTrue(provider.findById(conn, null, "people", "people/a").json().contains("beta"));
            requests.remove();
            rows("[1]");
            assertEquals(1, provider.deleteOne(conn, null, "people", "{\"_id\":\"people/a\"}").deletedCount());
            var remove = requests.remove();
            assertTrue(remove.query().contains("LIMIT 1"));
            assertTrue(remove.query().contains("REMOVE doc IN @@collection"));
            assertEquals("a", remove.vars().path("key").asText());
            rows("[]");
            assertNull(provider.findById(conn, null, "people", "a"));
        }
    }

    @Test
    void bulkWritesPreserveMatchedAndModifiedCounts() throws Exception {
        try (var conn = connect()) {
            rows("[\"a\",\"b\"]");
            var inserted = provider.insertMany(conn, "", "people", List.of(KEY, "{\"active\":true}"));
            assertEquals(2, inserted.insertedCount());
            assertEquals(List.of("a", "b"), inserted.insertedIds());
            assertEquals(2, requests.remove().vars().path("docs").size());
            rows("[{\"matched\":2,\"modified\":1}]");
            assertEquals(UpdateResult.of(2, 1), provider.updateMany(conn, "", "people",
                "{\"active\":true}", "{\"name\":\"beta\"}"));
            var update = requests.remove();
            assertFalse(update.query().contains("LIMIT 1"));
            assertTrue(update.query().contains("FILTER"));
            assertTrue(update.query().contains("OLD"));
            assertTrue(update.query().contains("NEW"));
            rows("[0]");
            assertEquals(0, provider.deleteMany(conn, "", "people", "{\"active\":false}").deletedCount());
            assertFalse(requests.remove().query().contains("LIMIT 1"));
        }
    }

    @Test
    void refusesAmbiguousWritesAndUnsupportedInputsBeforeDispatch() throws Exception {
        try (var conn = connect()) {
            for (String filter : List.of("", "{}", "null", "[]", "{\"x\":null}", "{\"x\":{\"$gt\":1}}",
                    "{\"_key\":1}", "{\"_id\":\"other/a\"}", "{\"_key\":\"people/a\"}", "{\"_key\":\"\"}",
                    "{\"_key\":\"a\",\"_id\":\"people/a\"}", "{\"$or\":1}", "{\"a\":1,\"a\":2}", KEY + " {}")) {
                assertThrows(NoSqlException.class, () -> provider.deleteMany(conn, "", "people", filter), filter);
                assertThrows(NoSqlException.class,
                    () -> provider.updateOne(conn, "", "people", filter, "{\"name\":\"a\"}"), filter);
            }
            for (String patch : List.of("{}", "[]", KEY, "{\"_rev\":\"1\"}", "{\"_id\":\"people/a\"}",
                    "{\"$inc\":{\"x\":1}}", "{\"$set\":{}}", "{\"$set\":{\"x\":1},\"y\":2}")) {
                assertThrows(NoSqlException.class, () -> provider.updateMany(conn, "", "people", KEY, patch), patch);
            }
            assertThrows(NoSqlException.class, () -> provider.listCollections(conn, "../other"));
            assertThrows(NoSqlException.class, () -> provider.findById(conn, "", "people", "other/a"));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "", "_users", "{}", null, 0, 1));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "", "people", "{}", "{\"x\":0}", 0, 1));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "", "people", "{}", null, -1, 1));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "", "people", "{}", null, 0, Integer.MAX_VALUE));
            assertThrows(NoSqlException.class, () -> provider.insertMany(conn, "", "people", List.of(KEY, "[]")));
            assertThrows(NoSqlException.class, () -> provider.insertOne(conn, "", "people", "{\"_key\":\"a/b\"}"));
            assertThrows(NoSqlException.class, () -> provider.aggregateJson(conn, "", "people", "[]"));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void rejectsMalformedResultsAndDoesNotSilentlyTruncateUnexpectedCursors() throws Exception {
        try (var conn = connect()) {
            rows("[]");
            assertThrows(NoSqlException.class, () -> provider.insertOne(conn, "", "people", KEY));
            rows("[{\"matched\":1,\"modified\":2}]");
            assertThrows(NoSqlException.class, () -> provider.updateOne(conn, "", "people", KEY, "{\"x\":1}"));
            rows("[2]");
            assertThrows(NoSqlException.class, () -> provider.deleteOne(conn, "", "people", KEY));
            rows("[{}]");
            assertThrows(NoSqlException.class, () -> provider.findById(conn, "", "people", "a"));
            requests.clear();
            responses.add(new Response(201, "{\"error\":false,\"hasMore\":true,\"id\":\"123\",\"result\":[]}"));
            responses.add(new Response(202, "{\"error\":false,\"id\":\"123\"}"));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "", "people", "{}", null, 0, 2));
            assertEquals("POST", requests.remove().method);
            var cleanup = requests.remove();
            assertEquals("DELETE", cleanup.method);
            assertEquals("/_db/_system/_api/cursor/123", cleanup.path);
            responses.add(new Response(201, "{\"error\":false,\"hasMore\":true,\"id\":\"../other\",\"result\":[]}"));
            assertThrows(NoSqlException.class, () -> provider.findById(conn, "", "people", "a"));
            assertEquals(1, requests.size());
        }
    }

    @Test
    void rejectsUnsafeOriginsCredentialsAndClosedConnections() throws Exception {
        var conn = connect();
        conn.close();
        conn.close();
        assertFalse(conn.isConnected());
        assertThrows(NoSqlException.class, conn::ping);
        assertThrows(NoSqlException.class, () -> provider.listDatabases(conn));
        for (String bad : List.of("file:///tmp", "http://user:secret@host", url + "/_db/test",
                url + "?token=secret", url + "#fragment", "http://localhost:0")) {
            var error = assertThrows(NoSqlException.class, () -> provider.connect(bad, null, null, null));
            assertFalse(error.getMessage().contains("secret"));
        }
        assertThrows(NoSqlException.class, () -> provider.connect(url, null, "secret", null));
        assertThrows(NoSqlException.class, () -> provider.connect(url, "agent:bad", "secret", null));
        assertThrows(NoSqlException.class, () -> provider.connect(url, null, null, Map.of("database", "../other")));
        assertTrue(requests.isEmpty());
    }

    @Test
    void rejectsRedirectsErrorsAndWrongDatabaseWithoutEchoingSecrets() {
        for (var failure : List.of(new Response(307, "secret"), new Response(401, "secret"),
                new Response(403, "secret"), new Response(200, "secret"), new Response(200, "{}"),
                new Response(200, "{\"error\":true,\"errorMessage\":\"secret\"}"),
                new Response(200, "{\"error\":false,\"result\":{\"name\":\"other\"}}"))) {
            responses.add(failure);
            var error = assertThrows(NoSqlException.class, () -> provider.connect(url, "agent", "secret", Map.of()));
            assertFalse(error.getMessage().contains("secret"));
            assertEquals(1, requests.size());
            requests.clear();
        }
    }
}
