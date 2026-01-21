package org.dbear.plugin.oceanbase;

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

public class OceanBasePlugin extends Plugin {
    
    public OceanBasePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class OceanBaseDatabasePlugin implements DatabasePlugin {
        
        private final OceanBaseMetadataProvider metadataProvider = new OceanBaseMetadataProvider();
        private final OceanBaseDriverProvider driverProvider = new OceanBaseDriverProvider();
        
        @Override
        public String getId() {
            return "oceanbase";
        }
        
        @Override
        public String getName() {
            return "OceanBase";
        }
        
        @Override
        public String getDescription() {
            return "OceanBase distributed database plugin. " +
                   "Supports MySQL and Oracle compatibility modes, multi-tenant architecture, " +
                   "zones, servers, units, and resource pools.";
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
                "oceanbase-mysql",
                "oceanbase-oracle",
                "oceanbase-cloud"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(OceanBaseQueries.GET_COMPATIBILITY_MODE)) {
                if (rs.next()) {
                    String mode = rs.getString("Value");
                    if (mode != null && mode.toLowerCase().contains("oracle")) {
                        return "oceanbase-oracle";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "oceanbase-mysql";
        }
        
        @Override
        public int getPriority() {
            return 20;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:mysql:") && 
                   (jdbcUrl.contains(":2881") || jdbcUrl.toLowerCase().contains("oceanbase"));
        }
    }
}
