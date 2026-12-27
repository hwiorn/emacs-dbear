package org.dbear.falkordb;

import org.dbear.plugin.api.nosql.NoSqlException;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.commands.ProtocolCommand;
import redis.clients.jedis.exceptions.JedisDataException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FalkorDBQueryTest {
    private final FalkorDBProvider provider = new FalkorDBProvider();

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static List<Object> scalar(long type, Object value) {
        return List.of(type, value);
    }

    private static final class StubPool extends JedisPool {
        String query;
        Object reply;
        int calls;

        @Override public Jedis getResource() {
            return new Jedis() {
                @Override public Object sendCommand(ProtocolCommand command, String... args) {
                    assertArrayEquals(utf8("GRAPH.QUERY"), command.getRaw());
                    assertArrayEquals(new String[]{"graph 이름", query, "--compact"}, args);
                    calls++;
                    if (reply instanceof JedisDataException e) throw e;
                    return reply;
                }
            };
        }
    }

    @Test
    void scalarQueriesPreserveTypesOrderAndUnicode() throws Exception {
        var pool = new StubPool();
        pool.query = "MATCH (n) RETURN n.name, n.value, n.ok, n.weight, n.optional";
        var columns = List.of("name", "value", "ok", "weight", "optional");
        var row = List.of(scalar(2, utf8("서울 🌏")), scalar(3, Long.MAX_VALUE),
            scalar(4, utf8("true")), scalar(5, utf8("1.25")), scalar(1, utf8("")));
        pool.reply = List.of(columns.stream().map(c -> scalar(1, utf8(c))).toList(),
            List.of(row, row), List.of(utf8("Query internal execution time: 1.0 ms")));
        try (var conn = new FalkorDBConnection(pool, "graph 이름")) {
            var result = provider.executeQuery(conn, pool.query, Map.of());
            assertEquals(columns, result.keys());
            assertEquals(2L, result.totalCount());
            var first = result.records().getFirst();
            assertEquals(columns, first.keySet().stream().toList());
            assertEquals("서울 🌏", first.get("name"));
            assertEquals(Long.MAX_VALUE, first.get("value"));
            assertEquals(true, first.get("ok"));
            assertEquals(1.25d, first.get("weight"));
            assertNull(first.get("optional"));
        }
        assertTrue(pool.isClosed());
    }

    @Test
    void allowsStatsOnlyWritesAndPreservesGraphErrorsWithoutRetries() throws Exception {
        var pool = new StubPool();
        try (var conn = new FalkorDBConnection(pool, "graph 이름")) {
            pool.query = "CREATE (:Note {name:'한글'})";
            pool.reply = List.of(List.of(utf8("Nodes created: 1")));
            assertTrue(provider.executeQuery(conn, pool.query, null).records().isEmpty());
            pool.query = "INVALID CYPHER";
            pool.reply = new JedisDataException("Invalid input");
            var failure = assertThrows(NoSqlException.class,
                () -> provider.executeQuery(conn, pool.query, Map.of()));
            assertTrue(failure.getMessage().contains("Invalid input"));
            assertEquals(2, pool.calls);
        }
    }

    @Test
    void exposesRealMetadataAndRejectsUnsupportedOperations() throws Exception {
        var pool = new StubPool();
        pool.reply = List.of(List.of(scalar(1, utf8("label"))),
            List.of(List.of(scalar(2, utf8("상품")))), List.of());
        try (var conn = new FalkorDBConnection(pool, "graph 이름")) {
            pool.query = "CALL db.labels()";
            assertEquals(List.of("상품"), provider.listLabels(conn));
            pool.query = "CALL db.relationshipTypes()";
            assertEquals(List.of("상품"), provider.listRelationshipTypes(conn));
            pool.query = "CALL db.propertyKeys()";
            assertEquals(List.of("상품"), provider.listPropertyKeys(conn));
            assertThrows(NoSqlException.class, () -> provider.deleteNode(conn, "1"));
            assertThrows(NoSqlException.class,
                () -> provider.executeQuery(conn, "RETURN $id", Map.of("id", 1)));
            assertEquals(3, pool.calls);
        }
    }

    @Test
    void rejectsMalformedResponsesAndInvalidConnectionInputs() {
        assertThrows(NoSqlException.class, () -> FalkorDBResult.decode(List.of()));
        var columns = List.of(scalar(1, utf8("name")));
        assertThrows(NoSqlException.class,
            () -> FalkorDBResult.decode(List.of(columns, List.of(List.of()), List.of())));
        assertThrows(NoSqlException.class,
            () -> FalkorDBResult.decode(List.of(columns, List.of(List.of(scalar(99, "x"))), List.of())));
        for (String url : List.of("http://example", "redis://", "rediss://user:pw@localhost",
                "redis://localhost/db", "redis://localhost?password=x", "redis://localhost:70000")) {
            var error = assertThrows(NoSqlException.class,
                () -> provider.connect(url, null, null, Map.of("graph", "test")));
            assertEquals("INVALID_ARGUMENT", error.getErrorCode());
            assertFalse(error.getMessage().contains("pw"));
        }
        assertThrows(NoSqlException.class,
            () -> provider.connect("redis://localhost", null, null, Map.of()));
    }
}
