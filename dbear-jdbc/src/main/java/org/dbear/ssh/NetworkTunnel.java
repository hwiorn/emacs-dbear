package org.dbear.ssh;

import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class NetworkTunnel {
    private static final Logger log = LoggerFactory.getLogger(NetworkTunnel.class);
    
    private final List<Session> sessions;
    private final int localPort;
    private final String remoteHost;
    private final int remotePort;
    
    public NetworkTunnel(List<Session> sessions, int localPort, String remoteHost, int remotePort) {
        this.sessions = new ArrayList<>(sessions);
        this.localPort = localPort;
        this.remoteHost = remoteHost;
        this.remotePort = remotePort;
    }
    
    public NetworkTunnel(Session session, int localPort, String remoteHost, int remotePort) {
        this.sessions = Collections.singletonList(session);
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
        for (Session session : sessions) {
            if (!session.isConnected()) {
                return false;
            }
        }
        return true;
    }
    
    public void close() {
        for (int i = sessions.size() - 1; i >= 0; i--) {
            Session session = sessions.get(i);
            try {
                if (session.isConnected()) {
                    session.disconnect();
                }
            } catch (Exception e) {
                log.warn("Error disconnecting session {}: {}", i, e.getMessage());
            }
        }
    }
    
    public int sessionCount() {
        return sessions.size();
    }
}
