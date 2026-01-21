package org.dbear.plugin.tidb;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Metadata provider for TiDB.
 * Uses MySQL-compatible information_schema with TiDB-specific extensions.
 */
public class TiDBMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(TiDBQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog();
                catalog.setName(rs.getString("SCHEMA_NAME"));
                catalog.setComment(rs.getString("DEFAULT_CHARACTER_SET_NAME") + "/" + 
                                 rs.getString("DEFAULT_COLLATION_NAME"));
                catalogs.add(catalog);
            }
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        // TiDB uses database = schema (like MySQL)
        List<Schema> schemas = new ArrayList<>();
        Schema schema = new Schema();
        schema.setCatalogName(catalog);
        schema.setName(catalog);
        schemas.add(schema);
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_TABLES)) {
            stmt.setString(1, catalog);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("TABLE_NAME"));
                    table.setType(rs.getString("TABLE_TYPE"));
                    table.setEngine(rs.getString("ENGINE"));
                    table.setRowCount(rs.getLong("TABLE_ROWS"));
                    table.setDataLength(rs.getLong("DATA_LENGTH"));
                    table.setIndexLength(rs.getLong("INDEX_LENGTH"));
                    table.setAutoIncrement(rs.getLong("AUTO_INCREMENT"));
                    table.setCreatedAt(rs.getTimestamp("CREATE_TIME"));
                    table.setModifiedAt(rs.getTimestamp("UPDATE_TIME"));
                    table.setComment(rs.getString("TABLE_COMMENT"));
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_COLUMNS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("COLUMN_NAME"));
                    column.setOrdinalPosition(rs.getInt("ORDINAL_POSITION"));
                    column.setDataType(rs.getString("COLUMN_TYPE"));
                    column.setNullable("YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")));
                    column.setDefaultValue(rs.getString("COLUMN_DEFAULT"));
                    column.setCharMaxLength(rs.getInt("CHARACTER_MAXIMUM_LENGTH"));
                    column.setNumericPrecision(rs.getInt("NUMERIC_PRECISION"));
                    column.setNumericScale(rs.getInt("NUMERIC_SCALE"));
                    column.setComment(rs.getString("COLUMN_COMMENT"));
                    
                    String extra = rs.getString("EXTRA");
                    if (extra != null && extra.contains("auto_increment")) {
                        column.setAutoIncrement(true);
                    }
                    
                    String generated = rs.getString("GENERATION_EXPRESSION");
                    if (generated != null && !generated.isEmpty()) {
                        column.setGenerated(true);
                        column.setGenerationExpression(generated);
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
        
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_INDEXES)) {
            stmt.setString(1, catalog);
            stmt.setString(2, table);
            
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
                        index.setUnique(!rs.getBoolean("NON_UNIQUE"));
                        index.setType(rs.getString("INDEX_TYPE"));
                        index.setComment(rs.getString("COMMENT"));
                        currentIndex = indexName;
                    }
                    
                    columns.add(rs.getString("COLUMN_NAME"));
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
        
        // Primary keys
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                List<String> columns = new ArrayList<>();
                while (rs.next()) {
                    columns.add(rs.getString("COLUMN_NAME"));
                }
                
                if (!columns.isEmpty()) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName("PRIMARY");
                    constraint.setType("PRIMARY KEY");
                    constraint.setColumnNames(String.join(", ", columns));
                    constraints.add(constraint);
                }
            }
        }
        
        // Unique keys
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, table);
            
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
        
        // Foreign keys
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, table);
            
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
                    refTable = rs.getString("REFERENCED_TABLE_NAME");
                    refColumns.add(rs.getString("REFERENCED_COLUMN_NAME"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_VIEWS)) {
            stmt.setString(1, catalog);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("TABLE_NAME"));
                    view.setDefinition(rs.getString("VIEW_DEFINITION"));
                    view.setOwner(rs.getString("DEFINER"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_PROCEDURES)) {
            stmt.setString(1, catalog);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("ROUTINE_NAME"));
                    procedure.setType(rs.getString("ROUTINE_TYPE"));
                    procedure.setReturnType(rs.getString("RETURN_TYPE"));
                    procedure.setDefinition(rs.getString("ROUTINE_DEFINITION"));
                    procedure.setOwner(rs.getString("DEFINER"));
                    procedure.setCreatedAt(rs.getTimestamp("CREATED"));
                    procedure.setModifiedAt(rs.getTimestamp("LAST_ALTERED"));
                    procedure.setComment(rs.getString("ROUTINE_COMMENT"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_SEQUENCES)) {
            stmt.setString(1, catalog);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("SEQUENCE_NAME"));
                    sequence.setStartValue(rs.getLong("START"));
                    sequence.setMinValue(rs.getLong("MIN_VALUE"));
                    sequence.setMaxValue(rs.getLong("MAX_VALUE"));
                    sequence.setIncrementBy(rs.getLong("INCREMENT"));
                    sequence.setCycle("YES".equalsIgnoreCase(rs.getString("CYCLE")));
                    sequence.setCacheSize(rs.getLong("CACHE_VALUE"));
                    sequence.setComment(rs.getString("COMMENT"));
                    sequences.add(sequence);
                }
            }
        } catch (SQLException e) {
            // Sequences may not be available in older TiDB versions
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(TiDBQueries.GET_TRIGGERS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, table);
            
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
                    trigger.setOwner(rs.getString("DEFINER"));
                    trigger.setCreatedAt(rs.getTimestamp("CREATED"));
                    triggers.add(trigger);
                }
            }
        }
        
        return triggers;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = "SELECT TABLE_ROWS, DATA_LENGTH, INDEX_LENGTH, UPDATE_TIME " +
                      "FROM information_schema.TABLES " +
                      "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?";
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, catalog);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setRowCount(rs.getLong("TABLE_ROWS"));
                    stats.setDataLength(rs.getLong("DATA_LENGTH"));
                    stats.setIndexLength(rs.getLong("INDEX_LENGTH"));
                    stats.setLastAnalyzed(rs.getTimestamp("UPDATE_TIME"));
                    return stats;
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = String.format(TiDBQueries.GET_TABLE_DDL, catalog, table);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                return rs.getString(2);
            }
        }
        
        return null;
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        String query = String.format(TiDBQueries.GET_VIEW_DDL, catalog, view);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                return rs.getString(2);
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        String query = String.format(TiDBQueries.GET_PROCEDURE_DDL, catalog, procedure);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                return rs.getString(3);
            }
        } catch (SQLException e) {
            // Try as function
            query = String.format(TiDBQueries.GET_FUNCTION_DDL, catalog, procedure);
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(query)) {
                if (rs.next()) {
                    return rs.getString(3);
                }
            }
        }
        
        return null;
    }
}
