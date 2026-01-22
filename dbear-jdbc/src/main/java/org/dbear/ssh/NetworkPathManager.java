package org.dbear.ssh;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.ProxyHTTP;
import com.jcraft.jsch.ProxySOCKS4;
import com.jcraft.jsch.ProxySOCKS5;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.Proxy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class NetworkPathManager {
    private static final Logger log = LoggerFactory.getLogger(NetworkPathManager.class);
    
    private final Map<String, NetworkTunnel> tunnels = new ConcurrentHashMap<>();
    private final JSch jsch = new JSch();
    
    public NetworkTunnel createTunnel(String connectionId, NetworkPath path,
                                       String remoteHost, int remotePort) throws JSchException {
        if (tunnels.containsKey(connectionId)) {
            NetworkTunnel existing = tunnels.get(connectionId);
            if (existing.isConnected()) {
                log.info("Reusing existing tunnel for connection: {}", connectionId);
                return existing;
            } else {
                closeTunnel(connectionId);
            }
        }
        
        log.info("Creating network tunnel: {} -> {}:{}", path, remoteHost, remotePort);
        
        List<NetworkHop> hops = path.getHops();
        List<Session> sessions = new ArrayList<>();
        Proxy pendingProxy = null;
        
        try {
            for (int i = 0; i < hops.size(); i++) {
                NetworkHop hop = hops.get(i);
                
                if (hop instanceof ProxyHop) {
                    ProxyHop proxyHop = (ProxyHop) hop;
                    
                    if (i == hops.size() - 1) {
                        throw new JSchException("Proxy cannot be the last hop - must end with SSH");
                    }
                    
                    NetworkHop nextHop = hops.get(i + 1);
                    if (!(nextHop instanceof SshHop)) {
                        throw new JSchException("Proxy must be followed by SSH hop, got: " + nextHop.getHopType());
                    }
                    
                    pendingProxy = createJSchProxy(proxyHop);
                    log.info("Hop {}: Proxy {} {}:{} (will apply to next SSH)", 
                            i + 1, proxyHop.getHopType(), proxyHop.getHost(), proxyHop.getPort());
                    
                } else if (hop instanceof SshHop) {
                    SshHop sshHop = (SshHop) hop;
                    Session session = createSshSession(sshHop, sessions, pendingProxy, path);
                    sessions.add(session);
                    pendingProxy = null;
                    
                    log.info("Hop {}: SSH {}@{}:{} established", 
                            i + 1, sshHop.getUser(), sshHop.getHost(), sshHop.getPort());
                }
            }
            
            if (sessions.isEmpty()) {
                throw new JSchException("No SSH sessions created - path must contain at least one SSH hop");
            }
            
            Session lastSession = sessions.get(sessions.size() - 1);
            int localPort = path.getLocalPort() != null ? path.getLocalPort() : 0;
            int assignedPort = lastSession.setPortForwardingL(localPort, remoteHost, remotePort);
            
            log.info("Network tunnel established: localhost:{} -> {}:{} (via {} hops)",
                    assignedPort, remoteHost, remotePort, hops.size());
            
            NetworkTunnel tunnel = new NetworkTunnel(sessions, assignedPort, remoteHost, remotePort);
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
    
    private Session createSshSession(SshHop sshHop, List<Session> previousSessions, 
                                      Proxy proxy, NetworkPath path) throws JSchException {
        configureAuthentication(sshHop);
        
        Session session;
        if (previousSessions.isEmpty()) {
            session = jsch.getSession(sshHop.getUser(), sshHop.getHost(), sshHop.getPort());
            if (proxy != null) {
                session.setProxy(proxy);
                log.debug("Applied proxy to first SSH session");
            }
        } else {
            Session prevSession = previousSessions.get(previousSessions.size() - 1);
            int forwardPort = prevSession.setPortForwardingL(0, sshHop.getHost(), sshHop.getPort());
            log.debug("Port forwarding: localhost:{} -> {}:{}", forwardPort, sshHop.getHost(), sshHop.getPort());
            
            session = jsch.getSession(sshHop.getUser(), "127.0.0.1", forwardPort);
            if (proxy != null) {
                session.setProxy(proxy);
                log.debug("Applied proxy to chained SSH session via localhost:{}", forwardPort);
            }
        }
        
        if (sshHop.getAuthType() == SshHop.AuthType.PASSWORD) {
            session.setPassword(sshHop.getPassword());
        }
        
        configureSession(session, sshHop.getAuthType(), path.getKeepAliveInterval());
        session.connect(path.getConnectionTimeout());
        
        return session;
    }
    
    private Proxy createJSchProxy(ProxyHop proxyHop) {
        switch (proxyHop.getHopType()) {
            case SOCKS4:
                return new ProxySOCKS4(proxyHop.getHost(), proxyHop.getPort());
                
            case SOCKS5:
                ProxySOCKS5 socks5 = new ProxySOCKS5(proxyHop.getHost(), proxyHop.getPort());
                if (proxyHop.requiresAuth()) {
                    socks5.setUserPasswd(proxyHop.getUser(), proxyHop.getPassword());
                }
                return socks5;
                
            case HTTP_PROXY:
                ProxyHTTP http = new ProxyHTTP(proxyHop.getHost(), proxyHop.getPort());
                if (proxyHop.requiresAuth()) {
                    http.setUserPasswd(proxyHop.getUser(), proxyHop.getPassword());
                }
                return http;
                
            default:
                throw new IllegalArgumentException("Unknown proxy type: " + proxyHop.getHopType());
        }
    }
    
    private void configureAuthentication(SshHop sshHop) throws JSchException {
        switch (sshHop.getAuthType()) {
            case PUBLIC_KEY:
                String keyPath = expandPath(sshHop.getPrivateKeyPath());
                if (keyPath != null && new File(keyPath).exists()) {
                    if (sshHop.getPassphrase() != null && !sshHop.getPassphrase().isEmpty()) {
                        jsch.addIdentity(keyPath, sshHop.getPassphrase());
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
    
    private void configureSession(Session session, SshHop.AuthType authType, int keepAliveInterval) throws JSchException {
        java.util.Properties config = new java.util.Properties();
        config.put("StrictHostKeyChecking", "no");
        config.put("PreferredAuthentications", getPreferredAuthentications(authType));
        session.setConfig(config);
        session.setServerAliveInterval(keepAliveInterval * 1000);
        session.setServerAliveCountMax(3);
    }
    
    private String getPreferredAuthentications(SshHop.AuthType authType) {
        switch (authType) {
            case PUBLIC_KEY:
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
        NetworkTunnel tunnel = tunnels.remove(connectionId);
        if (tunnel != null) {
            tunnel.close();
            log.info("Closed network tunnel for connection: {}", connectionId);
        }
    }
    
    public NetworkTunnel getTunnel(String connectionId) {
        return tunnels.get(connectionId);
    }
    
    public int getLocalPort(String connectionId) {
        NetworkTunnel tunnel = tunnels.get(connectionId);
        return tunnel != null ? tunnel.getLocalPort() : -1;
    }
    
    public boolean hasTunnel(String connectionId) {
        NetworkTunnel tunnel = tunnels.get(connectionId);
        return tunnel != null && tunnel.isConnected();
    }
    
    public void closeAll() {
        for (String connectionId : tunnels.keySet()) {
            closeTunnel(connectionId);
        }
        log.info("All network tunnels closed");
    }
    
    public int tunnelCount() {
        return tunnels.size();
    }
}
