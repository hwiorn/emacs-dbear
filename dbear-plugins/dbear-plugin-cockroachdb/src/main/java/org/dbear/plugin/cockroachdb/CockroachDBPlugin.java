package org.dbear.plugin.cockroachdb;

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

public class CockroachDBPlugin extends Plugin {
    
    public CockroachDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class CockroachDBDatabasePlugin implements DatabasePlugin {
        
        private final CockroachDBMetadataProvider metadataProvider = new CockroachDBMetadataProvider();
        private final CockroachDBDriverProvider driverProvider = new CockroachDBDriverProvider();
        
        @Override
        public String getId() {
            return "cockroachdb";
        }
        
        @Override
        public String getName() {
            return "CockroachDB";
        }
        
        @Override
        public String getDescription() {
            return "CockroachDB distributed SQL database plugin with crdb_internal support. " +
                   "PostgreSQL wire-compatible with distributed transaction capabilities.";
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
                "cockroachdb",
                "cockroachdb-serverless",
                "cockroachdb-dedicated",
                "cockroachdb-self-hosted"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(CockroachDBQueries.GET_VERSION)) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    if (version.contains("cockroach")) {
                        if (version.contains("serverless")) {
                            return "cockroachdb-serverless";
                        } else if (version.contains("dedicated")) {
                            return "cockroachdb-dedicated";
                        }
                        return "cockroachdb-self-hosted";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "cockroachdb";
        }
        
        @Override
        public int getPriority() {
            return 20;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.contains(":26257") || 
                   jdbcUrl.contains("cockroachdb") ||
                   jdbcUrl.contains("cockroachlabs");
        }
    }
}
