package org.dbear.plugin.model;

import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.HashMap;

public class Constraint {
    
    public enum ConstraintType {
        PRIMARY_KEY,
        FOREIGN_KEY,
        UNIQUE,
        CHECK,
        NOT_NULL,
        EXCLUSION,
        DEFAULT
    }
    
    public enum ReferentialAction {
        NO_ACTION,
        CASCADE,
        SET_NULL,
        SET_DEFAULT,
        RESTRICT
    }
    
    private final String name;
    private final String tableName;
    private final String schemaName;
    private final String catalogName;
    private ConstraintType constraintType;
    private String checkExpression;
    private String description;
    private boolean deferrable;
    private boolean deferred;
    private boolean enabled = true;
    private boolean validated = true;
    
    private String referencedTableCatalog;
    private String referencedTableSchema;
    private String referencedTableName;
    private ReferentialAction onUpdate = ReferentialAction.NO_ACTION;
    private ReferentialAction onDelete = ReferentialAction.NO_ACTION;
    
    private List<ConstraintColumn> columns = new ArrayList<>();
    private Map<String, Object> properties = new HashMap<>();
    
    public Constraint(String name, String tableName, String schemaName, String catalogName) {
        this.name = name;
        this.tableName = tableName;
        this.schemaName = schemaName;
        this.catalogName = catalogName;
    }
    
    public String getName() { return name; }
    public String getTableName() { return tableName; }
    public String getSchemaName() { return schemaName; }
    public String getCatalogName() { return catalogName; }
    
    public ConstraintType getConstraintType() { return constraintType; }
    public void setConstraintType(ConstraintType constraintType) { this.constraintType = constraintType; }
    
    public String getCheckExpression() { return checkExpression; }
    public void setCheckExpression(String checkExpression) { this.checkExpression = checkExpression; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public boolean isDeferrable() { return deferrable; }
    public void setDeferrable(boolean deferrable) { this.deferrable = deferrable; }
    
    public boolean isDeferred() { return deferred; }
    public void setDeferred(boolean deferred) { this.deferred = deferred; }
    
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    
    public boolean isValidated() { return validated; }
    public void setValidated(boolean validated) { this.validated = validated; }
    
    public String getReferencedTableCatalog() { return referencedTableCatalog; }
    public void setReferencedTableCatalog(String referencedTableCatalog) { this.referencedTableCatalog = referencedTableCatalog; }
    
    public String getReferencedTableSchema() { return referencedTableSchema; }
    public void setReferencedTableSchema(String referencedTableSchema) { this.referencedTableSchema = referencedTableSchema; }
    
    public String getReferencedTableName() { return referencedTableName; }
    public void setReferencedTableName(String referencedTableName) { this.referencedTableName = referencedTableName; }
    
    public ReferentialAction getOnUpdate() { return onUpdate; }
    public void setOnUpdate(ReferentialAction onUpdate) { this.onUpdate = onUpdate; }
    
    public ReferentialAction getOnDelete() { return onDelete; }
    public void setOnDelete(ReferentialAction onDelete) { this.onDelete = onDelete; }
    
    public List<ConstraintColumn> getColumns() { return columns; }
    public void addColumn(ConstraintColumn column) { columns.add(column); }
    
    public Map<String, Object> getProperties() { return properties; }
    public void setProperty(String key, Object value) { properties.put(key, value); }
    
    @Override
    public String toString() {
        return "Constraint[" + name + " " + constraintType + " on " + tableName + "]";
    }
    
    public static class ConstraintColumn {
        private final String columnName;
        private int ordinalPosition;
        private String referencedColumnName;
        
        public ConstraintColumn(String columnName) {
            this.columnName = columnName;
        }
        
        public String getColumnName() { return columnName; }
        
        public int getOrdinalPosition() { return ordinalPosition; }
        public void setOrdinalPosition(int ordinalPosition) { this.ordinalPosition = ordinalPosition; }
        
        public String getReferencedColumnName() { return referencedColumnName; }
        public void setReferencedColumnName(String referencedColumnName) { this.referencedColumnName = referencedColumnName; }
    }
}
