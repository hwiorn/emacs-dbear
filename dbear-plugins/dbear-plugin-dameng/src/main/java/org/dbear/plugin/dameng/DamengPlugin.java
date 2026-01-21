package org.dbear.plugin.dameng;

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

public class DamengPlugin extends Plugin {
    
    public DamengPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class DamengDatabasePlugin implements DatabasePlugin {
        
        private final DamengMetadataProvider metadataProvider = new DamengMetadataProvider();
        private final DamengDriverProvider driverProvider = new DamengDriverProvider();
        
        @Override
        public String getId() {
            return "dameng";
        }
        
        @Override
        public String getName() {
            return "Dameng (DM8)";
        }
        
        @Override
        public String getDescription() {
            return "Dameng (DM8) Chinese enterprise database plugin. " +
                   "Oracle-compatible with DBA_*/ALL_*/USER_* system views.";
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
                "dameng",
                "dameng-dsc",
                "dameng-dw"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(DamengQueries.CHECK_DAMENG)) {
                if (rs.next()) {
                    String banner = rs.getString(1).toUpperCase();
                    if (banner.contains("DSC")) {
                        return "dameng-dsc";
                    }
                    if (banner.contains("DW")) {
                        return "dameng-dw";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "dameng";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.toLowerCase().startsWith("jdbc:dm:");
        }
    }
}
