package org.dbear.plugin.denodo;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DenodoDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "denodo";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("denodo")
            .name("Denodo")
            .driverClass("com.denodo.vdp.jdbc.Driver")
            .defaultPort(9999)
            .urlTemplate("jdbc:vdb://{host}:{port}/{database}")
            .sampleUrl("jdbc:vdb://localhost:9999/mydb")
            .category("Virtualization")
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
