package org.dbear.plugin.model;

import java.util.Map;
import java.util.HashMap;

public class View {
    
    public enum ViewType {
        VIEW,
        MATERIALIZED_VIEW,
        SYSTEM_VIEW
    }
    
    private final String name;
    private final String schemaName;
    private final String catalogName;
    private ViewType viewType = ViewType.VIEW;
    private String definition;
    private String description;
    private boolean updatable;
    private boolean insertable;
    private String checkOption;
    private Map<String, Object> properties = new HashMap<>();
    
    public View(String name, String schemaName, String catalogName) {
        this.name = name;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public ViewType getViewType() { return viewType; }
    public void setViewType(ViewType viewType) { this.viewType = viewType; }
    
    public String getDefinition() { return definition; }
    public void setDefinition(String definition) { this.definition = definition; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public boolean isUpdatable() { return updatable; }
    public void setUpdatable(boolean updatable) { this.updatable = updatable; }
    
    public boolean isInsertable() { return insertable; }
    public void setInsertable(boolean insertable) { this.insertable = insertable; }
    
    public String getCheckOption() { return checkOption; }
    public void setCheckOption(String checkOption) { this.checkOption = checkOption; }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "View[" + name + " " + viewType + "]";
    }
}
