package org.dbear.plugin.mariadb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class MariadbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "mariadb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("mariadb")
            .name("Mariadb")
            .driverClass("org.mariadb.jdbc.Driver")
            .defaultPort(3306)
            .urlTemplate("jdbc:mariadb://{host}:{port}/{database}")
            .sampleUrl("jdbc:mariadb://localhost:3306/mydb")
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
