package org.dbear.ssh;

import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class SshTunnel implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SshTunnel.class);

    private final List<Session> sessions;
    private final int localPort;
    private final String remoteHost;
    private final int remotePort;

    public SshTunnel(Session session, int localPort, String remoteHost, int remotePort) {
        this.sessions = new ArrayList<>();
        this.sessions.add(session);
        this.localPort = localPort;
        this.remoteHost = remoteHost;
        this.remotePort = remotePort;
    }

    public SshTunnel(List<Session> sessions, int localPort, String remoteHost, int remotePort) {
        this.sessions = new ArrayList<>(sessions);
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
        if (sessions.isEmpty()) return false;
        return sessions.stream().allMatch(s -> s != null && s.isConnected());
    }

    public String getLocalAddress() {
        return "127.0.0.1:" + localPort;
    }

    public int getHopCount() {
        return sessions.size();
    }

    public boolean isMultiHop() {
        return sessions.size() > 1;
    }

    @Override
    public void close() {
        List<Session> reversed = new ArrayList<>(sessions);
        Collections.reverse(reversed);
        
        for (int i = 0; i < reversed.size(); i++) {
            Session session = reversed.get(i);
            if (session != null && session.isConnected()) {
                try {
                    if (i == 0) {
                        session.delPortForwardingL(localPort);
                    }
                } catch (Exception e) {
                    log.warn("Error removing port forwarding: {}", e.getMessage());
                }
                session.disconnect();
            }
        }
        
        if (isMultiHop()) {
            log.info("Multi-hop SSH tunnel closed ({} hops): localhost:{} -> {}:{}",
                    sessions.size(), localPort, remoteHost, remotePort);
        } else {
            log.info("SSH tunnel closed: localhost:{} -> {}:{}", localPort, remoteHost, remotePort);
        }
    }

    @Override
    public String toString() {
        return "SshTunnel{" +
                "hops=" + sessions.size() +
                ", localPort=" + localPort +
                ", remoteHost='" + remoteHost + '\'' +
                ", remotePort=" + remotePort +
                ", connected=" + isConnected() +
                '}';
    }
}
