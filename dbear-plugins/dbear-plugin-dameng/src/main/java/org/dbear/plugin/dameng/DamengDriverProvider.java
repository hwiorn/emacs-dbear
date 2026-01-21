package org.dbear.plugin.dameng;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DamengDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "dameng";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("dameng")
            .name("Dameng")
            .driverClass("dm.jdbc.driver.DmDriver")
            .defaultPort(5236)
            .urlTemplate("jdbc:dm://{host}:{port}/{database}")
            .sampleUrl("jdbc:dm://localhost:5236/mydb")
            .category("RDBMS")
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
