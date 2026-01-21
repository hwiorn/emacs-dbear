package org.dbear.plugin.vertica;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class VerticaDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "vertica";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("vertica")
            .name("Vertica")
            .driverClass("com.vertica.jdbc.Driver")
            .defaultPort(5433)
            .urlTemplate("jdbc:vertica://{host}:{port}/{database}")
            .sampleUrl("jdbc:vertica://localhost:5433/mydb")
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
