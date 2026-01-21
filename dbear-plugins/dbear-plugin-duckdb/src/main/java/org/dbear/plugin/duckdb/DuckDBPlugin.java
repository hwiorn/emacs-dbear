package org.dbear.plugin.duckdb;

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

public class DuckDBPlugin extends Plugin {
    
    public DuckDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class DuckDBDatabasePlugin implements DatabasePlugin {
        
        private final DuckDBMetadataProvider metadataProvider = new DuckDBMetadataProvider();
        private final DuckDBDriverProvider driverProvider = new DuckDBDriverProvider();
        
        @Override
        public String getId() {
            return "duckdb";
        }
        
        @Override
        public String getName() {
            return "DuckDB";
        }
        
        @Override
        public String getDescription() {
            return "DuckDB OLAP database plugin with duckdb_* metadata functions support. " +
                   "Supports in-memory, file-based, and MotherDuck cloud modes.";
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
                "duckdb",
                "duckdb-memory",
                "duckdb-file",
                "motherduck"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try {
                String url = conn.getMetaData().getURL();
                if (url != null) {
                    if (url.contains("md:") || url.contains("motherduck")) {
                        return "motherduck";
                    } else if (url.equals("jdbc:duckdb:") || url.contains(":memory:")) {
                        return "duckdb-memory";
                    } else if (url.contains(".duckdb") || url.contains(".db")) {
                        return "duckdb-file";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "duckdb";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:duckdb:");
        }
    }
}
