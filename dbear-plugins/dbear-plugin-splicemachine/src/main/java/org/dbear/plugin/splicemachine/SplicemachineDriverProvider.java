package org.dbear.plugin.splicemachine;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class SplicemachineDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "splicemachine";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("splicemachine")
            .name("Splicemachine")
            .driverClass("com.splicemachine.db.jdbc.ClientDriver")
            .defaultPort(1527)
            .urlTemplate("jdbc:splice://{host}:{port}/{database}")
            .sampleUrl("jdbc:splice://localhost:1527/mydb")
            .category("HTAP")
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
