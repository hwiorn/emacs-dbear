package org.dbear.ssh;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class NetworkPath {
    private List<NetworkHop> hops = new ArrayList<>();
    private int keepAliveInterval = 30;
    private int connectionTimeout = 30000;
    private Integer localPort;
    
    public NetworkPath() {}
    
    public List<NetworkHop> getHops() {
        return hops;
    }
    
    public NetworkPath setHops(List<NetworkHop> hops) {
        this.hops = hops != null ? hops : new ArrayList<>();
        return this;
    }
    
    public NetworkPath addHop(NetworkHop hop) {
        this.hops.add(hop);
        return this;
    }
    
    public boolean hasHops() {
        return hops != null && !hops.isEmpty();
    }
    
    public int hopCount() {
        return hops != null ? hops.size() : 0;
    }
    
    public int getKeepAliveInterval() {
        return keepAliveInterval;
    }
    
    public NetworkPath setKeepAliveInterval(int keepAliveInterval) {
        this.keepAliveInterval = keepAliveInterval;
        return this;
    }
    
    public int getConnectionTimeout() {
        return connectionTimeout;
    }
    
    public NetworkPath setConnectionTimeout(int connectionTimeout) {
        this.connectionTimeout = connectionTimeout;
        return this;
    }
    
    public Integer getLocalPort() {
        return localPort;
    }
    
    public NetworkPath setLocalPort(Integer localPort) {
        this.localPort = localPort;
        return this;
    }
    
    public static NetworkPath fromProperties(Map<String, String> props) {
        if (props == null) return null;
        
        String hopCountStr = props.get("network.hops.count");
        if (hopCountStr == null || "0".equals(hopCountStr)) {
            return fromLegacyProperties(props);
        }
        
        NetworkPath path = new NetworkPath();
        int hopCount = Integer.parseInt(hopCountStr);
        
        for (int i = 0; i < hopCount; i++) {
            String prefix = "network.hops." + i + ".";
            NetworkHop hop = NetworkHop.fromProperties(props, prefix);
            if (hop != null) {
                path.addHop(hop);
            }
        }
        
        String keepAliveStr = props.get("network.keepAliveInterval");
        if (keepAliveStr != null) {
            path.setKeepAliveInterval(Integer.parseInt(keepAliveStr));
        }
        
        String timeoutStr = props.get("network.connectionTimeout");
        if (timeoutStr != null) {
            path.setConnectionTimeout(Integer.parseInt(timeoutStr));
        }
        
        String localPortStr = props.get("network.localPort");
        if (localPortStr != null) {
            path.setLocalPort(Integer.parseInt(localPortStr));
        }
        
        return path.hasHops() ? path : null;
    }
    
    private static NetworkPath fromLegacyProperties(Map<String, String> props) {
        String sshEnabled = props.get("ssh.enabled");
        if (sshEnabled == null || !Boolean.parseBoolean(sshEnabled)) {
            return null;
        }
        
        NetworkPath path = new NetworkPath();
        
        String proxyType = props.get("proxy.type");
        if (proxyType != null && !proxyType.isEmpty() && !"none".equalsIgnoreCase(proxyType)) {
            ProxyHop proxyHop = new ProxyHop();
            proxyHop.setHopType(proxyType);
            proxyHop.setHost(props.get("proxy.host"));
            String proxyPortStr = props.get("proxy.port");
            if (proxyPortStr != null) {
                proxyHop.setPort(Integer.parseInt(proxyPortStr));
            }
            proxyHop.setUser(props.get("proxy.user"));
            proxyHop.setPassword(props.get("proxy.password"));
            path.addHop(proxyHop);
        }
        
        String jumpCountStr = props.get("ssh.jumpHosts.count");
        if (jumpCountStr != null) {
            int jumpCount = Integer.parseInt(jumpCountStr);
            for (int i = 0; i < jumpCount; i++) {
                String prefix = "ssh.jumpHosts." + i + ".";
                SshHop hop = SshHop.fromProperties(props, prefix);
                if (hop != null && hop.getHost() != null) {
                    path.addHop(hop);
                }
            }
        }
        
        SshHop finalSsh = new SshHop();
        finalSsh.setHost(props.get("ssh.host"));
        String portStr = props.get("ssh.port");
        if (portStr != null) {
            finalSsh.setPort(Integer.parseInt(portStr));
        }
        finalSsh.setUser(props.get("ssh.user"));
        finalSsh.setAuthType(props.get("ssh.authType"));
        finalSsh.setPassword(props.get("ssh.password"));
        finalSsh.setPrivateKeyPath(props.get("ssh.privateKeyPath"));
        finalSsh.setPassphrase(props.get("ssh.passphrase"));
        
        if (finalSsh.getHost() != null) {
            path.addHop(finalSsh);
        }
        
        String keepAliveStr = props.get("ssh.keepAliveInterval");
        if (keepAliveStr != null) {
            path.setKeepAliveInterval(Integer.parseInt(keepAliveStr));
        }
        
        String timeoutStr = props.get("ssh.connectionTimeout");
        if (timeoutStr != null) {
            path.setConnectionTimeout(Integer.parseInt(timeoutStr));
        }
        
        String localPortStr = props.get("ssh.localPort");
        if (localPortStr != null) {
            path.setLocalPort(Integer.parseInt(localPortStr));
        }
        
        return path.hasHops() ? path : null;
    }
    
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("NetworkPath[");
        for (int i = 0; i < hops.size(); i++) {
            if (i > 0) sb.append(" -> ");
            sb.append(hops.get(i));
        }
        sb.append("]");
        return sb.toString();
    }
}
