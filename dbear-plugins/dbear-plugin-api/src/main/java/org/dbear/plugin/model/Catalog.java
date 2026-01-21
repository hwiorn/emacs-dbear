package org.dbear.plugin.model;

import java.util.Map;
import java.util.HashMap;

public class Catalog {
    private final String name;
    private String description;
    private String characterSet;
    private String collation;
    private Map<String, Object> properties = new HashMap<>();
    
    public Catalog(String name) {
        this.name = name;
    }
    
    public String getName() { return name; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public String getCharacterSet() { return characterSet; }
    public void setCharacterSet(String characterSet) { this.characterSet = characterSet; }
    
    public String getCollation() { return collation; }
    public void setCollation(String collation) { this.collation = collation; }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "Catalog[" + name + "]";
    }
}
