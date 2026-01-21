package org.dbear.plugin.ocient;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class OcientDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "ocient";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("ocient")
            .name("Ocient")
            .driverClass("com.ocient.jdbc.OcientDriver")
            .defaultPort(4050)
            .urlTemplate("jdbc:ocient://{host}:{port}/{database}")
            .sampleUrl("jdbc:ocient://localhost:4050/mydb")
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
