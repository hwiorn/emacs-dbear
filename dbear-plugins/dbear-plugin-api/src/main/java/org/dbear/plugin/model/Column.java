package org.dbear.plugin.model;

import java.util.Map;
import java.util.HashMap;

public class Column {
    private final String name;
    private final String tableName;
    private final String schemaName;
    private final String catalogName;
    private int ordinalPosition;
    private String dataType;
    private String fullTypeName;
    private Integer precision;
    private Integer scale;
    private Integer length;
    private boolean nullable = true;
    private String defaultValue;
    private boolean autoIncrement;
    private boolean generated;
    private String generationExpression;
    private boolean primaryKey;
    private String description;
    private String characterSet;
    private String collation;
    private Map<String, Object> properties = new HashMap<>();
    
    public Column(String name, String tableName, String schemaName, String catalogName) {
        this.name = name;
        this.tableName = tableName;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getTableName() { return tableName; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public int getOrdinalPosition() { return ordinalPosition; }
    public void setOrdinalPosition(int ordinalPosition) { this.ordinalPosition = ordinalPosition; }
    
    public String getDataType() { return dataType; }
    public void setDataType(String dataType) { this.dataType = dataType; }
    
    public String getFullTypeName() { return fullTypeName; }
    public void setFullTypeName(String fullTypeName) { this.fullTypeName = fullTypeName; }
    
    public Integer getPrecision() { return precision; }
    public void setPrecision(Integer precision) { this.precision = precision; }
    
    public Integer getScale() { return scale; }
    public void setScale(Integer scale) { this.scale = scale; }
    
    public Integer getLength() { return length; }
    public void setLength(Integer length) { this.length = length; }
    
    public boolean isNullable() { return nullable; }
    public void setNullable(boolean nullable) { this.nullable = nullable; }
    
    public String getDefaultValue() { return defaultValue; }
    public void setDefaultValue(String defaultValue) { this.defaultValue = defaultValue; }
    
    public boolean isAutoIncrement() { return autoIncrement; }
    public void setAutoIncrement(boolean autoIncrement) { this.autoIncrement = autoIncrement; }
    
    public boolean isGenerated() { return generated; }
    public void setGenerated(boolean generated) { this.generated = generated; }
    
    public String getGenerationExpression() { return generationExpression; }
    public void setGenerationExpression(String generationExpression) { this.generationExpression = generationExpression; }
    
    public boolean isPrimaryKey() { return primaryKey; }
    public void setPrimaryKey(boolean primaryKey) { this.primaryKey = primaryKey; }
    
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
        return "Column[" + name + " " + (fullTypeName != null ? fullTypeName : dataType) + 
               (nullable ? "" : " NOT NULL") + "]";
    }
}
