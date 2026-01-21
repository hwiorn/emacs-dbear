package org.dbear.plugin.phoenix;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class PhoenixDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "phoenix";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("phoenix")
            .name("Phoenix")
            .driverClass("org.apache.phoenix.jdbc.PhoenixDriver")
            .defaultPort(8765)
            .urlTemplate("jdbc:phoenix:{host}:{port}")
            .sampleUrl("jdbc:phoenix:localhost:8765")
            .category("Analytics")
            .supportsSchemas(true)
            .supportsCatalogs(false)
            .build();
    }

    @Override
    public String buildJdbcUrl(Map<String, String> params) {
        DriverInfo info = getDriverInfo();
        String host = params.getOrDefault("host", "localhost");
        String port = params.getOrDefault("port", String.valueOf(info.getDefaultPort()));
        String database = params.getOrDefault("database", info.getDefaultDatabase());
        
        return info.getUrlTemplate()
            .replace("{host}", host)
            .replace("{port}", port)
            .replace("{database}", database);
    }
}
