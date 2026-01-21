package org.dbear.plugin.mysql;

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
 * MySQL/MariaDB database plugin for DBear.
 * Uses information_schema for metadata queries.
 * 
 * Supports:
 * - MySQL 5.7, 8.0, 8.x
 * - MariaDB 10.x, 11.x
 * - Percona Server
 * - Amazon Aurora MySQL
 * - TiDB (MySQL-compatible)
 * - SingleStore (MemSQL)
 * - PlanetScale
 * - Vitess
 */
public class MySQLPlugin extends Plugin {
    
    public MySQLPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class MySQLDatabasePlugin implements DatabasePlugin {
        
        private final MySQLMetadataProvider metadataProvider = new MySQLMetadataProvider();
        private final MySQLDriverProvider driverProvider = new MySQLDriverProvider();
        
        @Override
        public String getId() {
            return "mysql";
        }
        
        @Override
        public String getName() {
            return "MySQL";
        }
        
        @Override
        public String getDescription() {
            return "MySQL/MariaDB database plugin with information_schema metadata support. " +
                   "Also supports MySQL-compatible databases like TiDB, Aurora, SingleStore, etc.";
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
                "mysql",
                "mariadb",
                "percona",
                "aurora-mysql",
                "tidb",
                "singlestore",
                "planetscale",
                "vitess"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT VERSION(), @@version_comment")) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    String comment = rs.getString(2);
                    if (comment != null) {
                        comment = comment.toLowerCase();
                    } else {
                        comment = "";
                    }
                    
                    // Check version string
                    if (version.contains("mariadb")) return "mariadb";
                    if (version.contains("tidb")) return "tidb";
                    
                    // Check version comment
                    if (comment.contains("mariadb")) return "mariadb";
                    if (comment.contains("percona")) return "percona";
                    if (comment.contains("aurora")) return "aurora-mysql";
                    if (comment.contains("tidb")) return "tidb";
                    if (comment.contains("singlestore") || comment.contains("memsql")) return "singlestore";
                    if (comment.contains("planetscale")) return "planetscale";
                    if (comment.contains("vitess")) return "vitess";
                }
            } catch (Exception ignored) {
            }
            return "mysql";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:mysql:") ||
                   jdbcUrl.startsWith("jdbc:mariadb:") ||
                   jdbcUrl.startsWith("jdbc:tidb:") ||
                   jdbcUrl.startsWith("jdbc:singlestore:");
        }
    }
    
    /**
     * MariaDB-specific extension that uses the MariaDB JDBC driver.
     */
    @Extension
    public static class MariaDBDatabasePlugin implements DatabasePlugin {
        
        private final MySQLMetadataProvider metadataProvider = new MySQLMetadataProvider();
        private final MySQLDriverProvider driverProvider = new MySQLDriverProvider(true);
        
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
            return "MariaDB database plugin using the native MariaDB JDBC driver.";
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
            return List.of("mariadb");
        }
        
        @Override
        public String detectServerType(Connection conn) {
            return "mariadb";
        }
        
        @Override
        public int getPriority() {
            return 15; // Higher priority than generic MySQL for MariaDB URLs
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:mariadb:");
        }
    }
}
