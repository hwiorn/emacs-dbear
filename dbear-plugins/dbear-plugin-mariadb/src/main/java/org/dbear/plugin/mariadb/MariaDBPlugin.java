package org.dbear.plugin.mariadb;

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

public class MariaDBPlugin extends Plugin {
    
    public MariaDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class MariaDBDatabasePlugin implements DatabasePlugin {
        
        private final MariaDBMetadataProvider metadataProvider = new MariaDBMetadataProvider();
        private final MariaDBDriverProvider driverProvider = new MariaDBDriverProvider();
        
        @Override
        public String getId() {
            return "mariadb";
        }
        
        @Override
        public String getName() {
            return "MariaDB";
        }
        
        @Override
        public String getDescription() {
            return "MariaDB plugin with information_schema support. " +
                   "Supports MariaDB-specific features like sequences, system versioning, and check constraints.";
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
                "mariadb",
                "mariadb-galera",
                "mariadb-columnstore",
                "skysql"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(MariaDBQueries.GET_VERSION)) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    if (version.contains("columnstore")) {
                        return "mariadb-columnstore";
                    }
                    
                    try (ResultSet clusterRs = stmt.executeQuery(
                            "SHOW STATUS LIKE 'wsrep_cluster_size'")) {
                        if (clusterRs.next()) {
                            int clusterSize = clusterRs.getInt("Value");
                            if (clusterSize > 0) {
                                return "mariadb-galera";
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "mariadb";
        }
        
        @Override
        public int getPriority() {
            return 15;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:mariadb:");
        }
    }
}
