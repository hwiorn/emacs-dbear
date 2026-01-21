package org.dbear.plugin.risingwave;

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

public class RisingWavePlugin extends Plugin {
    
    public RisingWavePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class RisingWaveDatabasePlugin implements DatabasePlugin {
        
        private final RisingWaveMetadataProvider metadataProvider = new RisingWaveMetadataProvider();
        private final RisingWaveDriverProvider driverProvider = new RisingWaveDriverProvider();
        
        @Override
        public String getId() {
            return "risingwave";
        }
        
        @Override
        public String getName() {
            return "RisingWave";
        }
        
        @Override
        public String getDescription() {
            return "RisingWave streaming database plugin. " +
                   "Supports sources, sinks, materialized views, streaming jobs, and worker nodes.";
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
                "risingwave",
                "risingwave-cloud"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(RisingWaveQueries.CHECK_RISINGWAVE)) {
                if (rs.next()) {
                    return "risingwave";
                }
            } catch (Exception ignored) {
            }
            
            return "risingwave";
        }
        
        @Override
        public int getPriority() {
            return 25;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:postgresql:") && 
                   (jdbcUrl.contains(":4566") || jdbcUrl.toLowerCase().contains("risingwave"));
        }
    }
}
