package org.dbear.plugin.redshift;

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

public class RedshiftPlugin extends Plugin {
    
    public RedshiftPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class RedshiftDatabasePlugin implements DatabasePlugin {
        
        private final RedshiftMetadataProvider metadataProvider = new RedshiftMetadataProvider();
        private final RedshiftDriverProvider driverProvider = new RedshiftDriverProvider();
        
        @Override
        public String getId() {
            return "redshift";
        }
        
        @Override
        public String getName() {
            return "Amazon Redshift";
        }
        
        @Override
        public String getDescription() {
            return "Amazon Redshift data warehouse plugin with pg_catalog and SVV_* system views support. " +
                   "PostgreSQL-compatible with Redshift-specific extensions for columnar storage and distribution.";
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
                "redshift",
                "redshift-serverless",
                "redshift-ra3"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(RedshiftQueries.GET_VERSION)) {
                if (rs.next()) {
                    String version = rs.getString(1);
                    if (version != null) {
                        if (version.contains("Serverless")) {
                            return "redshift-serverless";
                        } else if (version.contains("RA3")) {
                            return "redshift-ra3";
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "redshift";
        }
        
        @Override
        public int getPriority() {
            return 15;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:redshift:");
        }
    }
}
