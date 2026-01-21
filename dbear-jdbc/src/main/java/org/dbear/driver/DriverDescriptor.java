package org.dbear.driver;

import java.util.List;

public record DriverDescriptor(
    String id,
    String name,
    String className,
    String urlTemplate,
    int defaultPort,
    List<String> mavenArtifacts,
    String version,
    boolean isLoaded
) {
    public DriverDescriptor withLoaded(boolean loaded, String detectedVersion) {
        return new DriverDescriptor(
            id, name, className, urlTemplate, defaultPort, 
            mavenArtifacts, detectedVersion != null ? detectedVersion : version, loaded
        );
    }
    
    public static DriverDescriptor create(String id, String name, String className, 
                                          String urlTemplate, int defaultPort,
                                          List<String> mavenArtifacts) {
        return new DriverDescriptor(id, name, className, urlTemplate, defaultPort, 
                                   mavenArtifacts, "unknown", false);
    }
}
