package org.dbear.ipc;

import org.apache.thrift.TException;
import org.dbear.handler.ThriftRequestHandler;
import org.dbear.nosql.NoSqlRequestHandler;
import org.dbear.thrift.*;
import org.newsclub.net.unix.AFUNIXServerSocket;
import org.newsclub.net.unix.AFUNIXSocket;
import org.newsclub.net.unix.AFUNIXSocketAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ThriftUnixSocketHandler implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ThriftUnixSocketHandler.class);

    private final Path socketPath;
    private final ThriftRequestHandler requestHandler;
    private final NoSqlRequestHandler noSqlHandler;
    private final ExecutorService executor;
    private volatile boolean running;
    private AFUNIXServerSocket serverSocket;

    public ThriftUnixSocketHandler(Path socketPath, ThriftRequestHandler requestHandler) {
        this(socketPath, requestHandler, null);
    }

    public ThriftUnixSocketHandler(Path socketPath, ThriftRequestHandler requestHandler, 
            NoSqlRequestHandler noSqlHandler) {
        this.socketPath = socketPath;
        this.requestHandler = requestHandler;
        this.noSqlHandler = noSqlHandler;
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

        log.info("Thrift Unix socket server listening on: {}", socketPath);

        while (running) {
            try {
                AFUNIXSocket clientSocket = serverSocket.accept();
                log.debug("Client connected to Thrift Unix socket");
                executor.submit(() -> handleClient(clientSocket));
            } catch (IOException e) {
                if (running) {
                    log.error("Error accepting connection", e);
                }
            }
        }
    }

    private void handleClient(AFUNIXSocket socket) {
        log.info("Client connected to Thrift Unix socket");
        try (socket;
             DataInputStream input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
             DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()))) {

            while (running && !socket.isClosed()) {
                byte[] lengthBytes = new byte[4];
                int read = input.read(lengthBytes);
                if (read < 4) {
                    if (read == -1) {
                        log.info("Client disconnected (EOF)");
                        break;
                    }
                    log.warn("Incomplete length read: {} bytes", read);
                    continue;
                }

                int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
                log.debug("Received message length: {}", length);
                byte[] messageBytes = new byte[length];
                input.readFully(messageBytes);

                byte[] responseBytes = processRequest(messageBytes);

                ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                lengthBuffer.putInt(responseBytes.length);

                synchronized (output) {
                    output.write(lengthBuffer.array());
                    output.write(responseBytes);
                    output.flush();
                }
            }
        } catch (IOException e) {
            if (running) {
                log.error("Error handling client", e);
            }
        }
    }

    private byte[] processRequest(byte[] requestBytes) {
        try {
            if (requestBytes.length < 1) {
                return createErrorResponse("INVALID_REQUEST", "Empty request");
            }
            
            int requestType = requestBytes[0] & 0xFF;
            log.info("Processing request type: {}, payload size: {}", requestType, requestBytes.length - 1);
            byte[] thriftBytes = new byte[requestBytes.length - 1];
            System.arraycopy(requestBytes, 1, thriftBytes, 0, thriftBytes.length);

            return switch (requestType) {
                // SQL Database operations (1-99)
                case 1 -> handleConnect(thriftBytes);
                case 2 -> handleDisconnect(thriftBytes);
                case 3 -> handleGetConnectionInfo(thriftBytes);
                case 4 -> handleExecuteQuery(thriftBytes);
                case 5 -> handleFetchMore(thriftBytes);
                case 6 -> handleCancelQuery(thriftBytes);
                case 7 -> handleBeginTransaction(thriftBytes);
                case 8 -> handleCommit(thriftBytes);
                case 9 -> handleRollback(thriftBytes);
                case 10 -> handleCheckDriver(thriftBytes);
                case 11 -> handleDownloadDriver(thriftBytes);
                case 12 -> handleListDrivers(thriftBytes);
                case 13 -> handleGetMetadata(thriftBytes);
                case 14 -> handleListPlugins(thriftBytes);
                case 15 -> handleDownloadPlugin(thriftBytes);
                case 16 -> handleUninstallPlugin(thriftBytes);
                case 17 -> handleReinstallPlugin(thriftBytes);
                case 18 -> handleUpdateAllPlugins(thriftBytes);
                case 19 -> handleRollbackPlugin(thriftBytes);
                case 20 -> handleListPluginBackups(thriftBytes);
                case 21 -> handleReloadPlugin(thriftBytes);
                case 22 -> handleReloadAllPlugins(thriftBytes);
                // NoSQL operations (100-199)
                case 100 -> handleNoSqlConnect(thriftBytes);
                case 101 -> handleNoSqlDisconnect(thriftBytes);
                case 104 -> handleNoSqlCheckDriver(thriftBytes);
                case 105 -> handleNoSqlStartDownload(thriftBytes);
                case 120 -> handleNoSqlDocumentFind(thriftBytes);
                case 121 -> handleNoSqlDocumentInsert(thriftBytes);
                case 122 -> handleNoSqlDocumentUpdate(thriftBytes);
                case 123 -> handleNoSqlDocumentDelete(thriftBytes);
                case 130 -> handleNoSqlKvGet(thriftBytes);
                case 131 -> handleNoSqlKvSet(thriftBytes);
                case 132 -> handleNoSqlKvDelete(thriftBytes);
                case 133 -> handleNoSqlKvScan(thriftBytes);
                case 142 -> handleNoSqlGraphQuery(thriftBytes);
                case 153 -> handleNoSqlVectorInsert(thriftBytes);
                case 154 -> handleNoSqlVectorSearch(thriftBytes);
                default -> createErrorResponse("UNKNOWN_REQUEST", "Unknown request type: " + requestType);
            };
        } catch (Exception e) {
            log.error("Error processing request", e);
            return createErrorResponse("INTERNAL_ERROR", e.getMessage());
        }
    }

    private byte[] handleConnect(byte[] requestBytes) throws TException {
        ConnectRequest request = ThriftTransport.deserialize(requestBytes, ConnectRequest.class);
        try {
            ConnectionInfo response = requestHandler.handleConnect(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("Connect error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleDisconnect(byte[] requestBytes) throws TException {
        DisconnectRequest request = ThriftTransport.deserialize(requestBytes, DisconnectRequest.class);
        try {
            requestHandler.handleDisconnect(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("Disconnect error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleGetConnectionInfo(byte[] requestBytes) throws TException {
        GetConnectionInfoRequest request = ThriftTransport.deserialize(requestBytes, GetConnectionInfoRequest.class);
        try {
            ConnectionInfo response = requestHandler.handleGetConnectionInfo(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("GetConnectionInfo error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleExecuteQuery(byte[] requestBytes) throws TException {
        ExecuteQueryRequest request = ThriftTransport.deserialize(requestBytes, ExecuteQueryRequest.class);
        try {
            QueryResult response = requestHandler.handleExecuteQuery(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("ExecuteQuery error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleFetchMore(byte[] requestBytes) throws TException {
        FetchMoreRequest request = ThriftTransport.deserialize(requestBytes, FetchMoreRequest.class);
        try {
            FetchMoreResult response = requestHandler.handleFetchMore(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("FetchMore error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleCancelQuery(byte[] requestBytes) throws TException {
        CancelQueryRequest request = ThriftTransport.deserialize(requestBytes, CancelQueryRequest.class);
        try {
            requestHandler.handleCancelQuery(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("CancelQuery error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleBeginTransaction(byte[] requestBytes) throws TException {
        BeginTransactionRequest request = ThriftTransport.deserialize(requestBytes, BeginTransactionRequest.class);
        try {
            requestHandler.handleBeginTransaction(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("BeginTransaction error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleCommit(byte[] requestBytes) throws TException {
        CommitRequest request = ThriftTransport.deserialize(requestBytes, CommitRequest.class);
        try {
            requestHandler.handleCommit(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("Commit error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleRollback(byte[] requestBytes) throws TException {
        RollbackRequest request = ThriftTransport.deserialize(requestBytes, RollbackRequest.class);
        try {
            requestHandler.handleRollback(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("Rollback error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("SQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleCheckDriver(byte[] requestBytes) throws TException {
        CheckDriverRequest request = ThriftTransport.deserialize(requestBytes, CheckDriverRequest.class);
        try {
            DriverInfo response = requestHandler.handleCheckDriver(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("CheckDriver error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("INTERNAL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleDownloadDriver(byte[] requestBytes) throws TException {
        DownloadDriverRequest request = ThriftTransport.deserialize(requestBytes, DownloadDriverRequest.class);
        try {
            DriverInfo response = requestHandler.handleDownloadDriver(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("DownloadDriver error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("DOWNLOAD_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleListDrivers(byte[] requestBytes) throws TException {
        try {
            List<DriverInfo> drivers = requestHandler.handleListDrivers();
            BridgeStatus status = new BridgeStatus();
            status.setPid(ProcessHandle.current().pid());
            status.setUptimeSeconds(0);
            status.setMemoryUsedBytes(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
            status.setLoadedDrivers(drivers);
            status.setActiveConnections(new ArrayList<>());
            status.setSocketListening(true);
            return wrapSuccess(ThriftTransport.serialize(status));
        } catch (Exception e) {
            log.error("ListDrivers error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("INTERNAL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleGetMetadata(byte[] requestBytes) throws TException {
        GetMetadataRequest request = ThriftTransport.deserialize(requestBytes, GetMetadataRequest.class);
        try {
            QueryResult response = requestHandler.handleGetMetadata(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("GetMetadata error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("METADATA_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleListPlugins(byte[] requestBytes) throws TException {
        ListPluginsRequest request = ThriftTransport.deserialize(requestBytes, ListPluginsRequest.class);
        try {
            List<PluginInfo> plugins = requestHandler.handleListPlugins(request);
            ListPluginsResponse response = new ListPluginsResponse();
            response.setPlugins(plugins);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("ListPlugins error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleDownloadPlugin(byte[] requestBytes) throws TException {
        DownloadPluginRequest request = ThriftTransport.deserialize(requestBytes, DownloadPluginRequest.class);
        try {
            DownloadPluginResponse response = requestHandler.handleDownloadPlugin(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("DownloadPlugin error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("DOWNLOAD_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleUninstallPlugin(byte[] requestBytes) throws TException {
        UninstallPluginRequest request = ThriftTransport.deserialize(requestBytes, UninstallPluginRequest.class);
        try {
            UninstallPluginResponse response = requestHandler.handleUninstallPlugin(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("UninstallPlugin error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleReinstallPlugin(byte[] requestBytes) throws TException {
        ReinstallPluginRequest request = ThriftTransport.deserialize(requestBytes, ReinstallPluginRequest.class);
        try {
            ReinstallPluginResponse response = requestHandler.handleReinstallPlugin(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("ReinstallPlugin error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleUpdateAllPlugins(byte[] requestBytes) throws TException {
        UpdateAllPluginsRequest request = ThriftTransport.deserialize(requestBytes, UpdateAllPluginsRequest.class);
        try {
            UpdateAllPluginsResponse response = requestHandler.handleUpdateAllPlugins(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("UpdateAllPlugins error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleRollbackPlugin(byte[] requestBytes) throws TException {
        RollbackPluginRequest request = ThriftTransport.deserialize(requestBytes, RollbackPluginRequest.class);
        try {
            RollbackPluginResponse response = requestHandler.handleRollbackPlugin(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("RollbackPlugin error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleListPluginBackups(byte[] requestBytes) throws TException {
        ListPluginBackupsRequest request = ThriftTransport.deserialize(requestBytes, ListPluginBackupsRequest.class);
        try {
            ListPluginBackupsResponse response = requestHandler.handleListPluginBackups(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("ListPluginBackups error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleReloadPlugin(byte[] requestBytes) throws TException {
        ReloadPluginRequest request = ThriftTransport.deserialize(requestBytes, ReloadPluginRequest.class);
        try {
            ReloadPluginResponse response = requestHandler.handleReloadPlugin(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("ReloadPlugin error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleReloadAllPlugins(byte[] requestBytes) throws TException {
        ReloadAllPluginsRequest request = ThriftTransport.deserialize(requestBytes, ReloadAllPluginsRequest.class);
        try {
            ReloadAllPluginsResponse response = requestHandler.handleReloadAllPlugins(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("ReloadAllPlugins error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] checkNoSqlHandler() throws TException {
        if (noSqlHandler == null) {
            return createErrorResponse("NOSQL_NOT_AVAILABLE", "NoSQL handler not configured");
        }
        return null;
    }

    private byte[] handleNoSqlConnect(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        NoSqlConnectRequest request = ThriftTransport.deserialize(requestBytes, NoSqlConnectRequest.class);
        try {
            NoSqlConnectionInfo response = noSqlHandler.connect(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL connect error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlDisconnect(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        DisconnectRequest request = ThriftTransport.deserialize(requestBytes, DisconnectRequest.class);
        try {
            noSqlHandler.disconnect(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL disconnect error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlCheckDriver(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        CheckDriverRequest request = ThriftTransport.deserialize(requestBytes, CheckDriverRequest.class);
        try {
            NoSqlDriverInfo response = noSqlHandler.checkDriver(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL checkDriver error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlStartDownload(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        DownloadDependenciesRequest request = ThriftTransport.deserialize(requestBytes, DownloadDependenciesRequest.class);
        try {
            DownloadDependenciesResponse response = noSqlHandler.startDownload(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL startDownload error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlDocumentFind(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        DocumentFindRequest request = ThriftTransport.deserialize(requestBytes, DocumentFindRequest.class);
        try {
            DocumentResult response = noSqlHandler.documentFind(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL documentFind error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlDocumentInsert(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        DocumentInsertRequest request = ThriftTransport.deserialize(requestBytes, DocumentInsertRequest.class);
        try {
            InsertResult response = noSqlHandler.documentInsert(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL documentInsert error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlDocumentUpdate(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        DocumentUpdateRequest request = ThriftTransport.deserialize(requestBytes, DocumentUpdateRequest.class);
        try {
            NoSqlUpdateResult response = noSqlHandler.documentUpdate(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL documentUpdate error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlDocumentDelete(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        DocumentDeleteRequest request = ThriftTransport.deserialize(requestBytes, DocumentDeleteRequest.class);
        try {
            DeleteResult response = noSqlHandler.documentDelete(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL documentDelete error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvGet(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        KeyValueGetRequest request = ThriftTransport.deserialize(requestBytes, KeyValueGetRequest.class);
        try {
            KeyValue response = noSqlHandler.kvGet(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvGet error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvSet(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        KeyValueSetRequest request = ThriftTransport.deserialize(requestBytes, KeyValueSetRequest.class);
        try {
            noSqlHandler.kvSet(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvSet error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvDelete(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        KeyValueDeleteRequest request = ThriftTransport.deserialize(requestBytes, KeyValueDeleteRequest.class);
        try {
            long deleted = noSqlHandler.kvDelete(request);
            DeleteResult response = new DeleteResult();
            response.setDeletedCount(deleted);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvDelete error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvScan(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        KeyValueScanRequest request = ThriftTransport.deserialize(requestBytes, KeyValueScanRequest.class);
        try {
            ScanResult response = noSqlHandler.kvScan(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvScan error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphQuery(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        GraphQueryRequest request = ThriftTransport.deserialize(requestBytes, GraphQueryRequest.class);
        try {
            GraphResult response = noSqlHandler.graphQuery(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphQuery error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlVectorInsert(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        VectorInsertRequest request = ThriftTransport.deserialize(requestBytes, VectorInsertRequest.class);
        try {
            noSqlHandler.vectorInsert(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL vectorInsert error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlVectorSearch(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        VectorSearchRequest request = ThriftTransport.deserialize(requestBytes, VectorSearchRequest.class);
        try {
            VectorSearchResult response = noSqlHandler.vectorSearch(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL vectorSearch error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] wrapSuccess(byte[] payload) {
        byte[] result = new byte[payload.length + 1];
        result[0] = 0;  // 0 = success
        System.arraycopy(payload, 0, result, 1, payload.length);
        return result;
    }

    private byte[] wrapError(byte[] payload) {
        byte[] result = new byte[payload.length + 1];
        result[0] = 1;  // 1 = error
        System.arraycopy(payload, 0, result, 1, payload.length);
        return result;
    }

    private byte[] createErrorResponse(String code, String message) {
        try {
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError(code, message, null)));
        } catch (TException e) {
            log.error("Failed to create error response", e);
            return new byte[]{1};  // error with empty payload
        }
    }

    @Override
    public void close() throws IOException {
        running = false;
        if (serverSocket != null) {
            serverSocket.close();
        }
        executor.shutdown();
        log.info("Thrift Unix socket handler closed");
    }
}
