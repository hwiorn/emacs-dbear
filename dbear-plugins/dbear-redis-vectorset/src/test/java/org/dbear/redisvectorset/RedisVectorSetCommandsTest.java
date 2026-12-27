package org.dbear.redisvectorset;

import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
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
import java.util.ServiceLoader;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dbear.plugin.api.nosql.VectorProvider.MetricType.*;
import static org.junit.jupiter.api.Assertions.*;

class RedisVectorSetCommandsTest {
    private static final String NAME = "books: {테스트}*";
    private static final String ID = "item : 1 / 한글";
    private static final String TAG = "dbear:vs:{" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(NAME.getBytes(UTF_8)) + "}:";
    private static final String MARKER = TAG + "marker";
    private static final String TOKEN = "11112222333344445555666677778888";
    private static final String SCHEMA = "dbear:vs:v1:" + TOKEN + ":4:COSINE";
    private static final String DATA = TAG + TOKEN + ":data";
    private static final String ATTR = "{\"owner\":\"" + TOKEN + "\",\"metadata\":{\"version\":1}}";
    private static final float[] VECTOR = {1, -2.5f, 0, 0};
    private static final byte[] FP32 = {0, 0, -128, 63, 0, 0, 32, -64, 0, 0, 0, 0, 0, 0, 0, 0};

    private record Call(String command, byte[][] args) {
        String arg(int i) { return new String(args[i], UTF_8); }
    }

    private final Queue<Call> calls = new ArrayDeque<>();
    private final Queue<Object> replies = new ArrayDeque<>();
    private final RedisVectorSetConnection db = new RedisVectorSetConnection(new Jedis() {
        @Override
        public Object sendCommand(ProtocolCommand command, byte[]... args) {
            calls.add(new Call(new String(command.getRaw(), UTF_8), args));
            Object reply = replies.remove();
            if (reply instanceof JedisDataException e) throw e;
            return reply;
        }
    });
    private VectorProvider provider;

