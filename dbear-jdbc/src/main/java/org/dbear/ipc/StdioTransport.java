package org.dbear.ipc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.connection.ConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.sql.*;
import java.util.*;

public class StdioTransport {
    private static final Logger log = LoggerFactory.getLogger(StdioTransport.class);

    private final ConnectionManager connectionManager;
    private final DataInputStream input;
    private final DataOutputStream output;
    private final ObjectMapper mapper;

    public StdioTransport(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
        this.input = new DataInputStream(new BufferedInputStream(System.in));
        this.output = new DataOutputStream(new BufferedOutputStream(System.out));
        this.mapper = new ObjectMapper();
    }

    public void run() throws IOException {
        log.info("StdioTransport started, waiting for messages...");
        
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
                        throw new EOFException("Unexpected end of stream while reading length");
                    }
                    totalRead += read;
                }

                int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
                log.debug("Reading message of length: {}", length);
                byte[] messageBytes = new byte[length];
                input.readFully(messageBytes);

                String message = new String(messageBytes);
                log.debug("Received message: {}", message);

                JsonNode request = mapper.readTree(messageBytes);
                JsonNode response = processMessage(request);

                byte[] responseBytes = mapper.writeValueAsBytes(response);
                ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                lengthBuffer.putInt(responseBytes.length);
                output.write(lengthBuffer.array());
                output.write(responseBytes);
                output.flush();

                log.debug("Sent response: {}", mapper.writeValueAsString(response));

            } catch (EOFException e) {
                log.info("Client disconnected");
                break;
            } catch (Exception e) {
                log.error("Error processing message", e);
                try {
                    JsonNode errorResponse = createErrorResponse("INTERNAL_ERROR", e.getMessage(), null);
                    byte[] errorBytes = mapper.writeValueAsBytes(errorResponse);
                    ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                    lengthBuffer.putInt(errorBytes.length);
                    output.write(lengthBuffer.array());
                    output.write(errorBytes);
                    output.flush();
                } catch (IOException ex) {
                    log.error("Failed to send error response", ex);
                }
            }
        }
    }

    private JsonNode processMessage(JsonNode request) {
        String type = request.get("type").asText();
        
        try {
            return switch (type) {
                case "ping" -> createPongResponse();
                case "shutdown" -> {
                    log.info("Shutdown requested");
                    yield createSuccessResponse(mapper.createObjectNode().put("shutdown", true));
                }
                case "connect" -> handleConnect(request);
                case "disconnect" -> handleDisconnect(request);
                case "test_connection" -> handleTestConnection(request);
                case "execute_query" -> handleExecuteQuery(request);
                case "fetch_more" -> handleFetchMore(request);
                case "execute_update" -> handleExecuteUpdate(request);
                case "cancel_query" -> handleCancelQuery(request);
                case "get_metadata" -> handleGetMetadata(request);
                case "get_completions" -> handleGetCompletions(request);
                default -> createErrorResponse("UNKNOWN_REQUEST", "Unknown request type: " + type, null);
            };
        } catch (SQLException e) {
            log.error("SQL error processing {}", type, e);
            return createErrorResponse("SQL_ERROR", e.getMessage(), e.getSQLState());
        } catch (Exception e) {
            log.error("Error processing {}", type, e);
            return createErrorResponse("INTERNAL_ERROR", e.getMessage(), null);
        }
    }

    private JsonNode handleConnect(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();
        String driver = request.get("driver").asText();
        String url = request.get("url").asText();
        String user = request.has("user") && !request.get("user").isNull() 
            ? request.get("user").asText() : null;
        String password = request.has("password") && !request.get("password").isNull() 
            ? request.get("password").asText() : null;

        Map<String, String> properties = new HashMap<>();
        if (request.has("properties")) {
            JsonNode propsNode = request.get("properties");
            propsNode.fields().forEachRemaining(entry -> 
                properties.put(entry.getKey(), entry.getValue().asText()));
        }

        String host = extractHost(url);
        int port = extractPort(url);
        String database = extractDatabase(url, driver);

        connectionManager.connect(connectionId, driver, host, port, database, user, password, properties);

        ObjectNode data = mapper.createObjectNode();
        data.put("connection_id", connectionId);
        data.put("status", "connected");
        data.put("driver", driver);
        data.put("url", url);

        return createSuccessResponse(data);
    }

    private JsonNode handleDisconnect(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();
        connectionManager.disconnect(connectionId);

        ObjectNode data = mapper.createObjectNode();
        data.put("connection_id", connectionId);
        data.put("status", "disconnected");

        return createSuccessResponse(data);
    }

    private JsonNode handleTestConnection(JsonNode request) throws SQLException {
        String driver = request.get("driver").asText();
        String url = request.get("url").asText();
        String user = request.has("user") && !request.get("user").isNull() 
            ? request.get("user").asText() : null;
        String password = request.has("password") && !request.get("password").isNull() 
            ? request.get("password").asText() : null;

        Properties props = new Properties();
        if (user != null) props.setProperty("user", user);
        if (password != null) props.setProperty("password", password);

        try (Connection conn = DriverManager.getConnection(url, props)) {
            ObjectNode data = mapper.createObjectNode();
            data.put("status", "ok");
            data.put("message", "Connection successful");
            data.put("database_product", conn.getMetaData().getDatabaseProductName());
            data.put("database_version", conn.getMetaData().getDatabaseProductVersion());
            return createSuccessResponse(data);
        }
    }

    private JsonNode handleExecuteQuery(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();
        String sql = request.get("sql").asText();
        int fetchSize = request.has("fetch_size") ? request.get("fetch_size").asInt() : 1000;

        Connection conn = connectionManager.getConnection(connectionId);
        if (conn == null) {
            return createErrorResponse("NOT_CONNECTED", "Connection not found: " + connectionId, null);
        }

        Statement stmt = conn.createStatement();
        stmt.setFetchSize(fetchSize);

        boolean isResultSet = stmt.execute(sql);
        
        if (isResultSet) {
            ResultSet rs = stmt.getResultSet();
            connectionManager.setCurrentResultSet(connectionId, rs);
            
            ObjectNode data = buildQueryResult(rs, fetchSize);
            return createSuccessResponse(data);
        } else {
            int updateCount = stmt.getUpdateCount();
            ObjectNode data = mapper.createObjectNode();
            data.put("update_count", updateCount);
            data.put("row_count", 0);
            data.put("has_more", false);
            data.set("columns", mapper.createArrayNode());
            data.set("rows", mapper.createArrayNode());
            return createSuccessResponse(data);
        }
    }

    private JsonNode handleFetchMore(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();
        int fetchSize = request.has("fetch_size") ? request.get("fetch_size").asInt() : 1000;

        ResultSet rs = connectionManager.getCurrentResultSet(connectionId);
        if (rs == null) {
            return createErrorResponse("NO_RESULT_SET", "No active result set for connection: " + connectionId, null);
        }

        ObjectNode data = buildQueryResult(rs, fetchSize);
        return createSuccessResponse(data);
    }

    private JsonNode handleExecuteUpdate(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();
        String sql = request.get("sql").asText();

        Connection conn = connectionManager.getConnection(connectionId);
        if (conn == null) {
            return createErrorResponse("NOT_CONNECTED", "Connection not found: " + connectionId, null);
        }

        try (Statement stmt = conn.createStatement()) {
            int updateCount = stmt.executeUpdate(sql);
            
            ObjectNode data = mapper.createObjectNode();
            data.put("update_count", updateCount);
            return createSuccessResponse(data);
        }
    }

    private JsonNode handleCancelQuery(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();
        
        ResultSet rs = connectionManager.getCurrentResultSet(connectionId);
        if (rs != null) {
            Statement stmt = rs.getStatement();
            if (stmt != null) {
                stmt.cancel();
            }
        }

        ObjectNode data = mapper.createObjectNode();
        data.put("cancelled", true);
        return createSuccessResponse(data);
    }

    private JsonNode handleGetMetadata(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();
        String metadataType = request.get("metadata_type").get("type").asText();

        Connection conn = connectionManager.getConnection(connectionId);
        if (conn == null) {
            return createErrorResponse("NOT_CONNECTED", "Connection not found: " + connectionId, null);
        }

        DatabaseMetaData meta = conn.getMetaData();
        ObjectNode data = mapper.createObjectNode();

        switch (metadataType) {
            case "catalogs" -> {
                ArrayNode catalogs = mapper.createArrayNode();
                try (ResultSet rs = meta.getCatalogs()) {
                    while (rs.next()) {
                        ObjectNode catalog = mapper.createObjectNode();
                        catalog.put("name", rs.getString("TABLE_CAT"));
                        catalogs.add(catalog);
                    }
                }
                data.set("catalogs", catalogs);
            }
            case "schemas" -> {
                ArrayNode schemas = mapper.createArrayNode();
                try (ResultSet rs = meta.getSchemas()) {
                    while (rs.next()) {
                        ObjectNode schema = mapper.createObjectNode();
                        schema.put("name", rs.getString("TABLE_SCHEM"));
                        schemas.add(schema);
                    }
                }
                data.set("schemas", schemas);
            }
            case "tables" -> {
                String schema = request.has("schema") && !request.get("schema").isNull() 
                    ? request.get("schema").asText() : null;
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
                data.set("tables", tables);
            }
            case "columns" -> {
                String schema = request.has("schema") && !request.get("schema").isNull() 
                    ? request.get("schema").asText() : null;
                String table = request.has("table") && !request.get("table").isNull() 
                    ? request.get("table").asText() : null;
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
                data.set("columns", columns);
            }
        }

        return createSuccessResponse(data);
    }

    private JsonNode handleGetCompletions(JsonNode request) throws SQLException {
        String connectionId = request.get("connection_id").asText();

        Connection conn = connectionManager.getConnection(connectionId);
        if (conn == null) {
            return createErrorResponse("NOT_CONNECTED", "Connection not found: " + connectionId, null);
        }

        DatabaseMetaData meta = conn.getMetaData();
        ObjectNode data = mapper.createObjectNode();

        ArrayNode tables = mapper.createArrayNode();
        try (ResultSet rs = meta.getTables(null, null, "%", new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                tables.add(rs.getString("TABLE_NAME"));
            }
        }
        data.set("tables", tables);

        ArrayNode keywords = mapper.createArrayNode();
        String[] sqlKeywords = {"SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "IN", "LIKE",
            "ORDER", "BY", "ASC", "DESC", "LIMIT", "OFFSET", "GROUP", "HAVING",
            "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON", "INSERT", "INTO",
            "VALUES", "UPDATE", "SET", "DELETE", "CREATE", "TABLE", "ALTER", "DROP"};
        for (String kw : sqlKeywords) {
            keywords.add(kw);
        }
        data.set("keywords", keywords);

        return createSuccessResponse(data);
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
            column.put("auto_increment", meta.isAutoIncrement(i));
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

        ObjectNode data = mapper.createObjectNode();
        data.set("columns", columns);
        data.set("rows", rows);
        data.put("row_count", rowCount);
        data.put("has_more", hasMore);

        return data;
    }

    private JsonNode createSuccessResponse(ObjectNode data) {
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "success");
        response.set("data", data);
        return response;
    }

    private JsonNode createErrorResponse(String code, String message, String sqlState) {
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "error");
        response.put("code", code);
        response.put("message", message);
        if (sqlState != null) {
            response.put("sql_state", sqlState);
        }
        return response;
    }

    private JsonNode createPongResponse() {
        ObjectNode response = mapper.createObjectNode();
        response.put("type", "pong");
        return response;
    }

    private String extractHost(String url) {
        if (url.contains("://")) {
            String[] parts = url.split("://")[1].split("/");
            if (parts[0].contains(":")) {
                return parts[0].split(":")[0];
            }
            return parts[0];
        }
        return "localhost";
    }

    private int extractPort(String url) {
        if (url.contains("://")) {
            String[] parts = url.split("://")[1].split("/");
            if (parts[0].contains(":")) {
                return Integer.parseInt(parts[0].split(":")[1]);
            }
        }
        return 0;
    }

    private String extractDatabase(String url, String driver) {
        if (driver.equals("sqlite")) {
            return url.substring(url.lastIndexOf(":") + 1);
        }
        if (url.contains("/")) {
            String[] parts = url.split("/");
            return parts[parts.length - 1].split("\\?")[0];
        }
        return "";
    }
}
