package org.dbear.plugin.starburst;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class StarburstDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "starburst";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("starburst")
            .name("Starburst")
            .driverClass("io.trino.jdbc.TrinoDriver")
            .defaultPort(8080)
            .urlTemplate("jdbc:trino://{host}:{port}/{database}")
            .sampleUrl("jdbc:trino://localhost:8080/mydb")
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
