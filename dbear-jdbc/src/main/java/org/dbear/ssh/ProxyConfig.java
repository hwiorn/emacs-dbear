package org.dbear.ssh;

public class ProxyConfig {
    private ProxyType type = ProxyType.NONE;
    private String host;
    private int port;
    private String user;
    private String password;

    public enum ProxyType {
        NONE,
        SOCKS4,
        SOCKS5,
        HTTP
    }

    public ProxyConfig() {}

    public ProxyConfig(ProxyType type, String host, int port) {
        this.type = type;
        this.host = host;
        this.port = port;
    }

    public ProxyType getType() {
        return type;
    }

    public ProxyConfig setType(ProxyType type) {
        this.type = type;
        return this;
    }

    public ProxyConfig setType(String type) {
        if (type == null || type.isEmpty()) {
            this.type = ProxyType.NONE;
        } else {
            switch (type.toLowerCase()) {
                case "socks4":
                    this.type = ProxyType.SOCKS4;
                    break;
                case "socks5":
                    this.type = ProxyType.SOCKS5;
                    break;
                case "http":
                case "https":
                    this.type = ProxyType.HTTP;
                    break;
                default:
                    this.type = ProxyType.NONE;
            }
        }
        return this;
    }

    public String getHost() {
        return host;
    }

    public ProxyConfig setHost(String host) {
        this.host = host;
        return this;
    }

    public int getPort() {
        return port;
    }

    public ProxyConfig setPort(int port) {
        this.port = port;
        return this;
    }

    public String getUser() {
        return user;
    }

    public ProxyConfig setUser(String user) {
        this.user = user;
        return this;
    }

    public String getPassword() {
        return password;
    }

    public ProxyConfig setPassword(String password) {
        this.password = password;
        return this;
    }

    public boolean isEnabled() {
        return type != ProxyType.NONE && host != null && !host.isEmpty() && port > 0;
    }

    public boolean requiresAuth() {
        return user != null && !user.isEmpty();
    }

    public static ProxyConfig fromProperties(java.util.Map<String, String> props) {
        if (props == null) return null;

        String proxyType = props.get("proxy.type");
        if (proxyType == null || proxyType.isEmpty() || "none".equalsIgnoreCase(proxyType)) {
            return null;
        }

        ProxyConfig config = new ProxyConfig();
        config.setType(proxyType);
        config.setHost(props.get("proxy.host"));

        String portStr = props.get("proxy.port");
        if (portStr != null && !portStr.isEmpty()) {
            config.setPort(Integer.parseInt(portStr));
        }

        config.setUser(props.get("proxy.user"));
        config.setPassword(props.get("proxy.password"));

        return config.isEnabled() ? config : null;
    }

    @Override
    public String toString() {
        return "ProxyConfig{" +
                "type=" + type +
                ", host='" + host + '\'' +
                ", port=" + port +
                ", user='" + (user != null ? user : "") + '\'' +
                '}';
    }
}
