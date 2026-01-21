package org.dbear.plugin.dremio;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DremioDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "dremio";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("dremio")
            .name("Dremio")
            .driverClass("com.dremio.jdbc.Driver")
            .defaultPort(31010)
            .urlTemplate("jdbc:dremio:direct={host}:{port}")
            .sampleUrl("jdbc:dremio:direct=localhost:31010")
            .category("Lakehouse")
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
