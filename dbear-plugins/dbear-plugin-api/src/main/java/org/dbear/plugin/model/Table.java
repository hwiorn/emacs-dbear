package org.dbear.plugin.model;

import java.util.Map;
import java.util.HashMap;

public class Table {
    
    public enum TableType {
        TABLE,
        VIEW,
        MATERIALIZED_VIEW,
        FOREIGN_TABLE,
        PARTITIONED_TABLE,
        TEMPORARY,
        SYSTEM_TABLE,
        SYSTEM_VIEW,
        ALIAS,
        SYNONYM
    }
    
    private final String name;
    private final String schemaName;
    private final String catalogName;
    private TableType tableType = TableType.TABLE;
    private String description;
    private String tablespace;
    private Long rowCount;
    private Long dataSize;
    private Long indexSize;
    private boolean hasIndexes;
    private boolean hasTriggers;
    private Map<String, Object> properties = new HashMap<>();
    
    public Table(String name, String schemaName, String catalogName) {
        this.name = name;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public TableType getTableType() { return tableType; }
    public void setTableType(TableType tableType) { this.tableType = tableType; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public String getTablespace() { return tablespace; }
    public void setTablespace(String tablespace) { this.tablespace = tablespace; }
    
    public Long getRowCount() { return rowCount; }
    public void setRowCount(Long rowCount) { this.rowCount = rowCount; }
    
    public Long getDataSize() { return dataSize; }
    public void setDataSize(Long dataSize) { this.dataSize = dataSize; }
    
    public Long getIndexSize() { return indexSize; }
    public void setIndexSize(Long indexSize) { this.indexSize = indexSize; }
    
    public boolean hasIndexes() { return hasIndexes; }
    public void setHasIndexes(boolean hasIndexes) { this.hasIndexes = hasIndexes; }
    
    public boolean hasTriggers() { return hasTriggers; }
    public void setHasTriggers(boolean hasTriggers) { this.hasTriggers = hasTriggers; }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    public String getFullName() {
        StringBuilder sb = new StringBuilder();
        if (catalogName != null && !catalogName.isEmpty()) {
            sb.append(catalogName).append(".");
        }
        if (schemaName != null && !schemaName.isEmpty()) {
            sb.append(schemaName).append(".");
        }
        sb.append(name);
        return sb.toString();
    }
    
    @Override
    public String toString() {
        return "Table[" + getFullName() + ", type=" + tableType + "]";
    }
}
