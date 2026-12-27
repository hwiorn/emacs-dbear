package org.dbear.falkordb;

import org.dbear.plugin.api.nosql.NoSqlException;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class FalkorDBSocketTest {
    @Test
    void jedisPreservesUtf8AndPropagatesServerErrorsOnTheWire() throws Exception {
        String cypher = "MATCH (n) RETURN n.name AS name, n.ok AS ok";
        try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var executor = Executors.newSingleThreadExecutor()) {
            server.setSoTimeout(5000);
            var exchange = executor.submit(() -> {
                try (var peer = server.accept()) {
                    peer.setSoTimeout(5000);
                    var input = new DataInputStream(new BufferedInputStream(peer.getInputStream()));
                    var output = peer.getOutputStream();
                    int queries = 0;
                    while (queries < 2) {
                        var args = readRequest(input);
                        String reply = switch (args.getFirst()) {
                            case "CLIENT" -> "+OK\r\n";
                            case "PING" -> "+PONG\r\n";
                            case "GRAPH.QUERY" -> {
                                assertEquals(List.of("GRAPH.QUERY", "그래프", queries == 0 ? cypher : "INVALID",
                                    "--compact"), args);
                                yield ++queries == 1
                                    ? "*3\r\n*2\r\n*2\r\n:1\r\n$4\r\nname\r\n*2\r\n:1\r\n$2\r\nok\r\n"
                                    + "*1\r\n*2\r\n*2\r\n:2\r\n$6\r\n한글\r\n*2\r\n:4\r\n$5\r\nfalse\r\n*0\r\n"
                                    : "-ERR Invalid Cypher\r\n";
                            }
                            default -> fail("Unexpected command: " + args.getFirst());
                        };
                        output.write(reply.getBytes(StandardCharsets.UTF_8));
                        output.flush();
                    }
                }
                return null;
            });
            var provider = new FalkorDBProvider();
            String url = "redis://127.0.0.1:" + server.getLocalPort();
            try (var conn = provider.connect(url, null, null, Map.of("graph", "그래프"))) {
                var result = provider.executeQuery(conn, cypher, Map.of());
                assertEquals(List.of(Map.of("name", "한글", "ok", false)), result.records());
                var error = assertThrows(NoSqlException.class,
                    () -> provider.executeQuery(conn, "INVALID", Map.of()));
                assertEquals("QUERY_ERROR", error.getErrorCode());
                assertTrue(error.getMessage().contains("Invalid Cypher"));
            } finally {
                exchange.get(6, TimeUnit.SECONDS);
            }
        }
    }

    private static List<String> readRequest(DataInputStream in) throws IOException {
        int count = length(in, '*');
        var args = new ArrayList<String>();
        for (int i = 0; i < count; i++) {
            byte[] data = in.readNBytes(length(in, '$'));
            assertEquals(0x0d0a, in.readUnsignedShort());
            args.add(new String(data, StandardCharsets.UTF_8));
        }
        return args;
    }

    private static int length(DataInputStream in, char prefix) throws IOException {
        assertEquals((int) prefix, in.readUnsignedByte());
        int length = 0;
        int next;
        while ((next = in.readUnsignedByte()) != '\r') {
            assertTrue(next >= '0' && next <= '9');
            length = length * 10 + (next - '0');
        }
        assertEquals(10, in.readUnsignedByte());
        return length;
    }
}
