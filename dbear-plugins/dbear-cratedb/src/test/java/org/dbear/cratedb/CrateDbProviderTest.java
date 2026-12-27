package org.dbear.cratedb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.CollectionInfo;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.function.Executable;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentLinkedQueue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CrateDbProviderTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TABLE = "dbearprobe";
    private static final String TARGET = "\"doc\".\"dbearprobe\"";
    private static final String ID = "{\"id\":\"a1\"}";
    private static final String ITEM = "{\"id\":\"a1\",\"title\":\"before\"}";
    private static final String PING = "{\"cols\":[\"ok\"],\"rows\":[[1]],\"rowcount\":1}";
    private static final String SCHEMA = """
        {"cols":["table_name","column_name","data_type","key_column"],"rowcount":2,
         "rows":[["dbearprobe","id","text","id"],["dbearprobe","title","text",null]]}
        """;
    private static final String AFFECTED = "{\"cols\":[],\"rows\":[],\"rowcount\":1}";
    private static final String EMPTY = "{\"cols\":[\"id\",\"title\"],\"rows\":[],\"rowcount\":0}";
    private static final String FOUND = """
        {"cols":["id","title"],"rows":[["a1","before"]],"rowcount":1}
        """;

    private record Request(String method, String path, String auth, JsonNode json) {
        String stmt() { return json.path("stmt").textValue(); }
        JsonNode args() { return json.path("args"); }
    }
    private record Reply(int status, String body) {}

    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private DocumentProvider provider;
    private HttpServer server;
    private String url;

    @BeforeEach
    void setup() throws Exception {
        provider = ServiceLoader.load(NoSqlDriverProvider.class).stream().map(ServiceLoader.Provider::get)
            .filter(p -> p.getDriverId().equals("cratedb-http")).map(DocumentProvider.class::cast).findFirst()
            .orElseThrow(() -> new AssertionError("Missing cratedb-http service registration"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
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

    private Request next() {
        var req = requests.remove();
        assertEquals("POST", req.method());
        assertEquals("/_sql", req.path());
        assertTrue(req.args().isArray());
        assertEquals(2, req.json.size());
        return req;
    }

    private void sql(String stmt, Object... args) {
        var req = next();
        assertEquals(stmt, req.stmt());
        assertEquals(JSON.valueToTree(args), req.args());
    }

    private void metadata() {
        var req = next();
        assertTrue(req.stmt().contains("information_schema.key_column_usage"));
        assertTrue(req.stmt().contains("information_schema.columns"));
        assertTrue(req.stmt().contains("table_name = ?"));
        assertEquals(JSON.valueToTree(List.of("doc", TABLE)), req.args());
    }

    private NoSqlConnection connect() throws NoSqlException {
        ok(PING);
        var conn = provider.connect(url, null, null, null);
        var req = next();
        assertNull(req.auth);
        assertEquals("SELECT 1 AS ok", req.stmt());
        return conn;
    }

    private void error(String code, Executable action) {
        var e = assertThrows(NoSqlException.class, action);
        assertEquals(code, e.getErrorCode());
        assertFalse(e.getMessage().contains("private-value"));
        assertNull(e.getCause());
    }

    @Test
    void scopedDriverCatalogAndBasicAuthentication() throws Exception {
        assertEquals(4200, provider.getDefaultPort());
        assertEquals("http://localhost:4200", provider.buildUrl(Map.of()));
        assertEquals(NoSqlCategory.DOCUMENT, provider.getCategory());
        ok(PING, SCHEMA.replace("rowcount\":2", "rowcount\":3")
            .replace("null]]", "null],[\"example\",\"id\",\"text\",null]]"));
        try (var conn = provider.connect(url + "/", "user", "pass", Map.of("database", "doc"))) {
            assertEquals("cratedb-http", conn.getDriverId());
            assertEquals("Basic dXNlcjpwYXNz", next().auth());
            assertEquals(List.of("doc"), provider.listDatabases(conn));
            assertEquals(List.of(TABLE), provider.listCollections(conn, "doc").stream().map(CollectionInfo::name).toList());
            var req = next();
            assertEquals("Basic dXNlcjpwYXNz", req.auth());
            assertEquals(JSON.valueToTree(List.of("doc")), req.args());
        }
    }

    @Test
    void createReadUpdateReadDeleteAndVerifyAbsence() throws Exception {
        try (var conn = connect()) {
            ok(SCHEMA, AFFECTED, AFFECTED);
            assertEquals(List.of("a1"), provider.insertOne(conn, "doc", TABLE, ITEM).insertedIds());
            metadata();
            sql("INSERT INTO " + TARGET + " (id, title) VALUES (?, ?)", "a1", "before");
            sql("REFRESH TABLE " + TARGET);

            ok(SCHEMA, FOUND);
            var result = provider.find(conn, "doc", TABLE, ID, null, 0, 1);
            assertEquals(1, result.totalCount());
            assertEquals(JSON.readTree(ITEM), JSON.readTree(result.documents().getFirst().json()));
            metadata();
            sql("SELECT id, title FROM " + TARGET + " WHERE id = ? ORDER BY id LIMIT ? OFFSET ?", "a1", 2, 0);

            ok(SCHEMA, AFFECTED, AFFECTED);
            var update = provider.updateOne(conn, "doc", TABLE, "{\"_id\":\"a1\"}", "{\"$set\":{\"title\":\"after\"}}");
            assertEquals(1, update.matchedCount());
            assertEquals(1, update.modifiedCount());
            metadata();
            sql("UPDATE " + TARGET + " SET title = ? WHERE id = ?", "after", "a1");
            sql("REFRESH TABLE " + TARGET);

            ok(SCHEMA, FOUND.replace("before", "after"));
            var doc = provider.findById(conn, "doc", TABLE, "a1");
            assertEquals("after", JSON.readTree(doc.json()).get("title").textValue());
            metadata();
            sql("SELECT id, title FROM " + TARGET + " WHERE id = ? ORDER BY id LIMIT ? OFFSET ?", "a1", 2, 0);

            ok(SCHEMA, AFFECTED, AFFECTED);
            assertEquals(1, provider.deleteOne(conn, "doc", TABLE, ID).deletedCount());
            metadata();
            sql("DELETE FROM " + TARGET + " WHERE id = ?", "a1");
            sql("REFRESH TABLE " + TARGET);
            ok(SCHEMA, EMPTY);
            assertNull(provider.findById(conn, "doc", TABLE, "a1"));
            metadata();
            sql("SELECT id, title FROM " + TARGET + " WHERE id = ? ORDER BY id LIMIT ? OFFSET ?", "a1", 2, 0);
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void valuesRemainBoundAndMissingRowsDoNotRefresh() throws Exception {
        try (var conn = connect()) {
            String title = "quote' ; -- not SQL ? $1";
            String patch = JSON.createObjectNode().put("title", title).toString();
            String filter = "{\"id\":\"a1\",\"title\":\"before\"}";
            ok(SCHEMA, AFFECTED.replace(":1", ":0"));
            assertEquals(0, provider.updateOne(conn, "doc", TABLE, filter, patch).matchedCount());
            metadata();
            sql("UPDATE " + TARGET + " SET title = ? WHERE id = ? AND title = ?", title, "a1", "before");
            ok(SCHEMA, AFFECTED.replace(":1", ":0"));
            assertEquals(0, provider.deleteOne(conn, "doc", TABLE, filter).deletedCount());
            metadata();
            sql("DELETE FROM " + TARGET + " WHERE id = ? AND title = ?", "a1", "before");
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void browsingUsesLookaheadAndStableIdOrder() throws Exception {
        try (var conn = connect()) {
            ok(SCHEMA, "{\"cols\":[\"id\",\"title\"],\"rows\":[[\"a1\",null],[\"a2\",\"two\"]],\"rowcount\":2}");
            var result = provider.find(conn, "doc", TABLE, "{}", "{}", 2, 1);
            assertEquals(1, result.documents().size());
            assertTrue(result.hasMore());
            assertEquals(-1, result.totalCount());
            assertTrue(JSON.readTree(result.documents().getFirst().json()).get("title").isNull());
            metadata();
            sql("SELECT id, title FROM " + TARGET + " ORDER BY id LIMIT ? OFFSET ?", 2, 2);
        }
    }

    @Test
    void rejectsInvalidScopeAmbiguousWritesAndUnsupportedFeaturesLocally() throws Exception {
        try (var conn = connect()) {
            for (String table : List.of("*", "demo; DELETE", "doc.demo", "a,b", "\"quoted\"", "a/b", "-")) {
                error("INVALID_ARGUMENT", () -> provider.insertOne(conn, "doc", table, ITEM));
            }
            for (String bad : List.of("{}", "{\"id\":\"*\"}", "{\"id\":\"\"}", "{\"id\":null}",
                    "{\"id\":\"a1\",\"_id\":\"a2\"}", "{\"title\":\"before\"}", "{\"id\":{\"$gt\":1}}",
                    "{\"id\":\"a1\",\"id\":\"a2\"}", "{\"id\":\"a1\",\"extra\":true}", ID + "{}")) {
                error("INVALID_ARGUMENT", () -> provider.deleteOne(conn, "doc", TABLE, bad));
                error("INVALID_ARGUMENT", () -> provider.updateOne(conn, "doc", TABLE, bad, "{\"title\":\"edit\"}"));
            }
            for (String bad : List.of(ID, "{}", "{\"$inc\":{\"title\":1}}", "{\"title\":123}",
                    "{\"title\":\"edit\",\"id\":\"a1\"}", "{\"$set\":{\"title\":\"a\"},\"extra\":true}")) {
                error("INVALID_ARGUMENT", () -> provider.updateOne(conn, "doc", TABLE, ID, bad));
            }
            error("INVALID_ARGUMENT", () -> provider.insertOne(conn, "doc", TABLE, ID));
            error("INVALID_ARGUMENT", () -> provider.listCollections(conn, "sys"));
            error("INVALID_ARGUMENT", () -> provider.find(conn, "doc", TABLE, "{}", null, -1, 1));
            error("INVALID_ARGUMENT", () -> provider.find(conn, "doc", TABLE, "{}", null, 0, Integer.MAX_VALUE));
            error("UNSUPPORTED", () -> provider.find(conn, "doc", TABLE, "{}", "{\"id\":1}", 0, 1));
            error("UNSUPPORTED", () -> provider.insertMany(conn, "doc", TABLE, List.of(ITEM)));
            error("UNSUPPORTED", () -> provider.updateMany(conn, "doc", TABLE, ID, ITEM));
            error("UNSUPPORTED", () -> provider.deleteMany(conn, "doc", TABLE, ID));
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void schemaGuardRejectsNonUniqueOrIncompatibleTargets() throws Exception {
        try (var conn = connect()) {
            for (String schema : List.of(SCHEMA.replace("\"text\",\"id\"", "\"text\",null"),
                    SCHEMA.replace("null", "\"title\""), SCHEMA.replace("\"text\"", "\"integer\""),
                    SCHEMA.replace("rowcount\":2", "rowcount\":3")
                        .replace("null]]", "null],[\"dbearprobe\",\"other\",\"text\",null]]"))) {
                ok(schema);
                error("UNSUPPORTED", () -> provider.deleteOne(conn, "doc", TABLE, ID));
                metadata();
            }
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void conflictingOrFailedWritesAreNotRetried() throws Exception {
        try (var conn = connect()) {
            ok(SCHEMA);
            replies.add(new Reply(409, "{\"error\":{\"code\":4091,\"message\":\"private-value\"}}"));
            error("CONFLICT", () -> provider.insertOne(conn, "doc", TABLE, ITEM));
            metadata();
            sql("INSERT INTO " + TARGET + " (id, title) VALUES (?, ?)", "a1", "before");
            ok(SCHEMA, AFFECTED);
            replies.add(new Reply(503, "private-value"));
            error("REFRESH_FAILED", () -> provider.deleteOne(conn, "doc", TABLE, ID));
            metadata();
            sql("DELETE FROM " + TARGET + " WHERE id = ?", "a1");
            sql("REFRESH TABLE " + TARGET);
            assertTrue(requests.isEmpty());
        }
    }

    @Test
    void malformedResponsesNeverReportSuccessOrAbsence() throws Exception {
        try (var conn = connect()) {
            for (String body : List.of(AFFECTED.replace(":1", ":2"), AFFECTED.replace(":1", ":-1"), "{}")) {
                ok(SCHEMA, body);
                error("PROTOCOL_ERROR", () -> provider.deleteOne(conn, "doc", TABLE, ID));
            }
            for (String body : List.of(FOUND.replace(":1}", ":0}"), FOUND.replace("a1", "a2"),
                    FOUND.replace("title", "other"), FOUND.replace("\"before\"", "123"), "not-json")) {
                ok(SCHEMA, body);
                error("PROTOCOL_ERROR", () -> provider.findById(conn, "doc", TABLE, "a1"));
            }
        }
    }

    @Test
    void credentialAndRedirectGuards() throws Exception {
        for (String bad : List.of("http://private-value@host", url + "/_sql", url + "?private-value",
                "file:///private-value", url + "#private-value", "http://localhost:65536", "http://%")) {
            error("INVALID_ARGUMENT", () -> provider.connect(bad, null, null, null));
        }
        error("INVALID_ARGUMENT", () -> provider.connect(url, "user", null, null));
        error("INVALID_ARGUMENT", () -> provider.connect(url, null, "private-value", null));
        error("INVALID_ARGUMENT", () -> provider.connect(url, null, null, Map.of("database", "sys")));
        assertTrue(requests.isEmpty());
        replies.add(new Reply(307, "private-value"));
        error("HTTP_ERROR", () -> provider.connect(url, "user", "private-value", null));
        replies.add(new Reply(401, "private-value"));
        error("AUTH_FAILED", () -> provider.connect(url, "user", "private-value", null));
        ok("{\"error\":{\"message\":\"private-value\",\"code\":4000}}");
        error("SQL_ERROR", () -> provider.connect(url, null, null, null));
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
