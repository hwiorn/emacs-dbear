package org.dbear.plugin.h2;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class H2MetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(H2Queries.GET_CATALOGS)) {
            while (rs.next()) {
                Catalog catalog = new Catalog();
                catalog.setName(rs.getString("CATALOG_NAME"));
                catalogs.add(catalog);
            }
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_SCHEMAS)) {
            stmt.setString(1, catalog);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Schema schema = new Schema();
                    schema.setCatalogName(catalog);
                    schema.setName(rs.getString("SCHEMA_NAME"));
                    schema.setOwner(rs.getString("SCHEMA_OWNER"));
                    schema.setComment(rs.getString("REMARKS"));
                    schemas.add(schema);
                }
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_TABLES)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("TABLE_NAME"));
                    table.setType(rs.getString("TABLE_TYPE"));
                    table.setRowCount(rs.getLong("ROW_COUNT_ESTIMATE"));
                    table.setComment(rs.getString("REMARKS"));
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_COLUMNS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("COLUMN_NAME"));
                    column.setOrdinalPosition(rs.getInt("ORDINAL_POSITION"));
                    column.setDataType(rs.getString("DATA_TYPE"));
                    column.setNullable("YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")));
                    column.setDefaultValue(rs.getString("COLUMN_DEFAULT"));
                    column.setCharMaxLength(rs.getInt("CHARACTER_MAXIMUM_LENGTH"));
                    column.setNumericPrecision(rs.getInt("NUMERIC_PRECISION"));
                    column.setNumericScale(rs.getInt("NUMERIC_SCALE"));
                    column.setComment(rs.getString("REMARKS"));
                    
                    String isIdentity = rs.getString("IS_IDENTITY");
                    if ("YES".equalsIgnoreCase(isIdentity)) {
                        String generation = rs.getString("IDENTITY_GENERATION");
                        column.setAutoIncrement(true);
                        if (generation != null) {
                            column.setComment((column.getComment() != null ? column.getComment() + " " : "") + 
                                            "IDENTITY(" + generation + ")");
                        }
                    }
                    
                    columns.add(column);
                }
            }
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Index> indexes = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_INDEXES)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentIndex = null;
                Index index = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    String indexName = rs.getString("INDEX_NAME");
                    
                    if (currentIndex != null && !currentIndex.equals(indexName)) {
                        index.setColumnNames(String.join(", ", columns));
                        indexes.add(index);
                        columns.clear();
                    }
                    
                    if (!indexName.equals(currentIndex)) {
                        index = new Index();
                        index.setCatalogName(catalog);
                        index.setSchemaName(schema);
                        index.setTableName(table);
                        index.setName(indexName);
                        index.setType(rs.getString("INDEX_TYPE_NAME"));
                        index.setUnique(rs.getBoolean("IS_UNIQUE"));
                        index.setComment(rs.getString("REMARKS"));
                        currentIndex = indexName;
                    }
                    
                    String colName = rs.getString("COLUMN_NAME");
                    String order = rs.getString("ASC_OR_DESC");
                    columns.add(colName + ("D".equals(order) ? " DESC" : ""));
                }
                
                if (index != null) {
                    index.setColumnNames(String.join(", ", columns));
                    indexes.add(index);
                }
            }
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            stmt.setString(4, catalog);
            stmt.setString(5, schema);
            stmt.setString(6, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTRAINT_NAME");
                    
                    if (currentConstraint != null && !currentConstraint.equals(constraintName)) {
                        Constraint constraint = new Constraint();
                        constraint.setCatalogName(catalog);
                        constraint.setSchemaName(schema);
                        constraint.setTableName(table);
                        constraint.setName(currentConstraint);
                        constraint.setType("PRIMARY KEY");
                        constraint.setColumnNames(String.join(", ", columns));
                        constraints.add(constraint);
                        columns.clear();
                    }
                    
                    currentConstraint = constraintName;
                    columns.add(rs.getString("COLUMN_NAME"));
                }
                
                if (currentConstraint != null) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(currentConstraint);
                    constraint.setType("PRIMARY KEY");
                    constraint.setColumnNames(String.join(", ", columns));
                    constraints.add(constraint);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTRAINT_NAME");
                    
                    if (currentConstraint != null && !currentConstraint.equals(constraintName)) {
                        Constraint constraint = new Constraint();
                        constraint.setCatalogName(catalog);
                        constraint.setSchemaName(schema);
                        constraint.setTableName(table);
                        constraint.setName(currentConstraint);
                        constraint.setType("UNIQUE");
                        constraint.setColumnNames(String.join(", ", columns));
                        constraints.add(constraint);
                        columns.clear();
                    }
                    
                    currentConstraint = constraintName;
                    columns.add(rs.getString("COLUMN_NAME"));
                }
                
                if (currentConstraint != null) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(currentConstraint);
                    constraint.setType("UNIQUE");
                    constraint.setColumnNames(String.join(", ", columns));
                    constraints.add(constraint);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                List<String> refColumns = new ArrayList<>();
                String refTable = null;
                String updateRule = null;
                String deleteRule = null;
                
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTRAINT_NAME");
                    
                    if (currentConstraint != null && !currentConstraint.equals(constraintName)) {
                        Constraint constraint = new Constraint();
                        constraint.setCatalogName(catalog);
                        constraint.setSchemaName(schema);
                        constraint.setTableName(table);
                        constraint.setName(currentConstraint);
                        constraint.setType("FOREIGN KEY");
                        constraint.setColumnNames(String.join(", ", columns));
                        constraint.setReferencedTableName(refTable);
                        constraint.setReferencedColumnNames(String.join(", ", refColumns));
                        constraint.setUpdateRule(updateRule);
                        constraint.setDeleteRule(deleteRule);
                        constraints.add(constraint);
                        columns.clear();
                        refColumns.clear();
                    }
                    
                    currentConstraint = constraintName;
                    columns.add(rs.getString("COLUMN_NAME"));
                    refTable = rs.getString("REFERENCED_TABLE");
                    refColumns.add(rs.getString("REFERENCED_COLUMN"));
                    updateRule = rs.getString("UPDATE_RULE");
                    deleteRule = rs.getString("DELETE_RULE");
                }
                
                if (currentConstraint != null) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(currentConstraint);
                    constraint.setType("FOREIGN KEY");
                    constraint.setColumnNames(String.join(", ", columns));
                    constraint.setReferencedTableName(refTable);
                    constraint.setReferencedColumnNames(String.join(", ", refColumns));
                    constraint.setUpdateRule(updateRule);
                    constraint.setDeleteRule(deleteRule);
                    constraints.add(constraint);
                }
            }
        }
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_VIEWS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("TABLE_NAME"));
                    view.setDefinition(rs.getString("VIEW_DEFINITION"));
                    view.setComment(rs.getString("REMARKS"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_FUNCTIONS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("ROUTINE_NAME"));
                    procedure.setType(rs.getString("ROUTINE_TYPE"));
                    procedure.setReturnType(rs.getString("RETURN_TYPE"));
                    procedure.setDefinition(rs.getString("ROUTINE_DEFINITION"));
                    procedure.setComment(rs.getString("REMARKS"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_SEQUENCES)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("SEQUENCE_NAME"));
                    sequence.setStartValue(rs.getLong("START_VALUE"));
                    sequence.setMinValue(rs.getLong("MINIMUM_VALUE"));
                    sequence.setMaxValue(rs.getLong("MAXIMUM_VALUE"));
                    sequence.setIncrementBy(rs.getLong("INCREMENT"));
                    sequence.setCycle("YES".equalsIgnoreCase(rs.getString("CYCLE_OPTION")));
                    sequence.setCurrentValue(rs.getLong("CURRENT_VALUE"));
                    sequence.setComment(rs.getString("REMARKS"));
                    sequences.add(sequence);
                }
            }
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_TRIGGERS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Trigger trigger = new Trigger();
                    trigger.setCatalogName(catalog);
                    trigger.setSchemaName(schema);
                    trigger.setTableName(table);
                    trigger.setName(rs.getString("TRIGGER_NAME"));
                    trigger.setEvent(rs.getString("EVENT_MANIPULATION"));
                    trigger.setTiming(rs.getString("ACTION_TIMING"));
                    trigger.setDefinition(rs.getString("ACTION_STATEMENT"));
                    trigger.setComment(rs.getString("REMARKS"));
                    triggers.add(trigger);
                }
            }
        }
        
        return triggers;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = "SELECT ROW_COUNT_ESTIMATE FROM INFORMATION_SCHEMA.TABLES " +
                      "WHERE TABLE_CATALOG = ? AND TABLE_SCHEMA = ? AND TABLE_NAME = ?";
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setRowCount(rs.getLong("ROW_COUNT_ESTIMATE"));
                    return stats;
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        StringBuilder ddl = new StringBuilder();
        String query = String.format(H2Queries.GET_TABLE_DDL, schema, table);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            while (rs.next()) {
                ddl.append(rs.getString(1)).append("\n");
            }
        }
        
        return ddl.toString().trim();
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_VIEWS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (view.equals(rs.getString("TABLE_NAME"))) {
                        return "CREATE VIEW " + schema + "." + view + " AS\n" + rs.getString("VIEW_DEFINITION");
                    }
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(H2Queries.GET_FUNCTIONS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (procedure.equals(rs.getString("ROUTINE_NAME"))) {
                        return rs.getString("ROUTINE_DEFINITION");
                    }
                }
            }
        }
        
        return null;
    }
}
