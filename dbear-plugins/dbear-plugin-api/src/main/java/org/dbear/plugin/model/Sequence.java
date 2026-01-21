package org.dbear.plugin.model;

import java.util.Map;
import java.util.HashMap;

public class Sequence {
    private final String name;
    private final String schemaName;
    private final String catalogName;
    private Long startValue;
    private Long minValue;
    private Long maxValue;
    private Long incrementBy;
    private Long currentValue;
    private Long cacheSize;
    private boolean cycle;
    private String dataType;
    private String description;
    private Map<String, Object> properties = new HashMap<>();
    
    public Sequence(String name, String schemaName, String catalogName) {
        this.name = name;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public Long getStartValue() { return startValue; }
    public void setStartValue(Long startValue) { this.startValue = startValue; }
    
    public Long getMinValue() { return minValue; }
    public void setMinValue(Long minValue) { this.minValue = minValue; }
    
    public Long getMaxValue() { return maxValue; }
    public void setMaxValue(Long maxValue) { this.maxValue = maxValue; }
    
    public Long getIncrementBy() { return incrementBy; }
    public void setIncrementBy(Long incrementBy) { this.incrementBy = incrementBy; }
    
    public Long getCurrentValue() { return currentValue; }
    public void setCurrentValue(Long currentValue) { this.currentValue = currentValue; }
    
    public Long getCacheSize() { return cacheSize; }
    public void setCacheSize(Long cacheSize) { this.cacheSize = cacheSize; }
    
    public boolean isCycle() { return cycle; }
    public void setCycle(boolean cycle) { this.cycle = cycle; }
    
    public String getDataType() { return dataType; }
    public void setDataType(String dataType) { this.dataType = dataType; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "Sequence[" + name + "]";
    }
}
