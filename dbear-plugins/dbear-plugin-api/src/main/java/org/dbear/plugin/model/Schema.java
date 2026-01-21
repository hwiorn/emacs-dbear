package org.dbear.plugin.model;

import java.util.Map;
import java.util.HashMap;

public class Schema {
    private final String name;
    private final String catalogName;
    private String description;
    private String owner;
    private boolean isSystem;
    private Map<String, Object> properties = new HashMap<>();
    
    public Schema(String name, String catalogName) {
        this.name = name;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getCatalogName() { return catalogName; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public String getOwner() { return owner; }
    public void setOwner(String owner) { this.owner = owner; }
    
    public boolean isSystem() { return isSystem; }
    public void setSystem(boolean system) { isSystem = system; }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "Schema[" + (catalogName != null ? catalogName + "." : "") + name + "]";
    }
}
