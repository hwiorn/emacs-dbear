package org.dbear.plugin.cubrid;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class CubridDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "cubrid";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("cubrid")
            .name("Cubrid")
            .driverClass("cubrid.jdbc.driver.CUBRIDDriver")
            .defaultPort(33000)
            .urlTemplate("jdbc:cubrid:{host}:{port}:{database}")
            .sampleUrl("jdbc:cubrid:localhost:33000:mydb")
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
