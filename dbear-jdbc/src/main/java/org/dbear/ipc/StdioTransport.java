package org.dbear.ipc;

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

    public StdioTransport(ConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
        this.input = new DataInputStream(new BufferedInputStream(System.in));
        this.output = new DataOutputStream(new BufferedOutputStream(System.out));
    }

    public void run() throws IOException {
        while (true) {
            try {
                byte[] lengthBytes = new byte[4];
                int read = input.read(lengthBytes);
                if (read < 4) {
                    break;
                }

                int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
                byte[] messageBytes = new byte[length];
                input.readFully(messageBytes);

                byte[] response = processMessage(messageBytes);

                ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
                lengthBuffer.putInt(response.length);
                output.write(lengthBuffer.array());
                output.write(response);
                output.flush();

            } catch (EOFException e) {
                break;
            } catch (Exception e) {
                log.error("Error processing message", e);
            }
        }
    }

    private byte[] processMessage(byte[] messageBytes) {
        return "{}".getBytes();
    }
}
