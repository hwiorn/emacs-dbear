package org.dbear.plugin.generic;

import org.dbear.plugin.DatabasePlugin;
import org.dbear.plugin.DriverProvider;
import org.dbear.plugin.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.List;

public class GenericPlugin extends Plugin {
    
    public GenericPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class GenericDatabasePlugin implements DatabasePlugin {
        
        private final GenericMetadataProvider metadataProvider = new GenericMetadataProvider();
        private final GenericDriverProvider driverProvider = new GenericDriverProvider();
        
        @Override
        public String getId() {
            return "generic";
        }
        
        @Override
        public String getName() {
            return "Generic JDBC";
        }
        
        @Override
        public String getDescription() {
            return "Generic JDBC plugin using standard DatabaseMetaData API. " +
                   "Provides basic metadata support for any JDBC-compliant database.";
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
            return List.of("generic", "jdbc");
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try {
                DatabaseMetaData meta = conn.getMetaData();
                String productName = meta.getDatabaseProductName().toLowerCase();
                
                if (productName.contains("postgresql")) return "postgresql";
                if (productName.contains("mysql")) return "mysql";
                if (productName.contains("mariadb")) return "mariadb";
                if (productName.contains("sqlite")) return "sqlite";
                if (productName.contains("oracle")) return "oracle";
                if (productName.contains("sql server")) return "mssql";
                if (productName.contains("db2")) return "db2";
                if (productName.contains("h2")) return "h2";
                if (productName.contains("hsql")) return "hsqldb";
                if (productName.contains("derby")) return "derby";
                if (productName.contains("duckdb")) return "duckdb";
                
                return "generic";
            } catch (Exception e) {
                return "generic";
            }
        }
        
        @Override
        public int getPriority() {
            return -100;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            return jdbcUrl != null && jdbcUrl.startsWith("jdbc:");
        }
    }
}
