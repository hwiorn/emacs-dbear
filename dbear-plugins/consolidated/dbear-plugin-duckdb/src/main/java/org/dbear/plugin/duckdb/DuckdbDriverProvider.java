package org.dbear.plugin.duckdb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DuckdbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "duckdb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("duckdb")
            .name("Duckdb")
            .driverClass("org.duckdb.DuckDBDriver")
            .defaultPort(0)
            .urlTemplate("jdbc:duckdb:{database}")
            .sampleUrl("jdbc:duckdb:mydb")
            .category("Embedded")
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
