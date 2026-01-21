package org.dbear.plugin.starrocks;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class StarrocksDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "starrocks";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("starrocks")
            .name("Starrocks")
            .driverClass("com.mysql.cj.jdbc.Driver")
            .defaultPort(9030)
            .urlTemplate("jdbc:mysql://{host}:{port}/{database}")
            .sampleUrl("jdbc:mysql://localhost:9030/mydb")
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
