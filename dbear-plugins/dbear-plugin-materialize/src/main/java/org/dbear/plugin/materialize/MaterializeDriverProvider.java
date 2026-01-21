package org.dbear.plugin.materialize;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class MaterializeDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "materialize";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("materialize")
            .name("Materialize")
            .driverClass("org.postgresql.Driver")
            .defaultPort(6875)
            .urlTemplate("jdbc:postgresql://{host}:{port}/{database}")
            .sampleUrl("jdbc:postgresql://localhost:6875/mydb")
            .category("Streaming")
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
