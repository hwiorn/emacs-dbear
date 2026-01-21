package org.dbear.plugin.derby;

import org.dbear.plugin.DatabasePlugin;
import org.dbear.plugin.DriverProvider;
import org.dbear.plugin.MetadataProvider;
import org.pf4j.Extension;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

import java.sql.Connection;
import java.util.List;

public class DerbyPlugin extends Plugin {
    
    public DerbyPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class DerbyDatabasePlugin implements DatabasePlugin {
        
        private final DerbyMetadataProvider metadataProvider = new DerbyMetadataProvider();
        private final DerbyDriverProvider driverProvider = new DerbyDriverProvider();
        
        @Override
        public String getId() {
            return "derby";
        }
        
        @Override
        public String getName() {
            return "Apache Derby";
        }
        
        @Override
        public String getDescription() {
            return "Apache Derby plugin with SYS schema system tables support. " +
                   "Supports embedded and network server modes.";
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
                "derby",
                "derby-embedded",
                "derby-network"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try {
                String url = conn.getMetaData().getURL();
                if (url != null) {
                    if (url.contains("//")) {
                        return "derby-network";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "derby-embedded";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:derby:");
        }
    }
}
