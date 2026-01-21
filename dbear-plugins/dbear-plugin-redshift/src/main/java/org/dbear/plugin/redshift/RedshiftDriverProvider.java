package org.dbear.plugin.redshift;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class RedshiftDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "redshift";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("redshift")
            .name("Redshift")
            .driverClass("com.amazon.redshift.jdbc42.Driver")
            .defaultPort(5439)
            .urlTemplate("jdbc:redshift://{host}:{port}/{database}")
            .sampleUrl("jdbc:redshift://localhost:5439/mydb")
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
