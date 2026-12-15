package org.dbear.handler;

import org.apache.thrift.TException;
import org.dbear.connection.ConnectionContext;
import org.dbear.connection.ConnectionContext.ConnectionInfo;
import org.dbear.driver.DriverDescriptor;
import org.dbear.driver.MavenDownloader;
import org.dbear.driver.ParallelMavenDownloader;
import org.dbear.ipc.ThriftTransport;
import org.dbear.plugin.PluginDownloader;
import org.dbear.plugin.PluginManagerFactory;
import org.dbear.thrift.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class ThriftRequestHandler {
    private static final Logger log = LoggerFactory.getLogger(ThriftRequestHandler.class);

    private final ConnectionRegistry connectionRegistry;
    private final ParallelMavenDownloader parallelDownloader;
    private final PluginDownloader pluginDownloader;
    private final Map<String, Consumer<DownloadProgress>> progressCallbacks = new ConcurrentHashMap<>();

    public ThriftRequestHandler(ConnectionRegistry connectionRegistry) {
        this.connectionRegistry = connectionRegistry;
        String envDrivers = System.getenv("DBEAR_DRIVER_PATH");
        Path downloadDir = (envDrivers != null && !envDrivers.isBlank())
            ? Paths.get(envDrivers)
            : Paths.get(System.getProperty("user.home"), ".dbear", "drivers");
        Path pluginDir = PluginManagerFactory.getPluginPath();
        this.parallelDownloader = new ParallelMavenDownloader(downloadDir);
        this.pluginDownloader = new PluginDownloader(pluginDir);
    }
    
    public void setProgressCallback(String downloadId, Consumer<DownloadProgress> callback) {
        if (callback != null) {
            progressCallbacks.put(downloadId, callback);
        } else {
            progressCallbacks.remove(downloadId);
        }
    }

    public org.dbear.thrift.ConnectionInfo handleConnect(ConnectRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
        String driver = request.getDriver();
        String url = request.getUrl();
        String user = request.getUser();
        String password = request.getPassword();
        Map<String, String> properties = request.getProperties();

        DriverDescriptor driverDesc = connectionRegistry.driverRegistry().get(driver);
        if (driverDesc == null) {
            throw createException("UNKNOWN_DRIVER", "Unknown driver: " + driver, null);
        }

        if (!connectionRegistry.driverRegistry().isDriverAvailable(driver)) {
            throw createException("DRIVER_NOT_INSTALLED", "Driver not installed: " + driverDesc.name(), null);
        }

        String host = extractHostFromUrl(url);
        int port = extractPortFromUrl(url);
        String database = extractDatabaseFromUrl(url);

        connectionRegistry.connectWithUrl(connectionId, driver, url, host, port, database, user, password,
                properties != null ? new HashMap<>(properties) : new HashMap<>());

        try {
            ConnectionInfo info = connectionRegistry.getConnectionInfo(connectionId);
            return toThriftConnectionInfo(info);
        } catch (Exception e) {
            try {
                connectionRegistry.disconnect(connectionId);
            } catch (Exception cleanupErr) {
                log.warn("Failed to cleanup connection {} after metadata init failure", connectionId, cleanupErr);
            }
            throw e;
        }
    }

    public void handleDisconnect(DisconnectRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
        previousAutoCommit.remove(connectionId);
        connectionRegistry.disconnect(connectionId);
    }

    public org.dbear.thrift.ConnectionInfo handleGetConnectionInfo(GetConnectionInfoRequest request)
            throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
        ConnectionInfo info = connectionRegistry.getConnectionInfo(connectionId);

        if (info == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        return toThriftConnectionInfo(info);
    }

    public QueryResult handleExecuteQuery(ExecuteQueryRequest request) throws SQLException, DBearException {
        return handleExecuteQuery(request, null);
    }

    public QueryResult handleExecuteQuery(ExecuteQueryRequest request, String executionId) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
        String sql = request.getSql();
        int requestedFetchSize = request.getFetchSize();
        if (requestedFetchSize < 0) {
            throw createException("INVALID_ARGUMENT", "fetchSize must be positive: " + requestedFetchSize, null);
        }
        int fetchSize = requestedFetchSize > 0 ? requestedFetchSize : 1000;

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ConnectionContext.ExecutionToken execToken;
        try {
            execToken = (executionId != null && !executionId.isEmpty())
                ? ctx.beginQueryExecution(executionId)
                : ctx.beginQueryExecution();
        } catch (SQLException e) {
            if ("57014".equals(e.getSQLState())) {
                throw createException("QUERY_CANCELLED", "Query was cancelled before execution", null);
            }
            throw e;
        }
        Statement stmt = null;
        try {
        boolean isResultSet;
        List<SqlParameter> params = request.isSetParameters() ? request.getParameters() : null;
        if (params != null && !params.isEmpty()) {
            PreparedStatement pstmt = ctx.connection().prepareStatement(sql);
            stmt = pstmt;
            pstmt.setFetchSize(fetchSize);
            if (request.isSetTimeoutMs()) {
                long timeoutMs = request.getTimeoutMs();
                int timeoutSeconds = (int) Math.max(1, Math.ceil(timeoutMs / 1000.0));
                pstmt.setQueryTimeout(timeoutSeconds);
            }
            for (int i = 0; i < params.size(); i++) {
                SqlParameter p = params.get(i);
                if (p == null || p.getType() == SqlParameterType.NULL) {
                    pstmt.setObject(i + 1, null);
                } else {
                    switch (p.getType()) {
                        case BOOLEAN -> pstmt.setBoolean(i + 1, p.isBoolValue());
                        case INT -> pstmt.setInt(i + 1, p.getIntValue());
                        case LONG -> pstmt.setLong(i + 1, p.getLongValue());
                        case DOUBLE -> pstmt.setDouble(i + 1, p.getDoubleValue());
                        default -> pstmt.setString(i + 1, p.getStringValue());
                    }
                }
            }
            ctx.registerStatementOrThrowCancelled(execToken, pstmt);
            ctx.enterExecuteOrThrowCancelled(execToken);
            isResultSet = pstmt.execute();
        } else {
            stmt = ctx.connection().createStatement();
            stmt.setFetchSize(fetchSize);
            if (request.isSetTimeoutMs()) {
                long timeoutMs = request.getTimeoutMs();
                int timeoutSeconds = (int) Math.max(1, Math.ceil(timeoutMs / 1000.0));
                stmt.setQueryTimeout(timeoutSeconds);
            }
            ctx.registerStatementOrThrowCancelled(execToken, stmt);
            ctx.enterExecuteOrThrowCancelled(execToken);
            isResultSet = stmt.execute(sql);
        }

            QueryResult result = new QueryResult();
            result.setConnectionId(connectionId);

            if (!isResultSet) {
                // Advance past leading update counts (e.g. stored procedures emitting
                // row counts before a SELECT) to check if a ResultSet follows.
                int firstUpdateCount = stmt.getUpdateCount();
                boolean foundRs = false;
                try {
                    while (true) {
                        if (stmt.getMoreResults()) {
                            foundRs = true;
                            break;
                        }
                        if (stmt.getUpdateCount() == -1) {
                            break;
                        }
                    }
                } catch (java.sql.SQLFeatureNotSupportedException | AbstractMethodError ignored) {
                    // Some minimal JDBC drivers (e.g. SQLite) do not support getMoreResults
                }
                if (foundRs) {
                    isResultSet = true;
                } else {
                    UpdateResult updateResult = new UpdateResult();
                    updateResult.setAffectedRows(firstUpdateCount);
                    updateResult.setGeneratedKeys(new ArrayList<>());
                    result.setUpdateResult(updateResult);

                    stmt.close();
                    ctx.removeStatement(stmt);
                }
            }

            if (isResultSet) {
                ResultSet rs = stmt.getResultSet();
                String cursorId = UUID.randomUUID().toString();
                QueryResultData queryResult;
                try {
                    queryResult = buildQueryResultData(rs, fetchSize, cursorId);
                } catch (SQLException e) {
                    try { rs.close(); } catch (SQLException ignored) {}
                    throw e;
                }
                // Keep statement in activeStatements through first-page fetch so long rs.next()
                // calls can still be cancelled, then remove once first page completes.
                ctx.removeStatement(stmt);
                if (queryResult.isHasMore()) {
                    ctx.setCurrentResultSet(rs, cursorId);
                } else {
                    // Check whether additional ResultSets exist (e.g. stored procedures
                    // returning 2+ SELECTs) instead of silently discarding them.
                    // Do NOT swallow real SQLExceptions (e.g. THROW after first SELECT).
                    boolean hasExtraResultSet = false;
                    try {
                        while (true) {
                            if (stmt.getMoreResults()) {
                                hasExtraResultSet = true;
                                break;
                            }
                            if (stmt.getUpdateCount() == -1) {
                                break;
                            }
                        }
                    } catch (java.sql.SQLFeatureNotSupportedException | AbstractMethodError ignored) {
                        // Minimal JDBC drivers may not support getMoreResults
                    }
                    try { rs.close(); } catch (SQLException ignored) {}
                    try { stmt.close(); } catch (SQLException ignored) {}
                    if (hasExtraResultSet) {
                        ctx.markIdle();
                        throw createException(
                            "MULTIPLE_RESULT_SETS_UNSUPPORTED",
                            "Statement returned multiple result sets; single-statement execution only supports one result set per call",
                            null);
                    }
                }
                result.setQueryResult(queryResult);
            }

            ctx.markIdle();
            return result;

        } catch (SQLException e) {
            if (stmt != null) {
                try {
                    stmt.close();
                } catch (SQLException ignored) {
                }
                ctx.removeStatement(stmt);
            }
            ctx.markError();
            throw createException("SQL_ERROR", e.getMessage(), e.getSQLState());
        } finally {
            ctx.endQueryExecution(execToken);
        }
    }

    public void handleCloseCursor(FetchMoreRequest request) throws DBearException {
        String connectionId = request.getConnectionId();
        String cursorId = request.getCursorId();
        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx != null && cursorId != null && !cursorId.isEmpty()) {
            ctx.closeCursor(cursorId);
        }
    }

    public FetchMoreResult handleFetchMore(FetchMoreRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
        String cursorId = request.getCursorId();
        int requestedFetchSize = request.getFetchSize();
        if (requestedFetchSize < 0) {
            throw createException("INVALID_ARGUMENT", "fetchSize must be positive: " + requestedFetchSize, null);
        }
        int fetchSize = requestedFetchSize > 0 ? requestedFetchSize : 1000;

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        String effectiveCursorId = (cursorId != null && !cursorId.isEmpty()) ? cursorId : ctx.currentCursorId();
        ResultSet rs = (cursorId != null && !cursorId.isEmpty())
            ? ctx.getResultSet(cursorId)
            : ctx.currentResultSet();
        if (rs == null) {
            if (cursorId != null && !cursorId.isEmpty()) {
                throw createException("CURSOR_MISMATCH", "Cursor not found or closed: " + cursorId, null);
            }
            throw createException("NO_RESULT_SET", "No active result set for connection: " + connectionId, null);
        }

        ctx.markBusy();
        Statement fetchStmt = null;
        try {
            try { fetchStmt = rs.getStatement(); } catch (SQLException ignored) {}
            if (fetchStmt != null) {
                ctx.addStatement(fetchStmt);
            }
            List<List<String>> rows = new ArrayList<>();
            int rowCount = fetchRows(rs, rows, fetchSize);

            boolean hasMore = rowCount >= fetchSize;
            if (hasMore) {
                try {
                    hasMore = !rs.isAfterLast();
                } catch (SQLException ignored) {
                    hasMore = true;
                }
            }

            if (!hasMore) {
                boolean hasExtraResultSet = false;
                if (fetchStmt != null) {
                    try {
                        while (true) {
                            if (fetchStmt.getMoreResults()) {
                                hasExtraResultSet = true;
                                break;
                            }
                            if (fetchStmt.getUpdateCount() == -1) {
                                break;
                            }
                        }
                    } catch (java.sql.SQLFeatureNotSupportedException | AbstractMethodError ignored) {
                        // Minimal JDBC drivers may not support getMoreResults
                    }
                }
                ctx.closeCursor(effectiveCursorId);
                if (hasExtraResultSet) {
                    ctx.markIdle();
                    throw createException(
                        "MULTIPLE_RESULT_SETS_UNSUPPORTED",
                        "Statement returned multiple result sets; single-statement execution only supports one result set per call",
                        null);
                }
            }

            ctx.markIdle();

            FetchMoreResult result = new FetchMoreResult();
            result.setConnectionId(connectionId);
            result.setRows(rows);
            result.setRowCount(rowCount);
            result.setHasMore(hasMore);
            return result;

        } catch (SQLException e) {
            ctx.closeCursor(effectiveCursorId);
            ctx.markError();
            throw createException("SQL_ERROR", e.getMessage(), e.getSQLState());
        } finally {
            if (fetchStmt != null) {
                ctx.removeStatement(fetchStmt);
            }
        }
    }

    public void handleCancelQuery(CancelQueryRequest request) throws SQLException, DBearException {
        handleCancelQuery(request, null);
    }

    public void handleCancelQuery(CancelQueryRequest request, String targetExecutionId) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        boolean cancelled = (targetExecutionId != null && !targetExecutionId.isEmpty())
            ? ctx.cancelActiveStatements(targetExecutionId)
            : ctx.cancelActiveStatements();
        if (!cancelled) {
            throw createException("NO_ACTIVE_QUERY", "No active query to cancel for connection: " + connectionId, null);
        }
    }

    private final java.util.Map<String, Boolean> previousAutoCommit = new java.util.concurrent.ConcurrentHashMap<>();

    public void handleBeginTransaction(BeginTransactionRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        previousAutoCommit.putIfAbsent(connectionId, ctx.connection().getAutoCommit());
        ctx.connection().setAutoCommit(false);
    }

    public void handleCommit(CommitRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ctx.connection().commit();
        Boolean prev = previousAutoCommit.remove(connectionId);
        if (prev != null) {
            ctx.connection().setAutoCommit(prev);
        }
    }

    public void handleRollback(RollbackRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ctx.connection().rollback();
        Boolean prev = previousAutoCommit.remove(connectionId);
        if (prev != null) {
            ctx.connection().setAutoCommit(prev);
        }
    }

    public DriverInfo handleCheckDriver(CheckDriverRequest request) throws DBearException {
        String driverId = request.getDriverId();
        DriverDescriptor driver = connectionRegistry.driverRegistry().get(driverId);

        if (driver == null) {
            throw createException("DRIVER_NOT_FOUND", "Driver not found: " + driverId, null);
        }

        return ThriftTransport.createDriverInfo(
                driver.id(),
                driver.name(),
                driver.version(),
                driver.className(),
                driver.isLoaded(),
                driver.defaultPort(),
                driver.urlTemplate());
    }

    public DriverInfo handleDownloadDriver(DownloadDriverRequest request) throws Exception {
        String driverId = request.getDriverId();
        DriverDescriptor driver = connectionRegistry.driverRegistry().get(driverId);

        if (driver == null) {
            throw createException("DRIVER_NOT_FOUND", "Driver not found: " + driverId, null);
        }

        List<String> artifacts = driver.mavenArtifacts();
        if (artifacts == null || artifacts.isEmpty()) {
            throw createException("NO_DRIVER_ARTIFACTS",
                    "No downloadable Maven artifacts configured for driver: " + driverId, null);
        }

        Path driverPath = Paths.get(System.getProperty("user.home"), ".dbear", "drivers");
        MavenDownloader downloader = new MavenDownloader(driverPath);

        AtomicReference<Exception> downloadError = new AtomicReference<>();

        for (String artifact : artifacts) {
            if (downloader.isDownloaded(artifact)) {
                continue;
            }

            Path downloaded = downloader.download(artifact, (progress, error) -> {
                if (error != null) {
                    downloadError.set(error);
                }
                log.info("Download progress: {} - {}%", progress.artifact(), progress.percent());
            });

            if (downloaded == null && downloadError.get() != null) {
                throw createException("DOWNLOAD_FAILED",
                        "Failed to download " + artifact + ": " + downloadError.get().getMessage(), null);
            }
        }

        connectionRegistry.driverRegistry().addDriverSearchPath(driverPath);

        return ThriftTransport.createDriverInfo(
                driver.id(),
                driver.name(),
                driver.version(),
                driver.className(),
                true,
                driver.defaultPort(),
                driver.urlTemplate());
    }

    public List<DriverInfo> handleListDrivers() {
        List<DriverInfo> drivers = new ArrayList<>();
        for (DriverDescriptor driver : connectionRegistry.driverRegistry().list()) {
            drivers.add(ThriftTransport.createDriverInfo(
                    driver.id(),
                    driver.name(),
                    driver.version(),
                    driver.className(),
                    driver.isLoaded(),
                    driver.defaultPort(),
                    driver.urlTemplate()));
        }
        return drivers;
    }

    public QueryResult handleGetMetadata(GetMetadataRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
        String metadataType = request.getMetadataType();
        String rawSchema = request.getSchema();
        String table = request.getTable();
        String catalog = null;
        String schema = rawSchema;
        if (rawSchema != null && rawSchema.startsWith("\u0000CAT\u0000")) {
            String rest = rawSchema.substring(5);
            int sep = rest.indexOf('\u0000');
            if (sep >= 0) {
                catalog = rest.substring(0, sep);
                String sch = rest.substring(sep + 1);
                schema = sch.isEmpty() ? null : sch;
            } else {
                catalog = rest;
                schema = null;
            }
        }

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        Connection conn = ctx.connection();
        DatabaseMetaData dbMeta = conn.getMetaData();

        if (catalog == null && schema != null && !schema.isEmpty()) {
            try {
                if (dbMeta.supportsCatalogsInTableDefinitions() && !dbMeta.supportsSchemasInTableDefinitions()) {
                    catalog = schema;
                    schema = null;
                }
            } catch (SQLException | AbstractMethodError ignored) {}
        }
        
        ResultSet rs = getMetadataResultSet(dbMeta, conn, metadataType, catalog, schema, table);
        if (rs == null) {
            throw createException("INVALID_METADATA_TYPE", "Unknown metadata type: " + metadataType, null);
        }

        String cursorId = UUID.randomUUID().toString();
        boolean keepCursorOpen = false;
        try {
            QueryResultData queryResult = buildQueryResultData(rs, 100000, cursorId);
            if ("primary_keys".equals(metadataType) && (catalog != null || schema != null)
                    && queryResult.getRows() != null && queryResult.getColumns() != null) {
                int catIdx = -1;
                int schIdx = -1;
                var cols = queryResult.getColumns();
                for (int ci = 0; ci < cols.size(); ci++) {
                    String cname = cols.get(ci).getName();
                    if ("TABLE_CAT".equalsIgnoreCase(cname)) catIdx = ci;
                    else if ("TABLE_SCHEM".equalsIgnoreCase(cname)) schIdx = ci;
                }
                final String reqCat = catalog;
                final String reqSch = schema;
                final int fCatIdx = catIdx;
                final int fSchIdx = schIdx;
                List<List<String>> filtered = new ArrayList<>();
                for (List<String> row : queryResult.getRows()) {
                    boolean ok = true;
                    if (reqCat != null && fCatIdx >= 0 && fCatIdx < row.size()) {
                        String rowCat = row.get(fCatIdx);
                        if (rowCat != null && !rowCat.isEmpty() && !reqCat.equalsIgnoreCase(rowCat)) {
                            ok = false;
                        }
                    }
                    if (reqSch != null && fSchIdx >= 0 && fSchIdx < row.size()) {
                        String rowSch = row.get(fSchIdx);
                        if (rowSch != null && !rowSch.isEmpty() && !reqSch.equalsIgnoreCase(rowSch)) {
                            ok = false;
                        }
                    }
                    if (ok) filtered.add(row);
                }
                queryResult.setRows(filtered);
                queryResult.setRowCount(filtered.size());
            }
            if (queryResult.isHasMore()) {
                ctx.setCurrentResultSet(rs, cursorId);
                keepCursorOpen = true;
            }

            QueryResult result = new QueryResult();
            result.setConnectionId(connectionId);
            result.setQueryResult(queryResult);
            return result;
        } finally {
            if (!keepCursorOpen) {
                // Close ResultSet and its parent Statement (if any) to prevent leaks.
                // Custom metadata methods (triggers, sequences, etc.) create PreparedStatements
                // that won't be auto-closed when only the ResultSet is closed.
                Statement parentStmt = null;
                try { parentStmt = rs.getStatement(); } catch (SQLException ignored) {}
                rs.close();
                if (parentStmt != null) {
                    try { parentStmt.close(); } catch (SQLException ignored) {}
                }
            }
        }
    }

    private ResultSet getMetadataResultSet(DatabaseMetaData dbMeta, Connection conn, 
            String metadataType, String catalog, String schema, String table) throws SQLException {
        String escSchema = escapeMetadataPattern(dbMeta, schema);
        String escTable = escapeMetadataPattern(dbMeta, table);
        return switch (metadataType) {
            case "catalogs" -> dbMeta.getCatalogs();
            case "schemas" -> dbMeta.getSchemas(catalog, escSchema != null ? escSchema : "%");
            case "tables" -> dbMeta.getTables(catalog, escSchema, "%", new String[]{"TABLE", "PARTITIONED TABLE"});
            case "views" -> dbMeta.getTables(catalog, escSchema, "%", new String[]{"VIEW"});
            case "materialized_views" -> dbMeta.getTables(catalog, escSchema, "%", new String[]{"MATERIALIZED VIEW"});
            case "system_tables" -> dbMeta.getTables(catalog, escSchema, "%", new String[]{"SYSTEM TABLE"});
            case "all_tables" -> dbMeta.getTables(catalog, escSchema, "%", null);
            case "columns" -> dbMeta.getColumns(catalog, escSchema, escTable, "%");
            case "primary_keys" -> dbMeta.getPrimaryKeys(catalog, schema, table);
            case "foreign_keys" -> dbMeta.getImportedKeys(catalog, schema, table);
            case "exported_keys" -> dbMeta.getExportedKeys(catalog, schema, table);
            case "indexes" -> dbMeta.getIndexInfo(catalog, schema, table, false, false);
            case "unique_indexes" -> dbMeta.getIndexInfo(catalog, schema, table, true, false);
            case "procedures" -> dbMeta.getProcedures(catalog, escSchema, "%");
            case "procedure_columns" -> dbMeta.getProcedureColumns(catalog, escSchema, escTable, "%");
            case "functions" -> dbMeta.getFunctions(catalog, escSchema, "%");
            case "function_columns" -> dbMeta.getFunctionColumns(catalog, escSchema, escTable, "%");
            case "table_types" -> dbMeta.getTableTypes();
            case "type_info" -> dbMeta.getTypeInfo();
            case "udts" -> dbMeta.getUDTs(catalog, escSchema, "%", null);
            case "super_types" -> dbMeta.getSuperTypes(catalog, escSchema, "%");
            case "super_tables" -> dbMeta.getSuperTables(catalog, escSchema, "%");
            case "table_privileges" -> dbMeta.getTablePrivileges(catalog, escSchema, escTable != null ? escTable : "%");
            case "column_privileges" -> dbMeta.getColumnPrivileges(catalog, schema, table, "%");
            case "best_row_identifier" -> dbMeta.getBestRowIdentifier(catalog, schema, table, DatabaseMetaData.bestRowSession, true);
            case "version_columns" -> dbMeta.getVersionColumns(catalog, schema, table);
            case "cross_reference" -> {
                String[] parts = table != null ? table.split("\\.") : new String[]{null, null};
                yield dbMeta.getCrossReference(catalog, schema, parts[0], catalog, schema, parts.length > 1 ? parts[1] : null);
            }
            case "triggers" -> getTriggersResultSet(conn, catalog, schema, table);
            case "sequences" -> getSequencesResultSet(conn, catalog, schema);
            case "extensions" -> getExtensionsResultSet(conn);
            case "roles" -> getRolesResultSet(conn);
            case "tablespaces" -> getTablespacesResultSet(conn);
            case "sessions" -> getSessionsResultSet(conn);
            case "locks" -> getLocksResultSet(conn);
            case "database_info" -> getDatabaseInfoResultSet(dbMeta);
            default -> null;
        };
    }

    private ResultSet getTriggersResultSet(Connection conn, String catalog, String schema, String table) throws SQLException {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase();
        String sql;
        
        if (dbProduct.contains("postgresql")) {
            sql = """
                SELECT trigger_name, event_manipulation, event_object_schema, event_object_table,
                       action_statement, action_timing, action_orientation
                FROM information_schema.triggers
                WHERE event_object_schema = COALESCE(?, current_schema())
                """ + (table != null ? "AND event_object_table = ?" : "");
        } else if (dbProduct.contains("mysql") || dbProduct.contains("mariadb")) {
            sql = """
                SELECT TRIGGER_NAME, EVENT_MANIPULATION, EVENT_OBJECT_SCHEMA, EVENT_OBJECT_TABLE,
                       ACTION_STATEMENT, ACTION_TIMING, ACTION_ORIENTATION
                FROM information_schema.TRIGGERS
                WHERE EVENT_OBJECT_SCHEMA = COALESCE(?, DATABASE())
                """ + (table != null ? "AND EVENT_OBJECT_TABLE = ?" : "");
        } else if (dbProduct.contains("microsoft") || dbProduct.contains("sql server")) {
            sql = """
                SELECT t.name AS trigger_name, 
                       CASE WHEN te.type_desc LIKE '%INSERT%' THEN 'INSERT'
                            WHEN te.type_desc LIKE '%UPDATE%' THEN 'UPDATE'
                            WHEN te.type_desc LIKE '%DELETE%' THEN 'DELETE' END AS event_manipulation,
                       SCHEMA_NAME(o.schema_id) AS event_object_schema,
                       o.name AS event_object_table,
                       OBJECT_DEFINITION(t.object_id) AS action_statement,
                       CASE WHEN t.is_instead_of_trigger = 1 THEN 'INSTEAD OF' ELSE 'AFTER' END AS action_timing
                FROM sys.triggers t
                JOIN sys.trigger_events te ON t.object_id = te.object_id
                JOIN sys.objects o ON t.parent_id = o.object_id
                WHERE SCHEMA_NAME(o.schema_id) = COALESCE(?, SCHEMA_NAME())
                """ + (table != null ? "AND o.name = ?" : "");
        } else {
            return createEmptyResultSet("TRIGGER_NAME", "EVENT_MANIPULATION", "EVENT_OBJECT_SCHEMA", 
                    "EVENT_OBJECT_TABLE", "ACTION_STATEMENT", "ACTION_TIMING");
        }
        
        PreparedStatement stmt = conn.prepareStatement(sql);
        try {
            String effectiveSchema = (dbProduct.contains("mysql") || dbProduct.contains("mariadb"))
                ? ((catalog != null && !catalog.isEmpty()) ? catalog : schema)
                : schema;
            stmt.setString(1, effectiveSchema);
            if (table != null) {
                stmt.setString(2, table);
            }
            return stmt.executeQuery();
        } catch (SQLException e) {
            try { stmt.close(); } catch (SQLException ignored) {}
            throw e;
        }
    }

    private static String escapeMetadataPattern(DatabaseMetaData dbMeta, String literal) throws SQLException {
        if (literal == null || literal.isEmpty()) {
            return literal;
        }
        String esc = dbMeta.getSearchStringEscape();
        if (esc == null || esc.isEmpty()) {
            return literal;
        }
        return literal
                .replace(esc, esc + esc)
                .replace("_", esc + "_")
                .replace("%", esc + "%");
    }

    private ResultSet getSequencesResultSet(Connection conn, String catalog, String schema) throws SQLException {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase();
        String sql;
        
        if (dbProduct.contains("postgresql")) {
            sql = """
                SELECT sequence_name, sequence_schema, data_type, start_value, minimum_value, 
                       maximum_value, increment, cycle_option
                FROM information_schema.sequences
                WHERE sequence_schema = COALESCE(?, current_schema())
                """;
        } else if (dbProduct.contains("oracle")) {
            sql = """
                SELECT sequence_name, sequence_owner AS sequence_schema, 
                       min_value AS minimum_value, max_value AS maximum_value,
                       increment_by AS increment, cycle_flag AS cycle_option, last_number
                FROM all_sequences
                WHERE sequence_owner = COALESCE(?, USER)
                """;
        } else if (dbProduct.contains("microsoft") || dbProduct.contains("sql server")) {
            sql = """
                SELECT name AS sequence_name, SCHEMA_NAME(schema_id) AS sequence_schema,
                       TYPE_NAME(system_type_id) AS data_type,
                       start_value, minimum_value, maximum_value, increment, is_cycling AS cycle_option
                FROM sys.sequences
                WHERE SCHEMA_NAME(schema_id) = COALESCE(?, SCHEMA_NAME())
                """;
        } else {
            return createEmptyResultSet("SEQUENCE_NAME", "SEQUENCE_SCHEMA", "DATA_TYPE", 
                    "START_VALUE", "MINIMUM_VALUE", "MAXIMUM_VALUE", "INCREMENT");
        }
        
        PreparedStatement stmt = conn.prepareStatement(sql);
        try {
            stmt.setString(1, schema);
            return stmt.executeQuery();
        } catch (SQLException e) {
            try { stmt.close(); } catch (SQLException ignored) {}
            throw e;
        }
    }

    private ResultSet getExtensionsResultSet(Connection conn) throws SQLException {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase();
        
        if (dbProduct.contains("postgresql")) {
            String sql = """
                SELECT extname AS extension_name, extversion AS version, 
                       n.nspname AS schema_name, extrelocatable AS relocatable
                FROM pg_extension e
                JOIN pg_namespace n ON e.extnamespace = n.oid
                ORDER BY extname
                """;
            Statement stmt = conn.createStatement();
            try {
                return stmt.executeQuery(sql);
            } catch (SQLException e) {
                try { stmt.close(); } catch (SQLException ignored) {}
                throw e;
            }
        }
        
        return createEmptyResultSet("EXTENSION_NAME", "VERSION", "SCHEMA_NAME", "RELOCATABLE");
    }

    private ResultSet getRolesResultSet(Connection conn) throws SQLException {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase();
        String sql;
        
        if (dbProduct.contains("postgresql")) {
            sql = """
                SELECT rolname AS role_name, rolsuper AS is_superuser, rolcreatedb AS can_create_db,
                       rolcreaterole AS can_create_role, rolcanlogin AS can_login,
                       rolreplication AS is_replication, rolconnlimit AS connection_limit
                FROM pg_roles
                ORDER BY rolname
                """;
        } else if (dbProduct.contains("mysql") || dbProduct.contains("mariadb")) {
            sql = """
                SELECT User AS role_name, Host, 
                       IF(Super_priv='Y', true, false) AS is_superuser,
                       IF(Create_priv='Y', true, false) AS can_create_db
                FROM mysql.user
                ORDER BY User
                """;
        } else if (dbProduct.contains("microsoft") || dbProduct.contains("sql server")) {
            sql = """
                SELECT name AS role_name, type_desc AS role_type,
                       is_disabled, create_date, modify_date
                FROM sys.server_principals
                WHERE type IN ('S', 'U', 'G', 'R')
                ORDER BY name
                """;
        } else {
            return createEmptyResultSet("ROLE_NAME", "IS_SUPERUSER", "CAN_CREATE_DB", "CAN_LOGIN");
        }
        
        return executeStatementQuery(conn, sql);
    }

    private ResultSet getTablespacesResultSet(Connection conn) throws SQLException {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase();
        String sql;
        
        if (dbProduct.contains("postgresql")) {
            sql = """
                SELECT spcname AS tablespace_name, pg_tablespace_location(oid) AS location,
                       pg_size_pretty(pg_tablespace_size(spcname)) AS size,
                       spcowner::regrole AS owner
                FROM pg_tablespace
                ORDER BY spcname
                """;
        } else if (dbProduct.contains("oracle")) {
            sql = """
                SELECT tablespace_name, status, contents, logging, 
                       extent_management, segment_space_management
                FROM dba_tablespaces
                ORDER BY tablespace_name
                """;
        } else {
            return createEmptyResultSet("TABLESPACE_NAME", "LOCATION", "SIZE", "OWNER");
        }
        
        return executeStatementQuery(conn, sql);
    }

    private ResultSet getSessionsResultSet(Connection conn) throws SQLException {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase();
        String sql;
        
        if (dbProduct.contains("postgresql")) {
            sql = """
                SELECT pid, usename AS username, datname AS database_name, 
                       client_addr, client_port, backend_start, state, query,
                       wait_event_type, wait_event
                FROM pg_stat_activity
                WHERE pid <> pg_backend_pid()
                ORDER BY backend_start DESC
                """;
        } else if (dbProduct.contains("mysql") || dbProduct.contains("mariadb")) {
            sql = "SHOW FULL PROCESSLIST";
        } else if (dbProduct.contains("microsoft") || dbProduct.contains("sql server")) {
            sql = """
                SELECT session_id, login_name, host_name, program_name,
                       status, cpu_time, memory_usage, login_time
                FROM sys.dm_exec_sessions
                WHERE is_user_process = 1
                ORDER BY login_time DESC
                """;
        } else {
            return createEmptyResultSet("SESSION_ID", "USERNAME", "DATABASE_NAME", "STATE", "QUERY");
        }
        
        return executeStatementQuery(conn, sql);
    }

    private ResultSet getLocksResultSet(Connection conn) throws SQLException {
        String dbProduct = conn.getMetaData().getDatabaseProductName().toLowerCase();
        String sql;
        
        if (dbProduct.contains("postgresql")) {
            sql = """
                SELECT l.pid, l.locktype, l.mode, l.granted,
                       d.datname AS database_name, c.relname AS relation_name,
                       a.usename AS username, a.query
                FROM pg_locks l
                LEFT JOIN pg_database d ON l.database = d.oid
                LEFT JOIN pg_class c ON l.relation = c.oid AND (d.datname = current_database() OR l.database = 0)
                LEFT JOIN pg_stat_activity a ON l.pid = a.pid
                WHERE l.pid <> pg_backend_pid()
                ORDER BY l.pid
                """;
        } else if (dbProduct.contains("mysql") || dbProduct.contains("mariadb")) {
            String dataLocksSql = """
                SELECT COALESCE(t.PROCESSLIST_ID, trx.trx_mysql_thread_id) AS pid,
                       dl.LOCK_TYPE AS locktype,
                       dl.LOCK_MODE AS mode,
                       CASE WHEN dl.LOCK_STATUS = 'GRANTED' THEN 1 ELSE 0 END AS granted,
                       dl.OBJECT_NAME AS relation_name,
                       dl.OBJECT_SCHEMA AS database_name
                FROM performance_schema.data_locks dl
                LEFT JOIN performance_schema.threads t ON dl.THREAD_ID = t.THREAD_ID
                LEFT JOIN information_schema.innodb_trx trx ON dl.ENGINE_TRANSACTION_ID = trx.trx_id
                WHERE COALESCE(t.PROCESSLIST_ID, trx.trx_mysql_thread_id) IS NOT NULL
                ORDER BY pid
                """;
            try {
                return executeStatementQuery(conn, dataLocksSql);
            } catch (SQLException ignored) {
                // Fallback for MySQL 5.7 / MariaDB without performance_schema.data_locks
            }
            String innodbLocksSql = """
                SELECT r.trx_mysql_thread_id AS pid,
                       l.lock_type AS locktype,
                       l.lock_mode AS mode,
                       CASE WHEN w.requesting_trx_id IS NULL THEN 1 ELSE 0 END AS granted,
                       l.lock_table AS relation_name,
                       NULL AS database_name
                FROM information_schema.innodb_locks l
                JOIN information_schema.innodb_trx r ON l.lock_trx_id = r.trx_id
                LEFT JOIN information_schema.innodb_lock_waits w ON l.lock_id = w.requested_lock_id
                ORDER BY r.trx_mysql_thread_id
                """;
            try {
                return executeStatementQuery(conn, innodbLocksSql);
            } catch (SQLException ignored) {
                // Final fallback when innodb_locks is unavailable
            }
            sql = """
                SELECT r.trx_mysql_thread_id AS pid,
                       'INNODB_TRX' AS locktype,
                       r.trx_state AS mode,
                       CASE WHEN UPPER(r.trx_state) = 'LOCK WAIT' THEN 0 ELSE 1 END AS granted,
                       NULL AS relation_name,
                       NULL AS database_name
                FROM information_schema.innodb_trx r
                WHERE r.trx_tables_locked > 0 OR r.trx_rows_locked > 0 OR UPPER(r.trx_state) = 'LOCK WAIT'
                ORDER BY r.trx_started
                """;
        } else if (dbProduct.contains("microsoft") || dbProduct.contains("sql server")) {
            sql = """
                SELECT request_session_id AS pid, resource_type, resource_database_id,
                       resource_associated_entity_id, request_mode, request_status
                FROM sys.dm_tran_locks
                WHERE request_session_id <> @@SPID
                ORDER BY request_session_id
                """;
        } else {
            return createEmptyResultSet("PID", "LOCK_TYPE", "MODE", "GRANTED", "RELATION_NAME");
        }
        
        return executeStatementQuery(conn, sql);
    }

    private ResultSet getDatabaseInfoResultSet(DatabaseMetaData dbMeta) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"Database Product Name", dbMeta.getDatabaseProductName()});
        rows.add(new String[]{"Database Product Version", dbMeta.getDatabaseProductVersion()});
        rows.add(new String[]{"Driver Name", dbMeta.getDriverName()});
        rows.add(new String[]{"Driver Version", dbMeta.getDriverVersion()});
        rows.add(new String[]{"JDBC Major Version", String.valueOf(dbMeta.getJDBCMajorVersion())});
        rows.add(new String[]{"JDBC Minor Version", String.valueOf(dbMeta.getJDBCMinorVersion())});
        rows.add(new String[]{"URL", dbMeta.getURL()});
        rows.add(new String[]{"User Name", dbMeta.getUserName()});
        rows.add(new String[]{"Read Only", String.valueOf(dbMeta.isReadOnly())});
        rows.add(new String[]{"Supports Transactions", String.valueOf(dbMeta.supportsTransactions())});
        rows.add(new String[]{"Supports Batch Updates", String.valueOf(dbMeta.supportsBatchUpdates())});
        rows.add(new String[]{"Max Connections", String.valueOf(dbMeta.getMaxConnections())});
        rows.add(new String[]{"Max Table Name Length", String.valueOf(dbMeta.getMaxTableNameLength())});
        rows.add(new String[]{"Max Column Name Length", String.valueOf(dbMeta.getMaxColumnNameLength())});
        
        return new SimpleResultSet(new String[]{"PROPERTY", "VALUE"}, rows);
    }

    private static ResultSet executeStatementQuery(Connection conn, String sql) throws SQLException {
        Statement stmt = conn.createStatement();
        try {
            return stmt.executeQuery(sql);
        } catch (SQLException e) {
            try { stmt.close(); } catch (SQLException ignored) {}
            throw e;
        }
    }

    private ResultSet createEmptyResultSet(String... columnNames) {
        return new SimpleResultSet(columnNames, new ArrayList<>());
    }

    private QueryResultData buildQueryResultData(ResultSet rs, int fetchSize, String cursorId) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int columnCount = meta.getColumnCount();

        List<ColumnMeta> columns = new ArrayList<>();
        for (int i = 1; i <= columnCount; i++) {
            columns.add(ThriftTransport.createColumnMeta(
                    meta.getColumnName(i),
                    meta.getColumnLabel(i),
                    meta.getColumnTypeName(i),
                    meta.getColumnType(i),
                    meta.isNullable(i) != ResultSetMetaData.columnNoNulls,
                    meta.getPrecision(i),
                    meta.getScale(i),
                    meta.isAutoIncrement(i)));
        }

        List<List<String>> rows = new ArrayList<>();
        int rowCount = fetchRows(rs, rows, fetchSize);

        boolean hasMore = rowCount >= fetchSize;
        if (hasMore) {
            try {
                hasMore = !rs.isAfterLast();
            } catch (SQLException ignored) {
                hasMore = true;
            }
        }

        return ThriftTransport.createQueryResultData(columns, rows, rowCount, hasMore, cursorId);
    }

    private static final String SQL_NULL_SENTINEL = "\u0000NULL\u0000";
    private static final String SQL_ESC_PREFIX = "\u0000ESC\u0000";
    private static final String SQL_BIN_PREFIX = "\u0000BIN\u0000";

    private static String encodeSqlCellString(String s) {
        if (s.equals(SQL_NULL_SENTINEL) || s.startsWith(SQL_ESC_PREFIX) || s.startsWith(SQL_BIN_PREFIX)) {
            return SQL_ESC_PREFIX + s;
        }
        return s;
    }

    private int fetchRows(ResultSet rs, List<List<String>> rows, int fetchSize) throws SQLException {
        int columnCount = rs.getMetaData().getColumnCount();
        int rowCount = 0;

        while (rowCount < fetchSize && rs.next()) {
            List<String> row = new ArrayList<>();
            for (int i = 1; i <= columnCount; i++) {
                Object value = rs.getObject(i);
                if (value == null) {
                    row.add(SQL_NULL_SENTINEL);
                } else if (value instanceof byte[] bytes) {
                    row.add(SQL_BIN_PREFIX + "0x" + java.util.HexFormat.of().formatHex(bytes));
                } else if (value instanceof java.sql.Blob blob) {
                    try {
                        long len = blob.length();
                        byte[] bytes = len == 0 ? new byte[0] : blob.getBytes(1, (int) Math.min(len, Integer.MAX_VALUE));
                        row.add(SQL_BIN_PREFIX + "0x" + java.util.HexFormat.of().formatHex(bytes));
                    } finally {
                        try { blob.free(); } catch (SQLException | AbstractMethodError | UnsupportedOperationException ignored) {}
                    }
                } else if (value instanceof java.sql.Clob clob) {
                    try {
                        long len = clob.length();
                        row.add(encodeSqlCellString(len == 0 ? "" : clob.getSubString(1, (int) Math.min(len, Integer.MAX_VALUE))));
                    } finally {
                        try { clob.free(); } catch (SQLException | AbstractMethodError | UnsupportedOperationException ignored) {}
                    }
                } else if (value instanceof java.sql.Timestamp) {
                    // Preserve timezone offset for TIMESTAMPTZ / DATETIMEOFFSET instead of
                    // dropping offset via Timestamp.toString() in JVM local timezone.
                    int colType = rs.getMetaData().getColumnType(i);
                    String colTypeName = rs.getMetaData().getColumnTypeName(i);
                    String lowerType = colTypeName != null ? colTypeName.toLowerCase(java.util.Locale.ROOT) : "";
                    boolean hasTz = colType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE
                        || lowerType.contains("timestamptz")
                        || lowerType.contains("with time zone")
                        || lowerType.contains("datetimeoffset");
                    if (hasTz) {
                        String tzStr = null;
                        try {
                            java.time.OffsetDateTime odt = rs.getObject(i, java.time.OffsetDateTime.class);
                            if (odt != null) {
                                tzStr = odt.toString();
                            }
                        } catch (SQLException | AbstractMethodError | UnsupportedOperationException ignored) {}
                        if (tzStr == null) {
                            try {
                                tzStr = rs.getString(i);
                            } catch (SQLException ignored) {}
                        }
                        row.add(encodeSqlCellString(tzStr != null ? tzStr : value.toString()));
                    } else {
                        // Avoid java.sql.Timestamp.toString() DST-gap distortion in JVM local timezone
                        String tsStr = null;
                        try {
                            tsStr = rs.getString(i);
                        } catch (SQLException ignored) {}
                        if (tsStr == null) {
                            try {
                                java.time.LocalDateTime ldt = rs.getObject(i, java.time.LocalDateTime.class);
                                if (ldt != null) {
                                    tsStr = ldt.toString().replace('T', ' ');
                                }
                            } catch (SQLException | AbstractMethodError | UnsupportedOperationException ignored) {}
                        }
                        row.add(encodeSqlCellString(tsStr != null ? tsStr : value.toString()));
                    }
                } else if (value instanceof java.sql.Date) {
                    // java.sql.Date.toString() drops BC/AD era on PostgreSQL; prefer rs.getString(i)
                    String dateStr = null;
                    try {
                        dateStr = rs.getString(i);
                    } catch (SQLException ignored) {}
                    row.add(encodeSqlCellString(dateStr != null ? dateStr : value.toString()));
                } else if (value instanceof Boolean) {
                    // MySQL Connector/J tinyInt1isBit=true&transformedBitIsBoolean=true converts
                    // TINYINT(1) metadata typeName to "BOOLEAN" and collapses values 1, 2, -1 into
                    // Boolean.TRUE. Check the underlying integer value on MySQL/MariaDB so
                    // non-0/1 TINYINT(1) primary keys never lose identity.
                    String colTypeName = null;
                    boolean isMysqlFamily = false;
                    try {
                        colTypeName = rs.getMetaData().getColumnTypeName(i);
                    } catch (SQLException ignored) {}
                    try {
                        Statement st = rs.getStatement();
                        if (st != null && st.getConnection() != null && st.getConnection().getMetaData() != null) {
                            String prod = st.getConnection().getMetaData().getDatabaseProductName();
                            if (prod != null) {
                                String lower = prod.toLowerCase();
                                isMysqlFamily = lower.contains("mysql") || lower.contains("mariadb");
                            }
                        }
                    } catch (SQLException ignored) {}
                    if (isMysqlFamily || (colTypeName != null && colTypeName.toUpperCase().contains("TINYINT"))) {
                        String intStr = null;
                        try {
                            int rawInt = rs.getInt(i);
                            if ((colTypeName != null && colTypeName.toUpperCase().contains("TINYINT"))
                                    || (rawInt != 0 && rawInt != 1)) {
                                intStr = String.valueOf(rawInt);
                            }
                        } catch (SQLException ignored) {}
                        row.add(encodeSqlCellString(intStr != null ? intStr : value.toString()));
                    } else if (colTypeName != null && colTypeName.equalsIgnoreCase("BIT")) {
                        // PostgreSQL BIT(1) returns Boolean from getObject(); serialize as "1"/"0"
                        // so CAST(? AS varbit) succeeds on inline edit/delete.
                        String bitStr = null;
                        try {
                            bitStr = rs.getString(i);
                        } catch (SQLException ignored) {}
                        if (bitStr == null || (!"0".equals(bitStr) && !"1".equals(bitStr))) {
                            bitStr = Boolean.TRUE.equals(value) ? "1" : "0";
                        }
                        row.add(encodeSqlCellString(bitStr));
                    } else {
                        row.add(encodeSqlCellString(value.toString()));
                    }
                } else if (value instanceof java.sql.Time) {
                    // java.sql.Time.toString() drops fractional seconds; prefer rs.getString(i) / LocalTime
                    String timeStr = null;
                    try {
                        timeStr = rs.getString(i);
                    } catch (SQLException ignored) {}
                    if (timeStr == null) {
                        try {
                            java.time.LocalTime lt = rs.getObject(i, java.time.LocalTime.class);
                            if (lt != null) {
                                timeStr = lt.toString();
                            }
                        } catch (SQLException | AbstractMethodError | UnsupportedOperationException ignored) {}
                    }
                    row.add(encodeSqlCellString(timeStr != null ? timeStr : value.toString()));
                } else {
                    row.add(encodeSqlCellString(value.toString()));
                }
            }
            rows.add(row);
            rowCount++;
        }

        return rowCount;
    }

    private org.dbear.thrift.ConnectionInfo toThriftConnectionInfo(ConnectionInfo info) {
        return ThriftTransport.createConnectionInfo(
                info.connectionId(),
                info.driver(),
                info.database(),
                info.host(),
                info.port(),
                info.user(),
                info.state(),
                info.connectedAt(),
                info.lastUsedAt(),
                info.databaseProductName(),
                info.databaseProductVersion(),
                info.autoCommit(),
                info.transactionIsolation(),
                info.activeStatements(),
                info.hasResultSet());
    }

    private DBearException createException(String code, String message, String sqlState) {
        DBearException ex = new DBearException();
        ex.setError(ThriftTransport.createError(code, message, sqlState));
        return ex;
    }

    private String extractHostPortSegment(String url) {
        if (url == null) return null;
        String after;
        if (url.contains("://")) {
            after = url.substring(url.indexOf("://") + 3);
        } else if (url.contains("@")) {
            after = url.substring(url.indexOf("@") + 1);
            if (after.startsWith("//")) {
                after = after.substring(2);
            }
        } else {
            return null;
        }
        int end = after.length();
        for (char sep : new char[]{'/', ';', '?'}) {
            int idx = after.indexOf(sep);
            if (idx >= 0 && idx < end) {
                end = idx;
            }
        }
        String hostPort = after.substring(0, end);
        if (hostPort.contains("@")) {
            hostPort = hostPort.substring(hostPort.indexOf("@") + 1);
        }
        return hostPort;
    }

    private String extractHostFromUrl(String url) {
        String hostPort = extractHostPortSegment(url);
        if (hostPort != null && !hostPort.isEmpty()) {
            if (hostPort.startsWith("[")) {
                int closeIdx = hostPort.indexOf(']');
                if (closeIdx > 1) {
                    return hostPort.substring(1, closeIdx);
                }
            }
            int firstColon = hostPort.indexOf(':');
            if (firstColon > 0) {
                return hostPort.substring(0, firstColon);
            }
            return hostPort;
        }
        return "localhost";
    }

    private int extractPortFromUrl(String url) {
        String hostPort = extractHostPortSegment(url);
        if (hostPort != null && !hostPort.isEmpty()) {
            String portPart = null;
            if (hostPort.startsWith("[")) {
                int closeIdx = hostPort.indexOf(']');
                if (closeIdx > 0 && closeIdx + 1 < hostPort.length() && hostPort.charAt(closeIdx + 1) == ':') {
                    portPart = hostPort.substring(closeIdx + 2);
                }
            } else {
                int firstColon = hostPort.indexOf(':');
                if (firstColon > 0) {
                    portPart = hostPort.substring(firstColon + 1);
                }
            }
            if (portPart != null) {
                // Handle Oracle SID syntax host:port:SID
                int nextColon = portPart.indexOf(':');
                if (nextColon > 0) {
                    portPart = portPart.substring(0, nextColon);
                }
                try {
                    return Integer.parseInt(portPart);
                } catch (NumberFormatException e) {
                    return 0;
                }
            }
        }
        return 0;
    }

    private String extractDatabaseFromUrl(String url) {
        if (url == null) {
            return "";
        }
        String lower = url.toLowerCase();
        if (lower.startsWith("jdbc:oracle:")) {
            int at = url.indexOf('@');
            if (at >= 0) {
                String spec = url.substring(at + 1).trim();
                if (spec.startsWith("//")) {
                    spec = spec.substring(2);
                }
                if (spec.startsWith("(")) {
                    java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("(?i)(?:SERVICE_NAME|SID)\\s*=\\s*([^)\\s]+)")
                        .matcher(spec);
                    if (m.find()) {
                        return m.group(1).trim();
                    }
                } else {
                    int slash = spec.indexOf('/');
                    if (slash >= 0 && slash + 1 < spec.length()) {
                        String db = spec.substring(slash + 1);
                        int q = db.indexOf('?');
                        if (q >= 0) db = db.substring(0, q);
                        int sc = db.indexOf(';');
                        if (sc >= 0) db = db.substring(0, sc);
                        return db.trim();
                    }
                    int lastColon = spec.lastIndexOf(':');
                    if (lastColon >= 0 && lastColon + 1 < spec.length()) {
                        String sid = spec.substring(lastColon + 1);
                        int q = sid.indexOf('?');
                        if (q >= 0) sid = sid.substring(0, q);
                        return sid.trim();
                    }
                }
            }
        }
        if (url.contains("://")) {
            String afterProtocol = url.substring(url.indexOf("://") + 3);
            if (afterProtocol.contains(";")) {
                for (String seg : afterProtocol.split(";")) {
                    int eq = seg.indexOf('=');
                    if (eq > 0) {
                        String key = seg.substring(0, eq).trim().toLowerCase();
                        if (key.equals("databasename") || key.equals("database")) {
                            return seg.substring(eq + 1).trim();
                        }
                    }
                }
            }
            if (afterProtocol.contains("/")) {
                String database = afterProtocol.substring(afterProtocol.indexOf("/") + 1);
                if (database.contains("?")) {
                    database = database.substring(0, database.indexOf("?"));
                }
                if (database.contains(";")) {
                    database = database.substring(0, database.indexOf(";"));
                }
                return database;
            }
        }
        return url;
    }
    
    public DownloadDependenciesResponse handleStartDownload(DownloadDependenciesRequest request) throws DBearException {
        String driverId = request.getDriverId();
        String downloadId = request.getDownloadId();
        int maxConcurrent = request.isSetMaxConcurrent() ? request.getMaxConcurrent() : 4;
        
        DriverDescriptor driver = connectionRegistry.driverRegistry().get(driverId);
        if (driver == null) {
            throw createException("UNKNOWN_DRIVER", "Unknown driver: " + driverId, null);
        }
        
        List<String> artifacts = driver.mavenArtifacts();
        if (artifacts == null || artifacts.isEmpty()) {
            throw createException("NO_ARTIFACTS", "No Maven artifacts defined for driver: " + driverId, null);
        }
        
        Consumer<DownloadProgress> callback = progressCallbacks.get(downloadId);
        
        parallelDownloader.downloadAll(downloadId, artifacts, maxConcurrent, progress -> {
            if (callback != null) {
                callback.accept(progress);
            }
            if (progress.isIsComplete()) {
                progressCallbacks.remove(downloadId);
            }
        });
        
        DownloadDependenciesResponse response = new DownloadDependenciesResponse();
        response.setDownloadId(downloadId);
        response.setStarted(true);
        response.setArtifacts(artifacts);
        return response;
    }
    
    public DownloadProgress handleGetDownloadProgress(String downloadId) throws DBearException {
        DownloadProgress progress = parallelDownloader.getProgress(downloadId);
        if (progress == null) {
            throw createException("DOWNLOAD_NOT_FOUND", "Download not found: " + downloadId, null);
        }
        return progress;
    }
    
    public void handleCancelDownload(String downloadId) {
        parallelDownloader.cancel(downloadId);
        progressCallbacks.remove(downloadId);
    }
    
    public List<PluginInfo> handleListPlugins(ListPluginsRequest request) throws DBearException {
        try {
            boolean includeInstalled = request.isSetIncludeInstalled() ? request.isIncludeInstalled() : true;
            boolean includeAvailable = request.isSetIncludeAvailable() ? request.isIncludeAvailable() : true;
            
            List<PluginDownloader.PluginInfo> plugins = pluginDownloader.listPlugins(includeInstalled, includeAvailable);
            
            List<PluginInfo> result = new ArrayList<>();
            for (PluginDownloader.PluginInfo p : plugins) {
                PluginInfo info = new PluginInfo();
                info.setPluginId(p.pluginId());
                info.setName(p.name());
                info.setVersion(p.version());
                info.setInstalled(p.installed());
                if (p.description() != null) info.setDescription(p.description());
                if (p.downloadUrl() != null) info.setDownloadUrl(p.downloadUrl());
                info.setFileSize(p.fileSize());
                if (p.installedVersion() != null) info.setInstalledVersion(p.installedVersion());
                if (p.latestVersion() != null) info.setLatestVersion(p.latestVersion());
                info.setHasUpdate(p.hasUpdate());
                if (p.installedPath() != null) info.setInstalledPath(p.installedPath());
                result.add(info);
            }
            return result;
        } catch (Exception e) {
            throw createException("PLUGIN_LIST_ERROR", "Failed to list plugins: " + e.getMessage(), null);
        }
    }
    
    public DownloadPluginResponse handleDownloadPlugin(DownloadPluginRequest request) throws DBearException {
        String pluginId = request.getPluginId();
        String version = request.isSetVersion() ? request.getVersion() : null;
        
        log.info("Downloading plugin: {} (version: {})", pluginId, version != null ? version : "latest");
        
        PluginDownloader.DownloadResult result = pluginDownloader.downloadPlugin(pluginId, version);
        
        DownloadPluginResponse response = new DownloadPluginResponse();
        response.setPluginId(result.pluginId());
        response.setVersion(result.version() != null ? result.version() : "");
        response.setSuccess(result.success());
        if (result.installedPath() != null) response.setInstalledPath(result.installedPath());
        if (result.errorMessage() != null) response.setErrorMessage(result.errorMessage());
        
        return response;
    }
    
    public UninstallPluginResponse handleUninstallPlugin(UninstallPluginRequest request) throws DBearException {
        String pluginId = request.getPluginId();
        log.info("Uninstalling plugin: {}", pluginId);
        
        PluginDownloader.UninstallResult result = pluginDownloader.uninstallPlugin(pluginId);
        
        UninstallPluginResponse response = new UninstallPluginResponse();
        response.setPluginId(result.pluginId());
        response.setSuccess(result.success());
        if (result.errorMessage() != null) response.setErrorMessage(result.errorMessage());
        
        return response;
    }
    
    public ReinstallPluginResponse handleReinstallPlugin(ReinstallPluginRequest request) throws DBearException {
        String pluginId = request.getPluginId();
        String version = request.isSetVersion() ? request.getVersion() : null;
        log.info("Reinstalling plugin: {} (version: {})", pluginId, version != null ? version : "latest");
        
        PluginDownloader.ReinstallResult result = pluginDownloader.reinstallPlugin(pluginId, version);
        
        ReinstallPluginResponse response = new ReinstallPluginResponse();
        response.setPluginId(result.pluginId());
        response.setVersion(result.version() != null ? result.version() : "");
        response.setSuccess(result.success());
        if (result.installedPath() != null) response.setInstalledPath(result.installedPath());
        if (result.errorMessage() != null) response.setErrorMessage(result.errorMessage());
        
        return response;
    }
    
    public UpdateAllPluginsResponse handleUpdateAllPlugins(UpdateAllPluginsRequest request) throws DBearException {
        boolean dryRun = request.isSetDryRun() && request.isDryRun();
        log.info("Updating all plugins (dryRun: {})", dryRun);
        
        PluginDownloader.UpdateAllResult result;
        try {
            result = pluginDownloader.updateAllPlugins(dryRun);
        } catch (java.io.IOException e) {
            throw createException("PLUGIN_UPDATE_CHECK_FAILED",
                "Failed to check for plugin updates: " + e.getMessage(), null);
        }
        
        UpdateAllPluginsResponse response = new UpdateAllPluginsResponse();
        List<PluginUpdateInfo> updates = new ArrayList<>();
        for (PluginDownloader.PluginUpdateInfo u : result.updates()) {
            PluginUpdateInfo info = new PluginUpdateInfo();
            info.setPluginId(u.pluginId());
            info.setCurrentVersion(u.currentVersion());
            info.setNewVersion(u.newVersion());
            info.setSuccess(u.success());
            if (u.errorMessage() != null) info.setErrorMessage(u.errorMessage());
            updates.add(info);
        }
        response.setUpdates(updates);
        response.setSuccessCount(result.successCount());
        response.setFailureCount(result.failureCount());
        
        return response;
    }
    
    public RollbackPluginResponse handleRollbackPlugin(RollbackPluginRequest request) throws DBearException {
        String pluginId = request.getPluginId();
        log.info("Rolling back plugin: {}", pluginId);
        
        PluginDownloader.RollbackResult result = pluginDownloader.rollbackPlugin(pluginId);
        
        RollbackPluginResponse response = new RollbackPluginResponse();
        response.setPluginId(result.pluginId());
        response.setRestoredVersion(result.restoredVersion() != null ? result.restoredVersion() : "");
        response.setSuccess(result.success());
        if (result.errorMessage() != null) response.setErrorMessage(result.errorMessage());
        
        return response;
    }
    
    public ListPluginBackupsResponse handleListPluginBackups(ListPluginBackupsRequest request) throws DBearException {
        String pluginId = request.isSetPluginId() ? request.getPluginId() : null;
        log.info("Listing plugin backups (pluginId: {})", pluginId != null ? pluginId : "all");
        
        List<PluginDownloader.BackupInfo> backups = pluginDownloader.listBackups(pluginId);
        
        ListPluginBackupsResponse response = new ListPluginBackupsResponse();
        List<PluginBackupInfo> backupInfos = new ArrayList<>();
        for (PluginDownloader.BackupInfo b : backups) {
            PluginBackupInfo info = new PluginBackupInfo();
            info.setPluginId(b.pluginId());
            info.setVersion(b.version());
            info.setBackupPath(b.backupPath());
            info.setBackupTime(b.backupTime());
            info.setFileSize(b.fileSize());
            backupInfos.add(info);
        }
        response.setBackups(backupInfos);
        
        return response;
    }
    
    public ReloadPluginResponse handleReloadPlugin(ReloadPluginRequest request) throws DBearException {
        String pluginPath = request.getPluginPath();
        log.info("Reloading plugin from: {}", pluginPath);
        
        ReloadPluginResponse response = new ReloadPluginResponse();
        try {
            String pluginId = PluginManagerFactory.reloadPlugin(java.nio.file.Paths.get(pluginPath));
            if (pluginId != null) {
                response.setSuccess(true);
                response.setPluginId(pluginId);
            } else {
                response.setSuccess(false);
                response.setErrorMessage("Failed to reload plugin from: " + pluginPath);
            }
        } catch (Exception e) {
            response.setSuccess(false);
            response.setErrorMessage(e.getMessage());
        }
        
        return response;
    }
    
    public ReloadAllPluginsResponse handleReloadAllPlugins(ReloadAllPluginsRequest request) throws DBearException {
        log.info("Reloading all plugins");
        
        ReloadAllPluginsResponse response = new ReloadAllPluginsResponse();
        try {
            PluginManagerFactory.reloadAllPlugins();
            int count = PluginManagerFactory.getDatabasePlugins().size();
            response.setSuccess(true);
            response.setLoadedCount(count);
        } catch (Exception e) {
            response.setSuccess(false);
            response.setLoadedCount(0);
            response.setErrorMessage(e.getMessage());
        }
        
        return response;
    }

    public Set<String> getActiveDriverIds() {
        Set<String> active = new LinkedHashSet<>();
        for (ConnectionInfo info : connectionRegistry.listConnections()) {
            if (info.driver() != null && !info.driver().isBlank()) {
                active.add(info.driver());
            }
        }
        for (var pooled : connectionRegistry.listPooledConnections()) {
            if (pooled.driver() != null && !pooled.driver().isBlank()) {
                active.add(pooled.driver());
            }
        }
        return active;
    }

    public Set<String> getActivePluginIds() {
        Set<String> activeDrivers = getActiveDriverIds();
        Set<String> activePlugins = new LinkedHashSet<>();
        if (activeDrivers.isEmpty()) {
            return activePlugins;
        }
        org.pf4j.PluginManager pm = PluginManagerFactory.getInstance();
        if (pm == null) {
            return activePlugins;
        }
        for (org.pf4j.PluginWrapper wrapper : pm.getPlugins()) {
            String pid = wrapper.getPluginId();
            if (activeDrivers.contains(pid)) {
                activePlugins.add(pid);
                continue;
            }
            for (String drv : activeDrivers) {
                if (pid.equals("dbear-plugin-" + drv) || pid.contains(drv)) {
                    activePlugins.add(pid);
                    break;
                }
            }
        }
        return activePlugins;
    }

    public Map<String, Object> handleDisablePlugin(String pluginId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plugin_id", pluginId != null ? pluginId : "");
        if (pluginId == null || pluginId.isBlank()) {
            out.put("success", false);
            out.put("error_message", "plugin_id is required");
            return out;
        }
        Set<String> activePlugins = getActivePluginIds();
        if (activePlugins.contains(pluginId)) {
            out.put("success", false);
            out.put("in_use", true);
            out.put("error_message", "Plugin '" + pluginId + "' is currently used by an active connection");
            return out;
        }
        boolean ok = PluginManagerFactory.disablePlugin(pluginId);
        out.put("success", ok);
        if (!ok) {
            out.put("error_message", "Failed to disable plugin: " + pluginId);
        }
        return out;
    }

    public Map<String, Object> handleEnablePlugin(String pluginId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plugin_id", pluginId != null ? pluginId : "");
        if (pluginId == null || pluginId.isBlank()) {
            out.put("success", false);
            out.put("error_message", "plugin_id is required");
            return out;
        }
        boolean ok = PluginManagerFactory.enablePlugin(pluginId);
        out.put("success", ok);
        if (!ok) {
            out.put("error_message", "Failed to enable plugin: " + pluginId);
        }
        return out;
    }

    public Map<String, Object> handleUnloadDriver(String driverId) {
        Set<String> activeDrivers = getActiveDriverIds();
        var res = connectionRegistry.driverRegistry().unloadDriver(driverId, activeDrivers);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("driver_id", res.driverId());
        out.put("success", res.unloaded());
        out.put("in_use", res.inUse());
        out.put("class_loader_closed", res.classLoaderClosed());
        out.put("message", res.message());
        return out;
    }

    public Map<String, Object> handleCleanupUnusedResources(
            boolean unloadPlugins,
            boolean unloadDrivers,
            boolean deleteDriverJars,
            boolean cleanupBackups,
            boolean dryRun,
            long minIdleSeconds) {
        Set<String> activeDrivers = getActiveDriverIds();
        Set<String> activePlugins = getActivePluginIds();
        for (String drv : activeDrivers) {
            connectionRegistry.driverRegistry().touchDriver(drv);
        }
        for (String pid : activePlugins) {
            PluginManagerFactory.touchPlugin(pid);
        }

        List<String> unloadedPlugins = List.of();
        if (unloadPlugins && !dryRun) {
            unloadedPlugins = PluginManagerFactory.unloadUnusedPlugins(activePlugins, minIdleSeconds);
        } else if (unloadPlugins) {
            List<String> preview = new ArrayList<>();
            for (String pid : PluginManagerFactory.getLoadedPluginIds()) {
                if (!activePlugins.contains(pid)
                        && (minIdleSeconds <= 0L || PluginManagerFactory.getPluginIdleSeconds(pid) >= minIdleSeconds)) {
                    preview.add(pid);
                }
            }
            unloadedPlugins = preview;
        }

        List<String> unloadedDrivers = List.of();
        if (unloadDrivers && !dryRun) {
            unloadedDrivers = connectionRegistry.driverRegistry().unloadUnusedDrivers(activeDrivers, minIdleSeconds);
        } else if (unloadDrivers) {
            List<String> preview = new ArrayList<>();
            for (String drv : connectionRegistry.driverRegistry().getLoadedDriverIds()) {
                if (!activeDrivers.contains(drv)
                        && (minIdleSeconds <= 0L || connectionRegistry.driverRegistry().getDriverIdleSeconds(drv) >= minIdleSeconds)) {
                    preview.add(drv);
                }
            }
            unloadedDrivers = preview;
        }

        List<String> deletedDriverJars = List.of();
        long freedDriverBytes = 0L;
        if (deleteDriverJars) {
            var jarRes = connectionRegistry.driverRegistry().cleanupUnusedDriverJars(activeDrivers, dryRun);
            deletedDriverJars = jarRes.deletedFiles();
            freedDriverBytes = jarRes.freedBytes();
        }

        List<String> deletedBackups = List.of();
        long freedBackupBytes = 0L;
        if (cleanupBackups) {
            var backupRes = pluginDownloader.cleanupBackups(dryRun);
            deletedBackups = backupRes.deletedFiles();
            freedBackupBytes = backupRes.freedBytes();
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("dry_run", dryRun);
        out.put("unloaded_plugins", unloadedPlugins);
        out.put("unloaded_drivers", unloadedDrivers);
        out.put("deleted_driver_jars", deletedDriverJars);
        out.put("deleted_backups", deletedBackups);
        out.put("freed_bytes", freedDriverBytes + freedBackupBytes);
        out.put("skipped_active_drivers", new ArrayList<>(activeDrivers));
        out.put("skipped_active_plugins", new ArrayList<>(activePlugins));
        return out;
    }

    public Map<String, Object> handleListLoadedResources() {
        Set<String> activeDrivers = getActiveDriverIds();
        Set<String> activePlugins = getActivePluginIds();
        var cacheStats = connectionRegistry.driverRegistry().getDriverCacheStats(activeDrivers);
        List<PluginDownloader.BackupInfo> backups = pluginDownloader.listBackups(null);
        long backupBytes = backups.stream().mapToLong(PluginDownloader.BackupInfo::fileSize).sum();

        Map<String, Object> driverCache = new LinkedHashMap<>();
        driverCache.put("driver_path", cacheStats.driverPath());
        driverCache.put("total_jars", cacheStats.totalJars());
        driverCache.put("total_bytes", cacheStats.totalBytes());
        driverCache.put("unused_jars", cacheStats.unusedJars());
        driverCache.put("unused_bytes", cacheStats.unusedBytes());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("active_drivers", new ArrayList<>(activeDrivers));
        out.put("active_plugins", new ArrayList<>(activePlugins));
        out.put("loaded_drivers", cacheStats.loadedDrivers());
        out.put("loaded_plugins", PluginManagerFactory.getLoadedPluginIds());
        out.put("disabled_plugins", new ArrayList<>(PluginManagerFactory.getDisabledPlugins()));
        out.put("backup_count", backups.size());
        out.put("backup_bytes", backupBytes);
        out.put("driver_cache", driverCache);
        return out;
    }
}
