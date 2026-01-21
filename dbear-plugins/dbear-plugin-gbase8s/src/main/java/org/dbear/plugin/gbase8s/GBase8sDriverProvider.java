package org.dbear.plugin.gbase8s;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class GBase8sDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "gbase8s";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("gbase8s")
            .name("GBase8s")
            .driverClass("com.gbasedbt.jdbc.Driver")
            .defaultPort(9088)
            .urlTemplate("jdbc:gbasedbt-sqli://{host}:{port}/{database}")
            .sampleUrl("jdbc:gbasedbt-sqli://localhost:9088/mydb")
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
