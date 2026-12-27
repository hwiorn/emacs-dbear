package org.dbear.weaviate;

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

class WeaviateProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/v1/schema";
    private static final String ID = "9cd9f7f6-a6cf-4aff-bb24-d7ed23912d78";
    private static final String COLLECTION = """
            {"class":"Books","description":"DBear vector dimension: 2","vectorIndexType":"hnsw",
             "vectorIndexConfig":{"distance":"cosine"}}
            """;
    private static final String META = "{\"version\":\"1.41.3\"}";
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
        provider = new WeaviateProvider();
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
        responses.add(new Response(200, body));
    }

    private JsonNode request(String method, String path) {
        Request actual = requests.remove();
        assertEquals(method, actual.method);
        assertEquals(path, actual.path);
        assertNull(actual.token);
        return actual.body;
    }

    private NoSqlConnection open() throws NoSqlException {
        reply(META);
        reply("{\"classes\":[]}");
        var connection = provider.connect(url, null, null, null);
        request("GET", "/v1/meta");
        request("GET", BASE);
        return connection;
    }

    private static void fails(String code, Executable action) {
        NoSqlException error = assertThrows(NoSqlException.class, action);
        assertEquals(code, error.getErrorCode(), error::getMessage);
        assertFalse(error.getMessage().contains("secret"));
    }

    @Test
    void exposesVectorExtensionAndChecksScopedAccess() throws Exception {
        // PF4J also emits an empty index for test-classes; inspect all classpath indexes.
        var indexes = getClass().getClassLoader().getResources("META-INF/extensions.idx");
        boolean registered = false;
        while (indexes.hasMoreElements()) {
            try (var index = indexes.nextElement().openStream()) {
                registered |= new String(index.readAllBytes(), StandardCharsets.UTF_8)
                        .lines().anyMatch(provider.getClass().getName()::equals);
            }
        }
        assertTrue(registered);
        assertEquals("weaviate", provider.getDriverId());
        assertEquals(NoSqlCategory.VECTOR, provider.getCategory());
        assertEquals("http://localhost:8080", provider.buildUrl(Map.of()));
        assertTrue(provider.getMavenArtifacts().isEmpty());
        reply(META);
        reply("{\"classes\":[]}");
        var connection = provider.connect(url + "/", "", "", Map.of("timeoutMs", "5000"));
        try (connection) {
            assertTrue(connection.isConnected());
            request("GET", "/v1/meta");
            request("GET", BASE);
            reply(META);
            connection.ping();
            request("GET", "/v1/meta");
        }
        connection.close();
        assertFalse(connection.isConnected());
        fails("CONNECTION_CLOSED", connection::ping);
        fails("CONNECTION_CLOSED", () -> provider.listCollections(connection));
        assertTrue(requests.isEmpty());
    }

    @Test
    void rejectsUnsafeUrlsCredentialsAndPathTraversalBeforeNetwork() {
        for (String unsafe : List.of("file:///tmp", "http://secret@localhost", url + "/x", url + "?x=secret",
                url + "#fragment", "http://bad host", "http://localhost:65536", "http://localhost:0")) {
            fails("INVALID_URL", () -> provider.connect(unsafe, null, null, null));
        }
        fails("TLS_REQUIRED", () -> provider.connect(url, null, "secret", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, null, null, Map.of("timeoutMs", "0")));
        assertTrue(requests.isEmpty());
    }

    @Test
    void reportsScopedErrorsWithoutLeakingBodiesOrFollowingRedirects() {
        reply(META);
        responses.add(new Response(403, "{\"error\":\"secret\"}"));
        fails("ACCESS_DENIED", () -> provider.connect(url, null, null, null));
        responses.add(new Response(302, "{}"));
        fails("HTTP_ERROR", () -> provider.connect(url, null, null, null));
        assertEquals(3, requests.size());
        reply("{}");
        fails("INVALID_RESPONSE", () -> provider.connect(url, null, null, null));
        responses.add(new Response(0, ""));
        fails("TIMEOUT", () -> provider.connect(url, null, null, Map.of("timeoutMs", "150")));
    }

    @Test
    @Timeout(3)
    void enforcesDeadlineWhileReadingPartialResponseBody() {
        server.createContext("/v1/meta", exchange -> {
            exchange.sendResponseHeaders(200, 128);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            // Keep the response incomplete until the request cancels and the fixture stops.
        });
        fails("TIMEOUT", () -> provider.connect(url, null, null, Map.of("timeoutMs", "250")));
    }

    @Test
    void createsListsCountsAndDropsCollections() throws Exception {
        try (var connection = open()) {
            reply(COLLECTION);
            provider.createCollection(connection, "Books", 2, INNER_PRODUCT);
            var create = request("POST", BASE);
            assertEquals("Books", create.path("class").asText());
            assertEquals("none", create.path("vectorizer").asText());
            assertEquals("dot", create.at("/vectorIndexConfig/distance").asText());
            assertEquals("DBear vector dimension: 2", create.path("description").asText());
            reply("{\"classes\":[" + COLLECTION + "]}");
            var info = provider.listCollections(connection).getFirst();
            request("GET", BASE);
            assertEquals(2, info.dimension());
            assertEquals("COSINE", info.metricType());
            assertEquals("HNSW", info.indexType());
            assertEquals(-1, info.vectorCount());
            reply(COLLECTION);
            reply("{\"count\":3}");
            assertEquals(3, provider.getCollectionInfo(connection, "Books").vectorCount());
            request("GET", BASE + "/Books");
            request("POST", "/v1/aggregate/Books");
            responses.add(new Response(204, ""));
            provider.dropCollection(connection, "Books");
            request("DELETE", BASE + "/Books");
        }
    }

    @Test
    void separatesInsertFromIdempotentUpsertAndDeletesByUuid() throws Exception {
        try (var connection = open()) {
            reply(COLLECTION);
            reply("{\"id\":\"" + ID + "\"}");
            provider.insert(connection, "Books", ID, VECTOR, Map.of("year", 2026));
            request("GET", BASE + "/Books");
            var inserted = request("POST", "/v1/objects");
            assertEquals("Books", inserted.path("class").asText());
            assertEquals(ID, inserted.path("id").asText());
            assertEquals(2026, inserted.at("/properties/year").asInt());
            assertEquals(2, inserted.at("/vector/1").asInt());
            reply(COLLECTION);
            reply("[{\"id\":\"" + ID + "\",\"result\":{\"status\":\"SUCCESS\"}}]");
            provider.upsert(connection, "Books", ID, VECTOR, Map.of("year", 2027));
            request("GET", BASE + "/Books");
            var upsert = request("POST", "/v1/batch/objects");
            assertEquals(ID, upsert.at("/objects/0/id").asText());
            assertEquals(2027, upsert.at("/objects/0/properties/year").asInt());
            responses.add(new Response(204, ""));
            provider.delete(connection, "Books", ID);
            request("DELETE", "/v1/objects/Books/" + ID);
        }
    }

    @Test
    void catchesPerObjectFailureAndMismatchedUuidWithoutServerMessage() throws Exception {
        try (var connection = open()) {
            reply(COLLECTION);
            reply("[{\"id\":\"" + ID + "\",\"result\":{\"status\":\"FAILED\",\"errors\":{\"error\":[{\"message\":\"secret\"}]}}}]");
            fails("UPSERT_FAILED", () -> provider.upsert(connection, "Books", ID, VECTOR, null));
            reply(COLLECTION);
            reply("{\"id\":\"secret\"}");
            fails("INVALID_RESPONSE", () -> provider.insert(connection, "Books", ID, VECTOR, null));
            reply(COLLECTION);
            fails("INVALID_VECTOR", () -> provider.insert(connection, "Books", ID, new float[]{1}, null));
        }
    }

    @Test
    void searchesWithNativeDistanceAndTypedProperties() throws Exception {
        try (var connection = open()) {
            reply(COLLECTION);
            reply("""
                    {"results":[{"id":"%s","metadata":{"distance":0.25},"properties":{"year":2026}}]}
                    """.formatted(ID));
            var results = provider.search(connection, "Books", VECTOR, 5);
            request("GET", BASE + "/Books");
            var query = request("POST", "/v1/search/Books/near-vector");
            assertEquals(2, query.at("/vector/1").asInt());
            assertEquals(5, query.path("limit").asInt());
            assertEquals("distance", query.at("/returnMetadata/0").asText());
            assertEquals(1, results.totalCount());
            var first = results.matches().getFirst();
            assertEquals(ID, first.id());
            assertEquals(0.25, first.score());
            assertEquals(2026, first.metadata().get("year"));
            reply(COLLECTION);
            reply("{\"results\":[{\"id\":\"" + ID + "\"}]}");
            fails("INVALID_RESPONSE", () -> provider.search(connection, "Books", VECTOR, 1));
        }
    }

    @Test
    void rejectsUnsupportedOrUnsafeInputBeforeWriting() throws Exception {
        try (var connection = open()) {
            fails("UNSUPPORTED_METRIC", () -> provider.createCollection(connection, "Books", 2, JACCARD));
            fails("UNSUPPORTED", () -> provider.search(connection, "Books", VECTOR, 1, "{\"x\":1}"));
            fails("UNSUPPORTED", () -> provider.dropIndex(connection, "Books"));
            fails("INVALID_NAME", () -> provider.dropCollection(connection, "Books/../other"));
            fails("INVALID_NAME", () -> provider.createCollection(connection, "books", 1, L2));
            fails("INVALID_ID", () -> provider.delete(connection, "Books", "1-1-1-1-1"));
            fails("INVALID_ID", () -> provider.insertBatch(connection, "Books", List.of(ID, "../../secret"),
                    List.of(VECTOR, VECTOR), null));
            fails("INVALID_BATCH", () -> provider.delete(connection, "Books", List.of()));
            fails("INVALID_VECTOR", () -> provider.insert(connection, "Books", ID, new float[]{Float.NaN}, null));
            fails("INVALID_LIMIT", () -> provider.search(connection, "Books", VECTOR, 0));
            assertTrue(requests.isEmpty());
        }
    }
}
