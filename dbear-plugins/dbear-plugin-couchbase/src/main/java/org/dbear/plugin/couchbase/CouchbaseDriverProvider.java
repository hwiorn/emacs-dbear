package org.dbear.plugin.couchbase;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class CouchbaseDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "couchbase";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("couchbase")
            .name("Couchbase")
            .driverClass("com.couchbase.jdbc.CBDriver")
            .defaultPort(8093)
            .urlTemplate("jdbc:couchbase://{host}:{port}")
            .sampleUrl("jdbc:couchbase://localhost:8093")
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
