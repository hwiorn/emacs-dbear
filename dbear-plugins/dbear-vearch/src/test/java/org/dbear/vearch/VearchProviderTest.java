package org.dbear.vearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.dbear.plugin.api.nosql.VectorProvider.MetricType.*;
import static org.junit.jupiter.api.Assertions.*;

class VearchProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/dbs/Live/spaces";
    private static final Map<String, String> CONFIG = Map.of("database", "Live");
    private static final String SPACE = """
            {"space_name":"Books","db_name":"Live","doc_num":3,"schema":{"fields":[
            {"name":"dbear_metadata","type":"string"},
            {"name":"embedding","type":"vector","dimension":2,
             "index":{"type":"FLAT","params":{"metric_type":"L2"}}}]}}
            """;
    private static final String WRITE = """
            {"total":1,"document_ids":[{"_id":"123","status":200}]}
            """;
    private static final float[] VECTOR = {1, 2};

    private record Request(String method, String path, JsonNode body, String token) {}
    private record Response(int status, String body) {}
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Response> responses = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private String url;
    private VectorProvider provider;

    @BeforeEach
    void start() throws Exception {
        provider = new VearchProvider();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    JSON.readTree(exchange.getRequestBody()), exchange.getRequestHeaders().getFirst("Authorization")));
            Response reply = responses.poll();
            if (reply == null) reply = new Response(500, "Unexpected HTTP request");
            if (reply.status == 0) return; // No response, to exercise the request timeout.
            try (exchange) {
                if (reply.status == 302) exchange.getResponseHeaders().set("Location", url + "/elsewhere");
                byte[] bytes = reply.body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status, reply.status == 204 ? -1 : bytes.length);
                if (reply.status != 204) exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private void reply(String body) {
        responses.add(new Response(200, "{\"code\":0,\"data\":" + body + "}"));
    }

    private JsonNode request(String method, String path) {
        Request actual = requests.remove();
        assertEquals(method, actual.method);
        assertEquals(path, actual.path);
        assertNull(actual.token);
        return actual.body;
    }

    private NoSqlConnection open() throws NoSqlException {
        reply("[]");
        var connection = provider.connect(url, null, null, CONFIG);
        request("GET", BASE);
        return connection;
    }

    private static void fails(String code, Executable action) {
        NoSqlException error = assertThrows(NoSqlException.class, action);
        assertEquals(code, error.getErrorCode(), error::getMessage);
        assertFalse(error.getMessage().contains("secret"));
    }

    @Test
    void exposesScopedVectorDriverAndCloses() throws Exception {
        assertEquals("vearch", provider.getDriverId());
        assertEquals(NoSqlCategory.VECTOR, provider.getCategory());
        assertEquals("http://localhost:9001", provider.buildUrl(Map.of()));
        assertTrue(provider.getMavenArtifacts().isEmpty());
        var connection = open();
        try (connection) {
            assertTrue(connection.isConnected());
            reply("[]");
            connection.ping();
            request("GET", BASE);
        }
        assertFalse(connection.isConnected());
        fails("CONNECTION_CLOSED", connection::ping);
        assertTrue(requests.isEmpty());
    }

    @Test
    void rejectsUnsafeUrlsUnscopedDatabasesAndCredentials() {
        for (String unsafe : List.of("file:///tmp", "http://secret@host", url + "/x", url + "?x=secret",
                url + "#fragment", "http://bad host", "http://localhost:65536", "http://localhost:0")) {
            fails("INVALID_URL", () -> provider.connect(unsafe, null, null, CONFIG));
        }
        fails("TLS_REQUIRED", () -> provider.connect(url, "admin", "secret", CONFIG));
        fails("INVALID_CONFIG", () -> provider.connect(url, null, null, null));
        fails("INVALID_CONFIG", () -> provider.connect(url, null, null, Map.of("database", "../secret")));
        fails("INVALID_CONFIG", () -> provider.connect(url, null, null, Map.of("database","Live","timeoutMs","0")));
        assertTrue(requests.isEmpty());
    }

    @Test
    void rejectsTransportErrorsAndLogicalFailuresWithoutLeakingDetails() {
        responses.add(new Response(403, "{\"error\":\"secret\"}"));
        fails("ACCESS_DENIED", () -> provider.connect(url, null, null, CONFIG));
        responses.add(new Response(302, "{}"));
        fails("HTTP_ERROR", () -> provider.connect(url, null, null, CONFIG));
        assertEquals(2, requests.size());
        responses.add(new Response(200, "{\"code\":151,\"msg\":\"secret\"}"));
        fails("VEARCH_ERROR", () -> provider.connect(url, null, null, CONFIG));
        responses.add(new Response(200, "{}"));
        fails("INVALID_RESPONSE", () -> provider.connect(url, null, null, CONFIG));
        responses.add(new Response(200, "not-json-secret"));
        fails("INVALID_RESPONSE", () -> provider.connect(url, null, null, CONFIG));
    }

    @Test
    @Timeout(3)
    void timesOutOnPartialBody() {
        server.createContext(BASE, exchange -> {
            exchange.sendResponseHeaders(200, 128);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
        });
        fails("TIMEOUT", () -> provider.connect(url, null, null, Map.of("database","Live","timeoutMs","250")));
    }

    @Test
    void createsListsReadsAndDropsSpaceOnly() throws Exception {
        try (var connection = open()) {
            reply("{}");
            provider.createCollection(connection, "Books", 2, INNER_PRODUCT);
            var create = request("POST", BASE);
            assertEquals("Books", create.path("name").asText());
            assertEquals(1, create.path("partition_num").asInt());
            assertEquals(1, create.path("replica_num").asInt());
            assertEquals("FLAT", create.at("/fields/1/index/type").asText());
            assertEquals("InnerProduct", create.at("/fields/1/index/params/metric_type").asText());
            assertEquals("dbear_metadata", create.at("/fields/0/name").asText());
            reply("[" + SPACE + "]");
            var listed = provider.listCollections(connection).getFirst();
            request("GET", BASE);
            assertEquals("Books", listed.name());
            assertEquals("L2", listed.metricType());
            assertEquals("FLAT", listed.indexType());
            assertEquals(2, listed.dimension());
            reply(SPACE);
            assertEquals(3, provider.getCollectionInfo(connection, "Books").vectorCount());
            request("GET", BASE + "/Books");
            reply("{}");
            provider.dropCollection(connection, "Books");
            request("DELETE", BASE + "/Books");
        }
    }

    @Test
    void checksInsertIdsWritesMetadataAndDeletesByExactId() throws Exception {
        try (var connection = open()) {
            reply(SPACE);
            reply("{\"total\":0,\"documents\":[]}");
            reply(WRITE);
            provider.insert(connection, "Books", "123", VECTOR, Map.of("year", 2026));
            request("GET", BASE + "/Books");
            assertEquals("123", request("POST", "/document/query").at("/document_ids/0").asText());
            var insert = request("POST", "/document/upsert");
            assertEquals("Live", insert.path("db_name").asText());
            assertEquals("Books", insert.path("space_name").asText());
            assertEquals("123", insert.at("/documents/0/_id").asText());
            assertEquals(2, insert.at("/documents/0/embedding/1").asInt());
            assertEquals(2026, JSON.readTree(insert.at("/documents/0/dbear_metadata").textValue()).path("year").asInt());
            reply(SPACE);
            reply(WRITE);
            provider.upsert(connection, "Books", "123", VECTOR, Map.of("year", 2027));
            request("GET", BASE + "/Books");
            var upsert = request("POST", "/document/upsert");
            assertEquals(2027, JSON.readTree(upsert.at("/documents/0/dbear_metadata").textValue()).path("year").asInt());
            reply("{\"total\":1,\"document_ids\":[\"123\"]}");
            provider.delete(connection, "Books", "123");
            assertEquals("123", request("POST", "/document/delete").at("/document_ids/0").asText());
        }
    }

    @Test
    void rejectsOverwritePartialSuccessAndUnexpectedIds() throws Exception {
        try (var connection = open()) {
            reply(SPACE);
            reply("{\"total\":1,\"documents\":[{\"_id\":\"123\"}]}");
            fails("CONFLICT", () -> provider.insert(connection, "Books", "123", VECTOR, null));
            request("GET", BASE + "/Books");
            request("POST", "/document/query");
            assertTrue(requests.isEmpty());
            reply(SPACE);
            reply("{\"total\":0,\"document_ids\":[{\"_id\":\"123\",\"status\":500,\"error\":\"secret\"}]}");
            fails("WRITE_FAILED", () -> provider.upsert(connection, "Books", "123", VECTOR, null));
            reply("{\"total\":1,\"document_ids\":[\"other\"]}");
            fails("WRITE_FAILED", () -> provider.delete(connection, "Books", "123"));
        }
    }

    @Test
    void roundTripsScoreAndStructuredMetadata() throws Exception {
        try (var connection = open()) {
            reply(SPACE);
            reply("""
                    {"documents":[[{"_id":"123","_score":0.25,"dbear_metadata":"{\\"year\\":2027}"}]]}
                    """);
            var result = provider.search(connection, "Books", VECTOR, 4);
            request("GET", BASE + "/Books");
            var query = request("POST", "/document/search");
            assertEquals("embedding", query.at("/vectors/0/field").asText());
            assertEquals(2, query.at("/vectors/0/feature/1").asInt());
            assertEquals(4, query.path("limit").asInt());
            var match = result.matches().getFirst();
            assertEquals("123", match.id());
            assertEquals(0.25, match.score());
            assertEquals(2027, match.metadata().get("year"));
            reply(SPACE);
            reply("{\"documents\":[[]]}");
            assertEquals(0, provider.search(connection, "Books", VECTOR, 4).totalCount());
        }
    }

    @Test
    void rejectsUnsafeOrUnsupportedWritesBeforeNetwork() throws Exception {
        try (var connection = open()) {
            fails("UNSUPPORTED_METRIC", () -> provider.createCollection(connection, "Books", 2, COSINE));
            fails("UNSUPPORTED", () -> provider.search(connection, "Books", VECTOR, 1, "{\"x\":1}"));
            fails("UNSUPPORTED", () -> provider.dropIndex(connection, "Books"));
            fails("INVALID_NAME", () -> provider.dropCollection(connection, "Books/../other"));
            fails("INVALID_BATCH", () -> provider.delete(connection, "Books", List.of()));
            fails("INVALID_BATCH", () -> provider.insertBatch(connection, "Books", List.of("a","a"),
                    List.of(VECTOR,VECTOR), null));
            fails("INVALID_VECTOR", () -> provider.insert(connection, "Books", "123", new float[]{Float.NaN}, null));
            fails("INVALID_LIMIT", () -> provider.search(connection, "Books", VECTOR, 0));
            assertTrue(requests.isEmpty());
        }
    }
}
