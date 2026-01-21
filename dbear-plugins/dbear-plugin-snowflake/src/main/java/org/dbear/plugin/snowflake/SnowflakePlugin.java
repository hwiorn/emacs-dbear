package org.dbear.plugin.snowflake;

import org.dbear.plugin.DatabasePlugin;
import org.dbear.plugin.DriverProvider;
import org.dbear.plugin.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

public class SnowflakePlugin extends Plugin {
    
    public SnowflakePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class SnowflakeDatabasePlugin implements DatabasePlugin {
        
        private final SnowflakeMetadataProvider metadataProvider = new SnowflakeMetadataProvider();
        private final SnowflakeDriverProvider driverProvider = new SnowflakeDriverProvider();
        
        @Override
        public String getId() {
            return "snowflake";
        }
        
        @Override
        public String getName() {
            return "Snowflake";
        }
        
        @Override
        public String getDescription() {
            return "Snowflake cloud data warehouse plugin with INFORMATION_SCHEMA and ACCOUNT_USAGE support. " +
                   "Supports Snowflake Standard, Enterprise, and Business Critical editions.";
        }
        
        @Override
        public DriverProvider getDriverProvider() {
            return driverProvider;
        }
        
        @Override
        public MetadataProvider getMetadataProvider() {
            return metadataProvider;
        }
        
        @Override
        public List<String> getSupportedServerTypes() {
            return List.of(
                "snowflake",
                "snowflake-standard",
                "snowflake-enterprise",
                "snowflake-business-critical"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(SnowflakeQueries.GET_ACCOUNT_INFO)) {
                if (rs.next()) {
                    String account = rs.getString(1);
                    String region = rs.getString(2);
                    String org = rs.getString(3);
                    
                    try (ResultSet editionRs = stmt.executeQuery(
                            "SHOW PARAMETERS LIKE 'EDITION' IN ACCOUNT")) {
                        if (editionRs.next()) {
                            String edition = editionRs.getString("value");
                            if (edition != null) {
                                edition = edition.toLowerCase();
                                if (edition.contains("business")) {
                                    return "snowflake-business-critical";
                                } else if (edition.contains("enterprise")) {
                                    return "snowflake-enterprise";
                                } else if (edition.contains("standard")) {
                                    return "snowflake-standard";
                                }
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "snowflake";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:snowflake:");
        }
    }
}
