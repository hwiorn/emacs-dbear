package org.dbear.plugin.druid;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DruidDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "druid";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("druid")
            .name("Druid")
            .driverClass("org.apache.calcite.avatica.remote.Driver")
            .defaultPort(8082)
            .urlTemplate("jdbc:avatica:remote:url=http://{host}:{port}/druid/v2/sql/avatica/")
            .sampleUrl("jdbc:avatica:remote:url=http://localhost:8082/druid/v2/sql/avatica/")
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
