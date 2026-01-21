package org.dbear.plugin.iotdb;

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

public class IoTDBPlugin extends Plugin {
    
    public IoTDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class IoTDBDatabasePlugin implements DatabasePlugin {
        
        private final IoTDBMetadataProvider metadataProvider = new IoTDBMetadataProvider();
        private final IoTDBDriverProvider driverProvider = new IoTDBDriverProvider();
        
        @Override
        public String getId() {
            return "iotdb";
        }
        
        @Override
        public String getName() {
            return "Apache IoTDB";
        }
        
        @Override
        public String getDescription() {
            return "Apache IoTDB time-series database plugin. " +
                   "Supports storage groups, devices, timeseries, schema templates, " +
                   "triggers, continuous queries, and cluster management.";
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
                "iotdb",
                "iotdb-cluster"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(IoTDBQueries.GET_CLUSTER_INFO)) {
                if (rs.next()) {
                    return "iotdb-cluster";
                }
            } catch (Exception ignored) {
            }
            
            return "iotdb";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.toLowerCase().startsWith("jdbc:iotdb:");
        }
    }
}
