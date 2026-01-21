package org.dbear.plugin.supabase;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class SupabaseDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "supabase";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("supabase")
            .name("Supabase")
            .driverClass("org.postgresql.Driver")
            .defaultPort(5432)
            .urlTemplate("jdbc:postgresql://{host}:{port}/{database}")
            .sampleUrl("jdbc:postgresql://db.xxxxxxxxxxxx.supabase.co:5432/postgres")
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
        String database = params.getOrDefault("database", "postgres");
        
        StringBuilder url = new StringBuilder("jdbc:postgresql://");
        url.append(host).append(":").append(port);
        url.append("/").append(database);
        
        return url.toString();
    }
}
