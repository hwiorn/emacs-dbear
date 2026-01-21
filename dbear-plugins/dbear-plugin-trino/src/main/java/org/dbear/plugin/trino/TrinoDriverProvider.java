package org.dbear.plugin.trino;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class TrinoDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "trino";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("trino")
            .name("Trino")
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
