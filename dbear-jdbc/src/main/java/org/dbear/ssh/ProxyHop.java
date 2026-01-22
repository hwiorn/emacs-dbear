package org.dbear.ssh;

public class ProxyHop implements NetworkHop {
    private HopType hopType = HopType.SOCKS5;
    private String host;
    private int port = 1080;
    private String user;
    private String password;
    
    public ProxyHop() {}
    
    public ProxyHop(HopType hopType, String host, int port) {
        this.hopType = hopType;
        this.host = host;
        this.port = port;
    }
    
    @Override
    public HopType getHopType() {
        return hopType;
    }
    
    public ProxyHop setHopType(HopType hopType) {
        this.hopType = hopType;
        return this;
    }
    
    public ProxyHop setHopType(String type) {
        if (type == null || type.isEmpty()) {
            this.hopType = HopType.SOCKS5;
        } else {
            switch (type.toLowerCase()) {
                case "socks4":
                    this.hopType = HopType.SOCKS4;
                    break;
                case "socks5":
                    this.hopType = HopType.SOCKS5;
                    break;
                case "http":
                case "https":
                case "http_proxy":
                    this.hopType = HopType.HTTP_PROXY;
                    break;
                default:
                    this.hopType = HopType.SOCKS5;
            }
        }
        return this;
    }
    
    @Override
    public String getHost() {
        return host;
    }
    
    public ProxyHop setHost(String host) {
        this.host = host;
        return this;
    }
    
    @Override
    public int getPort() {
        return port;
    }
    
    public ProxyHop setPort(int port) {
        this.port = port;
        return this;
    }
    
    public String getUser() {
        return user;
    }
    
    public ProxyHop setUser(String user) {
        this.user = user;
        return this;
    }
    
    public String getPassword() {
        return password;
    }
    
    public ProxyHop setPassword(String password) {
        this.password = password;
        return this;
    }
    
    public boolean requiresAuth() {
        return user != null && !user.isEmpty();
    }
    
    public static ProxyHop fromProperties(java.util.Map<String, String> props, String prefix) {
        ProxyHop hop = new ProxyHop();
        hop.setHopType(props.get(prefix + "type"));
        hop.setHost(props.get(prefix + "host"));
        
        String portStr = props.get(prefix + "port");
        if (portStr != null && !portStr.isEmpty()) {
            hop.setPort(Integer.parseInt(portStr));
        }
        
        hop.setUser(props.get(prefix + "user"));
        hop.setPassword(props.get(prefix + "password"));
        
        return hop;
    }
    
    @Override
    public String toString() {
        return hopType + ":" + host + ":" + port;
    }
}
