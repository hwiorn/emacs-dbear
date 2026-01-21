package org.dbear.plugin.planetscale;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class PlanetScaleDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "planetscale";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("planetscale")
            .name("PlanetScale")
            .driverClass("com.mysql.cj.jdbc.Driver")
            .defaultPort(3306)
            .urlTemplate("jdbc:mysql://{host}:{port}/{database}?sslMode=VERIFY_IDENTITY")
            .sampleUrl("jdbc:mysql://aws.connect.psdb.cloud/mydb?sslMode=VERIFY_IDENTITY")
            .category("Serverless")
            .supportsSchemas(true)
            .supportsCatalogs(true)
            .fileExtensions()
            .build();
    }

    @Override
    public String buildJdbcUrl(java.util.Map<String, String> params) {
        String host = params.getOrDefault("host", "aws.connect.psdb.cloud");
        String port = params.getOrDefault("port", "3306");
        String database = params.getOrDefault("database", "");
        
        StringBuilder url = new StringBuilder("jdbc:mysql://");
        url.append(host).append(":").append(port);
        
        if (!database.isEmpty()) {
            url.append("/").append(database);
        }
        
        url.append("?sslMode=VERIFY_IDENTITY");
        url.append("&autoReconnect=true");
        
        return url.toString();
    }
}
