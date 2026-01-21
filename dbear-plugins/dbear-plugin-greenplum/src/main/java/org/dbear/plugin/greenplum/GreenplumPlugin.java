package org.dbear.plugin.greenplum;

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

public class GreenplumPlugin extends Plugin {
    
    public GreenplumPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class GreenplumDatabasePlugin implements DatabasePlugin {
        
        private final GreenplumMetadataProvider metadataProvider = new GreenplumMetadataProvider();
        private final GreenplumDriverProvider driverProvider = new GreenplumDriverProvider();
        
        @Override
        public String getId() {
            return "greenplum";
        }
        
        @Override
        public String getName() {
            return "Greenplum";
        }
        
        @Override
        public String getDescription() {
            return "Greenplum MPP database plugin with gp_* system views support. " +
                   "PostgreSQL-based massively parallel processing data warehouse.";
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
            return List.of("greenplum", "greenplum-cloud");
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(GreenplumQueries.GET_VERSION)) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    if (version.contains("greenplum")) {
                        return "greenplum";
                    }
                }
            } catch (Exception ignored) {
            }
            return "greenplum";
        }
        
        @Override
        public int getPriority() {
            return 25;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            return false;
        }
    }
}
