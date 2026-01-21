package org.dbear.plugin.informix;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class InformixDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "informix";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("informix")
            .name("Informix")
            .driverClass("com.informix.jdbc.IfxDriver")
            .defaultPort(9088)
            .urlTemplate("jdbc:informix-sqli://{host}:{port}/{database}")
            .sampleUrl("jdbc:informix-sqli://localhost:9088/mydb")
            .category("Enterprise")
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
