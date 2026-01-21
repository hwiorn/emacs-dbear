package org.dbear.plugin.spanner;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class SpannerDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "spanner";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("spanner")
            .name("Spanner")
            .driverClass("com.google.cloud.spanner.jdbc.JdbcDriver")
            .defaultPort(443)
            .urlTemplate("jdbc:cloudspanner:/projects/{database}")
            .sampleUrl("jdbc:cloudspanner:/projects/mydb")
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
