package org.dbear.ipc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.connection.ConnectionContext.ConnectionInfo;
import org.dbear.driver.DriverDescriptor;
import org.dbear.handler.ConnectionRegistry;
import org.msgpack.jackson.dataformat.MessagePackFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;

public class StdioTransport {
    private static final Logger log = LoggerFactory.getLogger(StdioTransport.class);
    
    private final ConnectionRegistry connectionRegistry;
    private final String socketPath;
    private final DataInputStream input;
    private final DataOutputStream output;
    private final ObjectMapper mapper;
    private final Instant startTime;
    
    public StdioTransport(ConnectionRegistry connectionRegistry, String socketPath) {
        this.connectionRegistry = connectionRegistry;
        this.socketPath = socketPath;
        this.input = new DataInputStream(new BufferedInputStream(System.in));
        this.output = new DataOutputStream(new BufferedOutputStream(System.out));
        this.mapper = new ObjectMapper(new MessagePackFactory());
        this.startTime = Instant.now();
    }
    
    public void run() throws IOException {
        log.info("StdioTransport started (control channel only)");
        
        while (true) {
            try {
                byte[] lengthBytes = new byte[4];
                int totalRead = 0;
                while (totalRead < 4) {
                    int read = input.read(lengthBytes, totalRead, 4 - totalRead);
                    if (read == -1) {
                        if (totalRead == 0) {
                            log.info("End of input stream");
                            return;
                        }
                        throw new EOFException("Unexpected end of stream");
                    }
                    totalRead += read;
                }
                
                int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
                byte[] messageBytes = new byte[length];
                input.readFully(messageBytes);
                
                JsonNode request = mapper.readTree(messageBytes);
                JsonNode response = processControlMessage(request);
                
                byte[] responseBytes = mapper.writeValueAsBytes(response);
                ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                lengthBuffer.putInt(responseBytes.length);
                output.write(lengthBuffer.array());
                output.write(responseBytes);
                output.flush();
                
                if (request.get("type").asText().equals("shutdown")) {
                    log.info("Shutdown complete");
                    break;
                }
                
            } catch (EOFException e) {
                log.info("Client disconnected");
                break;
            } catch (Exception e) {
                log.error("Error processing control message", e);
                sendError("INTERNAL_ERROR", e.getMessage());
            }
        }
    }
    
    private JsonNode processControlMessage(JsonNode request) {
        String type = request.get("type").asText();
        log.debug("Control message: {}", type);
        
        return switch (type) {
            case "ping" -> handlePing();
            case "shutdown" -> handleShutdown(request);
            case "get_bridge_status" -> handleGetBridgeStatus();
            case "list_drivers" -> handleListDrivers();
            default -> createError("UNKNOWN_CONTROL_COMMAND", 
                "Unknown control command: " + type + ". Use socket for DB operations.");
        };
    }
    
    private JsonNode handlePing() {
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "pong");
        response.put("timestamp", System.currentTimeMillis());
        return response;
    }
    
    private JsonNode handleShutdown(JsonNode request) {
        boolean force = request.has("force") && request.get("force").asBoolean();
        int connectionCount = connectionRegistry.connectionCount();
        
        if (!force && connectionCount > 0) {
            log.warn("Shutdown requested but {} connections active", connectionCount);
        }
        
        connectionRegistry.closeAll();
        
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "success");
        ObjectNode data = mapper.createObjectNode();
        data.put("success", true);
        data.put("closed_connections", connectionCount);
        response.set("data", data);
        
        return response;
    }
    
    private JsonNode handleGetBridgeStatus() {
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "success");
        
        ObjectNode data = mapper.createObjectNode();
        
        long pid = ProcessHandle.current().pid();
        long uptimeSeconds = Instant.now().getEpochSecond() - startTime.getEpochSecond();
        long memoryUsed = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        
        data.put("pid", pid);
        data.put("uptime_seconds", uptimeSeconds);
        data.put("memory_used_bytes", memoryUsed);
        
        ArrayNode drivers = mapper.createArrayNode();
        for (DriverDescriptor driver : connectionRegistry.driverRegistry().list()) {
            ObjectNode driverNode = mapper.createObjectNode();
            driverNode.put("id", driver.id());
            driverNode.put("name", driver.name());
            driverNode.put("version", driver.version());
            driverNode.put("class_name", driver.className());
            driverNode.put("available", driver.isLoaded());
            drivers.add(driverNode);
        }
        data.set("loaded_drivers", drivers);
        
        ArrayNode connections = mapper.createArrayNode();
        for (ConnectionInfo info : connectionRegistry.listConnections()) {
            ObjectNode connNode = mapper.createObjectNode();
            connNode.put("connection_id", info.connectionId());
            connNode.put("driver", info.driver());
            connNode.put("database", info.database());
            connNode.put("state", info.state());
            connNode.put("connected_at", info.connectedAt());
            connNode.put("last_used_at", info.lastUsedAt());
            connections.add(connNode);
        }
        data.set("active_connections", connections);
        
        data.put("socket_listening", socketPath != null);
        data.put("socket_path", socketPath);
        
        response.set("data", data);
        return response;
    }
    
    private JsonNode handleListDrivers() {
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "success");
        
        ArrayNode drivers = mapper.createArrayNode();
        for (DriverDescriptor driver : connectionRegistry.driverRegistry().list()) {
            ObjectNode driverNode = mapper.createObjectNode();
            driverNode.put("id", driver.id());
            driverNode.put("name", driver.name());
            driverNode.put("version", driver.version());
            driverNode.put("class_name", driver.className());
            driverNode.put("default_port", driver.defaultPort());
            driverNode.put("url_template", driver.urlTemplate());
            driverNode.put("available", driver.isLoaded());
            drivers.add(driverNode);
        }
        
        ObjectNode data = mapper.createObjectNode();
        data.set("drivers", drivers);
        response.set("data", data);
        
        return response;
    }
    
    private JsonNode createError(String code, String message) {
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "error");
        response.put("code", code);
        response.put("message", message);
        return response;
    }
    
    private void sendError(String code, String message) {
        try {
            JsonNode error = createError(code, message);
            byte[] errorBytes = mapper.writeValueAsBytes(error);
            ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            lengthBuffer.putInt(errorBytes.length);
            output.write(lengthBuffer.array());
            output.write(errorBytes);
            output.flush();
        } catch (IOException e) {
            log.error("Failed to send error response", e);
        }
    }
}
