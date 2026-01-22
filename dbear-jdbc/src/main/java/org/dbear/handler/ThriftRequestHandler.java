package org.dbear.handler;

import org.apache.thrift.TException;
import org.dbear.connection.ConnectionContext;
import org.dbear.connection.ConnectionContext.ConnectionInfo;
import org.dbear.driver.DriverDescriptor;
import org.dbear.driver.MavenDownloader;
import org.dbear.ipc.ThriftTransport;
import org.dbear.thrift.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

public class ThriftRequestHandler {
    private static final Logger log = LoggerFactory.getLogger(ThriftRequestHandler.class);

    private final ConnectionRegistry connectionRegistry;

    public ThriftRequestHandler(ConnectionRegistry connectionRegistry) {
        this.connectionRegistry = connectionRegistry;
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

        ConnectionInfo info = connectionRegistry.getConnectionInfo(connectionId);
        return toThriftConnectionInfo(info);
    }

    public void handleDisconnect(DisconnectRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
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
        String connectionId = request.getConnectionId();
        String sql = request.getSql();
        int fetchSize = request.getFetchSize();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ctx.markBusy();
        try {
            ctx.clearResultSet();

            Statement stmt = ctx.connection().createStatement();
            stmt.setFetchSize(fetchSize);
            ctx.addStatement(stmt);

            boolean isResultSet = stmt.execute(sql);

            QueryResult result = new QueryResult();
            result.setConnectionId(connectionId);

            if (isResultSet) {
                ResultSet rs = stmt.getResultSet();
                String cursorId = UUID.randomUUID().toString();
                ctx.setCurrentResultSet(rs, cursorId);

                QueryResultData queryResult = buildQueryResultData(rs, fetchSize, cursorId);
                result.setQueryResult(queryResult);
            } else {
                int updateCount = stmt.getUpdateCount();
                UpdateResult updateResult = new UpdateResult();
                updateResult.setAffectedRows(updateCount);
                updateResult.setGeneratedKeys(new ArrayList<>());
                result.setUpdateResult(updateResult);

                stmt.close();
                ctx.removeStatement(stmt);
            }

            ctx.markIdle();
            return result;

        } catch (SQLException e) {
            ctx.markError();
            throw createException("SQL_ERROR", e.getMessage(), e.getSQLState());
        }
    }

    public FetchMoreResult handleFetchMore(FetchMoreRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();
        String cursorId = request.getCursorId();
        int fetchSize = request.getFetchSize();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ResultSet rs = ctx.currentResultSet();
        if (rs == null) {
            throw createException("NO_RESULT_SET", "No active result set for connection: " + connectionId, null);
        }

        if (cursorId != null && !cursorId.equals(ctx.currentCursorId())) {
            throw createException("CURSOR_MISMATCH", "Cursor ID mismatch", null);
        }

        ctx.markBusy();
        try {
            List<List<String>> rows = new ArrayList<>();
            int rowCount = fetchRows(rs, rows, fetchSize);
            
            boolean hasMore;
            try {
                hasMore = !rs.isAfterLast();
            } catch (SQLException isAfterLastEx) {
                hasMore = rowCount >= fetchSize;
            }

            if (!hasMore) {
                ctx.clearResultSet();
            }

            ctx.markIdle();

            FetchMoreResult result = new FetchMoreResult();
            result.setConnectionId(connectionId);
            result.setRows(rows);
            result.setRowCount(rowCount);
            result.setHasMore(hasMore);
            return result;

        } catch (SQLException e) {
            ctx.markError();
            throw createException("SQL_ERROR", e.getMessage(), e.getSQLState());
        }
    }

    public void handleCancelQuery(CancelQueryRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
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
    }

    public void handleBeginTransaction(BeginTransactionRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ctx.connection().setAutoCommit(false);
    }

    public void handleCommit(CommitRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ctx.connection().commit();
        ctx.connection().setAutoCommit(true);
    }

