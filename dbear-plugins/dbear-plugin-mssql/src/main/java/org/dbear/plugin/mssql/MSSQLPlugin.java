package org.dbear.plugin.mssql;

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

public class MSSQLPlugin extends Plugin {
    
    public MSSQLPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class MSSQLDatabasePlugin implements DatabasePlugin {
        
        private final MSSQLMetadataProvider metadataProvider = new MSSQLMetadataProvider();
        private final MSSQLDriverProvider driverProvider = new MSSQLDriverProvider();
        
        @Override
        public String getId() {
            return "mssql";
        }
        
        @Override
        public String getName() {
            return "Microsoft SQL Server";
        }
        
        @Override
        public String getDescription() {
            return "Microsoft SQL Server plugin with sys.* and INFORMATION_SCHEMA metadata support. " +
                   "Supports SQL Server 2012-2022, Azure SQL Database, Azure SQL Managed Instance, and Azure Synapse.";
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
                "mssql",
                "azure-sql",
                "azure-sql-mi",
                "azure-synapse",
                "sql-server-express"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(
                     "SELECT SERVERPROPERTY('EngineEdition') AS engine, " +
                     "SERVERPROPERTY('Edition') AS edition")) {
                if (rs.next()) {
                    int engineEdition = rs.getInt("engine");
                    String edition = rs.getString("edition");
                    
                    if (edition != null) {
                        String editionLower = edition.toLowerCase();
                        if (editionLower.contains("azure")) {
                            if (engineEdition == 5) return "azure-sql";
                            if (engineEdition == 8) return "azure-sql-mi";
                            if (engineEdition == 6) return "azure-synapse";
                        }
                        if (editionLower.contains("express")) return "sql-server-express";
                    }
                    
                    if (engineEdition == 5) return "azure-sql";
                    if (engineEdition == 6) return "azure-synapse";
                    if (engineEdition == 8) return "azure-sql-mi";
                }
            } catch (Exception ignored) {
            }
            
            return "mssql";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:sqlserver:") ||
                   jdbcUrl.startsWith("jdbc:microsoft:sqlserver:");
        }
    }
}
