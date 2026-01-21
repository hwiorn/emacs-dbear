package org.dbear.plugin.aerospike;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class AerospikeDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "aerospike";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("aerospike")
            .name("Aerospike")
            .driverClass("com.aerospike.jdbc.AerospikeDriver")
            .defaultPort(3000)
            .urlTemplate("jdbc:aerospike://{host}:{port}/{database}")
            .sampleUrl("jdbc:aerospike://localhost:3000/mydb")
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
