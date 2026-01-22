package org.dbear.ssh;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class SshTunnelManager {
    private static final Logger log = LoggerFactory.getLogger(SshTunnelManager.class);

    private final Map<String, SshTunnel> tunnels = new ConcurrentHashMap<>();
    private final JSch jsch = new JSch();

    public SshTunnel createTunnel(String connectionId, SshConfig config,
                                   String remoteHost, int remotePort) throws JSchException {
        
        if (tunnels.containsKey(connectionId)) {
            SshTunnel existing = tunnels.get(connectionId);
            if (existing.isConnected()) {
                log.info("Reusing existing tunnel for connection: {}", connectionId);
                return existing;
            } else {
                tunnels.remove(connectionId);
            }
        }

        log.info("Creating SSH tunnel: {}@{}:{} -> {}:{}",
                config.getUser(), config.getHost(), config.getPort(),
                remoteHost, remotePort);

        configureAuthentication(config);

        Session session = jsch.getSession(config.getUser(), config.getHost(), config.getPort());

        if (config.getAuthType() == SshConfig.AuthType.PASSWORD) {
            session.setPassword(config.getPassword());
        }

        java.util.Properties sessionConfig = new java.util.Properties();
        sessionConfig.put("StrictHostKeyChecking", "no");
        sessionConfig.put("PreferredAuthentications", getPreferredAuthentications(config));
        session.setConfig(sessionConfig);

        session.setServerAliveInterval(config.getKeepAliveInterval() * 1000);
        session.setServerAliveCountMax(3);

        log.debug("Connecting to SSH server: {}@{}:{}",
                config.getUser(), config.getHost(), config.getPort());
        session.connect(config.getConnectionTimeout());

        int localPort = config.getLocalPort() != null ? config.getLocalPort() : 0;
        int assignedPort = session.setPortForwardingL(localPort, remoteHost, remotePort);

        log.info("SSH tunnel established: localhost:{} -> {}:{}", assignedPort, remoteHost, remotePort);

        SshTunnel tunnel = new SshTunnel(session, assignedPort, remoteHost, remotePort);
        tunnels.put(connectionId, tunnel);

        return tunnel;
    }

    private void configureAuthentication(SshConfig config) throws JSchException {
        switch (config.getAuthType()) {
            case PUBLIC_KEY:
                String keyPath = expandPath(config.getPrivateKeyPath());
                if (keyPath != null && new File(keyPath).exists()) {
                    if (config.getPassphrase() != null && !config.getPassphrase().isEmpty()) {
                        jsch.addIdentity(keyPath, config.getPassphrase());
                    } else {
                        jsch.addIdentity(keyPath);
                    }
                    log.debug("Added identity from: {}", keyPath);
                } else {
                    throw new JSchException("Private key file not found: " + keyPath);
                }
                break;
            case AGENT:
                log.debug("Using SSH agent for authentication");
                break;
            case PASSWORD:
            default:
                log.debug("Using password authentication");
                break;
        }
    }

    private String getPreferredAuthentications(SshConfig config) {
        switch (config.getAuthType()) {
            case PUBLIC_KEY:
                return "publickey";
            case AGENT:
                return "publickey";
            case PASSWORD:
            default:
                return "password,keyboard-interactive";
        }
    }

    private String expandPath(String path) {
        if (path == null) return null;
        if (path.startsWith("~")) {
            return System.getProperty("user.home") + path.substring(1);
        }
        return path;
    }

    public void closeTunnel(String connectionId) {
        SshTunnel tunnel = tunnels.remove(connectionId);
        if (tunnel != null) {
            tunnel.close();
            log.info("Closed SSH tunnel for connection: {}", connectionId);
        }
    }

    public SshTunnel getTunnel(String connectionId) {
        return tunnels.get(connectionId);
    }

    public int getLocalPort(String connectionId) {
        SshTunnel tunnel = tunnels.get(connectionId);
        return tunnel != null ? tunnel.getLocalPort() : -1;
    }

    public boolean hasTunnel(String connectionId) {
        SshTunnel tunnel = tunnels.get(connectionId);
        return tunnel != null && tunnel.isConnected();
    }

    public void closeAll() {
        for (String connectionId : tunnels.keySet()) {
            closeTunnel(connectionId);
        }
        log.info("All SSH tunnels closed");
    }

    public int tunnelCount() {
        return tunnels.size();
    }
}
