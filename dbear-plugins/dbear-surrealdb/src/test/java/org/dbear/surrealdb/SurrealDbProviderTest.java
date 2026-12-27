package org.dbear.surrealdb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;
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

class SurrealDbProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private record Request(Headers headers, JsonNode rpc) {
        String query() { return rpc.at("/params/0").asText(); }
        JsonNode variables() { return rpc.at("/params/1"); }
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
            .filter(driver -> driver.getDriverId().equals("surrealdb"))
            .map(DocumentProvider.class::cast)
            .findFirst().orElseThrow(() -> new AssertionError("SurrealDB DocumentProvider not registered"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/rpc", exchange -> {
            try (exchange) {
                if (!exchange.getRequestMethod().equals("POST")) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                var body = JSON.readTree(exchange.getRequestBody());
                requests.add(new Request(exchange.getRequestHeaders(), body));
                Response response = responses.poll();
                if (response == null) response = new Response(500, "Unexpected request");
                if (response.status == 307) exchange.getResponseHeaders().add("Location", url + "/rpc");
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

    private void ok(String result) {
        responses.add(new Response(200,
            "{\"id\":1,\"result\":[{\"status\":\"OK\",\"result\":" + result + "}]}"));
    }

    private NoSqlConnection connect() throws NoSqlException {
        ok("true");
        var connection = provider.connect(url, null, null, null);
        Request request = requests.remove();
        assertEquals("test", request.headers.getFirst("Surreal-NS"));
        assertEquals("test", request.headers.getFirst("Surreal-DB"));
        assertNull(request.headers.getFirst("Authorization"));
        return connection;
    }

    @Test
    void discoversDriverAndUsesScopedCatalog() throws Exception {
        assertEquals(NoSqlCategory.DOCUMENT, provider.getCategory());
        assertEquals(8000, provider.getDefaultPort());
        assertEquals("http://localhost:8000", provider.buildUrl(Map.of()));
        ok("true");
        try (var connection = provider.connect(url + "/", "local", "temporary",
                Map.of("namespace", "work", "database", "demo"))) {
            assertTrue(connection.isConnected());
            Request ping = requests.remove();
            assertEquals("query", ping.rpc.path("method").asText());
            assertEquals("work", ping.headers.getFirst("Surreal-NS"));
            assertEquals("demo", ping.headers.getFirst("Surreal-DB"));
            assertEquals("Basic " + Base64.getEncoder().encodeToString("local:temporary".getBytes(UTF_8)),
                ping.headers.getFirst("Authorization"));
            ok("{\"databases\":{\"demo\":\"definition\"}}");
            assertEquals(List.of("demo"), provider.listDatabases(connection));
            assertEquals("INFO FOR NS;", requests.remove().query());
            ok("{\"tables\":{\"people\":\"definition\"}}");
            assertEquals("people", provider.listCollections(connection, "other")
                .stream().map(CollectionInfo::name).findFirst().orElseThrow());
            Request catalog = requests.remove();
            assertEquals("INFO FOR DB;", catalog.query());
            assertEquals("other", catalog.headers.getFirst("Surreal-DB"));
        }
    }

    @Test
    void bindsValuesAndUsesLookaheadPagination() throws Exception {
        try (var connection = connect()) {
            ok("[{\"id\":\"people:a\",\"name\":\"한글\"},{\"id\":\"people:b\"}]");
            String value = "'; DELETE people; --";
            var page = provider.find(connection, "", "people", JSON.writeValueAsString(Map.of("name", value)),
                "{\"name\":1}", 2, 1);
            Request read = requests.remove();
            assertFalse(read.query().contains(value));
            assertTrue(read.variables().toString().contains(value));
            assertEquals(2, read.variables().path("limit").asInt());
            assertEquals(2, read.variables().path("skip").asInt());
            assertEquals(1, page.documents().size());
            assertEquals("people:a", page.documents().getFirst().id());
            assertTrue(page.documents().getFirst().json().contains("한글"));
            assertTrue(page.hasMore());
            assertEquals(-1, page.totalCount());
            ok("[]");
            assertNull(provider.findById(connection, null, "people", "people:missing"));
            assertTrue(requests.remove().query().contains("type::record"));
        }
    }

    @Test
    void insertsDocumentsAndCountsOnlyChangedRows() throws Exception {
        try (var connection = connect()) {
            ok("[{\"id\":\"people:a\"},{\"id\":\"people:b\"}]");
            var inserted = provider.insertMany(connection, "test", "people",
                List.of("{\"_id\":\"a\",\"name\":\"alpha\"}", "{\"name\":\"beta\"}"));
            assertEquals(List.of("people:a", "people:b"), inserted.insertedIds());
            Request insert = requests.remove();
            assertFalse(insert.query().contains("alpha"));
            assertEquals("a", insert.variables().at("/docs/0/id").asText());
            ok("[[],[{\"op\":\"replace\"}]]");
            assertEquals(UpdateResult.of(2, 1), provider.updateMany(connection, "test", "people",
                "{\"active\":true}", "{\"$set\":{\"name\":\"updated\"}}"));
            Request update = requests.remove();
            assertTrue(update.query().contains("WHERE"));
            assertTrue(update.query().contains("RETURN DIFF"));
            assertEquals("updated", update.variables().at("/patch/name").asText());
            ok("[[]]");
            assertEquals(UpdateResult.of(1, 0), provider.updateOne(connection, "test", "people",
                "{\"_id\":\"people:a\"}", "{\"name\":\"alpha\"}"));
            Request one = requests.remove();
            assertTrue(one.query().contains("LIMIT 1"));
            assertTrue(one.query().contains("type::record"));
            ok("[{\"id\":\"people:b\"}]");
            assertEquals(1, provider.deleteOne(connection, "test", "people",
                "{\"name\":\"beta\"}").deletedCount());
            assertTrue(requests.remove().query().contains("LIMIT 1"));
            ok("[]");
            assertEquals(0, provider.deleteMany(connection, "test", "people",
                "{\"active\":false}").deletedCount());
            assertTrue(requests.remove().query().contains("RETURN BEFORE"));
        }
    }

    @Test
    void rejectsAmbiguousOrUnsupportedRequestsWithoutDispatch() throws Exception {
        try (var connection = connect()) {
            for (String filter : List.of("{}", "", "null", "[]", "{\"x\":null}", "{\"x\":{\"$gt\":1}}",
                    "{\"id\":\"a\",\"_id\":\"b\"}", "{\"id\":\"other:a\"}", "{\"name\":1,\"name\":2}",
                    "{\"$or\":[]}", "{\"id\":\"a\"} {}", "{\"bad;key\":1}")) {
                assertThrows(NoSqlException.class,
                    () -> provider.deleteMany(connection, "", "people", filter), filter);
                assertThrows(NoSqlException.class,
                    () -> provider.updateOne(connection, "", "people", filter, "{\"x\":1}"), filter);
            }
            for (String patch : List.of("{}", "{\"$inc\":{\"x\":1}}", "{\"_id\":\"other\"}",
                    "{\"$set\":{},\"name\":1}", "{\"$set\":{\"id\":\"a\"}}")) {
                assertThrows(NoSqlException.class,
                    () -> provider.updateMany(connection, "", "people", "{\"name\":\"a\"}", patch), patch);
            }
            assertThrows(NoSqlException.class, () -> provider.find(connection, null, "a; DROP", "{}", null, 0, 5));
            assertThrows(NoSqlException.class, () -> provider.find(connection, null, "people", "{}", "{\"x\":0}", 0, 5));
            assertThrows(NoSqlException.class, () -> provider.find(connection, null, "people", "{}", null, -1, 5));
            assertThrows(NoSqlException.class, () -> provider.insertMany(connection, "", "people", List.of("{}", "[]")));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void refusesInvalidMutationRepliesInsteadOfReportingSuccess() throws Exception {
        try (var connection = connect()) {
            String filter = "{\"id\":\"a\"}";
            ok("[[],[]]");
            ok("[{\"id\":\"people:a\"},{\"id\":\"people:b\"}]");
            ok("[{}]");
            assertAll(
                () -> assertThrows(NoSqlException.class, () ->
                    provider.updateOne(connection, "", "people", filter, "{\"x\":1}")),
                () -> assertThrows(NoSqlException.class, () ->
                    provider.deleteOne(connection, "", "people", filter)),
                () -> assertThrows(NoSqlException.class, () ->
                    provider.deleteMany(connection, "", "people", filter)));
        }
    }

    @Test
    void keepsNumericAndStringRecordKeysDistinct() throws Exception {
        try (var connection = connect()) {
            ok("[]");
            provider.findById(connection, "", "people", "people:10");
            assertTrue(requests.remove().variables().path("v0").isIntegralNumber());
            ok("[]");
            provider.findById(connection, "", "people", "people:`10`");
            assertEquals("10", requests.remove().variables().path("v0").textValue());
        }
    }

    @Test
    void closesIdempotentlyAndRejectsInvalidConnectionSettings() throws Exception {
        var connection = connect();
        connection.close();
        connection.close();
        assertFalse(connection.isConnected());
        assertThrows(NoSqlException.class, connection::ping);
        assertThrows(NoSqlException.class, () -> provider.listDatabases(connection));
        for (String bad : List.of("file:///a", "http://user:secret@host", url + "/rpc", url + "?token=secret")) {
            var error = assertThrows(NoSqlException.class, () -> provider.connect(bad, null, null, null));
            assertFalse(error.getMessage().contains("secret"));
        }
        assertThrows(NoSqlException.class,
            () -> provider.connect(url, null, null, Map.of("namespace", "bad\r\nheader")));
        assertTrue(requests.isEmpty());
    }

    @Test
    void treatsRedirectHttpAndRpcErrorsAsFailureWithoutEchoingSecrets() {
        for (var failure : List.of(new Response(307, "secret"), new Response(401, "secret"),
                new Response(200, "{\"id\":1,\"error\":{\"message\":\"secret\"}}"),
                new Response(200, "{\"id\":1,\"result\":[{\"status\":\"ERR\",\"result\":\"secret\"}]}"),
                new Response(200, "{}"), new Response(200, "secret"))) {
            responses.add(failure);
            var error = assertThrows(NoSqlException.class,
                () -> provider.connect(url, "user", "secret", Map.of()));
            assertFalse(error.getMessage().contains("secret"));
            assertEquals(1, requests.size());
            requests.clear();
        }
    }
}
