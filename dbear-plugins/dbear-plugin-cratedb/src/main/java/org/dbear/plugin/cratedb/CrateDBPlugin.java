package org.dbear.plugin.cratedb;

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

public class CrateDBPlugin extends Plugin {
    
    public CrateDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class CrateDBDatabasePlugin implements DatabasePlugin {
        
        private final CrateDBMetadataProvider metadataProvider = new CrateDBMetadataProvider();
        private final CrateDBDriverProvider driverProvider = new CrateDBDriverProvider();
        
        @Override
        public String getId() {
            return "cratedb";
        }
        
        @Override
        public String getName() {
            return "CrateDB";
        }
        
        @Override
        public String getDescription() {
            return "CrateDB distributed SQL database plugin. " +
                   "Supports sharding, replication, cluster management, and real-time analytics.";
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
                "cratedb",
                "cratedb-cloud"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(CrateDBQueries.CHECK_CRATEDB)) {
                if (rs.next()) {
                    return "cratedb";
                }
            } catch (Exception ignored) {
            }
            
            return "cratedb";
        }
        
        @Override
        public int getPriority() {
            return 25;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:postgresql:") && 
                   jdbcUrl.toLowerCase().contains("crate");
        }
    }
}
