package org.dbear.plugin.cockroachdb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class CockroachdbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "cockroachdb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("cockroachdb")
            .name("Cockroachdb")
            .driverClass("org.postgresql.Driver")
            .defaultPort(26257)
            .urlTemplate("jdbc:postgresql://{host}:{port}/{database}")
            .sampleUrl("jdbc:postgresql://localhost:26257/mydb")
            .category("NewSQL")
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
