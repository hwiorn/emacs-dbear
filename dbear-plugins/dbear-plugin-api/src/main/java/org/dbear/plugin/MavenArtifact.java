package org.dbear.plugin;

import java.util.Objects;

public record MavenArtifact(
    String groupId,
    String artifactId,
    String version,
    String classifier
) {
    public MavenArtifact(String groupId, String artifactId, String version) {
        this(groupId, artifactId, version, null);
    }
    
    public static MavenArtifact parse(String coordinate) {
        String[] parts = coordinate.split(":");
        if (parts.length < 3) {
            throw new IllegalArgumentException("Invalid Maven coordinate: " + coordinate);
        }
        String classifier = parts.length > 3 ? parts[3] : null;
        return new MavenArtifact(parts[0], parts[1], parts[2], classifier);
    }
    
    public String toCoordinate() {
        if (classifier != null && !classifier.isEmpty()) {
            return String.format("%s:%s:%s:%s", groupId, artifactId, version, classifier);
        }
        return String.format("%s:%s:%s", groupId, artifactId, version);
    }
    
    public String toFileName() {
        if (classifier != null && !classifier.isEmpty()) {
            return String.format("%s-%s-%s.jar", artifactId, version, classifier);
        }
        return String.format("%s-%s.jar", artifactId, version);
    }
    
    public String toMavenPath() {
        String groupPath = groupId.replace('.', '/');
        return String.format("%s/%s/%s/%s", groupPath, artifactId, version, toFileName());
    }
    
    public String toMavenCentralUrl() {
        return "https://repo1.maven.org/maven2/" + toMavenPath();
    }
}
