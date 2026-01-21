package org.dbear.plugin.mssql;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class MSSQLDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "mssql";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("mssql")
            .name("MSSQL")
            .driverClass("com.microsoft.sqlserver.jdbc.SQLServerDriver")
            .defaultPort(1433)
            .urlTemplate("jdbc:sqlserver://{host}:{port};databaseName={database}")
            .sampleUrl("jdbc:sqlserver://localhost:1433;databaseName=mydb")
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
