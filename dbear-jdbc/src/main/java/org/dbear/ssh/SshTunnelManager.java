package org.dbear.ssh;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.ProxyHTTP;
import com.jcraft.jsch.ProxySOCKS4;
import com.jcraft.jsch.ProxySOCKS5;
import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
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
                closeTunnel(connectionId);
            }
        }

        if (config.hasJumpHosts()) {
            return createMultiHopTunnel(connectionId, config, remoteHost, remotePort);
        } else {
            return createDirectTunnel(connectionId, config, remoteHost, remotePort);
        }
    }

    private SshTunnel createDirectTunnel(String connectionId, SshConfig config,
                                          String remoteHost, int remotePort) throws JSchException {
        log.info("Creating direct SSH tunnel: {}@{}:{} -> {}:{}{}",
                config.getUser(), config.getHost(), config.getPort(),
                remoteHost, remotePort,
                config.hasProxy() ? " (via " + config.getProxy().getType() + " proxy)" : "");

        configureAuthentication(config.getAuthType(), config.getPrivateKeyPath(), config.getPassphrase());

        Session session = jsch.getSession(config.getUser(), config.getHost(), config.getPort());

        if (config.getAuthType() == SshConfig.AuthType.PASSWORD) {
            session.setPassword(config.getPassword());
        }

        if (config.hasProxy()) {
            configureProxy(session, config.getProxy());
        }

        configureSession(session, config.getAuthType(), config.getKeepAliveInterval());
        session.connect(config.getConnectionTimeout());

        int localPort = config.getLocalPort() != null ? config.getLocalPort() : 0;
        int assignedPort = session.setPortForwardingL(localPort, remoteHost, remotePort);

        log.info("SSH tunnel established: localhost:{} -> {}:{}", assignedPort, remoteHost, remotePort);

        SshTunnel tunnel = new SshTunnel(session, assignedPort, remoteHost, remotePort);
        tunnels.put(connectionId, tunnel);

        return tunnel;
    }

    private SshTunnel createMultiHopTunnel(String connectionId, SshConfig config,
                                            String remoteHost, int remotePort) throws JSchException {
        List<SshConfig.JumpHost> jumpHosts = config.getJumpHosts();
        List<Session> sessions = new ArrayList<>();
        
        log.info("Creating multi-hop SSH tunnel with {} jump host(s){}",
                jumpHosts.size(),
                config.hasProxy() ? " (via " + config.getProxy().getType() + " proxy)" : "");

        try {
            for (int i = 0; i < jumpHosts.size(); i++) {
                SshConfig.JumpHost jump = jumpHosts.get(i);
                
                configureAuthentication(jump.getAuthType(), jump.getPrivateKeyPath(), jump.getPassphrase());
                
                Session session;
                if (i == 0) {
                    log.info("Hop {}: Connecting to {}@{}:{}", i + 1, jump.getUser(), jump.getHost(), jump.getPort());
                    session = jsch.getSession(jump.getUser(), jump.getHost(), jump.getPort());
                    // Apply proxy only to the first hop (outbound connection)
                    if (config.hasProxy()) {
                        configureProxy(session, config.getProxy());
                    }
                } else {
                    Session prevSession = sessions.get(i - 1);
                    int forwardPort = prevSession.setPortForwardingL(0, jump.getHost(), jump.getPort());
                    log.info("Hop {}: Forwarding localhost:{} -> {}:{}", i + 1, forwardPort, jump.getHost(), jump.getPort());
                    session = jsch.getSession(jump.getUser(), "127.0.0.1", forwardPort);
                }

                if (jump.getAuthType() == SshConfig.AuthType.PASSWORD) {
                    session.setPassword(jump.getPassword());
                }

                configureSession(session, jump.getAuthType(), config.getKeepAliveInterval());
                session.connect(config.getConnectionTimeout());
                sessions.add(session);
                
                log.info("Hop {} established: {}@{}:{}", i + 1, jump.getUser(), jump.getHost(), jump.getPort());
            }

            Session lastJumpSession = sessions.get(sessions.size() - 1);
            
            configureAuthentication(config.getAuthType(), config.getPrivateKeyPath(), config.getPassphrase());
            
            int forwardToFinal = lastJumpSession.setPortForwardingL(0, config.getHost(), config.getPort());
            log.info("Final hop: Forwarding localhost:{} -> {}:{}", forwardToFinal, config.getHost(), config.getPort());
            
            Session finalSession = jsch.getSession(config.getUser(), "127.0.0.1", forwardToFinal);
            if (config.getAuthType() == SshConfig.AuthType.PASSWORD) {
                finalSession.setPassword(config.getPassword());
            }
            configureSession(finalSession, config.getAuthType(), config.getKeepAliveInterval());
            finalSession.connect(config.getConnectionTimeout());
            sessions.add(finalSession);

            int localPort = config.getLocalPort() != null ? config.getLocalPort() : 0;
            int assignedPort = finalSession.setPortForwardingL(localPort, remoteHost, remotePort);

            log.info("Multi-hop SSH tunnel established: localhost:{} -> {}:{} (via {} hops)",
                    assignedPort, remoteHost, remotePort, jumpHosts.size());

            SshTunnel tunnel = new SshTunnel(sessions, assignedPort, remoteHost, remotePort);
            tunnels.put(connectionId, tunnel);

            return tunnel;
        } catch (JSchException e) {
            for (Session session : sessions) {
                try {
                    if (session.isConnected()) {
                        session.disconnect();
                    }
                } catch (Exception ignored) {}
            }
            throw e;
        }
    }

    private void configureSession(Session session, SshConfig.AuthType authType, int keepAliveInterval) throws JSchException {
        java.util.Properties sessionConfig = new java.util.Properties();
        sessionConfig.put("StrictHostKeyChecking", "no");
        sessionConfig.put("PreferredAuthentications", getPreferredAuthentications(authType));
        session.setConfig(sessionConfig);
        session.setServerAliveInterval(keepAliveInterval * 1000);
        session.setServerAliveCountMax(3);
    }

    private void configureProxy(Session session, ProxyConfig proxy) {
        if (proxy == null || !proxy.isEnabled()) {
            return;
        }

        log.info("Configuring {} proxy: {}:{}", proxy.getType(), proxy.getHost(), proxy.getPort());

        switch (proxy.getType()) {
            case SOCKS4:
                ProxySOCKS4 socks4 = new ProxySOCKS4(proxy.getHost(), proxy.getPort());
                session.setProxy(socks4);
                break;

            case SOCKS5:
                ProxySOCKS5 socks5 = new ProxySOCKS5(proxy.getHost(), proxy.getPort());
                if (proxy.requiresAuth()) {
                    socks5.setUserPasswd(proxy.getUser(), proxy.getPassword());
                }
                session.setProxy(socks5);
                break;

            case HTTP:
                ProxyHTTP http = new ProxyHTTP(proxy.getHost(), proxy.getPort());
                if (proxy.requiresAuth()) {
                    http.setUserPasswd(proxy.getUser(), proxy.getPassword());
                }
                session.setProxy(http);
                break;

            default:
                log.warn("Unknown proxy type: {}", proxy.getType());
        }
    }

    private void configureAuthentication(SshConfig.AuthType authType, String privateKeyPath, String passphrase) throws JSchException {
        switch (authType) {
            case PUBLIC_KEY:
                String keyPath = expandPath(privateKeyPath);
                if (keyPath != null && new File(keyPath).exists()) {
                    if (passphrase != null && !passphrase.isEmpty()) {
                        jsch.addIdentity(keyPath, passphrase);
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

    private String getPreferredAuthentications(SshConfig.AuthType authType) {
        switch (authType) {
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
