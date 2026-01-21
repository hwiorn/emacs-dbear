package org.dbear.plugin.cassandra;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class CassandraDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "cassandra";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("cassandra")
            .name("Cassandra")
            .driverClass("com.simba.cassandra.jdbc42.Driver")
            .defaultPort(9042)
            .urlTemplate("jdbc:cassandra://{host}:{port}/{database}")
            .sampleUrl("jdbc:cassandra://localhost:9042/mydb")
            .category("NoSQL")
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
