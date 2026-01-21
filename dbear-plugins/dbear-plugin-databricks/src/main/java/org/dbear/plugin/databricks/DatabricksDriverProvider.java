package org.dbear.plugin.databricks;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DatabricksDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "databricks";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("databricks")
            .name("Databricks")
            .driverClass("com.databricks.client.jdbc.Driver")
            .defaultPort(443)
            .urlTemplate("jdbc:databricks://{host}:443")
            .sampleUrl("jdbc:databricks://localhost:443")
            .category("Cloud")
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
