package org.dbear.redissearch;

import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.commands.ProtocolCommand;
import redis.clients.jedis.exceptions.JedisDataException;

import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.plugin.api.nosql.VectorProvider.MetricType.*;
import static org.junit.jupiter.api.Assertions.*;

class RedisSearchProviderTest {
    private static final String NAME = "작업: {x} *";
    private static final String ID = " ..:{%}* 한글 ";
    private static final String TOKEN = "11112222333344445555666677778888";
    private static final String SCHEMA = "v1:" + TOKEN + ":2:COSINE";
    private static final String INDEX = "dbear_rs_" + encode(NAME) + "_" + TOKEN;
    private static final String TAG = "dbear:rs:{" + encode(NAME) + "}:";
    private static final String PREFIX = "dbear:rs:" + TOKEN + ":doc:";
    private static final String KEY = PREFIX + "{" + encode(NAME) + "}:" + encode(ID);
    private static final float[] VECTOR = {1.0f, -2.5f};
    private static final byte[] BINARY = {0, 0, -128, 63, 0, 0, 32, -64};

    private record Call(String name, byte[][] args) {
        String arg(int i) { return new String(args[i], UTF_8); }
    }
    private final Queue<Call> calls = new ArrayDeque<>();
    private final Queue<Object> replies = new ArrayDeque<>();

    private final Jedis mock = new Jedis() {
        @Override
        public Object sendCommand(ProtocolCommand command, byte[]... args) {
            calls.add(new Call(new String(command.getRaw(), UTF_8), args));
            var reply = replies.remove();
            if (reply instanceof JedisDataException failure) throw failure;
            return reply;
        }
    };
    private NoSqlConnection connection;
    private VectorProvider provider;

    @BeforeEach
    void start() throws Exception {
        provider = new RedisSearchProvider();
        connection = new RedisSearchConnection(mock);
    }

