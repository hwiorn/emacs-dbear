package org.dbear.plugin.model;

import java.time.Instant;
import java.util.Map;
import java.util.HashMap;

public class TableStatistics {
    private final String tableName;
    private final String schemaName;
    private final String catalogName;
    private Long rowCount;
    private Long dataSize;
    private Long indexSize;
    private Long totalSize;
    private Long deadTuples;
    private Long modificationCount;
    private Instant lastAnalyzed;
    private Instant lastVacuumed;
    private Instant lastAutoVacuumed;
    private Map<String, Object> properties = new HashMap<>();
    
    public TableStatistics(String tableName, String schemaName, String catalogName) {
        this.tableName = tableName;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getTableName() { return tableName; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public Long getRowCount() { return rowCount; }
    public void setRowCount(Long rowCount) { this.rowCount = rowCount; }
    
    public Long getDataSize() { return dataSize; }
    public void setDataSize(Long dataSize) { this.dataSize = dataSize; }
    
    public Long getIndexSize() { return indexSize; }
    public void setIndexSize(Long indexSize) { this.indexSize = indexSize; }
    
    public Long getTotalSize() { return totalSize; }
    public void setTotalSize(Long totalSize) { this.totalSize = totalSize; }
    
    public Long getDeadTuples() { return deadTuples; }
    public void setDeadTuples(Long deadTuples) { this.deadTuples = deadTuples; }
    
    public Long getModificationCount() { return modificationCount; }
    public void setModificationCount(Long modificationCount) { this.modificationCount = modificationCount; }
    
    public Instant getLastAnalyzed() { return lastAnalyzed; }
    public void setLastAnalyzed(Instant lastAnalyzed) { this.lastAnalyzed = lastAnalyzed; }
    
    public Instant getLastVacuumed() { return lastVacuumed; }
    public void setLastVacuumed(Instant lastVacuumed) { this.lastVacuumed = lastVacuumed; }
    
    public Instant getLastAutoVacuumed() { return lastAutoVacuumed; }
    public void setLastAutoVacuumed(Instant lastAutoVacuumed) { this.lastAutoVacuumed = lastAutoVacuumed; }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "TableStatistics[" + tableName + ", rows=" + rowCount + ", size=" + totalSize + "]";
    }
}
