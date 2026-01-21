package org.dbear.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.connection.ConnectionContext;
import org.dbear.connection.ConnectionContext.ConnectionInfo;
import org.dbear.driver.DriverDescriptor;
import org.dbear.driver.MavenDownloader;
import org.msgpack.jackson.dataformat.MessagePackFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

public class RequestHandler {
    private static final Logger log = LoggerFactory.getLogger(RequestHandler.class);
    
    private final ConnectionRegistry connectionRegistry;
    private final ObjectMapper mapper;
    
    public RequestHandler(ConnectionRegistry connectionRegistry) {
        this.connectionRegistry = connectionRegistry;
        this.mapper = new ObjectMapper(new MessagePackFactory());
    }
    
    public ObjectMapper mapper() {
        return mapper;
    }
    
    public JsonNode handleConnect(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String driver = data.get("driver").asText();
        String host = data.has("host") ? data.get("host").asText() : "localhost";
        int port = data.has("port") ? data.get("port").asInt() : 0;
        String database = data.get("database").asText();
        String user = optionalString(data, "user");
        String password = optionalString(data, "password");
        
        DriverDescriptor driverDesc = connectionRegistry.driverRegistry().get(driver);
        if (driverDesc == null) {
            throw new SQLException("Unknown driver: " + driver);
        }
        
        if (!connectionRegistry.driverRegistry().isDriverAvailable(driver)) {
            ObjectNode result = mapper.createObjectNode();
            result.put("status", "driver_required");
            result.put("driver_id", driver);
            result.put("driver_name", driverDesc.name());
            
            ArrayNode artifacts = mapper.createArrayNode();
            for (String artifact : driverDesc.mavenArtifacts()) {
                artifacts.add(artifact);
            }
            result.set("maven_artifacts", artifacts);
            result.put("message", "Driver not installed: " + driverDesc.name());
            return result;
        }
        
        Map<String, String> properties = new HashMap<>();
        if (data.has("properties")) {
            data.get("properties").fields().forEachRemaining(e -> 
                properties.put(e.getKey(), e.getValue().asText()));
        }
        
        connectionRegistry.connect(connectionId, driver, host, port, database, user, password, properties);
        ConnectionInfo info = connectionRegistry.getConnectionInfo(connectionId);
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("status", "connected");
        result.set("info", connectionInfoToJson(info));
        
        return result;
    }
    
    public JsonNode handleDisconnect(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        connectionRegistry.disconnect(connectionId);
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("success", true);
        
        return result;
    }
    
