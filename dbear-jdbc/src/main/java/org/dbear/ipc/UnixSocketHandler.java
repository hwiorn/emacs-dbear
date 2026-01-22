package org.dbear.ipc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.handler.RequestHandler;
import org.msgpack.jackson.dataformat.MessagePackFactory;
import org.newsclub.net.unix.AFUNIXServerSocket;
import org.newsclub.net.unix.AFUNIXSocket;
import org.newsclub.net.unix.AFUNIXSocketAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UnixSocketHandler implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(UnixSocketHandler.class);
    
    private final Path socketPath;
    private final RequestHandler requestHandler;
    private final ObjectMapper mapper;
    private final ExecutorService executor;
    private volatile boolean running;
    private AFUNIXServerSocket serverSocket;
    
    public UnixSocketHandler(Path socketPath, RequestHandler requestHandler) {
        this.socketPath = socketPath;
        this.requestHandler = requestHandler;
        this.mapper = requestHandler.mapper();
        this.executor = Executors.newCachedThreadPool();
    }
    
    public void run() throws IOException {
        File socketFile = socketPath.toFile();
        if (socketFile.exists()) {
            socketFile.delete();
        }
        
        serverSocket = AFUNIXServerSocket.newInstance();
        serverSocket.bind(AFUNIXSocketAddress.of(socketPath));
        running = true;
        
        log.info("Unix socket server listening on: {}", socketPath);
        
        while (running) {
            try {
                AFUNIXSocket clientSocket = serverSocket.accept();
                log.debug("Client connected to Unix socket");
                executor.submit(() -> handleClient(clientSocket));
            } catch (IOException e) {
                if (running) {
                    log.error("Error accepting connection", e);
                }
            }
        }
    }
    
    private void handleClient(AFUNIXSocket socket) {
        try (socket;
             DataInputStream input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
             DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()))) {
            
            while (running && !socket.isClosed()) {
                byte[] lengthBytes = new byte[4];
                int read = input.read(lengthBytes);
                if (read < 4) {
                    if (read == -1) {
                        log.debug("Client disconnected");
                        break;
                    }
                    continue;
                }
                
                int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
                byte[] messageBytes = new byte[length];
                input.readFully(messageBytes);
                
                JsonNode request = mapper.readTree(messageBytes);
                log.info("Received request JSON: {}", request);
                
                JsonNode idNode = request.get("id");
                JsonNode typeNode = request.get("type");
                if (idNode == null || typeNode == null) {
                    log.error("Missing required fields. id={}, type={}", idNode, typeNode);
                    log.error("Request keys: {}", request.fieldNames());
                }
                
                long requestId = idNode != null ? idNode.asLong() : 0;
                String type = typeNode != null ? typeNode.asText() : "unknown";
                JsonNode data = request.get("data");
                
                log.debug("Socket request {}: {}", requestId, type);
                
                JsonNode response = processRequest(requestId, type, data);
                
                byte[] responseBytes = mapper.writeValueAsBytes(response);
                ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                lengthBuffer.putInt(responseBytes.length);
                
                synchronized (output) {
                    output.write(lengthBuffer.array());
                    output.write(responseBytes);
                    output.flush();
                }
                
                log.debug("Socket response {}", requestId);
            }
        } catch (IOException e) {
            if (running) {
                log.error("Error handling client", e);
            }
        }
    }
    
    private JsonNode processRequest(long requestId, String type, JsonNode data) {
        try {
            JsonNode result = switch (type) {
                case "connect" -> requestHandler.handleConnect(data);
                case "disconnect" -> requestHandler.handleDisconnect(data);
                case "get_connection_info" -> requestHandler.handleGetConnectionInfo(data);
                case "execute_query" -> requestHandler.handleExecuteQuery(data);
                case "fetch_more" -> requestHandler.handleFetchMore(data);
                case "cancel_query" -> requestHandler.handleCancelQuery(data);
                case "get_metadata" -> requestHandler.handleGetMetadata(data);
                case "get_completions" -> requestHandler.handleGetCompletions(data);
                case "begin_transaction" -> requestHandler.handleBeginTransaction(data);
                case "commit" -> requestHandler.handleCommit(data);
                case "rollback" -> requestHandler.handleRollback(data);
                case "check_driver" -> requestHandler.handleCheckDriver(data);
                case "download_driver" -> requestHandler.handleDownloadDriver(data);
                case "list_drivers" -> requestHandler.handleListDrivers();
                default -> throw new IllegalArgumentException("Unknown request type: " + type);
            };
            
            return createResponse(requestId, type, result);
            
        } catch (SQLException e) {
            log.error("SQL error processing {}", type, e);
            return createErrorResponse(requestId, "SQL_ERROR", e.getMessage(), e.getSQLState());
        } catch (IllegalArgumentException e) {
            log.warn("Unknown request type: {}", type);
            return createErrorResponse(requestId, "UNKNOWN_REQUEST", e.getMessage(), null);
        } catch (Exception e) {
            log.error("Error processing {}", type, e);
            return createErrorResponse(requestId, "INTERNAL_ERROR", e.getMessage(), null);
        }
    }
    
    private JsonNode createResponse(long requestId, String type, JsonNode data) {
        ObjectNode response = mapper.createObjectNode();
        response.put("id", requestId);
        response.put("type", type + "_response");
        response.set("data", data);
        return response;
    }
    
    private JsonNode createErrorResponse(long requestId, String code, String message, String sqlState) {
        ObjectNode response = mapper.createObjectNode();
        response.put("id", requestId);
        response.put("type", "error");
        ObjectNode error = mapper.createObjectNode();
        error.put("code", code);
        error.put("message", message);
        if (sqlState != null) {
            error.put("sql_state", sqlState);
        }
        response.set("error", error);
        return response;
    }
    
    @Override
    public void close() throws IOException {
        running = false;
        if (serverSocket != null) {
            serverSocket.close();
        }
        executor.shutdown();
        log.info("Unix socket handler closed");
    }
}
