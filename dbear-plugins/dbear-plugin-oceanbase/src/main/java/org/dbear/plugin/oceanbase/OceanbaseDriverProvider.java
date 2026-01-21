package org.dbear.plugin.oceanbase;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class OceanbaseDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "oceanbase";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("oceanbase")
            .name("Oceanbase")
            .driverClass("com.oceanbase.jdbc.Driver")
            .defaultPort(2881)
            .urlTemplate("jdbc:oceanbase://{host}:{port}/{database}")
            .sampleUrl("jdbc:oceanbase://localhost:2881/mydb")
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
