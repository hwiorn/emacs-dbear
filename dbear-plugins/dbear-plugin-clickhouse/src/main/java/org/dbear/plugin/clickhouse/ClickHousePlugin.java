package org.dbear.plugin.clickhouse;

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

public class ClickHousePlugin extends Plugin {
    
    public ClickHousePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class ClickHouseDatabasePlugin implements DatabasePlugin {
        
        private final ClickHouseMetadataProvider metadataProvider = new ClickHouseMetadataProvider();
        private final ClickHouseDriverProvider driverProvider = new ClickHouseDriverProvider();
        
        @Override
        public String getId() {
            return "clickhouse";
        }
        
        @Override
        public String getName() {
            return "ClickHouse";
        }
        
        @Override
        public String getDescription() {
            return "ClickHouse OLAP database plugin with system.* metadata tables support. " +
                   "Supports ClickHouse, ClickHouse Cloud, and Altinity Cloud.";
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
                "clickhouse",
                "clickhouse-cloud",
                "altinity-cloud"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT value FROM system.build_options WHERE name = 'OFFICIAL_BUILD'")) {
                if (rs.next()) {
                    String official = rs.getString(1);
                    if ("1".equals(official)) {
                        try (ResultSet cloudRs = stmt.executeQuery(
                                "SELECT 1 FROM system.clusters WHERE cluster = 'default' AND is_local = 0 LIMIT 1")) {
                            if (cloudRs.next()) {
                                return "clickhouse-cloud";
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "clickhouse";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:clickhouse:") ||
                   jdbcUrl.startsWith("jdbc:ch:");
        }
    }
}
