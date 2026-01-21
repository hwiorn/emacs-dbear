package org.dbear.plugin.h2;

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

public class H2Plugin extends Plugin {
    
    public H2Plugin(PluginWrapper wrapper) {
        super(wrapper);
    }
    
    @Extension
    public static class H2DatabasePlugin implements DatabasePlugin {
        
        private final H2MetadataProvider metadataProvider = new H2MetadataProvider();
        private final H2DriverProvider driverProvider = new H2DriverProvider();
        
        @Override
        public String getId() {
            return "h2";
        }
        
        @Override
        public String getName() {
            return "H2 Database";
        }
        
        @Override
        public String getDescription() {
            return "H2 Database plugin with INFORMATION_SCHEMA support. " +
                   "Supports embedded, server, and in-memory modes.";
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
                "h2",
                "h2-embedded",
                "h2-server",
                "h2-memory"
            );
        }
        
        @Override
        public String detectServerType(Connection conn) {
            try {
                String url = conn.getMetaData().getURL();
                if (url != null) {
                    if (url.contains(":mem:")) {
                        return "h2-memory";
                    } else if (url.contains(":tcp:") || url.contains(":ssl:")) {
                        return "h2-server";
                    }
                }
            } catch (Exception ignored) {
            }
            
            return "h2-embedded";
        }
        
        @Override
        public int getPriority() {
            return 10;
        }
        
        @Override
        public boolean acceptsUrl(String jdbcUrl) {
            if (jdbcUrl == null) return false;
            return jdbcUrl.startsWith("jdbc:h2:");
        }
    }
}
