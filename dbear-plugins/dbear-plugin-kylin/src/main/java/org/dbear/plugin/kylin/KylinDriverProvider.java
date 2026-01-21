package org.dbear.plugin.kylin;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class KylinDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "kylin";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("kylin")
            .name("Kylin")
            .driverClass("org.apache.kylin.jdbc.Driver")
            .defaultPort(7070)
            .urlTemplate("jdbc:kylin://{host}:{port}/{database}")
            .sampleUrl("jdbc:kylin://localhost:7070/mydb")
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
