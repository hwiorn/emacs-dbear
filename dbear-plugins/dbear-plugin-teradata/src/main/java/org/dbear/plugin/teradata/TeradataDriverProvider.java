package org.dbear.plugin.teradata;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class TeradataDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "teradata";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("teradata")
            .name("Teradata")
            .driverClass("com.teradata.jdbc.TeraDriver")
            .defaultPort(1025)
            .urlTemplate("jdbc:teradata://{host}/DATABASE={database}")
            .sampleUrl("jdbc:teradata://localhost/DATABASE=mydb")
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
