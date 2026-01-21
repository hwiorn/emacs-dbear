package org.dbear.plugin.gaussdb;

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

public class GaussDBPlugin extends Plugin {
    
    public GaussDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class GaussDBDatabasePlugin implements DatabasePlugin {
        
        private final GaussDBMetadataProvider metadataProvider = new GaussDBMetadataProvider();
        private final GaussDBDriverProvider driverProvider = new GaussDBDriverProvider();
        
        @Override
        public String getId() {
            return "gaussdb";
        }
        
        @Override
        public String getName() {
            return "GaussDB";
        }
        
        @Override
        public String getDescription() {
            return "Huawei GaussDB PostgreSQL-compatible database plugin. " +
                   "Supports openGauss and GaussDB for distributed deployments.";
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
                "gaussdb",
                "opengauss",
                "gaussdb-distributed"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(GaussDBQueries.GET_VERSION)) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    if (version.contains("opengauss")) {
                        return "opengauss";
                    }
                    if (version.contains("distributed")) {
                        return "gaussdb-distributed";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "gaussdb";
        }
        
        @Override
        public int getPriority() {
            return 20;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:postgresql:") && 
                   (jdbcUrl.toLowerCase().contains("gaussdb") || 
                    jdbcUrl.toLowerCase().contains("opengauss"));
        }
    }
}
