package org.dbear.plugin.cratedb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class CratedbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "cratedb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("cratedb")
            .name("Cratedb")
            .driverClass("io.crate.client.jdbc.CrateDriver")
            .defaultPort(5432)
            .urlTemplate("jdbc:crate://{host}:{port}/{database}")
            .sampleUrl("jdbc:crate://localhost:5432/mydb")
            .category("Distributed")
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
