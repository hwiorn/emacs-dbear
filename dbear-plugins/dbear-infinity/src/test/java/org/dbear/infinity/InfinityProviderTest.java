package org.dbear.infinity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.dbear.plugin.api.nosql.VectorProvider.MetricType;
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

class InfinityProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String OK = "{\"error_code\":0}";
    private static final String SCHEMA = """
        {"error_code":0,"columns":[
          {"column_name":"dbear_id","column_type":"Varchar"},
          {"column_name":"dbear_meta","column_type":"Varchar"},
          {"column_name":"dbear_cosine","column_type":"Embedding(float,2)"}]}
        """;
    private static final String TABLE = "/databases/default_db/tables/items";
    private static final float[] X = {1f, 0f};
    private static final float[] Y = {0f, 1f};
    private static final Map<String, Object> META = Map.of("lang", "한국어");

    private record Request(String path, JsonNode body) {}
    private record Response(int status, String body) {}
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Response> responses = new ConcurrentLinkedQueue<>();
    private String url;
    private VectorProvider db;
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        db = ServiceLoader.load(NoSqlDriverProvider.class).stream()
            .map(ServiceLoader.Provider::get)
            .filter(driver -> driver.getDriverId().equals("infinity"))
            .map(VectorProvider.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("Missing Infinity VectorProvider"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestMethod() + " " + exchange.getRequestURI(),
                    JSON.readTree(exchange.getRequestBody())));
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

    private void give(String... bodies) {
        for (String body : bodies) responses.add(new Response(200, body));
    }

    private String row(float[] vector) throws Exception {
        var body = JSON.createObjectNode().put("error_code", 0);
        var cells = body.putArray("output").addArray();
        cells.addObject().put("dbear_id", "doc-1");
        cells.addObject().put("dbear_meta", JSON.writeValueAsString(META));
        cells.addObject().put("dbear_cosine", JSON.writeValueAsString(vector));
        cells.addObject().put("SIMILARITY()", 0.75);
        return body.toString();
    }

    private NoSqlConnection connect() throws Exception {
        give("{\"error_code\":0,\"database_name\":\"default_db\"}");
        var c = db.connect(url, null, null, null);
        assertEquals("GET /databases/default_db", requests.remove().path);
        return c;
    }

    @Test
    void scopedCatalogIgnoresForeignSchemasAndReadsCounts() throws Exception {
        assertEquals("http://localhost:23820", db.buildUrl(Map.of()));
        give("{\"error_code\":0,\"database_name\":\"demo\"}",
            "{\"error_code\":0,\"table_names\":[\"other\",\"items\"]}",
            "{\"error_code\":0,\"columns\":[{\"column_name\":\"x\",\"column_type\":\"Integer\"}]}",
            SCHEMA, "{\"error_code\":0,\"row_count\":\"7\"}");
        try (var c = db.connect(url + "/", null, null, Map.of("database", "demo"))) {
            var list = db.listCollections(c);
            assertEquals(1, list.size());
            var info = list.getFirst();
            assertEquals("items", info.name());
            assertEquals(2, info.dimension());
            assertEquals("COSINE", info.metricType());
            assertEquals(7, info.vectorCount());
            assertTrue(requests.stream().allMatch(request -> request.path.startsWith("GET /databases/demo")));
        }
    }

    @Test
    void acceptsNativeColumnKeysAndObjectRows() throws Exception {
        String nativeColumns = """
            {"error_code":0,"columns":[
              {"name":"dbear_id","type":"Varchar"},
              {"name":"dbear_meta","type":"Varchar"},
              {"name":"dbear_cosine","type":"Embedding(float,4)"}]}
            """;
        try (var c = connect()) {
            give(OK, nativeColumns);
            db.createCollection(c, "items", 4, MetricType.COSINE);
            give("{\"error_code\":0,\"tables\":[\"items\"]}", nativeColumns,
                "{\"error_code\":0,\"row_count\":2,\"table_name\":\"items\"}");
            var table = db.listCollections(c).getFirst();
            assertEquals(4, table.dimension());
            assertEquals(2, table.vectorCount());
            give(nativeColumns, """
                {"error_code":0,"output":[{"dbear_id":"a","dbear_meta":{"x":1},
                  "dbear_cosine":[1,0,0,0],"_similarity":0.9}]}
                """);
            var hit = db.search(c, "items", new float[]{1, 0, 0, 0}, 1).matches().getFirst();
            assertEquals("a", hit.id());
            assertEquals(0.9, hit.score());
            assertEquals(Map.of("x", 1), hit.metadata());
        }
    }

    @Test
    void rejectsConflictingAliasesAndWrongSchemasBeforeDrop() throws Exception {
        try (var c = connect()) {
            for (String schema : List.of(
                    SCHEMA.replace("\"column_name\":\"dbear_id\"", "\"name\":\"other\",\"column_name\":\"dbear_id\""),
                    SCHEMA.replace("\"column_type\":\"Embedding", "\"type\":\"Integer\",\"column_type\":\"Embedding"),
                    SCHEMA.replace("dbear_cosine", "foreign_vector").replace("column_", ""))) {
                give(schema);
                assertThrows(NoSqlException.class, () -> db.dropCollection(c, "items"));
                assertEquals("GET " + TABLE + "/columns", requests.remove().path);
                assertTrue(requests.isEmpty());
            }
            give("{\"error_code\":0,\"tables\":[\"items\"],\"table_names\":[]}");
            assertThrows(NoSqlException.class, () -> db.listCollections(c));
        }
    }

    @Test
    void createsAndDropsOnlyVerifiedManagedTables() throws Exception {
        try (var c = connect()) {
            give(OK, SCHEMA);
            db.createCollection(c, "items", 2, MetricType.COSINE);
            var create = requests.remove();
            assertEquals("POST " + TABLE, create.path);
            assertEquals("error", create.body.path("create_option").asText());
            assertEquals("vector,2,float", create.body.at("/fields/2/type").asText());
            assertEquals("GET " + TABLE + "/columns", requests.remove().path);
            give(SCHEMA, OK, OK);
            db.dropCollection(c, "items");
            requests.remove();
            var drop = requests.remove();
            assertEquals("DELETE " + TABLE, drop.path);
            assertEquals("error", drop.body.path("drop_option").asText());
            assertEquals("GET /databases/default_db/tables", requests.remove().path);
            give("{\"error_code\":0,\"columns\":[{\"column_name\":\"foreign\"}]}");
            assertThrows(NoSqlException.class, () -> db.dropCollection(c, "other"));
            assertTrue(requests.stream().noneMatch(r -> r.path.startsWith("DELETE")));
        }
    }

    @Test
    void insertAndScopedNativeUpdateAreReadBack() throws Exception {
        try (var c = connect()) {
            give(SCHEMA, OK, OK, row(X));
            db.insert(c, "items", "doc-1", X, META);
            requests.remove();
            assertEquals("GET " + TABLE + "/docs", requests.remove().path);
            var insert = requests.remove();
            assertEquals("POST " + TABLE + "/docs", insert.path);
            assertEquals("doc-1", insert.body.at("/0/dbear_id").asText());
            assertEquals("GET " + TABLE + "/docs", requests.remove().path);
            give(SCHEMA, row(X), OK, row(Y));
            db.upsert(c, "items", "doc-1", Y, META);
            requests.remove();
            requests.remove();
            var edit = requests.remove();
            assertEquals("PUT " + TABLE + "/docs", edit.path);
            assertEquals(List.of("update", "filter"),
                edit.body.properties().stream().map(Map.Entry::getKey).toList());
            assertEquals("dbear_id = 'doc-1'", edit.body.path("filter").asText());
            assertEquals(1.0, edit.body.at("/update/dbear_cosine/1").asDouble());
            assertEquals("GET " + TABLE + "/docs", requests.remove().path);
        }
    }

    @Test
    void failedReadbackAndDuplicateIdsDoNotReportSuccess() throws Exception {
        try (var c = connect()) {
            give(SCHEMA, row(X), OK, row(X));
            assertThrows(NoSqlException.class, () -> db.upsert(c, "items", "doc-1", Y, META));
            requests.clear();
            give(SCHEMA, row(X));
            assertThrows(NoSqlException.class, () -> db.insert(c, "items", "doc-1", Y, META));
            give(SCHEMA, OK);
            assertThrows(NoSqlException.class, () -> db.upsert(c, "items", "doc-1", Y, META));
            assertTrue(requests.stream().allMatch(r -> r.path.startsWith("GET ")));
        }
    }

    @Test
    void searchHandlesNativeCellArraysAndMetricScore() throws Exception {
        try (var c = connect()) {
            give(SCHEMA, row(X));
            var result = db.search(c, "items", X, 3);
            var match = result.matches().getFirst();
            assertEquals("doc-1", match.id());
            assertEquals(META, match.metadata());
            assertArrayEquals(X, match.vector());
            assertEquals(0.75, match.score());
            requests.remove();
            var query = requests.remove();
            assertEquals("GET " + TABLE + "/docs", query.path);
            assertEquals("dense", query.body.at("/search/0/match_method").asText());
            assertEquals("cosine", query.body.at("/search/0/metric_type").asText());
            assertEquals(3, query.body.at("/search/0/topn").asInt());
            give(SCHEMA, OK);
            assertTrue(db.search(c, "items", X, 1).matches().isEmpty());
        }
    }

    @Test
    void requiresDeleteCountAndChecksAbsence() throws Exception {
        try (var c = connect()) {
            give(SCHEMA, row(X), "{\"error_code\":0,\"deleted_rows\":1}", OK);
            db.delete(c, "items", "doc-1");
            requests.remove();
            requests.remove();
            var delete = requests.remove();
            assertEquals("DELETE " + TABLE + "/docs", delete.path);
            assertEquals("dbear_id = 'doc-1'", delete.body.path("filter").asText());
            assertEquals("GET " + TABLE + "/docs", requests.remove().path);
            give(SCHEMA, row(X), "{\"error_code\":0,\"deleted_rows\":0}");
            assertThrows(NoSqlException.class, () -> db.delete(c, "items", "doc-1"));
        }
    }

    @Test
    void validatesScopeDimensionsIdsAndUnsupportedFeatures() throws Exception {
        try (var c = connect()) {
            assertThrows(NoSqlException.class, () -> db.createCollection(c, "../x", 2, MetricType.L2));
            assertThrows(NoSqlException.class, () -> db.createCollection(c, "x", 0, MetricType.L2));
            assertThrows(NoSqlException.class, () -> db.createCollection(c, "x", 2, MetricType.HAMMING));
            assertThrows(NoSqlException.class, () -> db.delete(c, "items", "x' OR true"));
            assertThrows(NoSqlException.class, () -> db.delete(c, "items", List.of()));
            assertThrows(NoSqlException.class, () -> db.insertBatch(c, "items", List.of("a", "a"),
                List.of(X, Y), List.of(META, META)));
            assertThrows(NoSqlException.class, () -> db.search(c, "items", X, 0));
            assertThrows(NoSqlException.class, () -> db.search(c, "items", X, 1, "{\"where\":true}"));
            assertThrows(NoSqlException.class, () -> db.search(c, "items", new float[]{Float.NaN}, 1));
            assertTrue(requests.isEmpty());
            give(SCHEMA);
            assertThrows(NoSqlException.class, () -> db.insert(c, "items", "a", new float[]{1}, META));
            assertEquals(1, requests.size());
        }
    }

    @Test
    void refusesInvalidEndpointsAndSanitizesEveryFailure() throws Exception {
        for (var bad : List.of("file:///x", url + "/db", url + "?token=secret", "http://a:secret@host")) {
            var error = assertThrows(NoSqlException.class, () -> db.connect(bad, null, null, null));
            assertFalse(error.getMessage().contains("secret"));
        }
        assertThrows(NoSqlException.class, () -> db.connect(url, null, null, Map.of("database", "../x")));
        assertTrue(requests.isEmpty());
        for (var failure : List.of(new Response(307, "secret"), new Response(500, "secret"),
                new Response(200, "{\"error_code\":3021,\"error_msg\":\"secret\"}"),
                new Response(200, "{}"), new Response(200, "secret"))) {
            responses.add(failure);
            var error = assertThrows(NoSqlException.class, () -> db.connect(url, null, null, null));
            assertFalse(error.getMessage().contains("secret"));
            assertEquals(1, requests.size());
            requests.clear();
        }
        var c = connect();
        c.close();
        assertFalse(c.isConnected());
        assertThrows(NoSqlException.class, c::ping);
    }
}
