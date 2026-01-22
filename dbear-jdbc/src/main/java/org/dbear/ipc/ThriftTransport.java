package org.dbear.ipc;

import org.apache.thrift.TBase;
import org.apache.thrift.TException;
import org.apache.thrift.protocol.TBinaryProtocol;
import org.apache.thrift.transport.TIOStreamTransport;
import org.apache.thrift.transport.TTransportException;
import org.dbear.thrift.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ThriftTransport {
    private static final Logger log = LoggerFactory.getLogger(ThriftTransport.class);

    public static <T extends TBase<?, ?>> byte[] serialize(T obj) throws TException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        TIOStreamTransport transport = new TIOStreamTransport(baos);
        TBinaryProtocol protocol = new TBinaryProtocol(transport);
        obj.write(protocol);
        return baos.toByteArray();
    }

    @SuppressWarnings("unchecked")
    public static <T extends TBase<?, ?>> T deserialize(byte[] data, Class<T> clazz) throws TException {
        try {
            T obj = clazz.getDeclaredConstructor().newInstance();
            ByteArrayInputStream bais = new ByteArrayInputStream(data);
            TIOStreamTransport transport = new TIOStreamTransport(bais);
            TBinaryProtocol protocol = new TBinaryProtocol(transport);
            obj.read(protocol);
            return obj;
        } catch (ReflectiveOperationException e) {
            throw new TTransportException("Failed to instantiate " + clazz.getName(), e);
        }
    }

    public static DriverInfo createDriverInfo(
            String id,
            String name,
            String version,
            String className,
            boolean available,
            Integer defaultPort,
            String urlTemplate
    ) {
        DriverInfo info = new DriverInfo();
        info.setId(id);
        info.setName(name);
        info.setVersion(version);
        info.setClassName(className);
        info.setAvailable(available);
        if (defaultPort != null) {
            info.setDefaultPort(defaultPort);
        }
        if (urlTemplate != null) {
            info.setUrlTemplate(urlTemplate);
        }
        return info;
    }

    public static ConnectionInfo createConnectionInfo(
            String connectionId,
            String driver,
            String database,
            String host,
            int port,
            String user,
            String state,
            long connectedAt,
            long lastUsedAt,
            String databaseProductName,
            String databaseProductVersion,
            boolean autoCommit,
            String transactionIsolation,
            int activeStatements,
            boolean hasResultSet
    ) {
        ConnectionInfo info = new ConnectionInfo();
        info.setConnectionId(connectionId);
        info.setDriver(driver);
        info.setDatabase(database);
        info.setHost(host);
        info.setPort(port);
        if (user != null) {
            info.setUser(user);
        }
        info.setState(state);
        info.setConnectedAt(connectedAt);
        info.setLastUsedAt(lastUsedAt);
        if (databaseProductName != null) {
            info.setDatabaseProductName(databaseProductName);
        }
        if (databaseProductVersion != null) {
            info.setDatabaseProductVersion(databaseProductVersion);
        }
        info.setAutoCommit(autoCommit);
        info.setTransactionIsolation(transactionIsolation);
        info.setActiveStatements(activeStatements);
        info.setHasResultSet(hasResultSet);
        return info;
    }

    public static BridgeStatus createBridgeStatus(
            long pid,
            long uptimeSeconds,
            long memoryUsedBytes,
            List<DriverInfo> loadedDrivers,
            List<ConnectionSummary> activeConnections,
            boolean socketListening,
            String socketPath
    ) {
        BridgeStatus status = new BridgeStatus();
        status.setPid(pid);
        status.setUptimeSeconds(uptimeSeconds);
        status.setMemoryUsedBytes(memoryUsedBytes);
        status.setLoadedDrivers(loadedDrivers);
        status.setActiveConnections(activeConnections);
        status.setSocketListening(socketListening);
        if (socketPath != null) {
            status.setSocketPath(socketPath);
        }
        return status;
    }

    public static ConnectionSummary createConnectionSummary(
            String connectionId,
            String driver,
            String database,
            String state,
            long connectedAt,
            long lastUsedAt
    ) {
        ConnectionSummary summary = new ConnectionSummary();
        summary.setConnectionId(connectionId);
        summary.setDriver(driver);
        summary.setDatabase(database);
        summary.setState(state);
        summary.setConnectedAt(connectedAt);
        summary.setLastUsedAt(lastUsedAt);
        return summary;
    }

    public static ColumnMeta createColumnMeta(
            String name,
            String label,
            String typeName,
            int sqlType,
            boolean nullable,
            int precision,
            int scale,
            boolean autoIncrement
    ) {
        ColumnMeta meta = new ColumnMeta();
        meta.setName(name);
        meta.setLabel(label);
        meta.setTypeName(typeName);
        meta.setSqlType(sqlType);
        meta.setNullable(nullable);
        meta.setPrecision(precision);
        meta.setScale(scale);
        meta.setAutoIncrement(autoIncrement);
        return meta;
    }

    public static QueryResultData createQueryResultData(
            List<ColumnMeta> columns,
            List<List<String>> rows,
            int rowCount,
            boolean hasMore,
            String cursorId
    ) {
        QueryResultData data = new QueryResultData();
        data.setColumns(columns);
        data.setRows(rows);
        data.setRowCount(rowCount);
        data.setHasMore(hasMore);
        data.setCursorId(cursorId);
        return data;
    }

    public static UpdateResult createUpdateResult(long affectedRows, List<Long> generatedKeys) {
        UpdateResult result = new UpdateResult();
        result.setAffectedRows(affectedRows);
        result.setGeneratedKeys(generatedKeys);
        return result;
    }

    public static QueryResult createQueryResult(
            String connectionId,
            QueryResultData queryResult,
            UpdateResult updateResult
    ) {
        QueryResult result = new QueryResult();
        result.setConnectionId(connectionId);
        if (queryResult != null) {
            result.setQueryResult(queryResult);
        }
        if (updateResult != null) {
            result.setUpdateResult(updateResult);
        }
        return result;
    }

    public static FetchMoreResult createFetchMoreResult(
            String connectionId,
            List<List<String>> rows,
            int rowCount,
            boolean hasMore
    ) {
        FetchMoreResult result = new FetchMoreResult();
        result.setConnectionId(connectionId);
        result.setRows(rows);
        result.setRowCount(rowCount);
        result.setHasMore(hasMore);
        return result;
    }

    public static DBearError createError(String code, String message, String sqlState) {
        DBearError error = new DBearError();
        error.setCode(code);
        error.setMessage(message);
        if (sqlState != null) {
            error.setSqlState(sqlState);
        }
        return error;
    }

    public static DBearException createException(String code, String message, String sqlState) {
        DBearException ex = new DBearException();
        ex.setError(createError(code, message, sqlState));
        return ex;
    }
}
