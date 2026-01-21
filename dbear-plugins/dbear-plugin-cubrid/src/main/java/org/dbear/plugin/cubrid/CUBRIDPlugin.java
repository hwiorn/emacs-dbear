package org.dbear.plugin.cubrid;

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

public class CUBRIDPlugin extends Plugin {
    
    public CUBRIDPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class CUBRIDDatabasePlugin implements DatabasePlugin {
        
        private final CUBRIDMetadataProvider metadataProvider = new CUBRIDMetadataProvider();
        private final CUBRIDDriverProvider driverProvider = new CUBRIDDriverProvider();
        
        @Override
        public String getId() {
            return "cubrid";
        }
        
        @Override
        public String getName() {
            return "CUBRID";
        }
        
        @Override
        public String getDescription() {
            return "CUBRID open-source database plugin. " +
                   "Supports stored procedures, triggers, serials, partitions, and synonyms.";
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
                "cubrid",
                "cubrid-ha"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM db_ha_apply_info")) {
                if (rs.next() && rs.getInt(1) > 0) {
                    return "cubrid-ha";
                }
            } catch (Exception ignored) {
            }
            
            return "cubrid";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.toLowerCase().startsWith("jdbc:cubrid:");
        }
    }
}
