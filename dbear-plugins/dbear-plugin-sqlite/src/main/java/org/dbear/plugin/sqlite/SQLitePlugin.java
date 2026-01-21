package org.dbear.plugin.sqlite;

import org.dbear.plugin.DatabasePlugin;
import org.dbear.plugin.DriverProvider;
import org.dbear.plugin.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.sql.Connection;
import java.util.List;

public class SQLitePlugin extends Plugin {
    
    public SQLitePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class SQLiteDatabasePlugin implements DatabasePlugin {
        
        private final SQLiteMetadataProvider metadataProvider = new SQLiteMetadataProvider();
        private final SQLiteDriverProvider driverProvider = new SQLiteDriverProvider();
        
        @Override
        public String getId() {
            return "sqlite";
        }
        
        @Override
        public String getName() {
            return "SQLite";
        }
        
        @Override
        public String getDescription() {
            return "SQLite embedded database plugin with sqlite_master metadata support";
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
            return List.of("sqlite", "sqlite3");
        }
        
        @Override
        public String detectServerType(Connection conn) {
            return "sqlite";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            return jdbcUrl != null && jdbcUrl.startsWith("jdbc:sqlite:");
        }
    }
}
