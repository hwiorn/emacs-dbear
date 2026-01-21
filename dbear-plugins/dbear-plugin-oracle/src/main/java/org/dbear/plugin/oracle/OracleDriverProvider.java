package org.dbear.plugin.oracle;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class OracleDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "oracle";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("oracle")
            .name("Oracle")
            .driverClass("oracle.jdbc.OracleDriver")
            .defaultPort(1521)
            .urlTemplate("jdbc:oracle:thin:@{host}:{port}:{database}")
            .sampleUrl("jdbc:oracle:thin:@localhost:1521:mydb")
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
