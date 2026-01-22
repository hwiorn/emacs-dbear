package org.dbear.ssh;

import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SshTunnel implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SshTunnel.class);

    private final Session session;
    private final int localPort;
    private final String remoteHost;
    private final int remotePort;

    public SshTunnel(Session session, int localPort, String remoteHost, int remotePort) {
        this.session = session;
        this.localPort = localPort;
        this.remoteHost = remoteHost;
        this.remotePort = remotePort;
    }

    public int getLocalPort() {
        return localPort;
    }

    public String getRemoteHost() {
        return remoteHost;
    }

    public int getRemotePort() {
        return remotePort;
    }

    public boolean isConnected() {
        return session != null && session.isConnected();
    }

    public String getLocalAddress() {
        return "127.0.0.1:" + localPort;
    }

    @Override
    public void close() {
        if (session != null && session.isConnected()) {
            try {
                session.delPortForwardingL(localPort);
            } catch (Exception e) {
                log.warn("Error removing port forwarding: {}", e.getMessage());
            }
            session.disconnect();
            log.info("SSH tunnel closed: localhost:{} -> {}:{}", localPort, remoteHost, remotePort);
        }
    }

    @Override
    public String toString() {
        return "SshTunnel{" +
                "localPort=" + localPort +
                ", remoteHost='" + remoteHost + '\'' +
                ", remotePort=" + remotePort +
                ", connected=" + isConnected() +
                '}';
    }
}
