package org.dbear.plugin.influxdb;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class InfluxdbDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "influxdb";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("influxdb")
            .name("Influxdb")
            .driverClass("com.influxdb.jdbc.InfluxDriver")
            .defaultPort(8086)
            .urlTemplate("jdbc:influxdb://{host}:{port}/{database}")
            .sampleUrl("jdbc:influxdb://localhost:8086/mydb")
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
