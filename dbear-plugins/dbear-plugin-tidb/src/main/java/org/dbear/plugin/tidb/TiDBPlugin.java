package org.dbear.plugin.tidb;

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

/**
 * TiDB database plugin for DBear.
 * TiDB is a distributed SQL database compatible with MySQL protocol.
 * It provides horizontal scalability, strong consistency, and high availability.
 */
public class TiDBPlugin extends Plugin {
    
    public TiDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class TiDBDatabasePlugin implements DatabasePlugin {
        
        private final TiDBMetadataProvider metadataProvider = new TiDBMetadataProvider();
        private final TiDBDriverProvider driverProvider = new TiDBDriverProvider();
        
        @Override
        public String getId() {
            return "tidb";
        }
        
        @Override
        public String getName() {
            return "TiDB";
        }
        
        @Override
        public String getDescription() {
            return "TiDB distributed SQL database plugin. " +
                   "MySQL-compatible with TiDB-specific extensions for cluster management, " +
                   "region status, hot regions, and placement policies.";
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
                "tidb",
                "tidb-serverless",
                "tidb-dedicated"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(TiDBQueries.CHECK_TIDB)) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    if (version.contains("serverless")) {
                        return "tidb-serverless";
                    }
                    // Check for TiDB Cloud dedicated tier
                    try (ResultSet clusterRs = stmt.executeQuery(
                            "SELECT * FROM information_schema.CLUSTER_INFO LIMIT 1")) {
                        if (clusterRs.next()) {
                            return "tidb-dedicated";
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "tidb";
        }
        
        @Override
        public int getPriority() {
            return 20;  // Higher than MySQL to be checked first
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            // TiDB uses MySQL protocol, typically on port 4000
            return jdbcUrl.startsWith("jdbc:mysql:") && 
                   (jdbcUrl.contains(":4000") || jdbcUrl.toLowerCase().contains("tidb"));
        }
    }
}
