package org.dbear.plugin.altibase;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class AltibaseDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "altibase";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("altibase")
            .name("Altibase")
            .driverClass("Altibase.jdbc.driver.AltibaseDriver")
            .defaultPort(20300)
            .urlTemplate("jdbc:Altibase://{host}:{port}/{database}")
            .sampleUrl("jdbc:Altibase://localhost:20300/mydb")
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
