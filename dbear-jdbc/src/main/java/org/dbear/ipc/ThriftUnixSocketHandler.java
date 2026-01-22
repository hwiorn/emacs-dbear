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
            byte requestType = detectRequestType(requestBytes);

            return switch (requestType) {
                case 1 -> handleConnect(requestBytes);
                case 2 -> handleDisconnect(requestBytes);
                case 3 -> handleGetConnectionInfo(requestBytes);
                case 4 -> handleExecuteQuery(requestBytes);
                case 5 -> handleFetchMore(requestBytes);
                case 6 -> handleCancelQuery(requestBytes);
                case 7 -> handleBeginTransaction(requestBytes);
                case 8 -> handleCommit(requestBytes);
                case 9 -> handleRollback(requestBytes);
                case 10 -> handleCheckDriver(requestBytes);
                case 11 -> handleDownloadDriver(requestBytes);
                case 12 -> handleListDrivers(requestBytes);
                default -> createErrorResponse("UNKNOWN_REQUEST", "Unknown request type: " + requestType);
            };
        } catch (Exception e) {
            log.error("Error processing request", e);
            return createErrorResponse("INTERNAL_ERROR", e.getMessage());
        }
    }

    private byte detectRequestType(byte[] requestBytes) {
        if (requestBytes.length < 10) return 0;

        if (containsField(requestBytes, "connectionId") && containsField(requestBytes, "driver")) {
            return 1;
        }
        if (containsField(requestBytes, "connectionId") && containsField(requestBytes, "sql")) {
            return 4;
        }
        if (containsField(requestBytes, "connectionId") && containsField(requestBytes, "cursorId")) {
            return 5;
        }
        if (containsField(requestBytes, "driverId")) {
            if (requestBytes.length < 50) return 10;
            return 11;
        }
        if (containsField(requestBytes, "connectionId")) {
            return 2;
        }

        return 0;
    }

    private boolean containsField(byte[] data, String fieldName) {
        byte[] fieldBytes = fieldName.getBytes();
        outer:
        for (int i = 0; i < data.length - fieldBytes.length; i++) {
            for (int j = 0; j < fieldBytes.length; j++) {
                if (data[i + j] != fieldBytes[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private byte[] handleConnect(byte[] requestBytes) throws TException {
        ConnectRequest request = ThriftTransport.deserialize(requestBytes, ConnectRequest.class);
        try {
            ConnectionInfo response = requestHandler.handleConnect(request);
            return ThriftTransport.serialize(response);
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleDisconnect(byte[] requestBytes) throws TException {
        DisconnectRequest request = ThriftTransport.deserialize(requestBytes, DisconnectRequest.class);
        try {
            requestHandler.handleDisconnect(request);
            return new byte[0];
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleGetConnectionInfo(byte[] requestBytes) throws TException {
        GetConnectionInfoRequest request = ThriftTransport.deserialize(requestBytes, GetConnectionInfoRequest.class);
        try {
            ConnectionInfo response = requestHandler.handleGetConnectionInfo(request);
            return ThriftTransport.serialize(response);
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleExecuteQuery(byte[] requestBytes) throws TException {
        ExecuteQueryRequest request = ThriftTransport.deserialize(requestBytes, ExecuteQueryRequest.class);
        try {
            QueryResult response = requestHandler.handleExecuteQuery(request);
            return ThriftTransport.serialize(response);
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleFetchMore(byte[] requestBytes) throws TException {
        FetchMoreRequest request = ThriftTransport.deserialize(requestBytes, FetchMoreRequest.class);
        try {
            FetchMoreResult response = requestHandler.handleFetchMore(request);
            return ThriftTransport.serialize(response);
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleCancelQuery(byte[] requestBytes) throws TException {
        CancelQueryRequest request = ThriftTransport.deserialize(requestBytes, CancelQueryRequest.class);
        try {
            requestHandler.handleCancelQuery(request);
            return new byte[0];
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleBeginTransaction(byte[] requestBytes) throws TException {
        BeginTransactionRequest request = ThriftTransport.deserialize(requestBytes, BeginTransactionRequest.class);
        try {
            requestHandler.handleBeginTransaction(request);
            return new byte[0];
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleCommit(byte[] requestBytes) throws TException {
        CommitRequest request = ThriftTransport.deserialize(requestBytes, CommitRequest.class);
        try {
            requestHandler.handleCommit(request);
            return new byte[0];
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleRollback(byte[] requestBytes) throws TException {
        RollbackRequest request = ThriftTransport.deserialize(requestBytes, RollbackRequest.class);
        try {
            requestHandler.handleRollback(request);
            return new byte[0];
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("SQL_ERROR", e.getMessage());
        }
    }

    private byte[] handleCheckDriver(byte[] requestBytes) throws TException {
        CheckDriverRequest request = ThriftTransport.deserialize(requestBytes, CheckDriverRequest.class);
        try {
            DriverInfo response = requestHandler.handleCheckDriver(request);
            return ThriftTransport.serialize(response);
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("INTERNAL_ERROR", e.getMessage());
        }
    }

    private byte[] handleDownloadDriver(byte[] requestBytes) throws TException {
        DownloadDriverRequest request = ThriftTransport.deserialize(requestBytes, DownloadDriverRequest.class);
        try {
            DriverInfo response = requestHandler.handleDownloadDriver(request);
            return ThriftTransport.serialize(response);
        } catch (DBearException e) {
            return ThriftTransport.serialize(e);
        } catch (Exception e) {
            return createErrorResponse("DOWNLOAD_ERROR", e.getMessage());
        }
    }

    private byte[] handleListDrivers(byte[] requestBytes) throws TException {
        try {
            List<DriverInfo> drivers = requestHandler.handleListDrivers();
            BridgeStatus status = new BridgeStatus();
            status.setLoadedDrivers(drivers);
            return ThriftTransport.serialize(status);
        } catch (Exception e) {
            return createErrorResponse("INTERNAL_ERROR", e.getMessage());
        }
    }

    private byte[] createErrorResponse(String code, String message) {
        try {
            DBearException ex = ThriftTransport.createException(code, message, null);
            return ThriftTransport.serialize(ex);
        } catch (TException e) {
            log.error("Failed to create error response", e);
            return new byte[0];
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
