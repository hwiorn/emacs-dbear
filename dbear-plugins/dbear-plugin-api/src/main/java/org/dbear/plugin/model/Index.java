package org.dbear.plugin.model;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.HashMap;

public class Index {
    
    public enum IndexType {
        BTREE,
        HASH,
        GIST,
        GIN,
        SPGIST,
        BRIN,
        FULLTEXT,
        SPATIAL,
        CLUSTERED,
        NONCLUSTERED,
        BITMAP,
        OTHER
    }
    
    private final String name;
    private final String tableName;
    private final String schemaName;
    private final String catalogName;
    private IndexType indexType = IndexType.BTREE;
    private boolean unique;
    private boolean primary;
    private boolean clustered;
    private String tablespace;
    private String filterCondition;
    private String description;
    private String ddl;
    private List<IndexColumn> columns = new ArrayList<>();
    private Map<String, Object> properties = new HashMap<>();
    
    public Index(String name, String tableName, String schemaName, String catalogName) {
        this.name = name;
        this.tableName = tableName;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getTableName() { return tableName; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public IndexType getIndexType() { return indexType; }
    public void setIndexType(IndexType indexType) { this.indexType = indexType; }
    
    public boolean isUnique() { return unique; }
    public void setUnique(boolean unique) { this.unique = unique; }
    
    public boolean isPrimary() { return primary; }
    public void setPrimary(boolean primary) { this.primary = primary; }
    
    public boolean isClustered() { return clustered; }
    public void setClustered(boolean clustered) { this.clustered = clustered; }
    
    public String getTablespace() { return tablespace; }
    public void setTablespace(String tablespace) { this.tablespace = tablespace; }
    
    public String getFilterCondition() { return filterCondition; }
    public void setFilterCondition(String filterCondition) { this.filterCondition = filterCondition; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public String getDdl() { return ddl; }
    public void setDdl(String ddl) { this.ddl = ddl; }
    
    public List<IndexColumn> getColumns() { return columns; }
    public void addColumn(IndexColumn column) { columns.add(column); }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "Index[" + name + (unique ? " UNIQUE" : "") + " on " + tableName + "]";
    }
    
    public static class IndexColumn {
        private final String columnName;
        private int ordinalPosition;
        private boolean ascending = true;
        private boolean nullsFirst;
        private String expression;
        
        public IndexColumn(String columnName) {
            this.columnName = columnName;
        }
        
        public String getColumnName() { return columnName; }
        
        public int getOrdinalPosition() { return ordinalPosition; }
        public void setOrdinalPosition(int ordinalPosition) { this.ordinalPosition = ordinalPosition; }
        
        public boolean isAscending() { return ascending; }
        public void setAscending(boolean ascending) { this.ascending = ascending; }
        
        public boolean isNullsFirst() { return nullsFirst; }
        public void setNullsFirst(boolean nullsFirst) { this.nullsFirst = nullsFirst; }
        
        public String getExpression() { return expression; }
        public void setExpression(String expression) { this.expression = expression; }
    }
}
