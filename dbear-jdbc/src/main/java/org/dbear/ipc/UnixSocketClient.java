package org.dbear.ipc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.newsclub.net.unix.AFUNIXSocket;
import org.newsclub.net.unix.AFUNIXSocketAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public class UnixSocketClient implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(UnixSocketClient.class);

    private final Path socketPath;
    private final ObjectMapper mapper;
    private final ExecutorService executor;
    private final Map<Long, CompletableFuture<JsonNode>> pendingRequests;
    private final AtomicLong requestIdCounter;

    private AFUNIXSocket socket;
    private DataInputStream input;
    private DataOutputStream output;
    private volatile boolean running;
    private Thread readerThread;

    public UnixSocketClient(Path socketPath) {
        this.socketPath = socketPath;
        this.mapper = new ObjectMapper();
        this.executor = Executors.newWorkStealingPool();
        this.pendingRequests = new ConcurrentHashMap<>();
        this.requestIdCounter = new AtomicLong(1);
    }

    public void connect() throws IOException {
        socket = AFUNIXSocket.newInstance();
        socket.connect(AFUNIXSocketAddress.of(socketPath));
        input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        running = true;

        readerThread = new Thread(this::readResponses, "UnixSocket-Reader");
        readerThread.setDaemon(true);
        readerThread.start();

        log.info("Connected to Unix socket: {}", socketPath);
    }

    private void readResponses() {
        while (running) {
            try {
                byte[] lengthBytes = new byte[4];
                int read = input.read(lengthBytes);
                if (read < 4) {
                    if (read == -1) {
                        log.info("Socket closed by server");
                        break;
                    }
                    continue;
                }

                int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
                byte[] messageBytes = new byte[length];
                input.readFully(messageBytes);

                JsonNode response = mapper.readTree(messageBytes);
                long requestId = response.get("id").asLong();

                CompletableFuture<JsonNode> future = pendingRequests.remove(requestId);
                if (future != null) {
                    future.complete(response);
                } else {
                    log.warn("Received response for unknown request ID: {}", requestId);
                }

            } catch (IOException e) {
                if (running) {
                    log.error("Error reading response", e);
                }
                break;
            }
        }
    }

    public CompletableFuture<JsonNode> sendRequest(String type, ObjectNode data) {
        long requestId = requestIdCounter.getAndIncrement();
        
        ObjectNode request = mapper.createObjectNode();
        request.put("id", requestId);
        request.put("type", type);
        if (data != null) {
            request.set("data", data);
        }

        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        pendingRequests.put(requestId, future);

        executor.submit(() -> {
            try {
                byte[] messageBytes = mapper.writeValueAsBytes(request);
                ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                lengthBuffer.putInt(messageBytes.length);

                synchronized (output) {
                    output.write(lengthBuffer.array());
                    output.write(messageBytes);
                    output.flush();
                }

                log.debug("Sent request {}: {}", requestId, type);

            } catch (IOException e) {
                pendingRequests.remove(requestId);
                future.completeExceptionally(e);
            }
        });

        return future;
    }

    public CompletableFuture<JsonNode> ping() {
        return sendRequest("ping", null);
    }

    public CompletableFuture<JsonNode> connect(String connectionId, String driver, 
                                                String host, int port, String database,
                                                String user, String password) {
        ObjectNode data = mapper.createObjectNode();
        data.put("connection_id", connectionId);
        data.put("driver", driver);
        data.put("host", host);
        data.put("port", port);
        data.put("database", database);
        if (user != null) data.put("user", user);
        if (password != null) data.put("password", password);
        return sendRequest("connect", data);
    }

    public CompletableFuture<JsonNode> executeQuery(String connectionId, String sql) {
        ObjectNode data = mapper.createObjectNode();
        data.put("connection_id", connectionId);
        data.put("sql", sql);
        return sendRequest("execute_query", data);
    }

    public CompletableFuture<JsonNode> disconnect(String connectionId) {
        ObjectNode data = mapper.createObjectNode();
        data.put("connection_id", connectionId);
        return sendRequest("disconnect", data);
    }

    @Override
    public void close() throws IOException {
        running = false;
        
        for (CompletableFuture<JsonNode> future : pendingRequests.values()) {
            future.completeExceptionally(new IOException("Client closed"));
        }
        pendingRequests.clear();

        if (readerThread != null) {
            readerThread.interrupt();
        }

        if (socket != null) {
            socket.close();
        }

        executor.shutdown();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        log.info("Unix socket client closed");
    }
}
