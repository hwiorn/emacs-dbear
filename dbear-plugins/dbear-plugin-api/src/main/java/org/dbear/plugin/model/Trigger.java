package org.dbear.plugin.model;

import java.util.Map;
import java.util.HashMap;

public class Trigger {
    
    public enum TriggerTiming { BEFORE, AFTER, INSTEAD_OF }
    public enum TriggerEvent { INSERT, UPDATE, DELETE, TRUNCATE }
    public enum TriggerLevel { ROW, STATEMENT }
    
    private final String name;
    private final String tableName;
    private final String schemaName;
    private final String catalogName;
    private TriggerTiming timing;
    private TriggerEvent event;
    private TriggerLevel level = TriggerLevel.ROW;
    private String functionName;
    private String whenCondition;
    private String source;
    private String description;
    private boolean enabled = true;
    private Map<String, Object> properties = new HashMap<>();
    
    public Trigger(String name, String tableName, String schemaName, String catalogName) {
        this.name = name;
        this.tableName = tableName;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getTableName() { return tableName; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public TriggerTiming getTiming() { return timing; }
    public void setTiming(TriggerTiming timing) { this.timing = timing; }
    
    public TriggerEvent getEvent() { return event; }
    public void setEvent(TriggerEvent event) { this.event = event; }
    
    public TriggerLevel getLevel() { return level; }
    public void setLevel(TriggerLevel level) { this.level = level; }
    
    public String getFunctionName() { return functionName; }
    public void setFunctionName(String functionName) { this.functionName = functionName; }
    
    public String getWhenCondition() { return whenCondition; }
    public void setWhenCondition(String whenCondition) { this.whenCondition = whenCondition; }
    
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "Trigger[" + name + " " + timing + " " + event + " on " + tableName + "]";
    }
}