    public JsonNode handleGetConnectionInfo(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        ConnectionInfo info = connectionRegistry.getConnectionInfo(connectionId);
        
        if (info == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        return connectionInfoToJson(info);
    }
    
    public JsonNode handleExecuteQuery(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String sql = data.get("sql").asText();
        int fetchSize = data.has("fetch_size") ? data.get("fetch_size").asInt() : 1000;
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ctx.markBusy();
        try {
            ctx.clearResultSet();
            
            Statement stmt = ctx.connection().createStatement();
            stmt.setFetchSize(fetchSize);
            ctx.addStatement(stmt);
            
            boolean isResultSet = stmt.execute(sql);
            
            ObjectNode result = mapper.createObjectNode();
            result.put("connection_id", connectionId);
            
            if (isResultSet) {
                ResultSet rs = stmt.getResultSet();
                String cursorId = UUID.randomUUID().toString();
                ctx.setCurrentResultSet(rs, cursorId);
                
                ObjectNode queryResult = buildQueryResult(rs, fetchSize, cursorId);
                result.set("query_result", queryResult);
            } else {
                int updateCount = stmt.getUpdateCount();
                ObjectNode updateResult = mapper.createObjectNode();
                updateResult.put("affected_rows", updateCount);
                result.set("update_result", updateResult);
                
                stmt.close();
                ctx.removeStatement(stmt);
            }
            
            ctx.markIdle();
            return result;
            
        } catch (SQLException e) {
            ctx.markError();
            throw e;
        }
    }
    
    public JsonNode handleFetchMore(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String cursorId = optionalString(data, "cursor_id");
        int fetchSize = data.has("fetch_size") ? data.get("fetch_size").asInt() : 1000;
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ResultSet rs = ctx.currentResultSet();
        if (rs == null) {
            throw new SQLException("No active result set for connection: " + connectionId);
        }
        
        if (cursorId != null && !cursorId.equals(ctx.currentCursorId())) {
            throw new SQLException("Cursor ID mismatch");
        }
        
        ctx.markBusy();
        try {
            ObjectNode result = mapper.createObjectNode();
            result.put("connection_id", connectionId);
            
            ArrayNode rows = mapper.createArrayNode();
            int rowCount = fetchRows(rs, rows, fetchSize);
            boolean hasMore = !rs.isAfterLast();
            
            result.set("rows", rows);
            result.put("row_count", rowCount);
            result.put("has_more", hasMore);
            
            if (!hasMore) {
                ctx.clearResultSet();
            }
            
            ctx.markIdle();
            return result;
            
        } catch (SQLException e) {
            ctx.markError();
            throw e;
        }
    }
    
    public JsonNode handleCancelQuery(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ResultSet rs = ctx.currentResultSet();
        if (rs != null) {
            Statement stmt = rs.getStatement();
            if (stmt != null) {
                stmt.cancel();
            }
        }
        ctx.clearResultSet();
        ctx.markIdle();
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("cancelled", true);
        
        return result;
    }
    
    public JsonNode handleGetMetadata(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String metadataType = data.get("metadata_type").asText();
        String catalog = optionalString(data, "catalog");
        String schema = optionalString(data, "schema");
        String table = optionalString(data, "table");
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ctx.touch();
        DatabaseMetaData meta = ctx.connection().getMetaData();
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("metadata_type", metadataType);
        
        switch (metadataType) {
            case "catalogs" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getCatalogs()) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("name", rs.getString("TABLE_CAT"));
                        items.add(item);
                    }
                }
                result.set("catalogs", items);
            }
            case "schemas" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getSchemas(catalog, null)) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("TABLE_CATALOG"));
                        item.put("name", rs.getString("TABLE_SCHEM"));
                        items.add(item);
                    }
                }
                result.set("schemas", items);
            }
            case "tables" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("TABLE_CAT"));
                        item.put("schema", rs.getString("TABLE_SCHEM"));
                        item.put("name", rs.getString("TABLE_NAME"));
                        item.put("table_type", rs.getString("TABLE_TYPE"));
                        item.put("remarks", rs.getString("REMARKS"));
                        items.add(item);
                    }
                }
                result.set("tables", items);
            }
            case "columns" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getColumns(catalog, schema, table, "%")) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("TABLE_CAT"));
                        item.put("schema", rs.getString("TABLE_SCHEM"));
                        item.put("table", rs.getString("TABLE_NAME"));
                        item.put("name", rs.getString("COLUMN_NAME"));
                        item.put("type_name", rs.getString("TYPE_NAME"));
                        item.put("sql_type", rs.getInt("DATA_TYPE"));
                        item.put("size", rs.getInt("COLUMN_SIZE"));
                        item.put("decimal_digits", rs.getInt("DECIMAL_DIGITS"));
                        item.put("nullable", rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls);
                        item.put("default_value", rs.getString("COLUMN_DEF"));
                        item.put("auto_increment", "YES".equals(rs.getString("IS_AUTOINCREMENT")));
                        item.put("ordinal_position", rs.getInt("ORDINAL_POSITION"));
                        items.add(item);
                    }
                }
                result.set("columns", items);
            }
            case "indexes" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getIndexInfo(catalog, schema, table, false, false)) {
                    Map<String, ObjectNode> indexMap = new HashMap<>();
                    while (rs.next()) {
                        String indexName = rs.getString("INDEX_NAME");
                        if (indexName == null) continue;
                        
                        ObjectNode item = indexMap.computeIfAbsent(indexName, k -> {
                            ObjectNode node = mapper.createObjectNode();
                            try {
                                node.put("catalog", rs.getString("TABLE_CAT"));
                                node.put("schema", rs.getString("TABLE_SCHEM"));
                                node.put("table", rs.getString("TABLE_NAME"));
                                node.put("name", indexName);
                                node.put("unique", !rs.getBoolean("NON_UNIQUE"));
                                node.set("columns", mapper.createArrayNode());
                            } catch (SQLException ignored) {}
                            return node;
                        });
                        ((ArrayNode) item.get("columns")).add(rs.getString("COLUMN_NAME"));
                    }
                    indexMap.values().forEach(items::add);
                }
                result.set("indexes", items);
            }
            case "views" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getTables(catalog, schema, "%", new String[]{"VIEW"})) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("TABLE_CAT"));
                        item.put("schema", rs.getString("TABLE_SCHEM"));
                        item.put("name", rs.getString("TABLE_NAME"));
                        item.put("remarks", rs.getString("REMARKS"));
                        items.add(item);
                    }
                }
                result.set("views", items);
            }
            case "materialized_views" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getTables(catalog, schema, "%", new String[]{"MATERIALIZED VIEW"})) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("TABLE_CAT"));
                        item.put("schema", rs.getString("TABLE_SCHEM"));
                        item.put("name", rs.getString("TABLE_NAME"));
                        item.put("remarks", rs.getString("REMARKS"));
                        items.add(item);
                    }
                }
                result.set("materialized_views", items);
            }
            case "primary_keys" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getPrimaryKeys(catalog, schema, table)) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("TABLE_CAT"));
                        item.put("schema", rs.getString("TABLE_SCHEM"));
                        item.put("table", rs.getString("TABLE_NAME"));
                        item.put("column", rs.getString("COLUMN_NAME"));
                        item.put("key_seq", rs.getInt("KEY_SEQ"));
                        item.put("pk_name", rs.getString("PK_NAME"));
                        items.add(item);
                    }
                }
                result.set("primary_keys", items);
            }
            case "foreign_keys" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getImportedKeys(catalog, schema, table)) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("pk_catalog", rs.getString("PKTABLE_CAT"));
                        item.put("pk_schema", rs.getString("PKTABLE_SCHEM"));
                        item.put("pk_table", rs.getString("PKTABLE_NAME"));
                        item.put("pk_column", rs.getString("PKCOLUMN_NAME"));
                        item.put("fk_catalog", rs.getString("FKTABLE_CAT"));
                        item.put("fk_schema", rs.getString("FKTABLE_SCHEM"));
                        item.put("fk_table", rs.getString("FKTABLE_NAME"));
                        item.put("fk_column", rs.getString("FKCOLUMN_NAME"));
                        item.put("key_seq", rs.getInt("KEY_SEQ"));
                        item.put("fk_name", rs.getString("FK_NAME"));
                        item.put("pk_name", rs.getString("PK_NAME"));
                        items.add(item);
                    }
                }
                result.set("foreign_keys", items);
            }
            case "procedures" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getProcedures(catalog, schema, "%")) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("PROCEDURE_CAT"));
                        item.put("schema", rs.getString("PROCEDURE_SCHEM"));
                        item.put("name", rs.getString("PROCEDURE_NAME"));
                        item.put("remarks", rs.getString("REMARKS"));
                        int type = rs.getInt("PROCEDURE_TYPE");
                        item.put("type", type == DatabaseMetaData.procedureReturnsResult ? "function" : "procedure");
                        items.add(item);
                    }
                }
                result.set("procedures", items);
            }
            case "functions" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getFunctions(catalog, schema, "%")) {
                    while (rs.next()) {
                        ObjectNode item = mapper.createObjectNode();
                        item.put("catalog", rs.getString("FUNCTION_CAT"));
                        item.put("schema", rs.getString("FUNCTION_SCHEM"));
                        item.put("name", rs.getString("FUNCTION_NAME"));
                        item.put("remarks", rs.getString("REMARKS"));
                        items.add(item);
                    }
                }
                result.set("functions", items);
            }
            case "table_types" -> {
                ArrayNode items = mapper.createArrayNode();
                try (ResultSet rs = meta.getTableTypes()) {
                    while (rs.next()) {
                        items.add(rs.getString("TABLE_TYPE"));
                    }
                }
                result.set("table_types", items);
            }
        }
        
        return result;
    }
    
    public JsonNode handleGetCompletions(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        String catalog = optionalString(data, "catalog");
        String schema = optionalString(data, "schema");
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ctx.touch();
        DatabaseMetaData meta = ctx.connection().getMetaData();
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        
        ArrayNode tables = mapper.createArrayNode();
        ArrayNode views = mapper.createArrayNode();
        try (ResultSet rs = meta.getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                String type = rs.getString("TABLE_TYPE");
                String name = rs.getString("TABLE_NAME");
                if ("VIEW".equals(type)) {
                    views.add(name);
                } else {
                    tables.add(name);
                }
            }
        }
        result.set("tables", tables);
        result.set("views", views);
        
        ArrayNode keywords = mapper.createArrayNode();
        String[] sqlKeywords = {"SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "IN", "LIKE",
            "ORDER", "BY", "ASC", "DESC", "LIMIT", "OFFSET", "GROUP", "HAVING",
            "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON", "INSERT", "INTO",
            "VALUES", "UPDATE", "SET", "DELETE", "CREATE", "TABLE", "ALTER", "DROP",
            "INDEX", "VIEW", "BEGIN", "COMMIT", "ROLLBACK", "TRANSACTION"};
        for (String kw : sqlKeywords) {
            keywords.add(kw);
        }
        result.set("keywords", keywords);
        
        ArrayNode functions = mapper.createArrayNode();
        String[] commonFunctions = {"COUNT", "SUM", "AVG", "MIN", "MAX", "COALESCE", 
            "NULLIF", "CAST", "CASE", "WHEN", "THEN", "ELSE", "END"};
        for (String fn : commonFunctions) {
            functions.add(fn);
        }
        result.set("functions", functions);
        
        return result;
    }
    
    public JsonNode handleBeginTransaction(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ctx.connection().setAutoCommit(false);
        String transactionId = UUID.randomUUID().toString();
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("transaction_id", transactionId);
        
        return result;
    }
    
    public JsonNode handleCommit(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ctx.connection().commit();
        ctx.connection().setAutoCommit(true);
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("success", true);
        
        return result;
    }
    
    public JsonNode handleRollback(JsonNode data) throws SQLException {
        String connectionId = data.get("connection_id").asText();
        
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw new SQLException("Connection not found: " + connectionId);
        }
        
        ctx.connection().rollback();
        ctx.connection().setAutoCommit(true);
        
        ObjectNode result = mapper.createObjectNode();
        result.put("connection_id", connectionId);
        result.put("success", true);
        
        return result;
    }
    
    private ObjectNode buildQueryResult(ResultSet rs, int fetchSize, String cursorId) throws SQLException {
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
            column.put("precision", meta.getPrecision(i));
            column.put("scale", meta.getScale(i));
            column.put("auto_increment", meta.isAutoIncrement(i));
            columns.add(column);
        }
        
        ArrayNode rows = mapper.createArrayNode();
        int rowCount = fetchRows(rs, rows, fetchSize);
        boolean hasMore = !rs.isAfterLast();
        
        ObjectNode result = mapper.createObjectNode();
        result.set("columns", columns);
        result.set("rows", rows);
        result.put("row_count", rowCount);
        result.put("has_more", hasMore);
        result.put("cursor_id", cursorId);
        
        return result;
    }
    
    private int fetchRows(ResultSet rs, ArrayNode rows, int fetchSize) throws SQLException {
        int columnCount = rs.getMetaData().getColumnCount();
        int rowCount = 0;
        
        while (rs.next() && rowCount < fetchSize) {
            ArrayNode row = mapper.createArrayNode();
            for (int i = 1; i <= columnCount; i++) {
                Object value = rs.getObject(i);
                if (value == null) {
                    row.addNull();
                } else if (value instanceof Boolean) {
                    row.add((Boolean) value);
                } else if (value instanceof Integer) {
                    row.add((Integer) value);
                } else if (value instanceof Long) {
                    row.add((Long) value);
                } else if (value instanceof Float) {
                    row.add((Float) value);
                } else if (value instanceof Double) {
                    row.add((Double) value);
                } else if (value instanceof Number) {
                    row.add(((Number) value).doubleValue());
                } else {
                    row.add(value.toString());
                }
            }
            rows.add(row);
            rowCount++;
        }
        
        return rowCount;
    }
    
    private ObjectNode connectionInfoToJson(ConnectionInfo info) {
        ObjectNode node = mapper.createObjectNode();
        node.put("connection_id", info.connectionId());
        node.put("driver", info.driver());
        node.put("database", info.database());
        node.put("host", info.host());
        node.put("port", info.port());
        node.put("user", info.user());
        node.put("state", info.state());
        node.put("connected_at", info.connectedAt());
        node.put("last_used_at", info.lastUsedAt());
        node.put("database_product_name", info.databaseProductName());
        node.put("database_product_version", info.databaseProductVersion());
        node.put("auto_commit", info.autoCommit());
        node.put("transaction_isolation", info.transactionIsolation());
        node.put("active_statements", info.activeStatements());
        node.put("has_result_set", info.hasResultSet());
        return node;
    }
    
    private String optionalString(JsonNode data, String field) {
        return data.has(field) && !data.get(field).isNull() ? data.get(field).asText() : null;
    }
    
    public JsonNode handleCheckDriver(JsonNode data) {
        String driverId = data.get("driver_id").asText();
        DriverDescriptor driver = connectionRegistry.driverRegistry().get(driverId);
        
        ObjectNode result = mapper.createObjectNode();
        result.put("driver_id", driverId);
        
        if (driver == null) {
            result.put("found", false);
            result.put("installed", false);
            return result;
        }
        
        result.put("found", true);
        result.put("name", driver.name());
        result.put("installed", driver.isLoaded());
        result.put("version", driver.version());
        
        ArrayNode artifacts = mapper.createArrayNode();
        for (String artifact : driver.mavenArtifacts()) {
            ObjectNode artifactNode = mapper.createObjectNode();
            artifactNode.put("coordinate", artifact);
            artifacts.add(artifactNode);
        }
        result.set("maven_artifacts", artifacts);
        
        return result;
    }
    
    public JsonNode handleDownloadDriver(JsonNode data) throws Exception {
        String driverId = data.get("driver_id").asText();
        DriverDescriptor driver = connectionRegistry.driverRegistry().get(driverId);
        
        if (driver == null) {
            throw new IllegalArgumentException("Unknown driver: " + driverId);
        }
        
        Path driverPath = Paths.get(System.getProperty("user.home"), ".dbear", "drivers");
        MavenDownloader downloader = new MavenDownloader(driverPath);
        
        ObjectNode result = mapper.createObjectNode();
        result.put("driver_id", driverId);
        
        ArrayNode downloadedArtifacts = mapper.createArrayNode();
        AtomicReference<Exception> downloadError = new AtomicReference<>();
        
        for (String artifact : driver.mavenArtifacts()) {
            if (downloader.isDownloaded(artifact)) {
                ObjectNode artifactNode = mapper.createObjectNode();
                artifactNode.put("coordinate", artifact);
                artifactNode.put("status", "already_exists");
                downloadedArtifacts.add(artifactNode);
                continue;
            }
            
            Path downloaded = downloader.download(artifact, (progress, error) -> {
                if (error != null) {
                    downloadError.set(error);
                }
                log.info("Download progress: {} - {}%", progress.artifact(), progress.percent());
            });
            
            ObjectNode artifactNode = mapper.createObjectNode();
            artifactNode.put("coordinate", artifact);
            if (downloaded != null) {
                artifactNode.put("status", "downloaded");
                artifactNode.put("path", downloaded.toString());
            } else {
                artifactNode.put("status", "failed");
                if (downloadError.get() != null) {
                    artifactNode.put("error", downloadError.get().getMessage());
                }
            }
            downloadedArtifacts.add(artifactNode);
        }
        
        result.set("artifacts", downloadedArtifacts);
        
        boolean allSuccess = true;
        for (int i = 0; i < downloadedArtifacts.size(); i++) {
            String status = downloadedArtifacts.get(i).get("status").asText();
            if (!"downloaded".equals(status) && !"already_exists".equals(status)) {
                allSuccess = false;
                break;
            }
        }
        
        result.put("status", allSuccess ? "success" : "partial_failure");
        result.put("driver_path", driverPath.toString());
        
        if (allSuccess) {
            connectionRegistry.driverRegistry().setDriverPath(driverPath.toString());
        }
        
        return result;
    }
    
    public JsonNode handleListDrivers() {
        ArrayNode drivers = mapper.createArrayNode();
        for (DriverDescriptor driver : connectionRegistry.driverRegistry().list()) {
            ObjectNode driverNode = mapper.createObjectNode();
            driverNode.put("id", driver.id());
            driverNode.put("name", driver.name());
            driverNode.put("version", driver.version());
            driverNode.put("class_name", driver.className());
            driverNode.put("default_port", driver.defaultPort());
            driverNode.put("url_template", driver.urlTemplate());
            driverNode.put("installed", driver.isLoaded());
            drivers.add(driverNode);
        }
        
        ObjectNode result = mapper.createObjectNode();
        result.set("drivers", drivers);
        return result;
    }
}
