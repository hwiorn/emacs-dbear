package org.dbear.influxdb;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentLinkedQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class InfluxDbProviderTest {
    private static final String TIME = "2025-01-01T00:00:00.123456789Z";
    private static final String NEXT = "2025-01-01T00:00:00.123456790Z";
    private static final String KEY = "{\"id\":\"west\",\"timestamp\":\"" + TIME + "\"}";
    private static final String POINT = "{\"id\":\"west\",\"timestamp\":\"" + TIME + "\",\"value\":1.5}";
    private static final String HEADER = "#datatype,string,long,string,dateTime:RFC3339,double\r\n"
        + "#group,false,false,false,false,false\r\n#default,_result,,,,\r\n"
        + ",result,table,dbear_id,_time,value\r\n";
    private static final String ROW = ",,0,west," + TIME + ",1.5\r\n";
    private static final String BUCKETS = "{\"buckets\":[{\"name\":\"test\"}]}";
    private static final Map<String, String> SETTINGS = Map.of("database", "test");
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Request(String method, String uri, String auth, String type, String body) {}
    private record Response(int status, String body) {}
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Response> responses = new ConcurrentLinkedQueue<>();
    private DocumentProvider provider;
    private HttpServer server;
    private String url;

    @BeforeEach
    void start() throws Exception {
        provider = ServiceLoader.load(NoSqlDriverProvider.class).stream()
            .map(ServiceLoader.Provider::get)
            .filter(driver -> driver.getDriverId().equals("influxdb2"))
            .map(DocumentProvider.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("InfluxDB 2 document provider not registered"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    headers.getFirst("Authorization"), headers.getFirst("Content-Type"),
                    new String(exchange.getRequestBody().readAllBytes(), UTF_8)));
                var response = responses.poll();
                if (response == null) response = new Response(500, "Unexpected request");
                if (response.status == 307) exchange.getResponseHeaders().add("Location", url + "/redirect");
                exchange.getResponseHeaders().add("Content-Type",
                    exchange.getRequestURI().getPath().endsWith("query") ? "text/csv" : "application/json");
                var bytes = response.body.getBytes(UTF_8);
                exchange.sendResponseHeaders(response.status, response.status == 204 ? -1 : bytes.length);
                if (bytes.length > 0) exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    private void ok(String body) {
        responses.add(new Response(200, body));
    }

    private Request take(String endpoint) {
        Request request = requests.remove();
        assertEquals(endpoint, request.uri);
        assertEquals("Token test-token", request.auth);
        return request;
    }

    private String query() {
        var request = take("/api/v2/query?org=lab");
        assertEquals("POST", request.method);
        assertEquals("application/vnd.flux", request.type);
        return request.body;
    }

    private NoSqlConnection connect() throws Exception {
        ok(BUCKETS);
        var conn = provider.connect(url + "/", "lab", "test-token", SETTINGS);
        assertEquals("GET", take("/api/v2/buckets?org=lab&name=test").method);
        return conn;
    }

    @Test
    void discoversAuthenticatedBucketAndManagedMeasurements() throws Exception {
        assertEquals(NoSqlCategory.DOCUMENT, provider.getCategory());
        assertEquals("http://localhost:8086", provider.buildUrl(Map.of()));
        assertTrue(provider.getMavenArtifacts().isEmpty());
        var conn = connect();
        try (conn) {
            assertEquals("influxdb2", conn.getDriverId());
            assertTrue(conn.isConnected());
            assertEquals(List.of("test"), provider.listDatabases(conn));
            ok(",result,table,_measurement\r\n,,0,cpu\r\n");
            assertEquals(List.of(CollectionInfo.of("cpu", "measurement")),
                provider.listCollections(conn, "test"));
            String flux = query();
            assertTrue(flux.contains("from(bucket: \"test\")"));
            assertTrue(flux.contains("dbear") && flux.contains("_measurement"));
            assertThrows(NoSqlException.class, () -> provider.listCollections(conn, "other"));
        }
        assertFalse(conn.isConnected());
        assertThrows(NoSqlException.class, conn::ping);
        assertThrows(NoSqlException.class, () -> provider.listDatabases(conn));
        assertTrue(requests.isEmpty());
    }

    @Test
    void roundTripsNanosecondKeyAndScopesEveryMutation() throws Exception {
        try (var conn = connect()) {
            ok("");
            responses.add(new Response(204, ""));
            var inserted = provider.insertOne(conn, "test", "cpu", POINT);
            assertEquals(List.of("west@" + TIME), inserted.insertedIds());
            String flux = query();
            assertTrue(flux.contains("range(start: " + TIME + ", stop: " + NEXT + ")"));
            assertTrue(flux.contains("r._measurement == \"cpu\""));
            assertTrue(flux.contains("r.dbear_id == \"west\""));
            assertTrue(flux.contains("pivot("));
            String write = "/api/v2/write?org=lab&bucket=test&precision=ns";
            var create = take(write);
            assertEquals("POST", create.method);
            assertTrue(create.type.startsWith("text/plain"));
            assertEquals("cpu,dbear=point,dbear_id=west value=1.5 1735689600123456789", create.body);

            ok(HEADER + ROW);
            var read = provider.findById(conn, "test", "cpu", inserted.insertedIds().getFirst());
            assertEquals(JSON.readTree(POINT), JSON.readTree(read.json()));
            query();
            ok(HEADER + ROW);
            responses.add(new Response(204, ""));
            assertEquals(UpdateResult.of(1, 1), provider.updateOne(conn, "test", "cpu", KEY,
                "{\"$set\":{\"value\":2.5}}"));
            query();
            assertEquals(create.body.replace("1.5", "2.5"), take(write).body);
            ok(HEADER + ROW.replace("1.5", "2.5"));
            var edited = provider.find(conn, "test", "cpu", KEY, null, 0, 1);
            assertEquals(2.5, JSON.readTree(edited.documents().getFirst().json()).get("value").doubleValue());
            query();

            ok(HEADER + ROW);
            responses.add(new Response(204, ""));
            ok("");
            assertEquals(1, provider.deleteOne(conn, "test", "cpu", KEY).deletedCount());
            query();
            var deletion = take("/api/v2/delete?org=lab&bucket=test");
            assertEquals("POST", deletion.method);
            var payload = JSON.readTree(deletion.body);
            assertEquals(TIME, payload.path("start").asText());
            assertEquals(TIME, payload.path("stop").asText());
            query();
            assertEquals("_measurement=\"cpu\" AND dbear=\"point\" AND dbear_id=\"west\"",
                payload.path("predicate").asText());
            ok("\r\n");
            assertNull(provider.findById(conn, "test", "cpu", read.id()));
            query();
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void inclusiveDeletePreservesBothNeighborsOfTheSameSeries() throws Exception {
        try (var conn = connect()) {
            ok(HEADER + ROW);
            responses.add(new Response(204, ""));
            ok("");
            assertEquals(1, provider.deleteOne(conn, "test", "cpu", KEY).deletedCount());
            query();
            var payload = JSON.readTree(take("/api/v2/delete?org=lab&bucket=test").body);
            var start = Instant.parse(payload.path("start").asText());
            var stop = Instant.parse(payload.path("stop").asText());
            var target = Instant.parse(TIME);
            // InfluxDB OSS 2.7's TSM engine excludes both endpoints from the surviving series.
            var survivors = List.of(target.minusNanos(1), target, target.plusNanos(1)).stream()
                .filter(time -> time.isBefore(start) || time.isAfter(stop)).toList();
            assertEquals(List.of(target.minusNanos(1), target.plusNanos(1)), survivors);
            assertTrue(query().contains("range(start: " + TIME + ", stop: " + NEXT + ")"));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void refusesFalseDeleteSuccessAndNeverRetriesWithAWiderRange() throws Exception {
        try (var conn = connect()) {
            ok(HEADER + ROW);
            responses.add(new Response(204, ""));
            ok(HEADER + ROW);
            var error = assertThrows(NoSqlException.class, () -> provider.deleteOne(conn, "test", "cpu", KEY));
            assertEquals("DELETE_NOT_CONFIRMED", error.getErrorCode());
            query();
            take("/api/v2/delete?org=lab&bucket=test");
            query();
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void neverUpsertsMissingPointsOrReportsNoOpAsChange() throws Exception {
        try (var conn = connect()) {
            ok("");
            assertEquals(UpdateResult.of(0, 0), provider.updateOne(conn, "test", "cpu", KEY, "{\"value\":2}"));
            query();
            ok("");
            assertEquals(0, provider.deleteOne(conn, "test", "cpu", KEY).deletedCount());
            query();
            ok(HEADER + ROW);
            assertEquals(UpdateResult.of(1, 0), provider.updateOne(conn, "test", "cpu", KEY, "{\"value\":1.5}"));
            query();
            ok(HEADER + ROW);
            assertThrows(NoSqlException.class, () -> provider.insertOne(conn, "test", "cpu", POINT));
            query();
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void appliesGlobalPaginationWithLookahead() throws Exception {
        try (var conn = connect()) {
            ok(HEADER + ROW + ROW.replace("west", "z"));
            var result = provider.find(conn, "test", "cpu", "{}", "{}", 2, 1);
            assertTrue(result.hasMore());
            assertEquals(-1, result.totalCount());
            assertEquals(1, result.documents().size());
            String flux = query();
            assertTrue(flux.contains("group()"));
            assertTrue(flux.contains("sort(columns: [\"_time\", \"dbear_id\"])"));
            assertTrue(flux.contains("limit(n: 2, offset: 2)"));
            ok("");
            provider.find(conn, "test", "cpu", "{\"id\":\"west\"}", null, 0, 0);
            assertTrue(query().contains("r.dbear_id == \"west\""));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "test", "cpu", "", null, -1, 1));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "test", "cpu", "", null, 0, 1001));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "test", "cpu", "{}", "{\"id\":1}", 0, 1));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void refusesAmbiguousWritesAndUnsafeInputsBeforeSendingAnything() throws Exception {
        try (var conn = connect()) {
            for (var filter : List.of("{}", "{\"id\":\"west\"}", "{\"timestamp\":\"" + TIME + "\"}",
                    KEY + "{}", KEY.replace("west", "east,tag=x"), KEY.replace("west", "a\\nb"),
                    KEY.replace("west", "west\",\"id\":\"east"), KEY.replace(TIME, "not-a-time"),
                    KEY.replace(TIME, "2262-04-11T23:47:16.854775807Z"), POINT)) {
                assertThrows(NoSqlException.class, () -> provider.deleteOne(conn, "test", "cpu", filter));
                assertThrows(NoSqlException.class, () -> provider.updateOne(conn, "test", "cpu", filter, "{\"value\":1}"));
            }
            for (var document : List.of("{}", POINT.replace("1.5", "1e999"), POINT.replace("1.5", "true"),
                    POINT.replace("1.5", "\"42\""), POINT.replace("1.5", "null"), POINT.replace("1.5", "1,\"bad\":2"))) {
                assertThrows(NoSqlException.class, () -> provider.insertOne(conn, "test", "cpu", document));
            }
            for (var field : List.of("{}", "{\"id\":\"west\"}", "{\"$set\":{\"value\":2},\"ignored\":1}")) {
                assertThrows(NoSqlException.class, () -> provider.updateOne(conn, "test", "cpu", KEY, field));
            }
            assertThrows(NoSqlException.class, () -> provider.insertOne(conn, "test", "cpu\nother", POINT));
            assertThrows(NoSqlException.class, () -> provider.deleteOne(conn, "other", "cpu", KEY));
            assertThrows(NoSqlException.class, () -> provider.find(conn, "test", "$" + "{x}", "{}", "", 0, 1));
            assertThrows(NoSqlException.class, () -> provider.insertMany(conn, "test", "cpu", List.of(POINT, POINT)));
            assertThrows(NoSqlException.class, () -> provider.updateMany(conn, "test", "cpu", KEY, "{\"value\":2}"));
            assertThrows(NoSqlException.class, () -> provider.deleteMany(conn, "test", "cpu", KEY));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void rejectsAmbiguousMalformedAndUnboundedRepliesBeforeMutation() throws Exception {
        try (var conn = connect()) {
            for (var body : List.of("error,reference\r\n,secret,0\r\n", HEADER + ROW + ROW,
                    HEADER + ROW.replace("west", "east"), HEADER + ROW.replace(TIME, NEXT),
                    HEADER + ROW.replace("1.5", "NaN"), HEADER + ROW + ",error,reference\r\n,,secret,0\r\n",
                    HEADER.replace(",value", ",extra,value") + ROW.replace(",1.5", ",other,1.5"),
                    "x".repeat(1_100_000))) {
                ok(body);
                assertThrows(NoSqlException.class, () -> provider.deleteOne(conn, "test", "cpu", KEY));
                query();
                assertTrue(requests.isEmpty());
            }
        }
    }

    @Test
    void rejectsAmbiguousTimesBeforeReadingAndMismatchedFieldTypesBeforeDeleting() throws Exception {
        try (var conn = connect()) {
            var badTime = KEY.replace(TIME, "2025-01-01T24:00:00Z");
            var error = assertThrows(NoSqlException.class, () -> provider.deleteOne(conn, "test", "cpu", badTime));
            assertEquals("INVALID_ARGUMENT", error.getErrorCode());
            assertTrue(requests.isEmpty());
            for (var body : List.of(HEADER.replace(",double", ",string") + ROW, HEADER + ROW.replace("1.5", "1.5d"))) {
                ok(body);
                var rejected = assertThrows(NoSqlException.class, () -> provider.deleteOne(conn, "test", "cpu", KEY));
                assertEquals("PROTOCOL_ERROR", rejected.getErrorCode());
                query();
                assertTrue(requests.isEmpty());
            }
        }
    }

    @Test
    void rejectsUnacknowledgedMutationsWithoutEchoingServerData() throws Exception {
        try (var conn = connect()) {
            ok("");
            responses.add(new Response(200, "test-token"));
            var error = assertThrows(NoSqlException.class, () -> provider.insertOne(conn, "test", "cpu", POINT));
            assertEquals("HTTP_ERROR", error.getErrorCode());
            assertFalse(error.toString().contains("test-token"));
            query();
            take("/api/v2/write?org=lab&bucket=test&precision=ns");
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void protectsTokenAndRefusesInvalidScopesAndRedirects() throws Exception {
        for (var bad : List.of(url + "/path", url + "?x=test-token", url + "#test-token", "ftp://localhost",
                "http://test-token@localhost", "http://localhost:99999")) {
            var error = assertThrows(NoSqlException.class, () -> provider.connect(bad, "lab", "test-token", SETTINGS));
            assertFalse(error.toString().contains("test-token"));
        }
        assertThrows(NoSqlException.class, () -> provider.connect(url, "lab", "", SETTINGS));
        assertThrows(NoSqlException.class, () -> provider.connect(url, "lab", "bad\ntoken", SETTINGS));
        assertThrows(NoSqlException.class, () -> provider.connect(url, null, "test-token", SETTINGS));
        assertThrows(NoSqlException.class, () -> provider.connect(url, "lab", "test-token", Map.of()));
        assertTrue(requests.isEmpty());
        for (int status : List.of(307, 401, 403, 500, 200)) {
            responses.add(new Response(status, "{\"buckets\":[{\"name\":\"test-token\"}]}"));
            var error = assertThrows(NoSqlException.class, () -> provider.connect(url, null, "test-token",
                Map.of("org", "lab", "database", "test")));
            assertFalse(error.toString().contains("test-token"));
            if (status == 401 || status == 403) assertEquals("AUTH_FAILED", error.getErrorCode());
            take("/api/v2/buckets?org=lab&name=test");
            assertTrue(requests.isEmpty());
        }
    }
}
