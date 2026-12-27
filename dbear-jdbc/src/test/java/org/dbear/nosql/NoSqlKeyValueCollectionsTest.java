package org.dbear.nosql;

import org.dbear.ipc.ThriftTransport;
import org.dbear.ipc.ThriftUnixSocketHandler;
import org.dbear.plugin.api.nosql.KeyValueProvider;
import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.thrift.DBearError;
import org.dbear.thrift.DBearException;
import org.dbear.thrift.KeyValue;
import org.dbear.thrift.KeyValueDeleteRequest;
import org.dbear.thrift.NoSqlConnectRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NoSqlKeyValueCollectionsTest {
    private NoSqlRequestHandler handler;
    private int calls;

    @BeforeEach
    void connect() throws Exception {
        var loader = getClass().getClassLoader();
        var connection = (NoSqlConnection) Proxy.newProxyInstance(loader,
            new Class<?>[]{NoSqlConnection.class}, (proxy, method, args) -> null);
        var provider = (KeyValueProvider) Proxy.newProxyInstance(loader, new Class<?>[]{KeyValueProvider.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "connect" -> connection;
                case "getCategory" -> NoSqlCategory.KEY_VALUE;
                case "getDefaultPort" -> 6379;
                default -> {
                    calls++;
                    assertSame(connection, args[0]);
                    if ("failure".equals(args[1])) throw new NoSqlException("WRONGTYPE", "not a hash");
                    assertEquals(" key ", args[1]);
                    yield execute(method.getName(), args);
                }
            });
        handler = new NoSqlRequestHandler(new NoSqlProviderRegistry() {
            @Override public KeyValueProvider get(String driverId) { return provider; }
        });
        var request = new NoSqlConnectRequest();
        request.setConnectionId("test");
        request.setDriver("test");
        request.setUrl("redis://localhost");
        handler.connect(request);
    }

    private Object execute(String method, Object[] args) {
        return switch (method) {
            case "hset" -> {
                assertEquals("field name", args[2]);
                assertEquals("", args[3]);
                yield null;
            }
            case "hgetall" -> Map.of("z", "서울", "a", "");
            case "lpush", "sadd" -> {
                assertArrayEquals(new String[]{"one two", "", "셋"}, (String[]) args[2]);
                yield method.equals("lpush") ? 42L : 3L;
            }
            case "lrange" -> {
                assertEquals(Long.MIN_VALUE, args[2]);
                assertEquals(Long.MAX_VALUE, args[3]);
                yield List.of("second", "first", "");
            }
            case "smembers" -> List.of("hello", "world");
            default -> fail("Unexpected operation: " + method);
        };
    }

    // Exercise the actual opcode and binary envelopes without starting a socket.
    private byte[] dispatch(String... args) throws Exception {
        var request = new KeyValueDeleteRequest();
        request.setConnectionId("test");
        request.setKeys(List.of(args));
        byte[] body = ThriftTransport.serialize(request);
        byte[] frame = ByteBuffer.allocate(body.length + 1).put((byte) 137).put(body).array();
        try (var socket = new ThriftUnixSocketHandler(null, null, handler)) {
            var dispatch = ThriftUnixSocketHandler.class.getDeclaredMethod("processRequest", byte[].class);
            dispatch.setAccessible(true);
            return (byte[]) dispatch.invoke(socket, frame);
        }
    }

    private void assertReply(String json, String... args) throws Exception {
        byte[] frame = dispatch(args);
        assertEquals(0, frame[0]);
        var reply = ThriftTransport.deserialize(Arrays.copyOfRange(frame, 1, frame.length), KeyValue.class);
        assertEquals(args[0], reply.getKey());
        assertEquals("json", reply.getType());
        assertEquals(-1L, reply.getTtl());
        assertEquals(json, reply.getValue());
    }

    private void assertError(String code, String... args) throws Exception {
        byte[] frame = dispatch(args);
        assertEquals(1, frame[0]);
        var error = ThriftTransport.deserialize(Arrays.copyOfRange(frame, 1, frame.length), DBearError.class);
        assertEquals(code, error.getCode());
    }

    @Test
    void typedCommandsUseExactJsonAndPreserveArguments() throws Exception {
        assertReply("\"OK\"", "HSET", " key ", "field name", "");
        assertReply("[[\"a\",\"\"],[\"z\",\"서울\"]]", "HGETALL", " key ");
        assertReply("42", "LPUSH", " key ", "one two", "", "셋");
        assertReply("[\"second\",\"first\",\"\"]", "LRANGE", " key ",
            Long.toString(Long.MIN_VALUE), Long.toString(Long.MAX_VALUE));
        assertReply("3", "SADD", " key ", "one two", "", "셋");
        assertReply("[\"hello\",\"world\"]", "SMEMBERS", " key ");
        assertEquals(6, calls);
    }

    @Test
    void badArgumentsNeverReachTheProvider() throws Exception {
        assertError("INVALID_ARGUMENT");
        assertError("INVALID_ARGUMENT", "HSET", " key ", "field");
        assertError("INVALID_ARGUMENT", "HSET", " key ", "field", "value", "extra");
        assertError("INVALID_ARGUMENT", "HGETALL", " key ", "extra");
        assertError("INVALID_ARGUMENT", "LPUSH", " key ");
        assertError("INVALID_ARGUMENT", "SADD", " key ");
        assertError("INVALID_ARGUMENT", "SMEMBERS");
        assertError("INVALID_ARGUMENT", "LRANGE", " key ", "0");
        for (String number : List.of("1.5", " 1", "9223372036854775808", "-9223372036854775809")) {
            assertError("INVALID_ARGUMENT", "LRANGE", " key ", "0", number);
        }
        assertError("UNSUPPORTED_COMMAND", "FLUSHALL", " key ");
        assertError("UNSUPPORTED_COMMAND", "hset", " key ", "f", "v");
        assertEquals(0, calls);
    }

    @Test
    void missingConnectionAndNullArgumentsCannotDispatch() {
        var request = new KeyValueDeleteRequest();
        request.setKeys(List.of("LPUSH", " key ", "a"));
        assertInvalid(null);
        assertInvalid(request);
        request.setConnectionId("test");
        request.setKeys(null);
        assertInvalid(request);
        request.setKeys(Arrays.asList("LPUSH", " key ", "a", null));
        assertInvalid(request);
        assertEquals(0, calls);
    }

    private void assertInvalid(KeyValueDeleteRequest request) {
        var error = assertThrows(DBearException.class, () -> handler.kvExecute(request));
        assertEquals("INVALID_ARGUMENT", error.getError().getCode());
    }

    @Test
    void propagatesProviderError() throws Exception {
        assertError("WRONGTYPE", "HGETALL", "failure");
        assertEquals(1, calls);
    }
}
