package org.dbear.plugin.snowflake;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class SnowflakeDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "snowflake";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("snowflake")
            .name("Snowflake")
            .driverClass("net.snowflake.client.jdbc.SnowflakeDriver")
            .defaultPort(443)
            .urlTemplate("jdbc:snowflake://{host}/?db={database}")
            .sampleUrl("jdbc:snowflake://localhost/?db=mydb")
            .category("Cloud")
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
