package org.dbear.plugin.databend;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DatabendDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "databend";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("databend")
            .name("Databend")
            .driverClass("com.databend.jdbc.DatabendDriver")
            .defaultPort(8000)
            .urlTemplate("jdbc:databend://{host}:{port}/{database}")
            .sampleUrl("jdbc:databend://localhost:8000/mydb")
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
