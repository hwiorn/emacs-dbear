package org.dbear.plugin.ignite;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class IgniteDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "ignite";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("ignite")
            .name("Ignite")
            .driverClass("org.apache.ignite.IgniteJdbcThinDriver")
            .defaultPort(10800)
            .urlTemplate("jdbc:ignite:thin://{host}:{port}")
            .sampleUrl("jdbc:ignite:thin://localhost:10800")
            .category("InMemory")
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
