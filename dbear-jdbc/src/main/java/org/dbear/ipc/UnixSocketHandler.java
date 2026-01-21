package org.dbear.ipc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.connection.ConnectionManager;
import org.newsclub.net.unix.AFUNIXServerSocket;
import org.newsclub.net.unix.AFUNIXSocket;
import org.newsclub.net.unix.AFUNIXSocketAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UnixSocketHandler implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(UnixSocketHandler.class);

    private final Path socketPath;
    private final ConnectionManager connectionManager;
    private final ObjectMapper mapper;
    private final ExecutorService executor;
    private volatile boolean running;
    private AFUNIXServerSocket serverSocket;

    public UnixSocketHandler(Path socketPath, ConnectionManager connectionManager) {
        this.socketPath = socketPath;
        this.connectionManager = connectionManager;
        this.mapper = new ObjectMapper();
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
                long requestId = request.get("id").asLong();
                String type = request.get("type").asText();

                log.debug("Received socket request {}: {}", requestId, type);

                JsonNode response = processRequest(requestId, type, request.get("data"));

                byte[] responseBytes = mapper.writeValueAsBytes(response);
                ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                lengthBuffer.putInt(responseBytes.length);

                synchronized (output) {
                    output.write(lengthBuffer.array());
                    output.write(responseBytes);
                    output.flush();
                }

                log.debug("Sent socket response {}", requestId);
            }
        } catch (IOException e) {
            if (running) {
                log.error("Error handling client", e);
            }
        }
    }

    private JsonNode processRequest(long requestId, String type, JsonNode data) {
        try {
            return switch (type) {
                case "ping" -> createResponse(requestId, "pong", null);
                case "connect" -> handleConnect(requestId, data);
                case "disconnect" -> handleDisconnect(requestId, data);
                case "execute_query" -> handleExecuteQuery(requestId, data);
                case "fetch_more" -> handleFetchMore(requestId, data);
                case "get_metadata" -> handleGetMetadata(requestId, data);
                default -> createErrorResponse(requestId, "UNKNOWN_REQUEST", "Unknown request type: " + type);
            };
        } catch (SQLException e) {
            log.error("SQL error processing {}", type, e);
            return createErrorResponse(requestId, "SQL_ERROR", e.getMessage());
        } catch (Exception e) {
            log.error("Error processing {}", type, e);
            return createErrorResponse(requestId, "INTERNAL_ERROR", e.getMessage());
        }
    }

    private JsonNode handleConnect(long requestId, JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String driver = data.get("driver").asText();
        String host = data.has("host") ? data.get("host").asText() : "localhost";
        int port = data.has("port") ? data.get("port").asInt() : 0;
        String database = data.get("database").asText();
        String user = data.has("user") && !data.get("user").isNull() ? data.get("user").asText() : null;
        String password = data.has("password") && !data.get("password").isNull() ? data.get("password").asText() : null;

        Map<String, String> properties = new HashMap<>();
        connectionManager.connect(connectionId, driver, host, port, database, user, password, properties);

        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("status", "connected");

        return createResponse(requestId, "connected", result);
    }

    private JsonNode handleDisconnect(long requestId, JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        connectionManager.disconnect(connectionId);

        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("status", "disconnected");

        return createResponse(requestId, "disconnected", result);
    }

    private JsonNode handleExecuteQuery(long requestId, JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String sql = data.get("sql").asText();
        int fetchSize = data.has("fetch_size") ? data.get("fetch_size").asInt() : 1000;

        Connection conn = connectionManager.getConnection(connectionId);
        if (conn == null) {
            return createErrorResponse(requestId, "NOT_CONNECTED", "Connection not found: " + connectionId);
        }

        Statement stmt = conn.createStatement();
        stmt.setFetchSize(fetchSize);

        boolean isResultSet = stmt.execute(sql);

        if (isResultSet) {
            ResultSet rs = stmt.getResultSet();
            connectionManager.setCurrentResultSet(connectionId, rs);
            ObjectNode result = buildQueryResult(rs, fetchSize);
            return createResponse(requestId, "query_result", result);
        } else {
            int updateCount = stmt.getUpdateCount();
            ObjectNode result = mapper.createObjectNode();
            result.put("update_count", updateCount);
            result.put("row_count", 0);
            result.put("has_more", false);
            result.set("columns", mapper.createArrayNode());
            result.set("rows", mapper.createArrayNode());
            return createResponse(requestId, "query_result", result);
        }
    }

    private JsonNode handleFetchMore(long requestId, JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        int fetchSize = data.has("fetch_size") ? data.get("fetch_size").asInt() : 1000;

        ResultSet rs = connectionManager.getCurrentResultSet(connectionId);
        if (rs == null) {
            return createErrorResponse(requestId, "NO_RESULT_SET", "No active result set for connection: " + connectionId);
        }

        ObjectNode result = buildQueryResult(rs, fetchSize);
        return createResponse(requestId, "query_result", result);
    }

    private JsonNode handleGetMetadata(long requestId, JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String metadataType = data.get("metadata_type").asText();

        Connection conn = connectionManager.getConnection(connectionId);
        if (conn == null) {
            return createErrorResponse(requestId, "NOT_CONNECTED", "Connection not found: " + connectionId);
        }

        DatabaseMetaData meta = conn.getMetaData();
        ObjectNode result = mapper.createObjectNode();

        switch (metadataType) {
            case "schemas" -> {
                ArrayNode schemas = mapper.createArrayNode();
                try (ResultSet rs = meta.getSchemas()) {
                    while (rs.next()) {
                        ObjectNode schema = mapper.createObjectNode();
                        schema.put("name", rs.getString("TABLE_SCHEM"));
                        schemas.add(schema);
                    }
                }
                result.set("schemas", schemas);
            }
            case "tables" -> {
                String schema = data.has("schema") && !data.get("schema").isNull()
                    ? data.get("schema").asText() : null;
                ArrayNode tables = mapper.createArrayNode();
                try (ResultSet rs = meta.getTables(null, schema, "%", new String[]{"TABLE", "VIEW"})) {
                    while (rs.next()) {
                        ObjectNode table = mapper.createObjectNode();
                        table.put("name", rs.getString("TABLE_NAME"));
                        table.put("type", rs.getString("TABLE_TYPE"));
                        table.put("schema", rs.getString("TABLE_SCHEM"));
                        tables.add(table);
                    }
                }
                result.set("tables", tables);
            }
            case "columns" -> {
                String schema = data.has("schema") && !data.get("schema").isNull()
                    ? data.get("schema").asText() : null;
                String table = data.has("table") && !data.get("table").isNull()
                    ? data.get("table").asText() : null;
                ArrayNode columns = mapper.createArrayNode();
                try (ResultSet rs = meta.getColumns(null, schema, table, "%")) {
                    while (rs.next()) {
                        ObjectNode column = mapper.createObjectNode();
                        column.put("name", rs.getString("COLUMN_NAME"));
                        column.put("type", rs.getString("TYPE_NAME"));
                        column.put("nullable", rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls);
                        column.put("size", rs.getInt("COLUMN_SIZE"));
                        columns.add(column);
                    }
                }
                result.set("columns", columns);
            }
        }

        return createResponse(requestId, "metadata", result);
    }

    private ObjectNode buildQueryResult(ResultSet rs, int fetchSize) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int columnCount = meta.getColumnCount();

        ArrayNode columns = mapper.createArrayNode();
        for (int i = 1; i <= columnCount; i++) {
            ObjectNode column = mapper.createObjectNode();
            column.put("name", meta.getColumnName(i));
            column.put("label", meta.getColumnLabel(i));
            column.put("type_name", meta.getColumnTypeName(i));
            column.put("sql_type", meta.getColumnType(i));
            column.put("nullable", meta.isNullable(i) != ResultSetMetaData.columnNoNulls);
            columns.add(column);
        }

        ArrayNode rows = mapper.createArrayNode();
        int rowCount = 0;
        while (rs.next() && rowCount < fetchSize) {
            ArrayNode row = mapper.createArrayNode();
            for (int i = 1; i <= columnCount; i++) {
                Object value = rs.getObject(i);
                if (value == null) {
                    row.addNull();
                } else if (value instanceof Number || value instanceof Boolean) {
                    row.addPOJO(value);
                } else {
                    row.add(value.toString());
                }
            }
            rows.add(row);
            rowCount++;
        }

        boolean hasMore = !rs.isAfterLast();

        ObjectNode result = mapper.createObjectNode();
        result.set("columns", columns);
        result.set("rows", rows);
        result.put("row_count", rowCount);
        result.put("has_more", hasMore);

        return result;
    }

    private JsonNode createResponse(long requestId, String type, ObjectNode data) {
        ObjectNode response = mapper.createObjectNode();
        response.put("id", requestId);
        response.put("type", type);
        if (data != null) {
            response.set("data", data);
        }
        return response;
    }

    private JsonNode createErrorResponse(long requestId, String code, String message) {
        ObjectNode response = mapper.createObjectNode();
        response.put("id", requestId);
        response.put("type", "error");
        ObjectNode error = mapper.createObjectNode();
        error.put("code", code);
        error.put("message", message);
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