    @AfterEach
    void close() {
        if (connection != null) connection.close();
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(UTF_8));
    }

    private Call next(String expected) {
        var call = calls.remove();
        assertEquals(expected, call.name);
        return call;
    }

    private static void fails(String code, Executable command) {
        var error = assertThrows(NoSqlException.class, command);
        assertEquals(code, error.getErrorCode(), error::getMessage);
        assertFalse(error.getMessage().contains("synthetic"));
    }

    private void owned(String prefix) {
        replies.add(SCHEMA.getBytes(UTF_8));
        replies.add(List.of("index_name", INDEX, "index_definition", List.of("prefixes", List.of(prefix)), "num_docs", 1L));
    }

    private void resolved() {
        assertEquals(TAG + "marker", next("HGET").arg(0));
        assertEquals(INDEX, next("FT.INFO").arg(0));
    }

    @Test
    void requiresProtectedCredentialsAndReportsMissingModule() {
        assertEquals(NoSqlCategory.VECTOR, provider.getCategory());
        assertEquals("redis-search", provider.getDriverId());
        assertEquals("redis://localhost:6379", provider.buildUrl(Map.of()));
        fails("TLS_REQUIRED", () -> provider.connect("redis://example.test:6379", "", "synthetic", null));
        fails("INVALID_URL", () -> provider.connect("redis://synthetic@host", "", "", null));
        fails("INVALID_CONFIG", () -> provider.connect("redis://example.test", "", "", Map.of("timeoutMs", "0")));
        replies.add(new JedisDataException("ERR unknown command 'FT._LIST', synthetic"));
        fails("SEARCH_UNAVAILABLE", () -> provider.listCollections(connection));
        connection.close();
        fails("CONNECTION_CLOSED", connection::ping);
    }

    @Test
    void distinguishesMarkerAndIndexFailuresWithoutLeakingServerData() {
        replies.add(new JedisDataException("ERR rejected synthetic"));
        var marker = assertThrows(NoSqlException.class, () -> provider.createCollection(connection, NAME, 2, COSINE));
        assertTrue(marker.getMessage().contains("EVAL"));
        assertFalse(marker.getMessage().contains("synthetic"));
        next("EVAL");
        replies.add(1L);
        replies.add(new JedisDataException("ERR rejected synthetic"));
        replies.add(1L);
        var create = assertThrows(NoSqlException.class, () -> provider.createCollection(connection, NAME, 2, COSINE));
        assertTrue(create.getMessage().contains("FT.CREATE"));
        assertFalse(create.getMessage().contains("synthetic"));
        next("EVAL");
        next("FT.CREATE");
        next("EVAL");
    }

    @Test
    void reservesPrivateIndexAndDiscoversOnlyOwnedCollections() throws Exception {
        replies.add(1L);
        replies.add("OK");
        provider.createCollection(connection, NAME, 2, COSINE);
        var reserve = next("EVAL");
        assertEquals(TAG + "marker", reserve.arg(2));
        var create = next("FT.CREATE");
        String token = reserve.arg(3).split(":")[1];
        assertTrue(token.matches("[a-f0-9]{32}"));
        assertEquals("dbear_rs_" + encode(NAME) + "_" + token, create.arg(0));
        assertFalse(create.arg(5).contains("{"), "Valkey Search disallows hash tags in index prefixes");
        assertEquals("dbear:rs:" + token + ":doc:", create.arg(5));
        assertEquals("FLAT", create.arg(9));
        assertEquals("FLOAT32", create.arg(12));
        assertEquals("2", create.arg(14));
        assertEquals("COSINE", create.arg(16));
        replies.add(List.of("unrelated", INDEX.getBytes(UTF_8)));
        owned(PREFIX);
        var info = provider.listCollections(connection).getFirst();
        assertEquals(NAME, info.name());
        assertEquals(2, info.dimension());
        assertEquals(1, info.vectorCount());
        next("FT._LIST");
        resolved();
    }

    @Test
    void writesBinaryVectorsAndExactIdsInGuardedMutation() throws Exception {
        owned(PREFIX);
        replies.add(1L);
        provider.insert(connection, NAME, ID, VECTOR, Map.of("year", 2026));
        resolved();
        var write = next("EVAL");
        assertEquals("2", write.arg(1));
        assertEquals(TAG + "marker", write.arg(2));
        assertEquals(KEY, write.arg(3));
        assertEquals(SCHEMA, write.arg(4));
        assertEquals("insert", write.arg(5));
        assertEquals(ID, write.arg(6));
        assertArrayEquals(BINARY, write.args[7]);
        assertEquals("{\"year\":2026}", write.arg(8));
        owned(PREFIX);
        replies.add(1L);
        provider.upsert(connection, NAME, ID, VECTOR, null);
        resolved();
        assertEquals("upsert", next("EVAL").arg(5));
        owned(PREFIX);
        replies.add(1L);
        provider.delete(connection, NAME, ID);
        resolved();
        assertEquals("delete", next("EVAL").arg(5));
    }

    @Test
    void returnsOnlyExactOwnedKnnResultsWithMetadata() throws Exception {
        owned(PREFIX);
        List<String> hit = List.of("dbear_id", ID, "distance", "0.25", "dbear_meta", "{\"year\":2026}", "dbear_owner", SCHEMA);
        replies.add(List.of(1L, KEY, hit));
        var result = provider.search(connection, NAME, VECTOR, 3);
        resolved();
        var search = next("FT.SEARCH");
        assertEquals(INDEX, search.arg(0));
        assertEquals("*=>[KNN 3 @vector $blob AS distance]", search.arg(1));
        assertArrayEquals(BINARY, search.args[5]);
        var match = result.matches().getFirst();
        assertEquals(ID, match.id());
        assertEquals(0.25, match.score());
        assertEquals(2026, match.metadata().get("year"));
        owned(PREFIX);
        replies.add(List.of(1L, "foreign", hit));
        fails("NOT_OWNED", () -> provider.search(connection, NAME, VECTOR, 3));
    }

    @Test
    void refusesForeignObjectsAndNonEmptyDrops() throws Exception {
        owned("foreign:");
        fails("NOT_OWNED", () -> provider.dropCollection(connection, NAME));
        resolved();
        owned(PREFIX);
        replies.add(-2L);
        fails("NOT_OWNED", () -> provider.delete(connection, NAME, ID));
        resolved();
        next("EVAL");
        owned(PREFIX);
        replies.add(-3L);
        fails("CONFLICT", () -> provider.insert(connection, NAME, ID, VECTOR, null));
        resolved();
        next("EVAL");
        owned(PREFIX);
        replies.add(-5L);
        fails("NOT_EMPTY", () -> provider.dropCollection(connection, NAME));
        resolved();
        next("EVAL");
        assertTrue(calls.isEmpty());
    }

    @Test
    void dropsIndexWithoutDocumentDeletionOption() throws Exception {
        owned(PREFIX);
        replies.add(1L);
        replies.add("OK");
        replies.add(1L);
        provider.dropCollection(connection, NAME);
        resolved();
        next("EVAL");
        var drop = next("FT.DROPINDEX");
        assertEquals(1, drop.args.length);
        assertEquals(INDEX, drop.arg(0));
        next("EVAL");
        assertTrue(calls.isEmpty());
    }

    @Test
    void validatesRequestsBeforeNetwork() {
        fails("UNSUPPORTED_METRIC", () -> provider.createCollection(connection, NAME, 2, JACCARD));
        fails("UNSUPPORTED", () -> provider.search(connection, NAME, VECTOR, 2, "{\"filter\":1}"));
        fails("INVALID_BATCH", () -> provider.delete(connection, NAME, List.of()));
        fails("INVALID_BATCH", () -> provider.insertBatch(connection, NAME, List.of(ID, ID), List.of(VECTOR, VECTOR), null));
        fails("INVALID_VECTOR", () -> provider.upsert(connection, NAME, ID, new float[]{Float.NaN}, null));
        assertTrue(calls.isEmpty());
    }
}
