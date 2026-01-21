package org.dbear.plugin.planetscale;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class PlanetscaleDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "planetscale";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("planetscale")
            .name("Planetscale")
            .driverClass("com.mysql.cj.jdbc.Driver")
            .defaultPort(3306)
            .urlTemplate("jdbc:mysql://{host}:{port}/{database}")
            .sampleUrl("jdbc:mysql://localhost:3306/mydb")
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
