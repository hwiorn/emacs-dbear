package org.dbear.plugin.postgresql;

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

public class PostgreSQLPlugin extends Plugin {
    
    public PostgreSQLPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class PostgreSQLDatabasePlugin implements DatabasePlugin {
        
        private final PostgreSQLMetadataProvider metadataProvider = new PostgreSQLMetadataProvider();
        private final PostgreSQLDriverProvider driverProvider = new PostgreSQLDriverProvider();
        
        @Override
        public String getId() {
            return "postgresql";
        }
        
        @Override
        public String getName() {
            return "PostgreSQL";
        }
        
        @Override
        public String getDescription() {
            return "PostgreSQL database plugin with pg_catalog metadata support. " +
                   "Also supports PostgreSQL-compatible databases like CockroachDB, YugabyteDB, etc.";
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
                "postgresql",
                "cockroachdb",
                "yugabytedb",
                "timescaledb",
                "greenplum",
                "redshift",
                "materialize",
                "cratedb",
                "risingwave"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT version()")) {
                if (rs.next()) {
                    String version = rs.getString(1).toLowerCase();
                    
                    if (version.contains("cockroachdb")) return "cockroachdb";
                    if (version.contains("yugabyte")) return "yugabytedb";
                    if (version.contains("redshift")) return "redshift";
                    if (version.contains("greenplum")) return "greenplum";
                    if (version.contains("materialize")) return "materialize";
                    if (version.contains("crate")) return "cratedb";
                    if (version.contains("risingwave")) return "risingwave";
                    
                    try (ResultSet extRs = stmt.executeQuery(
                            "SELECT 1 FROM pg_extension WHERE extname = 'timescaledb'")) {
                        if (extRs.next()) return "timescaledb";
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {
            }
            return "postgresql";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:postgresql:") ||
                   jdbcUrl.startsWith("jdbc:pgsql:") ||
                   jdbcUrl.startsWith("jdbc:redshift:");
        }
    }
}
