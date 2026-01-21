package org.dbear.plugin.nuodb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class NuodbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "nuodb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("nuodb")
            .name("Nuodb")
            .driverClass("com.nuodb.jdbc.Driver")
            .defaultPort(48004)
            .urlTemplate("jdbc:com.nuodb://{host}:{port}/{database}")
            .sampleUrl("jdbc:com.nuodb://localhost:48004/mydb")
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
