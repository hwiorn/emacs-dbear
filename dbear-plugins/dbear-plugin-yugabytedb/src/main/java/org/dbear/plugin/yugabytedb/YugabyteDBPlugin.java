package org.dbear.plugin.yugabytedb;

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

public class YugabyteDBPlugin extends Plugin {
    
    public YugabyteDBPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class YugabyteDBDatabasePlugin implements DatabasePlugin {
        
        private final YugabyteDBMetadataProvider metadataProvider = new YugabyteDBMetadataProvider();
        private final YugabyteDBDriverProvider driverProvider = new YugabyteDBDriverProvider();
        
        @Override
        public String getId() {
            return "yugabytedb";
        }
        
        @Override
        public String getName() {
            return "YugabyteDB";
        }
        
        @Override
        public String getDescription() {
            return "YugabyteDB distributed SQL database plugin with yb_* system functions support. " +
                   "PostgreSQL-compatible with distributed ACID transactions.";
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
                "yugabytedb",
                "yugabytedb-managed",
                "yugabytedb-self-hosted"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(YugabyteDBQueries.GET_VERSION)) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    if (version.contains("yugabyte")) {
                        try (ResultSet clusterRs = stmt.executeQuery(
                                "SELECT cloud FROM yb_servers() LIMIT 1")) {
                            if (clusterRs.next()) {
                                String cloud = clusterRs.getString("cloud");
                                if (cloud != null && !cloud.isEmpty()) {
                                    return "yugabytedb-managed";
                                }
                            }
                        } catch (Exception ignored) {
                        }
                        return "yugabytedb-self-hosted";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "yugabytedb";
        }
        
        @Override
        public int getPriority() {
            return 20;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:yugabytedb:") ||
                   (jdbcUrl.startsWith("jdbc:postgresql:") && jdbcUrl.contains(":5433"));
        }
    }
}
