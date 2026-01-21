package org.dbear.plugin;

import org.pf4j.ExtensionPoint;
import java.sql.Connection;
import java.util.List;

/**
 * Main extension point for database plugins.
 * 
 * Each database plugin must implement this interface to provide:
 * - Plugin identification
 * - Driver management
 * - Metadata access
 * - Server type detection
 */
public interface DatabasePlugin extends ExtensionPoint {
    
    /**
     * Get the unique identifier for this plugin.
     * Example: "postgresql", "mysql", "sqlite"
     */
    String getId();
    
    /**
     * Get the display name for this plugin.
     * Example: "PostgreSQL", "MySQL", "SQLite"
     */
    String getName();
    
    /**
     * Get a description of this plugin.
     */
    default String getDescription() {
        return getName() + " database plugin for DBear";
    }
    
    /**
     * Get the driver provider for this plugin.
     */
    DriverProvider getDriverProvider();
    
    /**
     * Get the metadata provider for this plugin.
     */
    MetadataProvider getMetadataProvider();
    
    /**
     * Get the list of server types supported by this plugin.
     * For example, PostgreSQL plugin supports: postgresql, redshift, cockroachdb, etc.
     */
    List<String> getSupportedServerTypes();
    
    /**
     * Detect the server type from an active connection.
     * 
     * @param conn Active database connection
     * @return Server type identifier (e.g., "postgresql", "redshift")
     */
    String detectServerType(Connection conn);
    
    /**
     * Get the priority of this plugin (higher = preferred).
     * Used when multiple plugins can handle the same database.
     */
    default int getPriority() {
        return 0;
    }
    
    /**
     * Check if this plugin can handle the given JDBC URL.
     * 
     * @param jdbcUrl JDBC connection URL
     * @return true if this plugin can handle the URL
     */
    boolean acceptsUrl(String jdbcUrl);
}