    public void handleRollback(RollbackRequest request) throws SQLException, DBearException {
        String connectionId = request.getConnectionId();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        ctx.connection().rollback();
        ctx.connection().setAutoCommit(true);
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

        Path driverPath = Paths.get(System.getProperty("user.home"), ".dbear", "drivers");
        MavenDownloader downloader = new MavenDownloader(driverPath);

        AtomicReference<Exception> downloadError = new AtomicReference<>();

        for (String artifact : driver.mavenArtifacts()) {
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

        connectionRegistry.driverRegistry().setDriverPath(driverPath.toString());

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
        String schema = request.getSchema();
        String table = request.getTable();

        ConnectionContext ctx = connectionRegistry.getContext(connectionId);
        if (ctx == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId, null);
        }

        DatabaseMetaData dbMeta = ctx.connection().getMetaData();
        ResultSet rs = switch (metadataType) {
            case "schemas" -> dbMeta.getSchemas();
            case "tables" -> dbMeta.getTables(null, schema, "%", new String[]{"TABLE", "VIEW"});
            case "columns" -> dbMeta.getColumns(null, schema, table, "%");
            case "primary_keys" -> dbMeta.getPrimaryKeys(null, schema, table);
            case "foreign_keys" -> dbMeta.getImportedKeys(null, schema, table);
            case "indexes" -> dbMeta.getIndexInfo(null, schema, table, false, false);
            default -> throw createException("INVALID_METADATA_TYPE", "Unknown metadata type: " + metadataType, null);
        };

        String cursorId = UUID.randomUUID().toString();
        QueryResultData queryResult = buildQueryResultData(rs, 1000, cursorId);
        rs.close();

        QueryResult result = new QueryResult();
        result.setConnectionId(connectionId);
        result.setQueryResult(queryResult);
        return result;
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
        
        // Some JDBC drivers (e.g., DuckDB) don't support isAfterLast()
        boolean hasMore;
        try {
            hasMore = !rs.isAfterLast();
        } catch (SQLException e) {
            // Fallback: assume no more rows if we fetched less than fetchSize
            hasMore = rowCount >= fetchSize;
        }

        return ThriftTransport.createQueryResultData(columns, rows, rowCount, hasMore, cursorId);
    }

    private int fetchRows(ResultSet rs, List<List<String>> rows, int fetchSize) throws SQLException {
        int columnCount = rs.getMetaData().getColumnCount();
        int rowCount = 0;

        while (rs.next() && rowCount < fetchSize) {
            List<String> row = new ArrayList<>();
            for (int i = 1; i <= columnCount; i++) {
                Object value = rs.getObject(i);
                row.add(value == null ? null : value.toString());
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

    private String extractHostFromUrl(String url) {
        if (url.contains("://")) {
            String afterProtocol = url.substring(url.indexOf("://") + 3);
            if (afterProtocol.contains("/")) {
                String hostPort = afterProtocol.substring(0, afterProtocol.indexOf("/"));
                if (hostPort.contains(":")) {
                    return hostPort.substring(0, hostPort.indexOf(":"));
                }
                return hostPort;
            }
        }
        return "localhost";
    }

    private int extractPortFromUrl(String url) {
        if (url.contains("://")) {
            String afterProtocol = url.substring(url.indexOf("://") + 3);
            if (afterProtocol.contains(":")) {
                String portPart = afterProtocol.substring(afterProtocol.indexOf(":") + 1);
                if (portPart.contains("/")) {
                    portPart = portPart.substring(0, portPart.indexOf("/"));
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
        if (url.contains("://")) {
            String afterProtocol = url.substring(url.indexOf("://") + 3);
            if (afterProtocol.contains("/")) {
                String database = afterProtocol.substring(afterProtocol.indexOf("/") + 1);
                if (database.contains("?")) {
                    database = database.substring(0, database.indexOf("?"));
                }
                return database;
            }
        }
        return url;
    }
}
