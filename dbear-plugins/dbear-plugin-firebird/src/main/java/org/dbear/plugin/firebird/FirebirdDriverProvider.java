package org.dbear.plugin.firebird;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class FirebirdDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "firebird";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("firebird")
            .name("Firebird")
            .driverClass("org.firebirdsql.jdbc.FBDriver")
            .defaultPort(3050)
            .urlTemplate("jdbc:firebirdsql://{host}:{port}/{database}")
            .sampleUrl("jdbc:firebirdsql://localhost:3050/mydb")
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
