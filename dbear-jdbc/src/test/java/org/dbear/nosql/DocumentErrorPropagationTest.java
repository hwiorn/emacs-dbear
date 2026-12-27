package org.dbear.nosql;

import org.apache.thrift.TBase;
import org.dbear.ipc.ThriftTransport;
import org.dbear.ipc.ThriftUnixSocketHandler;
import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.datastax.DataStaxProvider;
import org.dbear.thrift.DBearError;
import org.dbear.thrift.DocumentDeleteRequest;
import org.dbear.thrift.DocumentFindRequest;
import org.dbear.thrift.DocumentInsertRequest;
import org.dbear.thrift.DocumentUpdateRequest;
import org.dbear.thrift.NoSqlConnectRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class DocumentErrorPropagationTest {
    private static final String FILTER = "{\"_id\":\"item\"}";

    static Stream<Arguments> operations() {
        return Stream.of(
            arguments("find", 120, new DocumentFindRequest("c", "db", "docs", 0, 20),
                "AUTH_ERROR", "QUERY_ERROR"),
            arguments("insertOne", 121, new DocumentInsertRequest("c", "db", "docs", List.of(FILTER)),
                "CONFLICT", "INSERT_ERROR"),
            arguments("insertMany", 121, new DocumentInsertRequest("c", "db", "docs", List.of(FILTER, FILTER)),
                "CONFLICT", "INSERT_ERROR"),
            arguments("updateOne", 122, new DocumentUpdateRequest("c", "db", "docs", FILTER, "{}", false),
                "INVALID_ARGUMENT", "UPDATE_ERROR"),
            arguments("updateMany", 122, new DocumentUpdateRequest("c", "db", "docs", FILTER, "{}", true),
                "INVALID_ARGUMENT", "UPDATE_ERROR"),
            arguments("deleteOne", 123, new DocumentDeleteRequest("c", "db", "docs", FILTER, false),
                "FORBIDDEN", "DELETE_ERROR"),
            arguments("deleteMany", 123, new DocumentDeleteRequest("c", "db", "docs", FILTER, true),
                "FORBIDDEN", "DELETE_ERROR"),
            arguments("deleteDocument", 123, new DocumentDeleteRequest("c", "db", "docs", FILTER, false),
                "NOT_FOUND", "DELETE_ERROR")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void preservesProviderError(String method, int opcode, TBase<?, ?> request, String code, String fallback)
            throws Exception {
        String message = "CONFLICT".equals(code) ? "A document with this ID already exists" : "provider failure";
        DBearError error = dispatch(method, opcode, request, new NoSqlException(code, message));
        assertEquals(code, error.getCode());
        assertEquals(message, error.getMessage());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void keepsUnexpectedErrorFallback(String method, int opcode, TBase<?, ?> request, String code, String fallback)
            throws Exception {
        DBearError error = dispatch(method, opcode, request, new IllegalStateException("unexpected failure"));
        assertEquals(fallback, error.getCode());
        assertEquals("unexpected failure", error.getMessage());
    }

    private DBearError dispatch(String operation, int opcode, TBase<?, ?> request, Exception failure) throws Exception {
        var loader = getClass().getClassLoader();
        var connection = (NoSqlConnection) Proxy.newProxyInstance(loader,
            new Class<?>[]{NoSqlConnection.class}, (proxy, method, args) -> null);
        var type = operation.equals("deleteDocument") ? DataStaxProvider.class : DocumentProvider.class;
        var provider = (NoSqlDriverProvider) Proxy.newProxyInstance(loader, new Class<?>[]{type},
            (proxy, method, args) -> switch (method.getName()) {
                case "connect" -> connection;
                case "getDefaultPort" -> 0;
                case "getCategory" -> NoSqlCategory.DOCUMENT;
                default -> {
                    assertEquals(operation, method.getName());
                    throw failure;
                }
            });
        var handler = new NoSqlRequestHandler(new NoSqlProviderRegistry() {
            @Override public NoSqlDriverProvider get(String driverId) { return provider; }
        });
        handler.connect(new NoSqlConnectRequest().setConnectionId("c").setDriver("stub").setUrl("test://localhost"));

        // Exercise the same binary error envelope the client receives, without opening a socket.
        byte[] body = ThriftTransport.serialize(request);
        byte[] frame = ByteBuffer.allocate(body.length + 1).put((byte) opcode).put(body).array();
        try (var socket = new ThriftUnixSocketHandler(null, null, handler)) {
            var process = ThriftUnixSocketHandler.class.getDeclaredMethod("processRequest", byte[].class);
            process.setAccessible(true);
            byte[] reply = (byte[]) process.invoke(socket, frame);
            assertEquals(1, reply[0]);
            return ThriftTransport.deserialize(Arrays.copyOfRange(reply, 1, reply.length), DBearError.class);
        }
    }
}
