package org.dbear.documentsearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.CollectionInfo;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class DocumentSearchTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROOT = "{\"version\":{\"number\":\"2.9.0\"}}";
    private static final String INDEX = "{\"demo\":{\"aliases\":{}}}";
    private static final String BY_ID = "{\"_id\":\"a-1\"}";
    private static final String META = "\"_index\":\"demo\",\"_id\":\"a-1\"";
    private static final String BEFORE = "{" + META + ",\"found\":true,\"_seq_no\":0,\"_primary_term\":2,"
        + "\"_source\":{\"name\":\"before\",\"n\":1}}";
    private static final String AFTER = BEFORE.replace("before", "after").replace("_seq_no\":0", "_seq_no\":9");
    private static final String MISSING = "{" + META + ",\"found\":false}";

    private record Request(String method, String uri, String auth, JsonNode body) {}
    private record Reply(int status, String body) {}

    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private DocumentProvider provider;
    private HttpServer server;
    private String url;

    private DocumentProvider driver(String id) {
        return ServiceLoader.load(NoSqlDriverProvider.class).stream().map(ServiceLoader.Provider::get)
            .filter(p -> p.getDriverId().equals(id)).map(DocumentProvider.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("Missing service registration for " + id));
    }

    @BeforeEach
    void start() throws Exception {
        provider = driver("opensearch-doc");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Authorization"), JSON.readTree(exchange.getRequestBody())));
                Reply reply = replies.poll();
                if (reply == null) reply = new Reply(500, "unexpected request");
                if (reply.status == 307) exchange.getResponseHeaders().add("Location", url + "/redirect");
                byte[] data = reply.body.getBytes(UTF_8);
                exchange.sendResponseHeaders(reply.status, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private void reply(int status, String body) {
        replies.add(new Reply(status, body));
    }

    private Request next(String method, String uri) {
        Request request = requests.remove();
        assertEquals(method, request.method);
        assertEquals(uri, request.uri);
        return request;
    }

    private NoSqlConnection connect() throws NoSqlException {
        reply(200, ROOT);
        var conn = provider.connect(url, null, null, Map.of());
        assertNull(next("GET", "/").auth);
        return conn;
    }

    private void error(String expected, Executable operation) {
        var e = assertThrows(NoSqlException.class, operation);
        assertEquals(expected, e.getErrorCode());
        assertFalse(e.getMessage().contains("private-value"));
        assertNull(e.getCause());
    }

    @ParameterizedTest
    @ValueSource(strings = {"opensearch-doc", "elasticsearch-doc"})
    void scopedCatalogAndCredentials(String id) throws Exception {
        provider = driver(id);
        assertEquals(NoSqlCategory.DOCUMENT, provider.getCategory());
        assertEquals(9200, provider.getDefaultPort());
        assertEquals("http://localhost:9200", provider.buildUrl(Map.of()));
        reply(200, ROOT);
        try (var conn = provider.connect(url + "/", "user", "pass", Map.of("database", "default"))) {
            assertTrue(conn.isConnected());
            assertEquals(id, conn.getDriverId());
            assertEquals("Basic dXNlcjpwYXNz", next("GET", "/").auth);
            assertEquals(List.of("default"), provider.listDatabases(conn));
            reply(200, "{\"z-1\":{\"aliases\":{}},\".internal\":{\"aliases\":{}},\"demo\":{\"aliases\":{}}}");
            assertEquals(List.of("demo", "z-1"), provider.listCollections(conn, "default")
                .stream().map(CollectionInfo::name).toList());
            assertEquals("Basic dXNlcjpwYXNz", next("GET", "/_alias").auth);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"opensearch-doc", "elasticsearch-doc"})
    void roundTripWithConditionalEdits(String id) throws Exception {
        provider = driver(id);
        try (var conn = connect()) {
            reply(200, INDEX);
            reply(201, "{" + META + ",\"result\":\"created\"}");
            var inserted = provider.insertOne(conn, "default", "demo", "{\"_id\":\"a-1\",\"name\":\"before\",\"n\":1}");
            assertEquals(List.of("a-1"), inserted.insertedIds());
            next("GET", "/demo/_alias");
            assertEquals(JSON.readTree("{\"name\":\"before\",\"n\":1}"),
                next("PUT", "/demo/_create/a-1?refresh=wait_for").body);
            reply(200, BEFORE);
            var first = provider.find(conn, "default", "demo", BY_ID, null, 0, 1);
            assertEquals(1, first.totalCount());
            assertEquals("a-1", first.documents().getFirst().id());
            assertEquals("before", JSON.readTree(first.documents().getFirst().json()).get("name").textValue());
            next("GET", "/demo/_doc/a-1");

            reply(200, BEFORE);
            reply(200, "{" + META + ",\"result\":\"updated\"}");
            var update = provider.updateOne(conn, "default", "demo", BY_ID, "{\"$set\":{\"name\":\"after\"}}");
            assertEquals(1, update.matchedCount());
            assertEquals(1, update.modifiedCount());
            next("GET", "/demo/_doc/a-1");
            assertEquals(JSON.readTree("{\"doc\":{\"name\":\"after\"}}"),
                next("POST", "/demo/_update/a-1?if_seq_no=0&if_primary_term=2&refresh=wait_for").body);
            reply(200, AFTER);
            assertEquals(JSON.readTree("{\"_id\":\"a-1\",\"name\":\"after\",\"n\":1}"),
                JSON.readTree(provider.findById(conn, "default", "demo", "a-1").json()));
            next("GET", "/demo/_doc/a-1");

            reply(200, AFTER);
            reply(200, "{" + META + ",\"result\":\"deleted\"}");
            assertEquals(1, provider.deleteOne(conn, "default", "demo", BY_ID).deletedCount());
            next("GET", "/demo/_doc/a-1");
            next("DELETE", "/demo/_doc/a-1?if_seq_no=9&if_primary_term=2&refresh=wait_for");
            reply(404, MISSING);
            assertTrue(provider.find(conn, "default", "demo", BY_ID, null, 0, 1).documents().isEmpty());
            next("GET", "/demo/_doc/a-1");
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void browsesPagesAndSupportsScalarQueriesAndInclusionProjection() throws Exception {
        try (var conn = connect()) {
            String response = "{\"timed_out\":false,\"_shards\":{\"failed\":0},"
                + "\"hits\":{\"total\":{\"value\":4,\"relation\":\"eq\"},\"hits\":[" + BEFORE + "]}}";
            reply(200, response);
            var page = provider.find(conn, "default", "demo", "{\"n\":1}", "{\"name\":1}", 1, 1);
            assertEquals(4, page.totalCount());
            assertTrue(page.hasMore());
            assertEquals(JSON.readTree("{\"_id\":\"a-1\",\"name\":\"before\"}"),
                JSON.readTree(page.documents().getFirst().json()));
            var body = next("POST", "/demo/_search").body;
            assertEquals(1, body.path("from").asInt());
            assertEquals(1, body.path("size").asInt());
            assertTrue(body.path("track_total_hits").asBoolean());
            assertEquals(1, body.at("/query/bool/filter/0/term/n").intValue());
            reply(200, response);
            provider.find(conn, "default", "demo", "{}", null, 0, 1);
            assertTrue(next("POST", "/demo/_search").body.at("/query/match_all").isObject());
            reply(200, response.replace("\"timed_out\":false", "\"timed_out\":true"));
            error("INCOMPLETE_SEARCH", () -> provider.find(conn, "default", "demo", "{}", null, 0, 1));
        }
    }

    @Test
    void searchesKeywordRatherThanAnalyzedText() throws Exception {
        try (var conn = connect()) {
            String prefix = "{\"demo\":{\"mappings\":{\"properties\":{\"name\":";
            String keyword = "{\"type\":\"keyword\",\"ignore_above\":256}";
            String text = "{\"type\":\"text\",\"fields\":{\"keyword\":" + keyword + "}}";
            String filter = "{\"name\":\"before\"}";
            for (String type : List.of(text, keyword)) {
                reply(200, prefix + type + "}}}}");
                reply(200, "{\"timed_out\":false,\"_shards\":{\"failed\":0},"
                    + "\"hits\":{\"total\":{\"value\":1,\"relation\":\"eq\"},\"hits\":[" + BEFORE + "]}}");
                assertEquals(1, provider.find(conn, "default", "demo", filter, null, 0, 1).totalCount());
                next("GET", "/demo/_mapping");
                var term = next("POST", "/demo/_search").body.at("/query/bool/filter/0/term");
                assertEquals("before", term.path(type.equals(text) ? "name.keyword" : "name").textValue());
            }
            reply(200, prefix + "{\"type\":\"text\"}}}}}");
            error("UNSUPPORTED", () -> provider.find(conn, "default", "demo", filter, null, 0, 1));
            next("GET", "/demo/_mapping");
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void failsClosedOnMissingOrChangedDocument() throws Exception {
        try (var conn = connect()) {
            reply(200, BEFORE);
            assertEquals(0, provider.updateOne(conn, "default", "demo", "{\"_id\":\"a-1\",\"n\":2}",
                "{\"n\":3}").matchedCount());
            reply(404, MISSING);
            assertEquals(0, provider.deleteOne(conn, "default", "demo", BY_ID).deletedCount());
            reply(200, BEFORE.replace("_primary_term", "absent"));
            error("PROTOCOL_ERROR", () -> provider.deleteOne(conn, "default", "demo", BY_ID));
            reply(200, BEFORE.replace("a-1", "different"));
            error("PROTOCOL_ERROR", () -> provider.updateOne(conn, "default", "demo", BY_ID, "{\"n\":2}"));
            reply(404, "{\"error\":{\"type\":\"index_not_found_exception\"}}");
            error("NOT_FOUND", () -> provider.findById(conn, "default", "demo", "a-1"));
            assertEquals(5, requests.size());
            assertTrue(requests.stream().allMatch(r -> r.method.equals("GET")));
        }
    }

    @Test
    void conflictsErrorsAndNoopsNeverBecomeSuccesses() throws Exception {
        try (var conn = connect()) {
            reply(200, INDEX);
            reply(409, "private-value");
            error("CONFLICT", () -> provider.insertOne(conn, "default", "demo", BY_ID));
            reply(200, BEFORE);
            reply(409, "private-value");
            error("CONFLICT", () -> provider.deleteOne(conn, "default", "demo", BY_ID));
            reply(200, BEFORE);
            reply(200, "{" + META + ",\"result\":\"noop\"}");
            var result = provider.updateOne(conn, "default", "demo", BY_ID, "{\"name\":\"before\"}");
            assertEquals(1, result.matchedCount());
            assertEquals(0, result.modifiedCount());
            reply(200, INDEX);
            reply(201, "{" + META + ",\"result\":\"updated\"}");
            error("PROTOCOL_ERROR", () -> provider.insertOne(conn, "default", "demo", BY_ID));
            assertEquals(8, requests.size());
        }
    }

    @Test
    void neverWritesThroughAliasesOrCreatesAnIndexByAccident() throws Exception {
        try (var conn = connect()) {
            reply(200, "{\"elsewhere\":{\"aliases\":{\"demo\":{}}}}");
            error("INVALID_ARGUMENT", () -> provider.insertOne(conn, "default", "demo", BY_ID));
            next("GET", "/demo/_alias");
            reply(404, "{\"error\":{\"type\":\"index_not_found_exception\"}}");
            error("NOT_FOUND", () -> provider.insertOne(conn, "default", "demo", BY_ID));
            next("GET", "/demo/_alias");
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void rejectsInconsistentDocumentStatusAndPayload() throws Exception {
        try (var conn = connect()) {
            reply(200, MISSING);
            error("PROTOCOL_ERROR", () -> provider.deleteOne(conn, "default", "demo", BY_ID));
            reply(404, BEFORE);
            error("PROTOCOL_ERROR", () -> provider.updateOne(conn, "default", "demo", BY_ID, "{\"n\":2}"));
            assertEquals(2, requests.size());
            assertTrue(requests.stream().allMatch(r -> r.method.equals("GET")));
        }
    }

    @Test
    void rejectsAmbiguousWritesAndUnscopedPathsBeforeSending() throws Exception {
        try (var conn = connect()) {
            for (String filter : List.of("{}", "{\"n\":1}", "{\"_id\":\"..\"}", "{\"_id\":\"a/b\"}",
                    "{\"_id\":\"id\",\"_id\":\"two\"}", "{\"_id\":null}", "{\"_id\":{\"$gt\":1}}",
                    "{\"_id\":\"a-1\",\"$where\":\"bad\"}", BY_ID + "{}")) {
                error("INVALID_ARGUMENT", () -> provider.deleteOne(conn, "default", "demo", filter));
                error("INVALID_ARGUMENT", () -> provider.updateOne(conn, "default", "demo", filter, "{\"n\":2}"));
            }
            for (String index : List.of("a,b", "*", "_all", ".system", "abc/../def", "a?x=1", "a%2Fb")) {
                error("INVALID_ARGUMENT", () -> provider.insertOne(conn, "default", index, BY_ID));
            }
            for (String patch : List.of("{}", "{\"$set\":{}}", "{\"_id\":\"new\"}", "{\"$inc\":{\"n\":1}}",
                    "{\"$set\":{\"n\":1},\"x\":2}")) {
                error("INVALID_ARGUMENT", () -> provider.updateOne(conn, "default", "demo", BY_ID, patch));
            }
            error("INVALID_ARGUMENT", () -> provider.insertOne(conn, "default", "demo", "{\"name\":\"no id\"}"));
            error("INVALID_ARGUMENT", () -> provider.listCollections(conn, "other"));
            error("INVALID_ARGUMENT", () -> provider.find(conn, "default", "demo", "{}", null, Integer.MAX_VALUE, 1));
            error("INVALID_ARGUMENT", () -> provider.find(conn, "default", "demo", "{}", "{\"name\":0}", 0, 1));
            error("UNSUPPORTED", () -> provider.insertMany(conn, "default", "demo", List.of(BY_ID, BY_ID)));
            error("UNSUPPORTED", () -> provider.updateMany(conn, "default", "demo", "{}", "{\"n\":1}"));
            error("UNSUPPORTED", () -> provider.deleteMany(conn, "default", "demo", "{}"));
            error("INVALID_ARGUMENT", () -> driver("elasticsearch-doc").listDatabases(conn));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void preventsCredentialLeaksAndRejectsInvalidServers() throws Exception {
        for (String bad : List.of(url + "/path", "ftp://host", url + "?x=private-value", url + "#fragment",
                "http://user:private-value@localhost", "http://localhost:65536", "http://%")) {
            error("INVALID_ARGUMENT", () -> provider.connect(bad, null, null, null));
        }
        error("INVALID_ARGUMENT", () -> provider.connect(url, "name", null, null));
        error("INVALID_ARGUMENT", () -> provider.connect(url, null, "private-value", null));
        error("INVALID_ARGUMENT", () -> provider.connect(url, null, null, Map.of("database", "other")));
        assertTrue(requests.isEmpty());
        reply(307, "private-value");
        error("HTTP_ERROR", () -> provider.connect(url, "name", "private-value", null));
        assertEquals(1, requests.size());
        reply(401, "private-value");
        error("AUTH_FAILED", () -> provider.connect(url, "name", "private-value", null));
        reply(200, "{\"error\":\"private-value\"}");
        error("PROTOCOL_ERROR", () -> provider.connect(url, null, null, null));
        assertEquals(3, requests.size());
    }

    @Test
    void closedConnectionsCannotBeReused() throws Exception {
        var conn = connect();
        conn.close();
        conn.close();
        assertFalse(conn.isConnected());
        error("CONNECTION_CLOSED", conn::ping);
        error("CONNECTION_CLOSED", () -> provider.listDatabases(conn));
        assertTrue(requests.isEmpty());
    }
}
