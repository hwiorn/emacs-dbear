package org.dbear.plugin.fauna;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class FaunaDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "fauna";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("fauna")
            .name("Fauna")
            .driverClass("com.fauna.jdbc.FaunaDriver")
            .defaultPort(443)
            .urlTemplate("jdbc:fauna://{host}/{database}")
            .sampleUrl("jdbc:fauna://db.fauna.com/mydb")
            .category("Serverless")
            .supportsSchemas(true)
            .supportsCatalogs(false)
            .fileExtensions()
            .build();
    }

    @Override
    public String buildJdbcUrl(java.util.Map<String, String> params) {
        String host = params.getOrDefault("host", "db.fauna.com");
        String database = params.getOrDefault("database", "");
        String secret = params.get("secret");
        
        StringBuilder url = new StringBuilder("jdbc:fauna://");
        url.append(host);
        
        if (!database.isEmpty()) {
            url.append("/").append(database);
        }
        
        if (secret != null && !secret.isEmpty()) {
            url.append("?secret=").append(secret);
        }
        
        return url.toString();
    }
}
