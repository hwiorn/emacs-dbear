package org.dbear.plugin;

import org.pf4j.ExtensionPoint;
import java.nio.file.Path;
import java.sql.Driver;
import java.util.List;
import java.util.Map;
import java.util.Collections;

public interface DriverProvider extends ExtensionPoint {
    
    String getDriverId();
    
    String getDriverClass();
    
    String getSampleUrl();
    
    int getDefaultPort();
    
    default String getDefaultDatabase() {
        return "";
    }
    
    default String getDefaultUser() {
        return "";
    }
    
    List<MavenArtifact> getMavenArtifacts();
    
    Driver loadDriver(Path driverPath) throws Exception;
    
    default Map<String, String> getDefaultProperties() {
        return Collections.emptyMap();
    }
    
    default boolean isDriverAvailable(Path driverPath) {
        if (driverPath == null) return false;
        for (MavenArtifact artifact : getMavenArtifacts()) {
            Path jarPath = driverPath.resolve(artifact.toFileName());
            if (!jarPath.toFile().exists()) {
                return false;
            }
        }
        return true;
    }
}
