package org.dbear.plugin.voltdb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class VoltdbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "voltdb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("voltdb")
            .name("Voltdb")
            .driverClass("org.voltdb.jdbc.Driver")
            .defaultPort(21212)
            .urlTemplate("jdbc:voltdb://{host}:{port}")
            .sampleUrl("jdbc:voltdb://localhost:21212")
            .category("InMemory")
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
