package org.dbear.ipc;

import org.apache.thrift.TBase;
import org.apache.thrift.TException;
import org.dbear.handler.ThriftRequestHandler;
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
    private final ExecutorService executor;
    private volatile boolean running;
    private AFUNIXServerSocket serverSocket;

    public ThriftUnixSocketHandler(Path socketPath, ThriftRequestHandler requestHandler) {
        this.socketPath = socketPath;
        this.requestHandler = requestHandler;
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
            
            byte requestType = requestBytes[0];
            log.info("Processing request type: {}, payload size: {}", requestType, requestBytes.length - 1);
            byte[] thriftBytes = new byte[requestBytes.length - 1];
            System.arraycopy(requestBytes, 1, thriftBytes, 0, thriftBytes.length);

            return switch (requestType) {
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
