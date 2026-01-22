package org.dbear.ssh;

import java.util.ArrayList;
import java.util.List;

public class SshConfig {
    private boolean enabled;
    private String host;
    private int port = 22;
    private String user;
    private AuthType authType = AuthType.PASSWORD;
    private String password;
    private String privateKeyPath;
    private String passphrase;
    private Integer localPort;
    private int keepAliveInterval = 30;
    private int connectionTimeout = 30000;
    private List<JumpHost> jumpHosts = new ArrayList<>();
    private ProxyConfig proxy;

    public enum AuthType {
        PASSWORD,
        PUBLIC_KEY,
        AGENT
    }

    public static class JumpHost {
        private String host;
        private int port = 22;
        private String user;
        private AuthType authType = AuthType.PASSWORD;
        private String password;
        private String privateKeyPath;
        private String passphrase;

        public JumpHost() {}

        public JumpHost(String host, int port, String user) {
            this.host = host;
            this.port = port;
            this.user = user;
        }

        public String getHost() { return host; }
        public JumpHost setHost(String host) { this.host = host; return this; }

        public int getPort() { return port; }
        public JumpHost setPort(int port) { this.port = port; return this; }

        public String getUser() { return user; }
        public JumpHost setUser(String user) { this.user = user; return this; }

        public AuthType getAuthType() { return authType; }
        public JumpHost setAuthType(AuthType authType) { this.authType = authType; return this; }
        public JumpHost setAuthType(String authType) {
            if (authType == null) {
                this.authType = AuthType.PASSWORD;
            } else {
                switch (authType.toLowerCase()) {
                    case "publickey":
                    case "public_key":
                    case "key":
                        this.authType = AuthType.PUBLIC_KEY;
                        break;
                    case "agent":
                        this.authType = AuthType.AGENT;
                        break;
                    default:
                        this.authType = AuthType.PASSWORD;
                }
            }
            return this;
        }

        public String getPassword() { return password; }
        public JumpHost setPassword(String password) { this.password = password; return this; }

        public String getPrivateKeyPath() { return privateKeyPath; }
        public JumpHost setPrivateKeyPath(String privateKeyPath) { this.privateKeyPath = privateKeyPath; return this; }

        public String getPassphrase() { return passphrase; }
        public JumpHost setPassphrase(String passphrase) { this.passphrase = passphrase; return this; }

