package org.dbear.plugin.rockset;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class RocksetDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "rockset";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("rockset")
            .name("Rockset")
            .driverClass("com.rockset.jdbc.RocksetDriver")
            .defaultPort(443)
            .urlTemplate("jdbc:rockset://{host}")
            .sampleUrl("jdbc:rockset://localhost")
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
