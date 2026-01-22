package org.dbear.ssh;

public class SshHop implements NetworkHop {
    private String host;
    private int port = 22;
    private String user;
    private AuthType authType = AuthType.PASSWORD;
    private String password;
    private String privateKeyPath;
    private String passphrase;
    
    public enum AuthType {
        PASSWORD,
        PUBLIC_KEY,
        AGENT
    }
    
    public SshHop() {}
    
    public SshHop(String host, int port, String user) {
        this.host = host;
        this.port = port;
        this.user = user;
    }
    
    @Override
    public HopType getHopType() {
        return HopType.SSH;
    }
    
    @Override
    public String getHost() {
        return host;
    }
    
    public SshHop setHost(String host) {
        this.host = host;
        return this;
    }
    
    @Override
    public int getPort() {
        return port;
    }
    
    public SshHop setPort(int port) {
        this.port = port;
        return this;
    }
    
    public String getUser() {
        return user;
    }
    
    public SshHop setUser(String user) {
        this.user = user;
        return this;
    }
    
    public AuthType getAuthType() {
        return authType;
    }
    
    public SshHop setAuthType(AuthType authType) {
        this.authType = authType;
        return this;
    }
    
    public SshHop setAuthType(String authType) {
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
    
    public SshHop setPassword(String password) {
        this.password = password;
        return this;
    }
    
    public String getPrivateKeyPath() {
        return privateKeyPath;
    }
    
    public SshHop setPrivateKeyPath(String privateKeyPath) {
        this.privateKeyPath = privateKeyPath;
        return this;
    }
    
    public String getPassphrase() {
        return passphrase;
    }
    
    public SshHop setPassphrase(String passphrase) {
        this.passphrase = passphrase;
        return this;
    }
    
    public static SshHop fromProperties(java.util.Map<String, String> props, String prefix) {
        SshHop hop = new SshHop();
        hop.setHost(props.get(prefix + "host"));
        
        String portStr = props.get(prefix + "port");
        if (portStr != null && !portStr.isEmpty()) {
            hop.setPort(Integer.parseInt(portStr));
        }
        
        hop.setUser(props.get(prefix + "user"));
        hop.setAuthType(props.get(prefix + "authType"));
        hop.setPassword(props.get(prefix + "password"));
        hop.setPrivateKeyPath(props.get(prefix + "privateKeyPath"));
        hop.setPassphrase(props.get(prefix + "passphrase"));
        
        return hop;
    }
    
    @Override
    public String toString() {
        return "SSH:" + user + "@" + host + ":" + port;
    }
}