        @Override
        public String toString() {
            return user + "@" + host + ":" + port;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public SshConfig setEnabled(boolean enabled) {
        this.enabled = enabled;
        return this;
    }

    public String getHost() {
        return host;
    }

    public SshConfig setHost(String host) {
        this.host = host;
        return this;
    }

    public int getPort() {
        return port;
    }

    public SshConfig setPort(int port) {
        this.port = port;
        return this;
    }

    public String getUser() {
        return user;
    }

    public SshConfig setUser(String user) {
        this.user = user;
        return this;
    }

    public AuthType getAuthType() {
        return authType;
    }

    public SshConfig setAuthType(AuthType authType) {
        this.authType = authType;
        return this;
    }

    public SshConfig setAuthType(String authType) {
        if (authType == null) {
            this.authType = AuthType.PASSWORD;
        } else {
            switch (authType.toLowerCase()) {
                case "publickey":
                case "public_key":
                case "key":
                    this.authType = AuthType.PUBLIC_KEY;
                    break;
                case "agent":
                    this.authType = AuthType.AGENT;
                    break;
                default:
                    this.authType = AuthType.PASSWORD;
            }
        }
        return this;
    }

    public String getPassword() {
        return password;
    }

    public SshConfig setPassword(String password) {
        this.password = password;
        return this;
    }

    public String getPrivateKeyPath() {
        return privateKeyPath;
    }

    public SshConfig setPrivateKeyPath(String privateKeyPath) {
        this.privateKeyPath = privateKeyPath;
        return this;
    }

    public String getPassphrase() {
        return passphrase;
    }

    public SshConfig setPassphrase(String passphrase) {
        this.passphrase = passphrase;
        return this;
    }

    public Integer getLocalPort() {
        return localPort;
    }

    public SshConfig setLocalPort(Integer localPort) {
        this.localPort = localPort;
        return this;
    }

    public int getKeepAliveInterval() {
        return keepAliveInterval;
    }

    public SshConfig setKeepAliveInterval(int keepAliveInterval) {
        this.keepAliveInterval = keepAliveInterval;
        return this;
    }

    public int getConnectionTimeout() {
        return connectionTimeout;
    }

    public SshConfig setConnectionTimeout(int connectionTimeout) {
        this.connectionTimeout = connectionTimeout;
        return this;
    }

    public List<JumpHost> getJumpHosts() {
        return jumpHosts;
    }

    public SshConfig setJumpHosts(List<JumpHost> jumpHosts) {
        this.jumpHosts = jumpHosts != null ? jumpHosts : new ArrayList<>();
        return this;
    }

    public SshConfig addJumpHost(JumpHost jumpHost) {
        this.jumpHosts.add(jumpHost);
        return this;
    }

    public boolean hasJumpHosts() {
        return jumpHosts != null && !jumpHosts.isEmpty();
    }

    public ProxyConfig getProxy() {
        return proxy;
    }

    public SshConfig setProxy(ProxyConfig proxy) {
        this.proxy = proxy;
        return this;
    }

    public boolean hasProxy() {
        return proxy != null && proxy.isEnabled();
    }

    public static SshConfig fromProperties(java.util.Map<String, String> props) {
        if (props == null) return null;
        
        String sshEnabled = props.get("ssh.enabled");
        if (sshEnabled == null || !Boolean.parseBoolean(sshEnabled)) {
            return null;
        }

        SshConfig config = new SshConfig();
        config.setEnabled(true);
        config.setHost(props.get("ssh.host"));
        
        String portStr = props.get("ssh.port");
        if (portStr != null) {
            config.setPort(Integer.parseInt(portStr));
        }
        
        config.setUser(props.get("ssh.user"));
        config.setAuthType(props.get("ssh.authType"));
        config.setPassword(props.get("ssh.password"));
        config.setPrivateKeyPath(props.get("ssh.privateKeyPath"));
        config.setPassphrase(props.get("ssh.passphrase"));
        
        String localPortStr = props.get("ssh.localPort");
        if (localPortStr != null) {
            config.setLocalPort(Integer.parseInt(localPortStr));
        }
        
        String keepAliveStr = props.get("ssh.keepAliveInterval");
        if (keepAliveStr != null) {
            config.setKeepAliveInterval(Integer.parseInt(keepAliveStr));
        }
        
        String timeoutStr = props.get("ssh.connectionTimeout");
        if (timeoutStr != null) {
            config.setConnectionTimeout(Integer.parseInt(timeoutStr));
        }

        String jumpCountStr = props.get("ssh.jumpHosts.count");
        if (jumpCountStr != null) {
            int jumpCount = Integer.parseInt(jumpCountStr);
            for (int i = 0; i < jumpCount; i++) {
                String prefix = "ssh.jumpHosts." + i + ".";
                JumpHost jump = new JumpHost();
                
                String jumpHost = props.get(prefix + "host");
                if (jumpHost != null) {
                    jump.setHost(jumpHost);
                    
                    String jumpPortStr = props.get(prefix + "port");
                    if (jumpPortStr != null) {
                        jump.setPort(Integer.parseInt(jumpPortStr));
                    }
                    
                    jump.setUser(props.get(prefix + "user"));
                    jump.setAuthType(props.get(prefix + "authType"));
                    jump.setPassword(props.get(prefix + "password"));
                    jump.setPrivateKeyPath(props.get(prefix + "privateKeyPath"));
                    jump.setPassphrase(props.get(prefix + "passphrase"));
                    
                    config.addJumpHost(jump);
                }
            }
        }

        ProxyConfig proxyConfig = ProxyConfig.fromProperties(props);
        if (proxyConfig != null) {
            config.setProxy(proxyConfig);
        }
        
        return config;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("SshConfig{");
        sb.append("enabled=").append(enabled);
        if (hasJumpHosts()) {
            sb.append(", jumpHosts=[");
            for (int i = 0; i < jumpHosts.size(); i++) {
                if (i > 0) sb.append(" -> ");
                sb.append(jumpHosts.get(i));
            }
            sb.append("]");
        }
        sb.append(", target=").append(user).append("@").append(host).append(":").append(port);
        sb.append(", authType=").append(authType);
        sb.append(", localPort=").append(localPort);
        sb.append('}');
        return sb.toString();
    }
}
