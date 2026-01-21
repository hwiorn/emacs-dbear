package org.dbear.plugin.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

public final class DriverInfo {
    private final String id;
    private final String name;
    private final String driverClass;
    private final int defaultPort;
    private final String urlTemplate;
    private final String sampleUrl;
    private final String category;
    private final String defaultDatabase;
    private final String defaultUser;
    private final boolean supportsSchemas;
    private final boolean supportsCatalogs;
    private final List<String> fileExtensions;
    private final List<MavenArtifact> mavenArtifacts;
    private final Map<String, String> defaultProperties;

    private DriverInfo(Builder builder) {
        this.id = builder.id;
        this.name = builder.name;
        this.driverClass = builder.driverClass;
        this.defaultPort = builder.defaultPort;
        this.urlTemplate = builder.urlTemplate;
        this.sampleUrl = builder.sampleUrl;
        this.category = builder.category;
        this.defaultDatabase = builder.defaultDatabase;
        this.defaultUser = builder.defaultUser;
        this.supportsSchemas = builder.supportsSchemas;
        this.supportsCatalogs = builder.supportsCatalogs;
        this.fileExtensions = Collections.unmodifiableList(new ArrayList<>(builder.fileExtensions));
        this.mavenArtifacts = Collections.unmodifiableList(new ArrayList<>(builder.mavenArtifacts));
        this.defaultProperties = Collections.unmodifiableMap(new HashMap<>(builder.defaultProperties));
    }

    public static Builder builder() {
        return new Builder();
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getDriverClass() { return driverClass; }
    public int getDefaultPort() { return defaultPort; }
    public String getUrlTemplate() { return urlTemplate; }
    public String getSampleUrl() { return sampleUrl; }
    public String getCategory() { return category; }
    public String getDefaultDatabase() { return defaultDatabase; }
    public String getDefaultUser() { return defaultUser; }
    public boolean supportsSchemas() { return supportsSchemas; }
    public boolean supportsCatalogs() { return supportsCatalogs; }
    public List<String> getFileExtensions() { return fileExtensions; }
    public List<MavenArtifact> getMavenArtifacts() { return mavenArtifacts; }
    public Map<String, String> getDefaultProperties() { return defaultProperties; }

    public static final class Builder {
        private String id;
        private String name;
        private String driverClass;
        private int defaultPort;
        private String urlTemplate;
        private String sampleUrl;
        private String category = "Database";
        private String defaultDatabase = "";
        private String defaultUser = "";
        private boolean supportsSchemas = true;
        private boolean supportsCatalogs = false;
        private List<String> fileExtensions = new ArrayList<>();
        private List<MavenArtifact> mavenArtifacts = new ArrayList<>();
        private Map<String, String> defaultProperties = new HashMap<>();

        public Builder id(String id) { this.id = id; return this; }
        public Builder name(String name) { this.name = name; return this; }
        public Builder driverClass(String driverClass) { this.driverClass = driverClass; return this; }
        public Builder defaultPort(int defaultPort) { this.defaultPort = defaultPort; return this; }
        public Builder urlTemplate(String urlTemplate) { this.urlTemplate = urlTemplate; return this; }
        public Builder sampleUrl(String sampleUrl) { this.sampleUrl = sampleUrl; return this; }
        public Builder category(String category) { this.category = category; return this; }
        public Builder defaultDatabase(String defaultDatabase) { this.defaultDatabase = defaultDatabase; return this; }
        public Builder defaultUser(String defaultUser) { this.defaultUser = defaultUser; return this; }
        public Builder supportsSchemas(boolean supportsSchemas) { this.supportsSchemas = supportsSchemas; return this; }
        public Builder supportsCatalogs(boolean supportsCatalogs) { this.supportsCatalogs = supportsCatalogs; return this; }
        
        public Builder fileExtensions(String... extensions) {
            this.fileExtensions = List.of(extensions);
            return this;
        }
        
        public Builder mavenArtifact(String groupId, String artifactId, String version) {
            this.mavenArtifacts.add(new MavenArtifact(groupId, artifactId, version));
            return this;
        }
        
        public Builder mavenArtifact(MavenArtifact artifact) {
            this.mavenArtifacts.add(artifact);
            return this;
        }
        
        public Builder property(String key, String value) {
            this.defaultProperties.put(key, value);
            return this;
        }

        public DriverInfo build() {
            if (id == null || id.isEmpty()) throw new IllegalStateException("id is required");
            if (name == null || name.isEmpty()) throw new IllegalStateException("name is required");
            if (driverClass == null || driverClass.isEmpty()) throw new IllegalStateException("driverClass is required");
            return new DriverInfo(this);
        }
    }
}
