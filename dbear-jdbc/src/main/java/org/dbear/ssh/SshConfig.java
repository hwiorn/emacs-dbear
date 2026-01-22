package org.dbear.ssh;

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

    public enum AuthType {
        PASSWORD,
        PUBLIC_KEY,
        AGENT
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
        
        return config;
    }

    @Override
    public String toString() {
        return "SshConfig{" +
                "enabled=" + enabled +
                ", host='" + host + '\'' +
                ", port=" + port +
                ", user='" + user + '\'' +
                ", authType=" + authType +
                ", localPort=" + localPort +
                '}';
    }
}
