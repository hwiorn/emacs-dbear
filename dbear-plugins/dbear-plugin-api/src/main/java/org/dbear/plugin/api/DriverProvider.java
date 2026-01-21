package org.dbear.plugin.api;

import org.pf4j.ExtensionPoint;
import java.util.Map;

public interface DriverProvider extends ExtensionPoint {

    String getDriverId();

    DriverInfo getDriverInfo();

    default String buildJdbcUrl(Map<String, String> params) {
        DriverInfo info = getDriverInfo();
        String template = info.getUrlTemplate();
        
        String host = params.getOrDefault("host", "localhost");
        String port = params.getOrDefault("port", String.valueOf(info.getDefaultPort()));
        String database = params.getOrDefault("database", info.getDefaultDatabase());
        
        return template
            .replace("{host}", host)
            .replace("{port}", port)
            .replace("{database}", database);
    }
}
