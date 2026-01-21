package org.dbear.plugin.athena;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class AthenaDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "athena";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("athena")
            .name("Athena")
            .driverClass("com.simba.athena.jdbc.Driver")
            .defaultPort(443)
            .urlTemplate("jdbc:awsathena://athena.{host}.amazonaws.com:443")
            .sampleUrl("jdbc:awsathena://athena.localhost.amazonaws.com:443")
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
