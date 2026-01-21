package org.dbear.plugin.rockset;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

/**
 * Driver provider for Rockset real-time analytics database.
 * Rockset provides a JDBC driver for SQL access.
 */
@Extension
public class RocksetDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "rockset";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("rockset")
            .name("Rockset")
            .driverClass("com.rockset.jdbc.RocksetDriver")
            .defaultPort(443)
            .urlTemplate("jdbc:rockset://{host}")
            .sampleUrl("jdbc:rockset://api.rs2.usw2.rockset.com")
            .category("Cloud Analytics")
            .supportsSchemas(true)  // Workspaces act as schemas
            .supportsCatalogs(false)
            .fileExtensions()
            .build();
    }

    @Override
    public String buildJdbcUrl(java.util.Map<String, String> params) {
        String host = params.getOrDefault("host", "api.rs2.usw2.rockset.com");
        String apiKey = params.get("apiKey");
        
        StringBuilder url = new StringBuilder("jdbc:rockset://");
        url.append(host);
        
        if (apiKey != null && !apiKey.isEmpty()) {
            url.append("?apikey=").append(apiKey);
        }
        
        return url.toString();
    }
}
