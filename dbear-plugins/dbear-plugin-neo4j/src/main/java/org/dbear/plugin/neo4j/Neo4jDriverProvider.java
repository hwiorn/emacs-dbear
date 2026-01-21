package org.dbear.plugin.neo4j;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class Neo4jDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "neo4j";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("neo4j")
            .name("Neo4j")
            .driverClass("org.neo4j.jdbc.Driver")
            .defaultPort(7687)
            .urlTemplate("jdbc:neo4j://{host}:{port}")
            .sampleUrl("jdbc:neo4j://localhost:7687")
            .category("Graph")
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
