package org.dbear.ssh;

public interface NetworkHop {
    
    enum HopType {
        SSH,
        SOCKS4,
        SOCKS5,
        HTTP_PROXY
    }
    
    HopType getHopType();
    String getHost();
    int getPort();
    
    static NetworkHop fromProperties(java.util.Map<String, String> props, String prefix) {
        String type = props.get(prefix + "type");
        if (type == null) return null;
        
        switch (type.toLowerCase()) {
            case "ssh":
                return SshHop.fromProperties(props, prefix);
            case "socks4":
            case "socks5":
            case "http":
            case "http_proxy":
                return ProxyHop.fromProperties(props, prefix);
            default:
                return null;
        }
    }
}
