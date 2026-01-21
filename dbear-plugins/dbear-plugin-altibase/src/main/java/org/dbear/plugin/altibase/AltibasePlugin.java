package org.dbear.plugin.altibase;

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

public class AltibasePlugin extends Plugin {
    
    public AltibasePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class AltibaseDatabasePlugin implements DatabasePlugin {
        
        private final AltibaseMetadataProvider metadataProvider = new AltibaseMetadataProvider();
        private final AltibaseDriverProvider driverProvider = new AltibaseDriverProvider();
        
        @Override
        public String getId() {
            return "altibase";
        }
        
        @Override
        public String getName() {
            return "Altibase";
        }
        
        @Override
        public String getDescription() {
            return "Altibase hybrid in-memory database plugin. " +
                   "Supports memory and disk tablespaces, replication, and high availability.";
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
                "altibase",
                "altibase-hdb"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(AltibaseQueries.CHECK_ALTIBASE)) {
                if (rs.next()) {
                    String version = rs.getString(1);
                    if (version != null && version.contains("HDB")) {
                        return "altibase-hdb";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "altibase";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.toLowerCase().startsWith("jdbc:altibase:");
        }
    }
}
