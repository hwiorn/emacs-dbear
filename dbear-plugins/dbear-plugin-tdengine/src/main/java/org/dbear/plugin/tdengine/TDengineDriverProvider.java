package org.dbear.plugin.tdengine;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class TDengineDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "tdengine";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("tdengine")
            .name("TDengine")
            .driverClass("com.taosdata.jdbc.TSDBDriver")
            .defaultPort(6030)
            .urlTemplate("jdbc:TAOS://{host}:{port}/{database}")
            .sampleUrl("jdbc:TAOS://localhost:6030/mydb")
            .category("TimeSeries")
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
