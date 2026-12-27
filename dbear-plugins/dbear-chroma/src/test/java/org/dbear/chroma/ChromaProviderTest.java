package org.dbear.chroma;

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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.dbear.plugin.api.nosql.VectorProvider.MetricType.*;
import static org.junit.jupiter.api.Assertions.*;

class ChromaProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/api/v2/tenants/default_tenant/databases/default_database/collections";
    private static final String ID = "9cd9f7f6-a6cf-4aff-bb24-d7ed23912d78";
    private static final String COLLECTION = """
            {"id":"%s","name":"books","dimension":2,"configuration_json":{"hnsw":{"space":"cosine"}}}
            """.formatted(ID);
    private static final String HEARTBEAT = "{\"nanosecond heartbeat\":123}";
    private static final float[] VECTOR = {1, 2};

    private record Request(String method, String path, JsonNode body, String token, String authorization) {}
    private record Response(int status, String body) {}
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Response> responses = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private String url;
    private VectorProvider provider;

    @BeforeEach
    void start() throws Exception {
        provider = new ChromaProvider();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    JSON.readTree(exchange.getRequestBody()), exchange.getRequestHeaders().getFirst("x-chroma-token"),
                    exchange.getRequestHeaders().getFirst("Authorization")));
            Response reply = responses.poll();
            if (reply == null) reply = new Response(500, "Unexpected HTTP request");
            if (reply.status == 0) return; // No response, to exercise the request timeout.
            try (exchange) {
                if (reply.status == 302) exchange.getResponseHeaders().set("Location", url + "/elsewhere");
                byte[] bytes = reply.body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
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

    private void reply(String body) {
        responses.add(new Response(200, body));
    }

    private JsonNode request(String method, String path) {
        Request actual = requests.remove();
        assertEquals(method, actual.method);
        assertEquals(path, actual.path);
        assertNull(actual.token);
        assertNull(actual.authorization);
        return actual.body;
    }

    private NoSqlConnection open() throws NoSqlException {
        reply(HEARTBEAT);
        reply("[]");
        var connection = provider.connect(url, null, null, null);
        request("GET", "/api/v2/heartbeat");
        request("GET", BASE + "?limit=1");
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
        assertEquals("chroma", provider.getDriverId());
        assertEquals(NoSqlCategory.VECTOR, provider.getCategory());
        assertEquals("http://localhost:8000", provider.buildUrl(Map.of()));
        assertTrue(provider.getMavenArtifacts().isEmpty());
        reply(HEARTBEAT);
        reply("[]");
        var connection = provider.connect(url + "/", "", "", Map.of("tenant", "team", "database", "books db"));
        try (connection) {
            assertTrue(connection.isConnected());
            request("GET", "/api/v2/heartbeat");
            request("GET", "/api/v2/tenants/team/databases/books%20db/collections?limit=1");
            reply(HEARTBEAT);
            connection.ping();
            request("GET", "/api/v2/heartbeat");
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
        fails("INVALID_CONFIG", () -> provider.connect(url, null, null, Map.of("tenant", "../x")));
        fails("INVALID_CONFIG", () -> provider.connect(url, null, null, Map.of("timeoutMs", "0")));
        assertTrue(requests.isEmpty());
    }

    @Test
    void rejectsIncompleteBasicCredentialsAndInsecureAuthenticationBeforeNetwork() {
        fails("TLS_REQUIRED", () -> provider.connect(url, "agent", "secret", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, "agent", null, null));
        fails("INVALID_CONFIG", () -> provider.connect(url, "agent", "", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, "bad:agent", "secret", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, "bad\nagent", "secret", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, "agent", "bad\rsecret", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, " ", "secret", null));
        assertTrue(requests.isEmpty());
    }

    @Test
    void reportsScopedErrorsWithoutLeakingBodiesOrFollowingRedirects() {
        reply(HEARTBEAT);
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
        server.createContext("/api/v2/heartbeat", exchange -> {
            exchange.sendResponseHeaders(200, 128);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            // Keep the response incomplete until the request cancels and the fixture stops.
        });
        fails("TIMEOUT", () -> provider.connect(url, null, null, Map.of("timeoutMs", "250")));
    }

    @Test
    void createsListsCountsAndDropsByName() throws Exception {
        try (var connection = open()) {
            reply(COLLECTION);
            provider.createCollection(connection, "books", 2, INNER_PRODUCT);
            JsonNode create = request("POST", BASE);
            assertEquals("books", create.path("name").asText());
            assertEquals("ip", create.at("/configuration/hnsw/space").asText());
            assertEquals(2, create.at("/metadata/dbear:dimension").asInt());
            reply("[" + COLLECTION + "]");
            var info = provider.listCollections(connection).getFirst();
            request("GET", BASE);
            assertEquals("COSINE", info.metricType());
            assertEquals("HNSW", info.indexType());
            assertEquals(2, info.dimension());
            assertEquals(-1, info.vectorCount());
            reply(COLLECTION);
            reply("123");
            assertEquals(123, provider.getCollectionInfo(connection, "books").vectorCount());
            request("GET", BASE + "/books");
            request("GET", BASE + "/" + ID + "/count");
            reply("{}");
            provider.dropCollection(connection, "books");
            request("DELETE", BASE + "/books");
            fails("UNSUPPORTED_METRIC", () -> provider.createCollection(connection, "bad", 2, HAMMING));
            fails("UNSUPPORTED", () -> provider.dropIndex(connection, "books"));
            fails("INVALID_NAME", () -> provider.dropCollection(connection, ".."));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void writesParallelArraysPreservesMetadataAndDeletesByUuid() throws Exception {
        try (var connection = open()) {
            reply(COLLECTION);
            responses.add(new Response(201, "{}"));
            provider.insertBatch(connection, "books", List.of("id-1", "id-2"), List.of(VECTOR, VECTOR),
                    Arrays.asList(Map.of("year", 2026, "flag", true), null));
            request("GET", BASE + "/books");
            var add = request("POST", BASE + "/" + ID + "/add");
            assertEquals(JSON.readTree("[\"id-1\",\"id-2\"]"), add.get("ids"));
            assertEquals(2, add.at("/embeddings/1/1").asInt());
            assertTrue(add.at("/metadatas/0/flag").booleanValue());
            assertTrue(add.at("/metadatas/1").isNull());
            reply(COLLECTION);
            reply("{}");
            provider.upsert(connection, "books", "id-1", VECTOR, null);
            request("GET", BASE + "/books");
            assertFalse(request("POST", BASE + "/" + ID + "/upsert").has("metadatas"));
            reply(COLLECTION);
            reply("{}");
            provider.delete(connection, "books", "id-1");
            request("GET", BASE + "/books");
            assertEquals("id-1", request("POST", BASE + "/" + ID + "/delete").at("/ids/0").textValue());
        }
    }

    @Test
    void decodesOneQueryBatchAsRawDistancesAndTypedMetadata() throws Exception {
        try (var connection = open()) {
            reply(COLLECTION);
            reply("""
                    {"ids":[["a","b"]],"distances":[[0.125,0.75]],"metadatas":[[{"year":2026},null]]}
                    """);
            var result = provider.search(connection, "books", VECTOR, 2, "{\"year\":{\"$gte\":2025}}");
            request("GET", BASE + "/books");
            var query = request("POST", BASE + "/" + ID + "/query");
            assertEquals(2, query.at("/query_embeddings/0/1").asInt());
            assertEquals(2, query.path("n_results").asInt());
            assertEquals(2025, query.at("/where/year/$gte").asInt());
            assertEquals(JSON.readTree("[\"distances\",\"metadatas\"]"), query.get("include"));
            assertEquals(2, result.totalCount());
            assertEquals("a", result.matches().getFirst().id());
            assertEquals(0.125, result.matches().getFirst().score());
            assertEquals(2026, result.matches().getFirst().metadata().get("year"));
            assertNull(result.matches().getLast().metadata());
        }
    }

    @Test
    void validatesInputsBeforeMutatingAndRejectsInconsistentReplies() throws Exception {
        try (var connection = open()) {
            fails("INVALID_BATCH", () -> provider.delete(connection, "books", List.of()));
            fails("INVALID_BATCH", () -> provider.insertBatch(connection, "books",
                    List.of("one", "two"), List.of(VECTOR), null));
            fails("INVALID_VECTOR", () -> provider.insert(connection, "books", "id", new float[]{Float.NaN}, null));
            fails("INVALID_FILTER", () -> provider.search(connection, "books", VECTOR, 1, "[]"));
            fails("INVALID_FILTER", () -> provider.search(connection, "books", VECTOR, 1, "{\"a\":2} secret"));
            fails("INVALID_LIMIT", () -> provider.search(connection, "books", VECTOR, 0));
            assertTrue(requests.isEmpty());
            reply("""
                    {"id":"%s","name":"books","dimension":null,"metadata":{"dbear:dimension":3}}
                    """.formatted(ID));
            fails("INVALID_VECTOR", () -> provider.insert(connection, "books", "a", VECTOR, null));
            request("GET", BASE + "/books");
            assertTrue(requests.isEmpty());
            reply(COLLECTION);
            reply("{\"ids\":[[\"a\"]],\"distances\":[[]]}");
            fails("INVALID_RESPONSE", () -> provider.search(connection, "books", VECTOR, 5));
            reply("not-json-secret");
            fails("INVALID_RESPONSE", () -> provider.listCollections(connection));
            responses.add(new Response(404, "{\"error\":\"secret\"}"));
            fails("NOT_FOUND", () -> provider.getCollectionInfo(connection, "missing"));
        }
    }
}