    @BeforeEach
    void setup() {
        provider = ServiceLoader.load(NoSqlDriverProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(p -> p.getDriverId().equals("redis-vectorset"))
                .map(VectorProvider.class::cast)
                .findFirst().orElseThrow(() -> new AssertionError("Redis Vector Set driver not registered"));
    }

    @AfterEach
    void cleanup() { db.close(); }

    private Call next(String command) {
        var call = calls.remove();
        assertEquals(command, call.command);
        return call;
    }

    private static void fails(String code, Executable action) {
        var error = assertThrows(NoSqlException.class, action);
        assertEquals(code, error.getErrorCode(), error::getMessage);
        assertFalse(error.getMessage().contains("synthetic"));
    }

    private void owned() { replies.add(SCHEMA.getBytes(UTF_8)); }

    private Call guarded() {
        assertEquals(MARKER, next("GET").arg(0));
        var eval = next("EVAL");
        assertEquals("2", eval.arg(1));
        assertEquals(MARKER, eval.arg(2));
        assertEquals(DATA, eval.arg(3));
        assertEquals(SCHEMA, eval.arg(4));
        assertTrue(eval.arg(0).contains("redis.call('GET', KEYS[1]) ~= ARGV[1]"));
        return eval;
    }

    @Test
    void probesOnlyNativeCommandsAndSanitizesErrors() throws Exception {
        replies.add(0L);
        db.checkModule();
        assertTrue(next("VCARD").arg(0).startsWith("dbear:vs:probe:"));
        replies.add(new JedisDataException("ERR unknown command 'VCARD', synthetic"));
        fails("VECTORSET_UNAVAILABLE", db::checkModule);
        replies.add(new JedisDataException("WRONGPASS synthetic"));
        fails("AUTH_FAILED", db::checkModule);
        db.close();
        fails("CONNECTION_CLOSED", db::ping);
    }

    @Test
    void createsPrivateMarkerAndDiscoversOnlyOwnedCollectionsAcrossScanPages() throws Exception {
        replies.add(1L);
        provider.createCollection(db, NAME, 4, COSINE);
        var create = next("EVAL");
        assertEquals(MARKER, create.arg(2));
        assertTrue(create.arg(4).matches("dbear:vs:v1:[a-f0-9]{32}:4:COSINE"));
        assertEquals(TAG + create.arg(4).split(":")[3] + ":data", create.arg(3));
        assertTrue(create.arg(0).contains("SETNX"));
        replies.add(List.of("2", List.of("foreign-key")));
        replies.add(List.of("0".getBytes(UTF_8), List.of(MARKER.getBytes(UTF_8), MARKER)));
        owned();
        replies.add(1L);
        replies.add(4L);
        var collections = provider.listCollections(db);
        assertEquals(1, collections.size());
        var info = collections.getFirst();
        assertEquals(NAME, info.name());
        assertEquals("COSINE", info.metricType());
        assertEquals(4, info.dimension());
        assertEquals(1, info.vectorCount());
        assertEquals("HNSW", info.indexType());
        assertEquals("dbear:vs:{*}:marker", next("SCAN").arg(2));
        assertEquals("2", next("SCAN").arg(0));
        assertEquals(MARKER, next("GET").arg(0));
        assertEquals(DATA, next("VCARD").arg(0));
        assertEquals(DATA, next("VDIM").arg(0));
        owned();
        replies.add(0L);
        assertEquals(0, provider.getCollectionInfo(db, NAME).vectorCount());
    }

    @Test
    void sendsLittleEndianVectorsAndVerifiedAttributesForInsertAndUpsert() throws Exception {
        owned();
        replies.add(1L);
        provider.insert(db, NAME, ID, VECTOR, Map.of("version", 1));
        var add = guarded();
        assertEquals(TOKEN, add.arg(5));
        assertEquals("insert", add.arg(6));
        assertEquals(ID, add.arg(7));
        assertArrayEquals(FP32, add.args[8]);
        assertEquals(ATTR, add.arg(9));
        assertTrue(add.arg(0).contains("VISMEMBER"));
        assertTrue(add.arg(0).contains("VADD"));
        assertTrue(add.arg(0).contains("SETATTR"));
        assertTrue(add.arg(0).contains("VGETATTR"));
        owned();
        replies.add(1L);
        provider.upsert(db, NAME, ID, new float[]{0, 1, 0, 1}, Map.of("version", 2));
        var edit = guarded();
        assertEquals("upsert", edit.arg(6));
        assertEquals(ATTR.replace(":1", ":2"), edit.arg(9));
        owned();
        replies.add(-3L);
        fails("CONFLICT", () -> provider.insert(db, NAME, ID, VECTOR, null));
    }

    @Test
    void searchesWithScoresAndRejectsForeignOrMalformedHits() throws Exception {
        owned();
        replies.add(List.of(ID.getBytes(UTF_8), "0.875", ATTR.getBytes(UTF_8)));
        var match = provider.search(db, NAME, VECTOR, 3).matches().getFirst();
        assertEquals(ID, match.id());
        assertEquals(0.875, match.score());
        assertEquals(1, match.metadata().get("version"));
        next("GET");
        var query = next("VSIM");
        assertEquals(DATA, query.arg(0));
        assertEquals("FP32", query.arg(1));
        assertArrayEquals(FP32, query.args[2]);
        assertEquals("WITHSCORES", query.arg(3));
        assertEquals("WITHATTRIBS", query.arg(4));
        assertEquals("COUNT", query.arg(5));
        assertEquals("3", query.arg(6));
        owned();
        replies.add(List.of(ID, "0.9", ATTR.replace(TOKEN, "foreign")));
        fails("NOT_OWNED", () -> provider.search(db, NAME, VECTOR, 1));
        for (var broken : List.of(List.of(ID, "0.1"), List.of(ID, "NaN", ATTR), List.of(ID, "0.1", "not-json"))) {
            owned();
            replies.add(broken);
            fails("INVALID_RESPONSE", () -> provider.search(db, NAME, VECTOR, 1));
        }
        owned();
        replies.add(List.of());
        assertTrue(provider.search(db, NAME, VECTOR, 1).matches().isEmpty());
    }

    @Test
    void verifiesBatchCardinalityAndProtectsEveryDelete() throws Exception {
        owned();
        replies.add(2L);
        provider.insertBatch(db, NAME, List.of(ID, "b"), List.of(VECTOR, VECTOR), null);
        var insert = guarded();
        assertEquals("b", insert.arg(10));
        owned();
        replies.add(2L);
        provider.delete(db, NAME, List.of(ID, "b"));
        var remove = guarded();
        assertEquals("delete", remove.arg(6));
        assertEquals(ID, remove.arg(7));
        assertEquals("b", remove.arg(8));
        assertTrue(remove.arg(0).contains("VREM"));
        owned();
        replies.add(-2L);
        fails("NOT_OWNED", () -> provider.delete(db, NAME, ID));
        owned();
        replies.add(-1L);
        fails("NOT_FOUND", () -> provider.delete(db, NAME, ID));
        owned();
        replies.add(0L);
        fails("INVALID_RESPONSE", () -> provider.upsert(db, NAME, ID, VECTOR, null));
    }

    @Test
    void refusesUnknownOrNonemptyDropsAndDeletesOnlyTheOwnedMarker() throws Exception {
        replies.add("not-owned");
        fails("NOT_OWNED", () -> provider.dropCollection(db, NAME));
        next("GET");
        assertTrue(calls.isEmpty());
        owned();
        replies.add(-5L);
        fails("NOT_EMPTY", () -> provider.dropCollection(db, NAME));
        guarded();
        owned();
        replies.add(1L);
        provider.dropCollection(db, NAME);
        var drop = guarded();
        assertTrue(drop.arg(0).contains("EXISTS"));
        assertTrue(drop.arg(0).contains("redis.call('DEL', KEYS[1])"));
        assertFalse(drop.arg(0).contains("redis.call('DEL', KEYS[2])"));
        assertTrue(calls.isEmpty());
    }

    @Test
    void validatesBeforeDispatchAndEnforcesReservedDimensions() {
        fails("UNSUPPORTED_METRIC", () -> provider.createCollection(db, NAME, 4, L2));
        fails("INVALID_DIMENSION", () -> provider.createCollection(db, NAME, 0, COSINE));
        fails("INVALID_LIMIT", () -> provider.search(db, NAME, VECTOR, 0));
        fails("UNSUPPORTED", () -> provider.search(db, NAME, VECTOR, 2, "{\"x\":1}"));
        fails("INVALID_BATCH", () -> provider.delete(db, NAME, List.of()));
        fails("INVALID_BATCH", () -> provider.insertBatch(db, NAME, List.of(ID, ID), List.of(VECTOR, VECTOR), null));
        fails("INVALID_VECTOR", () -> provider.insert(db, NAME, ID, new float[]{Float.NaN}, null));
        fails("INVALID_VECTOR", () -> provider.search(db, NAME, new float[4], 1));
        assertTrue(calls.isEmpty());
        owned();
        fails("INVALID_DIMENSION", () -> provider.upsert(db, NAME, ID, new float[]{1, 2}, null));
        next("GET");
        assertTrue(calls.isEmpty());
    }
}
