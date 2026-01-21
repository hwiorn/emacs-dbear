package org.dbear.plugin.materialize;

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

public class MaterializePlugin extends Plugin {
    
    public MaterializePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class MaterializeDatabasePlugin implements DatabasePlugin {
        
        private final MaterializeMetadataProvider metadataProvider = new MaterializeMetadataProvider();
        private final MaterializeDriverProvider driverProvider = new MaterializeDriverProvider();
        
        @Override
        public String getId() {
            return "materialize";
        }
        
        @Override
        public String getName() {
            return "Materialize";
        }
        
        @Override
        public String getDescription() {
            return "Materialize streaming database plugin. " +
                   "Supports sources, sinks, materialized views, clusters, and connections.";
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
                "materialize",
                "materialize-cloud"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(MaterializeQueries.CHECK_MATERIALIZE)) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    if (version.contains("cloud")) {
                        return "materialize-cloud";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "materialize";
        }
        
        @Override
        public int getPriority() {
            return 25;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:postgresql:") && 
                   (jdbcUrl.contains(":6875") || jdbcUrl.toLowerCase().contains("materialize"));
        }
    }
}
