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
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
    private ServerSocket serverSocket;

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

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

        if (isWindows()) {
            InetAddress ipv4Loopback = InetAddress.getByName("127.0.0.1");
            serverSocket = new ServerSocket(0, 50, ipv4Loopback);
            int port = serverSocket.getLocalPort();
            String endpoint = ipv4Loopback.getHostAddress() + ":" + port;
            Files.writeString(socketPath, endpoint, StandardCharsets.UTF_8);
            running = true;
            log.info("Thrift loopback TCP server listening on {} (endpoint file: {})", endpoint, socketPath);
        } else {
            AFUNIXServerSocket unixServer = AFUNIXServerSocket.newInstance();
            unixServer.bind(AFUNIXSocketAddress.of(socketPath));
            serverSocket = unixServer;
            running = true;
            log.info("Thrift Unix socket server listening on: {}", socketPath);
        }

        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                log.debug("Client connected to Thrift IPC socket");
                executor.submit(() -> handleClient(clientSocket));
            } catch (IOException e) {
                if (running) {
                    log.error("Error accepting connection", e);
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        log.info("Client connected to Thrift Unix socket");
        try (socket;
             DataInputStream input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
             DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()))) {

            while (running && !socket.isClosed()) {
                byte[] lengthBytes = new byte[4];
                try {
                    input.readFully(lengthBytes);
                } catch (java.io.EOFException eof) {
                    log.info("Client disconnected (EOF)");
                    break;
                }

                int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
                if (length <= 0 || length > 64 * 1024 * 1024) {
                    log.error("Invalid Thrift frame length: {}", length);
                    break;
                }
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
                case 23 -> handleCloseCursor(thriftBytes);
                case 24 -> handleExecuteQueryWithId(thriftBytes);
                case 25 -> handleCancelQueryWithId(thriftBytes);
                case 26 -> handleDisablePlugin(thriftBytes);
                case 27 -> handleEnablePlugin(thriftBytes);
                case 28 -> handleUnloadDriver(thriftBytes);
                case 29 -> handleCleanupUnusedResources(thriftBytes);
                case 30 -> handleListLoadedResources(thriftBytes);
                // NoSQL operations (100-199)
                case 100 -> handleNoSqlConnect(thriftBytes);
                case 101 -> handleNoSqlDisconnect(thriftBytes);
                case 102 -> handleNoSqlPing(thriftBytes);
                case 103 -> handleNoSqlListDrivers(thriftBytes);
                case 104 -> handleNoSqlCheckDriver(thriftBytes);
                case 105 -> handleNoSqlStartDownload(thriftBytes);
                case 106 -> handleNoSqlGetDownloadProgress(thriftBytes);
                case 107 -> handleNoSqlCancelDownload(thriftBytes);
                case 110 -> handleNoSqlListDatabases(thriftBytes);
                case 111 -> handleNoSqlListCollections(thriftBytes);
                case 120 -> handleNoSqlDocumentFind(thriftBytes);
                case 121 -> handleNoSqlDocumentInsert(thriftBytes);
                case 122 -> handleNoSqlDocumentUpdate(thriftBytes);
                case 123 -> handleNoSqlDocumentDelete(thriftBytes);
                case 124 -> handleNoSqlDocumentAggregate(thriftBytes);
                case 125 -> handleNoSqlListIndexes(thriftBytes);
                case 129 -> handleNoSqlKvRename(thriftBytes);
                case 130 -> handleNoSqlKvGet(thriftBytes);
                case 131 -> handleNoSqlKvSet(thriftBytes);
                case 132 -> handleNoSqlKvDelete(thriftBytes);
                case 133 -> handleNoSqlKvScan(thriftBytes);
                case 134 -> handleNoSqlKvTtl(thriftBytes);
                case 135 -> handleNoSqlKvExpire(thriftBytes);
                case 136 -> handleNoSqlKvType(thriftBytes);
                case 137 -> handleNoSqlKvExecute(thriftBytes);
                case 138 -> handleNoSqlKvMget(thriftBytes);
                case 139 -> handleNoSqlKvExists(thriftBytes);
                case 140 -> handleNoSqlGraphListLabels(thriftBytes);
                case 141 -> handleNoSqlGraphListRelTypes(thriftBytes);
                case 142 -> handleNoSqlGraphQuery(thriftBytes);
                case 143 -> handleNoSqlGraphCreateNode(thriftBytes);
                case 144 -> handleNoSqlGraphCreateRel(thriftBytes);
                case 145 -> handleNoSqlGraphDeleteNode(thriftBytes);
                case 146 -> handleNoSqlGraphDeleteRel(thriftBytes);
                case 147 -> handleNoSqlGraphListPropertyKeys(thriftBytes);
                case 148 -> handleNoSqlGraphGetNode(thriftBytes);
                case 149 -> handleNoSqlGraphGetRelationship(thriftBytes);
                case 150 -> handleNoSqlVectorListCollections(thriftBytes);
                case 151 -> handleNoSqlVectorCreateCollection(thriftBytes);
                case 152 -> handleNoSqlVectorDropCollection(thriftBytes);
                case 153 -> handleNoSqlVectorInsert(thriftBytes);
                case 154 -> handleNoSqlVectorSearch(thriftBytes);
                case 155 -> handleNoSqlVectorDelete(thriftBytes);
                case 156 -> handleNoSqlGraphUpdateNode(thriftBytes);
                case 157 -> handleNoSqlGraphUpdateRelationship(thriftBytes);
                case 158 -> handleNoSqlGraphCountNodes(thriftBytes);
                case 159 -> handleNoSqlGraphCountRelationships(thriftBytes);
                case 160 -> handleNoSqlMongoTextSearch(thriftBytes);
                case 161 -> handleNoSqlVectorUpsert(thriftBytes);
                case 162 -> handleNoSqlWideColumnQuery(thriftBytes);
                default -> createErrorResponse("UNKNOWN_REQUEST", "Unknown request type: " + requestType);
            };
        } catch (Exception e) {
            log.error("Error processing request", e);
            return createErrorResponse("INTERNAL_ERROR", e.getMessage());
        }
    }

    private byte[] handleNoSqlMongoTextSearch(byte[] requestBytes) throws TException {
        if (noSqlHandler == null) {
            return createErrorResponse("NOSQL_DISABLED", "NoSQL handler not initialized");
        }
        MongoTextSearchRequest request = ThriftTransport.deserialize(requestBytes, MongoTextSearchRequest.class);
        try {
            DocumentResult response = noSqlHandler.mongoTextSearch(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL mongoTextSearch error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleCloseCursor(byte[] requestBytes) throws TException {
        FetchMoreRequest request = ThriftTransport.deserialize(requestBytes, FetchMoreRequest.class);
        try {
            requestHandler.handleCloseCursor(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.warn("CloseCursor error: {}", e.getMessage());
            return wrapSuccess(new byte[0]);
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

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON_MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    private byte[] handleDisablePlugin(byte[] requestBytes) throws TException {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> req = requestBytes.length > 0
                ? JSON_MAPPER.readValue(requestBytes, Map.class)
                : Map.of();
            String pluginId = req.get("plugin_id") != null ? req.get("plugin_id").toString() : "";
            Map<String, Object> resp = requestHandler.handleDisablePlugin(pluginId);
            return wrapSuccess(JSON_MAPPER.writeValueAsBytes(resp));
        } catch (Exception e) {
            log.error("DisablePlugin error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleEnablePlugin(byte[] requestBytes) throws TException {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> req = requestBytes.length > 0
                ? JSON_MAPPER.readValue(requestBytes, Map.class)
                : Map.of();
            String pluginId = req.get("plugin_id") != null ? req.get("plugin_id").toString() : "";
            Map<String, Object> resp = requestHandler.handleEnablePlugin(pluginId);
            return wrapSuccess(JSON_MAPPER.writeValueAsBytes(resp));
        } catch (Exception e) {
            log.error("EnablePlugin error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("PLUGIN_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleUnloadDriver(byte[] requestBytes) throws TException {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> req = requestBytes.length > 0
                ? JSON_MAPPER.readValue(requestBytes, Map.class)
                : Map.of();
            String driverId = req.get("driver_id") != null ? req.get("driver_id").toString() : "";
            Map<String, Object> resp = requestHandler.handleUnloadDriver(driverId);
            return wrapSuccess(JSON_MAPPER.writeValueAsBytes(resp));
        } catch (Exception e) {
            log.error("UnloadDriver error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("DRIVER_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleCleanupUnusedResources(byte[] requestBytes) throws TException {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> req = requestBytes.length > 0
                ? JSON_MAPPER.readValue(requestBytes, Map.class)
                : Map.of();
            boolean unloadPlugins = !Boolean.FALSE.equals(req.get("unload_plugins"));
            boolean unloadDrivers = !Boolean.FALSE.equals(req.get("unload_drivers"));
            boolean deleteDriverJars = Boolean.TRUE.equals(req.get("delete_driver_jars"));
            boolean cleanupBackups = Boolean.TRUE.equals(req.get("cleanup_backups"));
            boolean dryRun = Boolean.TRUE.equals(req.get("dry_run"));
            long minIdleSeconds = 0L;
            Object idleObj = req.get("min_idle_seconds");
            if (idleObj instanceof Number num) {
                minIdleSeconds = Math.max(0L, num.longValue());
            }
            Map<String, Object> resp = requestHandler.handleCleanupUnusedResources(
                unloadPlugins, unloadDrivers, deleteDriverJars, cleanupBackups, dryRun, minIdleSeconds);
            return wrapSuccess(JSON_MAPPER.writeValueAsBytes(resp));
        } catch (Exception e) {
            log.error("CleanupUnusedResources error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("CLEANUP_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleListLoadedResources(byte[] requestBytes) throws TException {
        try {
            Map<String, Object> resp = requestHandler.handleListLoadedResources();
            return wrapSuccess(JSON_MAPPER.writeValueAsBytes(resp));
        } catch (Exception e) {
            log.error("ListLoadedResources error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("RESOURCE_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] checkNoSqlHandler() throws TException {
        if (noSqlHandler == null) {
            return createErrorResponse("NOSQL_NOT_AVAILABLE", "NoSQL handler not configured");
        }
        return null;
    }

    private byte[] handleExecuteQueryWithId(byte[] payload) throws TException {
        if (payload.length < 4) {
            return createErrorResponse("INVALID_REQUEST", "Missing execution ID header");
        }
        int idLen = ByteBuffer.wrap(payload, 0, 4).order(ByteOrder.BIG_ENDIAN).getInt();
        if (idLen < 0 || 4 + idLen > payload.length) {
            return createErrorResponse("INVALID_REQUEST", "Invalid execution ID length: " + idLen);
        }
        String executionId = new String(payload, 4, idLen, java.nio.charset.StandardCharsets.UTF_8);
        byte[] innerThrift = new byte[payload.length - 4 - idLen];
        System.arraycopy(payload, 4 + idLen, innerThrift, 0, innerThrift.length);
        ExecuteQueryRequest request = ThriftTransport.deserialize(innerThrift, ExecuteQueryRequest.class);
        try {
            QueryResult result = requestHandler.handleExecuteQuery(request, executionId);
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (java.sql.SQLException e) {
            if ("57014".equals(e.getSQLState())) {
                return createErrorResponse("QUERY_CANCELLED", "Query was cancelled");
            }
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleCancelQueryWithId(byte[] payload) throws TException {
        if (payload.length < 4) {
            return createErrorResponse("INVALID_REQUEST", "Missing execution ID header");
        }
        int idLen = ByteBuffer.wrap(payload, 0, 4).order(ByteOrder.BIG_ENDIAN).getInt();
        if (idLen < 0 || 4 + idLen > payload.length) {
            return createErrorResponse("INVALID_REQUEST", "Invalid execution ID length: " + idLen);
        }
        String executionId = new String(payload, 4, idLen, java.nio.charset.StandardCharsets.UTF_8);
        byte[] innerThrift = new byte[payload.length - 4 - idLen];
        System.arraycopy(payload, 4 + idLen, innerThrift, 0, innerThrift.length);
        CancelQueryRequest request = ThriftTransport.deserialize(innerThrift, CancelQueryRequest.class);
        try {
            requestHandler.handleCancelQuery(request, executionId);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (java.sql.SQLException e) {
            return createErrorResponse("CANCEL_ERROR", e.getMessage());
        }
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

    private byte[] handleNoSqlKvMget(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        KeyValueDeleteRequest request = ThriftTransport.deserialize(requestBytes, KeyValueDeleteRequest.class);
        try {
            KeyValue response = noSqlHandler.kvMget(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvMget error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvExists(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        KeyValueDeleteRequest request = ThriftTransport.deserialize(requestBytes, KeyValueDeleteRequest.class);
        try {
            long count = noSqlHandler.kvExists(request);
            KeyValue response = new KeyValue();
            response.setKey("EXISTS");
            response.setValue(String.valueOf(count));
            response.setType("int");
            response.setTtl(-1L);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvExists error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvRename(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        KeyValueDeleteRequest request = ThriftTransport.deserialize(requestBytes, KeyValueDeleteRequest.class);
        try {
            noSqlHandler.kvRename(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvRename error", e);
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

    private byte[] handleNoSqlVectorUpsert(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        VectorInsertRequest request = ThriftTransport.deserialize(requestBytes, VectorInsertRequest.class);
        try {
            noSqlHandler.vectorUpsert(request);
            return wrapSuccess(new byte[0]);
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL vectorUpsert error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlWideColumnQuery(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;
        
        GraphQueryRequest request = ThriftTransport.deserialize(requestBytes, GraphQueryRequest.class);
        try {
            GraphResult result = noSqlHandler.wideColumnQuery(request);
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL wideColumnQuery error", e);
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

    private byte[] handleNoSqlPing(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.ping_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.ping_args.class);
        try {
            noSqlHandler.ping(args.connectionId);
            NoSqlService.ping_result result = new NoSqlService.ping_result();
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL ping error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlListDrivers(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        try {
            List<NoSqlDriverInfo> drivers = noSqlHandler.listDrivers();
            NoSqlService.listDrivers_result result = new NoSqlService.listDrivers_result();
            result.success = drivers;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL listDrivers error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGetDownloadProgress(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.getDownloadProgress_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.getDownloadProgress_args.class);
        try {
            DownloadProgress progress = noSqlHandler.getDownloadProgress(args.getDownloadId());
            NoSqlService.getDownloadProgress_result result = new NoSqlService.getDownloadProgress_result();
            result.success = progress;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL getDownloadProgress error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlCancelDownload(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.cancelDownload_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.cancelDownload_args.class);
        try {
            noSqlHandler.cancelDownload(args.getDownloadId());
            NoSqlService.cancelDownload_result result = new NoSqlService.cancelDownload_result();
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL cancelDownload error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlListDatabases(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.listDatabases_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.listDatabases_args.class);
        try {
            List<String> databases = noSqlHandler.listDatabases(args.getConnectionId());
            NoSqlService.listDatabases_result result = new NoSqlService.listDatabases_result();
            result.success = databases;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL listDatabases error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlListCollections(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.listCollections_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.listCollections_args.class);
        try {
            List<CollectionInfo> collections = noSqlHandler.listCollections(args.getConnectionId(), args.getDatabase());
            NoSqlService.listCollections_result result = new NoSqlService.listCollections_result();
            result.success = collections;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL listCollections error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvTtl(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.kvTtl_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.kvTtl_args.class);
        try {
            long ttl = noSqlHandler.kvTtl(args.getConnectionId(), args.getKey());
            NoSqlService.kvTtl_result result = new NoSqlService.kvTtl_result();
            result.success = ttl;
            result.setSuccessIsSet(true);
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvTtl error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvExpire(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.kvExpire_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.kvExpire_args.class);
        try {
            boolean expired = noSqlHandler.kvExpire(args.getConnectionId(), args.getKey(), args.getSeconds());
            NoSqlService.kvExpire_result result = new NoSqlService.kvExpire_result();
            result.success = expired;
            result.setSuccessIsSet(true);
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvExpire error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvType(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.kvType_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.kvType_args.class);
        try {
            String type = noSqlHandler.kvType(args.getConnectionId(), args.getKey());
            NoSqlService.kvType_result result = new NoSqlService.kvType_result();
            result.success = type;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvType error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphListLabels(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphListLabels_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphListLabels_args.class);
        try {
            List<String> labels = noSqlHandler.graphListLabels(args.getConnectionId());
            NoSqlService.graphListLabels_result result = new NoSqlService.graphListLabels_result();
            result.success = labels;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphListLabels error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphListRelTypes(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphListRelationshipTypes_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphListRelationshipTypes_args.class);
        try {
            List<String> relTypes = noSqlHandler.graphListRelationshipTypes(args.getConnectionId());
            NoSqlService.graphListRelationshipTypes_result result = new NoSqlService.graphListRelationshipTypes_result();
            result.success = relTypes;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphListRelationshipTypes error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphCreateNode(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphCreateNode_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphCreateNode_args.class);
        try {
            GraphNode node = noSqlHandler.graphCreateNode(args.connectionId, args.labels, args.properties);
            NoSqlService.graphCreateNode_result result = new NoSqlService.graphCreateNode_result();
            result.success = node;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphCreateNode error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphCreateRel(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphCreateRelationship_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphCreateRelationship_args.class);
        try {
            GraphRelationship rel = noSqlHandler.graphCreateRelationship(args.connectionId, args.startNodeId, args.endNodeId, args.type, args.properties);
            NoSqlService.graphCreateRelationship_result result = new NoSqlService.graphCreateRelationship_result();
            result.success = rel;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphCreateRelationship error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphDeleteNode(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphDeleteNode_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphDeleteNode_args.class);
        try {
            noSqlHandler.graphDeleteNode(args.getConnectionId(), args.getNodeId());
            NoSqlService.graphDeleteNode_result result = new NoSqlService.graphDeleteNode_result();
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphDeleteNode error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphDeleteRel(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphDeleteRelationship_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphDeleteRelationship_args.class);
        try {
            noSqlHandler.graphDeleteRelationship(args.getConnectionId(), args.getRelationshipId());
            NoSqlService.graphDeleteRelationship_result result = new NoSqlService.graphDeleteRelationship_result();
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphDeleteRelationship error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlVectorListCollections(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.vectorListCollections_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.vectorListCollections_args.class);
        try {
            List<VectorCollectionInfo> collections = noSqlHandler.vectorListCollections(args.getConnectionId());
            NoSqlService.vectorListCollections_result result = new NoSqlService.vectorListCollections_result();
            result.success = collections;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL vectorListCollections error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlVectorCreateCollection(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.vectorCreateCollection_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.vectorCreateCollection_args.class);
        try {
            noSqlHandler.vectorCreateCollection(args.getConnectionId(), args.getName(), args.getDimension(), args.getMetricType());
            NoSqlService.vectorCreateCollection_result result = new NoSqlService.vectorCreateCollection_result();
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL vectorCreateCollection error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlVectorDropCollection(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.vectorDropCollection_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.vectorDropCollection_args.class);
        try {
            noSqlHandler.vectorDropCollection(args.getConnectionId(), args.getName());
            NoSqlService.vectorDropCollection_result result = new NoSqlService.vectorDropCollection_result();
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL vectorDropCollection error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlVectorDelete(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.vectorDelete_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.vectorDelete_args.class);
        try {
            noSqlHandler.vectorDelete(args.getConnectionId(), args.getCollection(), args.getIds());
            NoSqlService.vectorDelete_result result = new NoSqlService.vectorDelete_result();
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL vectorDelete error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlDocumentAggregate(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.documentAggregate_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.documentAggregate_args.class);
        try {
            String result = noSqlHandler.documentAggregate(args.getRequest());
            NoSqlService.documentAggregate_result res = new NoSqlService.documentAggregate_result();
            res.success = result;
            return wrapSuccess(ThriftTransport.serialize(res));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL documentAggregate error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlListIndexes(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.mongoListIndexes_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.mongoListIndexes_args.class);
        try {
            List<MongoIndexInfo> indexes = noSqlHandler.mongoListIndexes(args.getConnectionId(), args.getDatabase(), args.getCollection());
            NoSqlService.mongoListIndexes_result result = new NoSqlService.mongoListIndexes_result();
            result.success = indexes;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL listIndexes error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlKvExecute(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        KeyValueDeleteRequest request = ThriftTransport.deserialize(requestBytes, KeyValueDeleteRequest.class);
        try {
            KeyValue response = noSqlHandler.kvExecute(request);
            return wrapSuccess(ThriftTransport.serialize(response));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL kvExecute error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphListPropertyKeys(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphListPropertyKeys_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphListPropertyKeys_args.class);
        try {
            List<String> keys = noSqlHandler.graphListPropertyKeys(args.getConnectionId());
            NoSqlService.graphListPropertyKeys_result result = new NoSqlService.graphListPropertyKeys_result();
            result.success = keys;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphListPropertyKeys error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphGetNode(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphGetNode_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphGetNode_args.class);
        try {
            GraphNode node = noSqlHandler.graphGetNode(args.getConnectionId(), args.getNodeId());
            NoSqlService.graphGetNode_result result = new NoSqlService.graphGetNode_result();
            result.success = node;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphGetNode error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphGetRelationship(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphGetRelationship_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphGetRelationship_args.class);
        try {
            GraphRelationship rel = noSqlHandler.graphGetRelationship(args.getConnectionId(), args.getRelationshipId());
            NoSqlService.graphGetRelationship_result result = new NoSqlService.graphGetRelationship_result();
            result.success = rel;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphGetRelationship error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphUpdateNode(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphUpdateNode_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphUpdateNode_args.class);
        try {
            GraphNode node = noSqlHandler.graphUpdateNode(args.getConnectionId(), args.getNodeId(), args.getProperties());
            NoSqlService.graphUpdateNode_result result = new NoSqlService.graphUpdateNode_result();
            result.success = node;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphUpdateNode error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphUpdateRelationship(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphUpdateRelationship_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphUpdateRelationship_args.class);
        try {
            GraphRelationship rel = noSqlHandler.graphUpdateRelationship(args.getConnectionId(), args.getRelationshipId(), args.getProperties());
            NoSqlService.graphUpdateRelationship_result result = new NoSqlService.graphUpdateRelationship_result();
            result.success = rel;
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphUpdateRelationship error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphCountNodes(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphCountNodes_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphCountNodes_args.class);
        try {
            long count = noSqlHandler.graphCountNodes(args.getConnectionId(), args.getLabel());
            NoSqlService.graphCountNodes_result result = new NoSqlService.graphCountNodes_result();
            result.success = count;
            result.setSuccessIsSet(true);
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphCountNodes error", e);
            return wrapError(ThriftTransport.serialize(ThriftTransport.createError("NOSQL_ERROR", e.getMessage(), null)));
        }
    }

    private byte[] handleNoSqlGraphCountRelationships(byte[] requestBytes) throws TException {
        byte[] check = checkNoSqlHandler();
        if (check != null) return check;

        NoSqlService.graphCountRelationships_args args = ThriftTransport.deserialize(requestBytes, NoSqlService.graphCountRelationships_args.class);
        try {
            long count = noSqlHandler.graphCountRelationships(args.getConnectionId(), args.getType());
            NoSqlService.graphCountRelationships_result result = new NoSqlService.graphCountRelationships_result();
            result.success = count;
            result.setSuccessIsSet(true);
            return wrapSuccess(ThriftTransport.serialize(result));
        } catch (DBearException e) {
            return wrapError(ThriftTransport.serialize(e.getError()));
        } catch (Exception e) {
            log.error("NoSQL graphCountRelationships error", e);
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
