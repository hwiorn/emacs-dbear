package org.dbear.plugin.bigquery;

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

public class BigQueryPlugin extends Plugin {
    
    public BigQueryPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class BigQueryDatabasePlugin implements DatabasePlugin {
        
        private final BigQueryMetadataProvider metadataProvider = new BigQueryMetadataProvider();
        private final BigQueryDriverProvider driverProvider = new BigQueryDriverProvider();
        
        @Override
        public String getId() {
            return "bigquery";
        }
        
        @Override
        public String getName() {
            return "Google BigQuery";
        }
        
        @Override
        public String getDescription() {
            return "Google BigQuery serverless data warehouse plugin with INFORMATION_SCHEMA support. " +
                   "Supports BigQuery Standard SQL and legacy SQL.";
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
                "bigquery",
                "bigquery-standard",
                "bigquery-enterprise"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(BigQueryQueries.GET_VERSION)) {
                if (rs.next()) {
                    String version = rs.getString("version");
                    if (version != null && version.contains("enterprise")) {
                        return "bigquery-enterprise";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "bigquery";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:bigquery:");
        }
    }
}
