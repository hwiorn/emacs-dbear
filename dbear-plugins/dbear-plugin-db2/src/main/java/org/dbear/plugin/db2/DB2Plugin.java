package org.dbear.plugin.db2;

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

public class DB2Plugin extends Plugin {
    
    public DB2Plugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class DB2DatabasePlugin implements DatabasePlugin {
        
        private final DB2MetadataProvider metadataProvider = new DB2MetadataProvider();
        private final DB2DriverProvider driverProvider = new DB2DriverProvider();
        
        @Override
        public String getId() {
            return "db2";
        }
        
        @Override
        public String getName() {
            return "IBM DB2";
        }
        
        @Override
        public String getDescription() {
            return "IBM DB2 plugin with SYSCAT.* metadata views support. " +
                   "Supports DB2 LUW 10.5+, 11.x, and Db2 on Cloud.";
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
                "db2-luw",
                "db2-cloud",
                "db2-warehouse"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement()) {
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT SERVICE_LEVEL FROM SYSIBMADM.ENV_INST_INFO")) {
                    if (rs.next()) {
                        String serviceLevel = rs.getString(1);
                        if (serviceLevel != null) {
                            String lower = serviceLevel.toLowerCase();
                            if (lower.contains("cloud") || lower.contains("dashdb")) {
                                return "db2-cloud";
                            }
                            if (lower.contains("warehouse")) {
                                return "db2-warehouse";
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "db2-luw";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:db2:") ||
                   jdbcUrl.startsWith("jdbc:db2j:") ||
                   jdbcUrl.startsWith("jdbc:ibmdb:");
        }
    }
}
