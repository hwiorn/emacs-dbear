package org.dbear.duckdbhttp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.CollectionInfo;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.*;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class DuckDbHttpProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TABLE = "dbearprobe";
    private static final String TARGET = "\"memory\".\"main\".\"dbearprobe\"";
    private static final String ID = "{\"id\":\"a1\"}";
    private static final String ITEM = "{\"id\":\"a1\",\"title\":\"before\"}";
    private static final String PING = "{\"columns\":[\"dbearprobe\"],\"rows\":[[42]]}";
    private static final String SCHEMA = "{\"columns\":[\"database_name\",\"table_name\"],\"rows\":[[\"memory\",\"dbearprobe\"]]}";
    private static final String EMPTY = "{\"columns\":[\"id\",\"title\"],\"rows\":[]}";
    private static final String FOUND = "{\"columns\":[\"id\",\"title\"],\"rows\":[[\"a1\",\"before\"]]}";
    private static final String AFTER = FOUND.replace("before", "after");

    private record Request(String method, String path, String auth, JsonNode json) {}
    private record Reply(int status, String body) {}

    private static SSLContext original;
    private static SSLContext fixture;
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private DocumentProvider provider;
    private HttpsServer server;
    private String url;

    @BeforeAll
    static void trustOnlyFixtureCertificate(@TempDir Path temp) throws Exception {
        original = SSLContext.getDefault();
        var file = temp.resolve("localhost.p12");
        String pass = UUID.randomUUID().toString();
        var keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
            "-genkeypair", "-alias", "localhost", "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1",
            "-keyalg", "EC", "-validity", "1", "-storetype", "PKCS12", "-keystore", file.toString(),
            "-storepass", pass).start();
        if (!keytool.waitFor(20, TimeUnit.SECONDS)) {
            keytool.destroyForcibly();
            fail("Timed out generating the loopback HTTPS certificate");
        }
        assertEquals(0, keytool.exitValue());
        var store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(file)) {
            store.load(in, pass.toCharArray());
        }
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, pass.toCharArray());
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        fixture = SSLContext.getInstance("TLS");
        fixture.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        SSLContext.setDefault(fixture);
    }

    @AfterAll
    static void restoreTrust() {
        SSLContext.setDefault(original);
    }

    @BeforeEach
    void setup() throws Exception {
        provider = ServiceLoader.load(NoSqlDriverProvider.class).stream().map(ServiceLoader.Provider::get)
            .filter(p -> p.getDriverId().equals("duckdb-http")).map(DocumentProvider.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("Missing duckdb-http service registration"));
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(fixture));
        url = "https://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("Authorization"), JSON.readTree(exchange.getRequestBody())));
                var reply = replies.poll();
                if (reply == null) reply = new Reply(500, "unexpected request");
                if (reply.status == 307) exchange.getResponseHeaders().add("Location", url + "/redirect");
                byte[] bytes = reply.body.getBytes(UTF_8);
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

    private void ok(String... bodies) {
        for (var body : bodies) replies.add(new Reply(200, body));
    }

    private String next() {
        var req = requests.remove();
        assertEquals("POST", req.method());
        assertEquals("/query", req.path());
        assertEquals("Bearer private-value", req.auth());
        assertEquals(1, req.json.size());
        var sql = req.json.path("sql").textValue();
        assertNotNull(sql);
        assertFalse(sql.contains("private-value"));
        return sql;
    }

    private void metadata() {
        String query = next();
        for (String component : List.of("duckdb_tables()", "duckdb_constraints()", "duckdb_columns()",
                "current_database()", "NOT t.temporary", "PRIMARY KEY", "constraint_column_names = ['id']",
                "VARCHAR", "column_count = 2", "HAVING count(*) = 2", "t.table_name = 'dbearprobe'")) {
            assertTrue(query.contains(component), component);
        }
    }

    private NoSqlConnection connect() throws NoSqlException {
        ok(PING);
        var conn = provider.connect(url + "/", null, "private-value", Map.of("database", "main"));
        assertEquals("SELECT 42 AS dbearprobe", next());
        return conn;
    }

    private void error(String code, Executable action) {
        var e = assertThrows(NoSqlException.class, action);
        assertEquals(code, e.getErrorCode());
        assertFalse(e.getMessage().contains("private-value"));
        assertNull(e.getCause());
    }

    @Test
    void registeredDocumentProviderScopesExistingTables() throws Exception {
        assertEquals(443, provider.getDefaultPort());
        assertEquals("https://localhost:443", provider.buildUrl(Map.of()));
        assertEquals(NoSqlCategory.DOCUMENT, provider.getCategory());
        try (var conn = connect()) {
            assertEquals("duckdb-http", conn.getDriverId());
            assertEquals(List.of("main"), provider.listDatabases(conn));
            ok(SCHEMA);
            assertEquals(List.of(TABLE), provider.listCollections(conn, "main").stream().map(CollectionInfo::name).toList());
            assertTrue(next().contains("duckdb_constraints()"));
        }
    }

    @Test
    void roundTripRequiresBothReturningAndReadBack() throws Exception {
        try (var conn = connect()) {
            ok(SCHEMA, FOUND, FOUND);
            assertEquals(List.of("a1"), provider.insertOne(conn, "main", TABLE, ITEM).insertedIds());
            metadata();
            assertEquals("INSERT INTO " + TARGET + " (id, title) VALUES (decode(unhex('6131')), "
                + "decode(unhex('6265666f7265'))) RETURNING id, title", next());
            String check = "SELECT id, title FROM " + TARGET + " WHERE id = decode(unhex('6131')) LIMIT 2";
            assertEquals(check, next());

            ok(SCHEMA, FOUND);
            var page = provider.find(conn, "main", TABLE, ID, null, 0, 1);
            assertEquals(1, page.totalCount());
            assertEquals(JSON.readTree(ITEM), JSON.readTree(page.documents().getFirst().json()));
            metadata();
            assertTrue(next().endsWith(" WHERE id = decode(unhex('6131')) ORDER BY id LIMIT 2 OFFSET 0"));

            ok(SCHEMA, AFTER, AFTER);
            var update = provider.updateOne(conn, "main", TABLE, "{\"_id\":\"a1\"}", "{\"$set\":{\"title\":\"after\"}}");
            assertEquals(1, update.matchedCount());
            assertEquals(1, update.modifiedCount());
            metadata();
            assertEquals("UPDATE " + TARGET + " SET title = decode(unhex('6166746572')) "
                + "WHERE id = decode(unhex('6131')) RETURNING id, title", next());
            assertEquals(check, next());

            ok(SCHEMA, AFTER);
            assertEquals("after", JSON.readTree(provider.findById(conn, "main", TABLE, "a1").json()).get("title").textValue());
            metadata();
            assertTrue(next().contains(" WHERE id = decode(unhex('6131'))"));

            ok(SCHEMA, AFTER, EMPTY);
            assertEquals(1, provider.deleteOne(conn, "main", TABLE, ID).deletedCount());
            metadata();
            assertEquals("DELETE FROM " + TARGET + " WHERE id = decode(unhex('6131')) RETURNING id, title", next());
            assertEquals(check, next());
            ok(SCHEMA, EMPTY);
            assertNull(provider.findById(conn, "main", TABLE, "a1"));
        }
    }

    @Test
    void utf8BytesAreNeverInterpretedAsSql() throws Exception {
        try (var conn = connect()) {
            String title = "한글'; DELETE FROM demo; --";
            String patch = JSON.createObjectNode().put("title", title).toString();
            ok(SCHEMA, EMPTY);
            assertEquals(0, provider.updateOne(conn, "main", TABLE, ITEM, patch).matchedCount());
            metadata();
            String sql = next();
            assertFalse(sql.contains("DELETE"));
            assertFalse(sql.contains(";"));
            assertTrue(sql.contains("decode(unhex('" + HexFormat.of().formatHex(title.getBytes(UTF_8)) + "'))"));
            assertTrue(sql.contains("WHERE id = decode(unhex('6131')) AND title = decode(unhex('6265666f7265'))"));
            ok(SCHEMA, EMPTY);
            assertEquals(0, provider.deleteOne(conn, "main", TABLE, ID).deletedCount());
            metadata();
            assertTrue(next().startsWith("DELETE FROM "));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void lookaheadReportsMoreWithoutInventingCounts() throws Exception {
        try (var conn = connect()) {
            ok(SCHEMA, "{\"columns\":[\"id\",\"title\"],\"rows\":[[\"a1\",null],[\"a2\",\"two\"]]}");
            var result = provider.find(conn, "main", TABLE, "{}", "{}", 2, 1);
            assertEquals(1, result.documents().size());
            assertTrue(result.hasMore());
            assertEquals(-1, result.totalCount());
            assertTrue(JSON.readTree(result.documents().getFirst().json()).get("title").isNull());
            metadata();
            assertEquals("SELECT id, title FROM " + TARGET + " ORDER BY id LIMIT 2 OFFSET 2", next());
        }
    }

    @Test
    void rejectsUnsafeTargetInputAndBulkOperationsLocally() throws Exception {
        try (var conn = connect()) {
            for (String bad : List.of("a; DROP", "a.b", "*", "main.demo", "a,b", "x\"y", "x/y", "temp.x")) {
                error("INVALID_ARGUMENT", () -> provider.insertOne(conn, "main", bad, ITEM));
            }
            for (String bad : List.of("{}", "{\"title\":\"first\"}", "{\"id\":\"*\"}", "{\"id\":null}",
                    "{\"id\":\"a1\",\"_id\":\"a2\"}", "{\"id\":\"a1\",\"id\":\"a2\"}", ID + "{}",
                    "{\"id\":\"a1\",\"x\":1}", "{\"id\":{\"$gt\":1}}")) {
                error("INVALID_ARGUMENT", () -> provider.updateOne(conn, "main", TABLE, bad, "{\"title\":\"new\"}"));
                error("INVALID_ARGUMENT", () -> provider.deleteOne(conn, "main", TABLE, bad));
            }
            for (String bad : List.of("{}", "{\"title\":42}", "{\"$inc\":{\"title\":1}}", ITEM,
                    "{\"title\":\"\\u0000\"}", "{\"title\":\"\\ud800\"}", "{\"title\":\"line\\nreturn\"}")) {
                error("INVALID_ARGUMENT", () -> provider.updateOne(conn, "main", TABLE, ID, bad));
            }
            error("INVALID_ARGUMENT", () -> provider.insertOne(conn, "main", TABLE, ID));
            error("INVALID_ARGUMENT", () -> provider.find(conn, "main", TABLE, null, null, -1, 1));
            error("INVALID_ARGUMENT", () -> provider.find(conn, "main", TABLE, null, null, 0, Integer.MAX_VALUE));
            error("INVALID_ARGUMENT", () -> provider.listCollections(conn, "temp"));
            error("UNSUPPORTED", () -> provider.find(conn, "main", TABLE, "{}", "{\"id\":1}", 0, 1));
            error("UNSUPPORTED", () -> provider.insertMany(conn, "main", TABLE, List.of(ITEM)));
            error("UNSUPPORTED", () -> provider.updateMany(conn, "main", TABLE, ID, ITEM));
            error("UNSUPPORTED", () -> provider.deleteMany(conn, "main", TABLE, ID));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void rejectsUnknownOrMismatchedCatalogScope() throws Exception {
        try (var conn = connect()) {
            ok("{\"columns\":[\"database_name\",\"table_name\"],\"rows\":[]}");
            error("UNSUPPORTED", () -> provider.insertOne(conn, "main", TABLE, ITEM));
            metadata();
            for (String bad : List.of(SCHEMA.replace("memory", "x\\\";--"), SCHEMA.replace(TABLE, "demo"))) {
                ok(bad);
                error("PROTOCOL_ERROR", () -> provider.deleteOne(conn, "main", TABLE, ID));
                metadata();
            }
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void conflictsOrUncertainResultsAreNotRetried() throws Exception {
        try (var conn = connect()) {
            ok(SCHEMA);
            replies.add(new Reply(409, "private-value"));
            error("CONFLICT", () -> provider.insertOne(conn, "main", TABLE, ITEM));
            metadata();
            assertTrue(next().startsWith("INSERT INTO"));
            ok(SCHEMA, FOUND, EMPTY);
            error("READBACK_FAILED", () -> provider.insertOne(conn, "main", TABLE, ITEM));
            metadata();
            assertTrue(next().startsWith("INSERT INTO"));
            assertTrue(next().startsWith("SELECT id, title"));
            ok(SCHEMA, FOUND, FOUND);
            error("READBACK_FAILED", () -> provider.deleteOne(conn, "main", TABLE, ID));
            metadata();
            assertTrue(next().startsWith("DELETE FROM"));
            assertTrue(next().startsWith("SELECT id, title"));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void malformedResultsCannotMasqueradeAsWritesOrReads() throws Exception {
        try (var conn = connect()) {
            for (String body : List.of(EMPTY, "{}", FOUND.replace("a1", "a2"), AFTER,
                    "{\"columns\":[\"Count\"],\"rows\":[[1]]}", "not-json")) {
                ok(SCHEMA, body);
                error("PROTOCOL_ERROR", () -> provider.insertOne(conn, "main", TABLE, ITEM));
            }
            for (String body : List.of(FOUND.replace("a1", "a2"), FOUND.replace("title", "not_title"),
                    FOUND.replace("\"before\"", "1"), "{\"columns\":[\"id\",\"title\"]}")) {
                ok(SCHEMA, body);
                error("PROTOCOL_ERROR", () -> provider.findById(conn, "main", TABLE, "a1"));
            }
        }
    }

    @Test
    void httpsCredentialsAndRedirectsAreStrict() throws Exception {
        for (String bad : List.of("https://user:private-value@localhost", "http://localhost", url + "/query",
                url + "?private-value", url + "#fragment", "file:///private-value", "https://localhost:65536")) {
            error("INVALID_ARGUMENT", () -> provider.connect(bad, null, "private-value", null));
        }
        for (String bad : Arrays.asList(null, "", " ", "x y", "x\r\ny")) {
            error("INVALID_ARGUMENT", () -> provider.connect(url, null, bad, null));
        }
        error("INVALID_ARGUMENT", () -> provider.connect(url, null, "private-value", Map.of("database", "temp")));
        assertTrue(requests.isEmpty());
        replies.add(new Reply(307, "private-value"));
        error("HTTP_ERROR", () -> provider.connect(url, null, "private-value", null));
        replies.add(new Reply(401, "private-value"));
        error("AUTH_FAILED", () -> provider.connect(url, null, "private-value", null));
        ok("{\"error\":\"private-value\"}");
        error("QUERY_ERROR", () -> provider.connect(url, null, "private-value", null));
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
