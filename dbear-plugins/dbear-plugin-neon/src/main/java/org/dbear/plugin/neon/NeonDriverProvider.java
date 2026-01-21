package org.dbear.plugin.neon;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class NeonDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "neon";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("neon")
            .name("Neon")
            .driverClass("org.postgresql.Driver")
            .defaultPort(5432)
            .urlTemplate("jdbc:postgresql://{host}:{port}/{database}?sslmode=require")
            .sampleUrl("jdbc:postgresql://ep-cool-name-123456.us-east-2.aws.neon.tech/neondb?sslmode=require")
            .category("Serverless")
            .supportsSchemas(true)
            .supportsCatalogs(true)
            .fileExtensions()
            .build();
    }

    @Override
    public String buildJdbcUrl(java.util.Map<String, String> params) {
        String host = params.getOrDefault("host", "");
        String port = params.getOrDefault("port", "5432");
        String database = params.getOrDefault("database", "neondb");
        
        StringBuilder url = new StringBuilder("jdbc:postgresql://");
        url.append(host).append(":").append(port);
        url.append("/").append(database);
        url.append("?sslmode=require");
        
        return url.toString();
    }
}
