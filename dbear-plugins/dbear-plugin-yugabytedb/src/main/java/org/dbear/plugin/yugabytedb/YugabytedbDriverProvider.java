package org.dbear.plugin.yugabytedb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class YugabytedbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "yugabytedb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("yugabytedb")
            .name("Yugabytedb")
            .driverClass("com.yugabyte.Driver")
            .defaultPort(5433)
            .urlTemplate("jdbc:yugabytedb://{host}:{port}/{database}")
            .sampleUrl("jdbc:yugabytedb://localhost:5433/mydb")
            .category("NewSQL")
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
