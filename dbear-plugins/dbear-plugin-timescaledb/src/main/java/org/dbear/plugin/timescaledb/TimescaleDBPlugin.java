package org.dbear.plugin.timescaledb;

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

public class TimescaleDBPlugin extends Plugin {
    
    public TimescaleDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class TimescaleDBDatabasePlugin implements DatabasePlugin {
        
        private final TimescaleDBMetadataProvider metadataProvider = new TimescaleDBMetadataProvider();
        private final TimescaleDBDriverProvider driverProvider = new TimescaleDBDriverProvider();
        
        @Override
        public String getId() {
            return "timescaledb";
        }
        
        @Override
        public String getName() {
            return "TimescaleDB";
        }
        
        @Override
        public String getDescription() {
            return "TimescaleDB time-series database plugin with hypertable and continuous aggregate support. " +
                   "PostgreSQL extension for time-series data.";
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
            return List.of("timescaledb", "timescaledb-cloud");
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(TimescaleDBQueries.GET_VERSION)) {
                if (rs.next()) {
                    return "timescaledb";
                }
            } catch (Exception ignored) {
            }
            return "timescaledb";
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
