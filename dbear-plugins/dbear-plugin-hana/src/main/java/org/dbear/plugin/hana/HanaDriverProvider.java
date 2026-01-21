package org.dbear.plugin.hana;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class HanaDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "hana";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("hana")
            .name("Hana")
            .driverClass("com.sap.db.jdbc.Driver")
            .defaultPort(30015)
            .urlTemplate("jdbc:sap://{host}:{port}/?databaseName={database}")
            .sampleUrl("jdbc:sap://localhost:30015/?databaseName=mydb")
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
