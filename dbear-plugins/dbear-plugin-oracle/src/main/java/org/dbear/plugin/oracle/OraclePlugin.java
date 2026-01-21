package org.dbear.plugin.oracle;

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

public class OraclePlugin extends Plugin {
    
    public OraclePlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class OracleDatabasePlugin implements DatabasePlugin {
        
        private final OracleMetadataProvider metadataProvider = new OracleMetadataProvider();
        private final OracleDriverProvider driverProvider = new OracleDriverProvider();
        
        @Override
        public String getId() {
            return "oracle";
        }
        
        @Override
        public String getName() {
            return "Oracle Database";
        }
        
        @Override
        public String getDescription() {
            return "Oracle Database plugin with ALL_*/DBA_*/USER_* metadata views support. " +
                   "Supports Oracle 11g, 12c, 18c, 19c, 21c, 23c and compatible databases.";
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
                "oracle",
                "oracle-xe",
                "oracle-rac",
                "oracle-exadata",
                "oracle-autonomous"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement()) {
                try (ResultSet rs = stmt.executeQuery(OracleQueries.GET_VERSION_SIMPLE)) {
                    if (rs.next()) {
                        String banner = rs.getString(1).toLowerCase();
                        
                        if (banner.contains("express edition") || banner.contains("xe")) {
                            return "oracle-xe";
                        }
                        if (banner.contains("real application clusters") || banner.contains("rac")) {
                            return "oracle-rac";
                        }
                        if (banner.contains("exadata")) {
                            return "oracle-exadata";
                        }
                        if (banner.contains("autonomous")) {
                            return "oracle-autonomous";
                        }
                    }
                }
                
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT VALUE FROM V$PARAMETER WHERE NAME = 'cluster_database'")) {
                    if (rs.next() && "TRUE".equalsIgnoreCase(rs.getString(1))) {
                        return "oracle-rac";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "oracle";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:oracle:");
        }
    }
}
