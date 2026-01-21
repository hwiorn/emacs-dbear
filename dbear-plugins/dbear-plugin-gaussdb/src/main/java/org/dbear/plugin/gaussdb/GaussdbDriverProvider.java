package org.dbear.plugin.gaussdb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class GaussdbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "gaussdb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("gaussdb")
            .name("Gaussdb")
            .driverClass("com.huawei.gaussdb.jdbc.Driver")
            .defaultPort(5432)
            .urlTemplate("jdbc:gaussdb://{host}:{port}/{database}")
            .sampleUrl("jdbc:gaussdb://localhost:5432/mydb")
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
