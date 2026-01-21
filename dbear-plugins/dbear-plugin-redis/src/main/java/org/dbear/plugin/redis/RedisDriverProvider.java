package org.dbear.plugin.redis;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class RedisDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "redis";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("redis")
            .name("Redis")
            .driverClass("com.redis.jdbc.Driver")
            .defaultPort(6379)
            .urlTemplate("jdbc:redis://{host}:{port}")
            .sampleUrl("jdbc:redis://localhost:6379")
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
