package org.dbear.plugin.fauna;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class FaunaDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "fauna";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("fauna")
            .name("Fauna")
            .driverClass("com.fauna.jdbc.FaunaDriver")
            .defaultPort(443)
            .urlTemplate("jdbc:fauna://{host}/{database}")
            .sampleUrl("jdbc:fauna://localhost/mydb")
            .category("Serverless")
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
