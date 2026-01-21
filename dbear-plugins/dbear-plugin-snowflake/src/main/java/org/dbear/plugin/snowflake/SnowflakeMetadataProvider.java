package org.dbear.plugin.snowflake;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class SnowflakeMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(SnowflakeQueries.GET_DATABASES)) {
            
            while (rs.next()) {
                Catalog catalog = new Catalog();
                catalog.setName(rs.getString("DATABASE_NAME"));
                catalog.setOwner(rs.getString("DATABASE_OWNER"));
                catalog.setCreatedAt(rs.getTimestamp("CREATED"));
                catalog.setComment(rs.getString("COMMENT"));
                catalogs.add(catalog);
            }
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_SCHEMAS)) {
            stmt.setString(1, catalog);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Schema schema = new Schema();
                    schema.setCatalogName(catalog);
                    schema.setName(rs.getString("SCHEMA_NAME"));
                    schema.setOwner(rs.getString("SCHEMA_OWNER"));
                    schema.setCreatedAt(rs.getTimestamp("CREATED"));
                    schema.setComment(rs.getString("COMMENT"));
                    schemas.add(schema);
                }
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_TABLES)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("TABLE_NAME"));
                    table.setType(rs.getString("TABLE_TYPE"));
                    table.setRowCount(rs.getLong("ROW_COUNT"));
                    table.setDataLength(rs.getLong("BYTES"));
                    table.setCreatedAt(rs.getTimestamp("CREATED"));
                    table.setComment(rs.getString("COMMENT"));
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_COLUMNS)) {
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
                    column.setComment(rs.getString("COMMENT"));
                    columns.add(column);
                }
            }
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Index> indexes = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_CLUSTERING_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    Index index = new Index();
                    index.setCatalogName(catalog);
                    index.setSchemaName(schema);
                    index.setTableName(table);
                    index.setName("CLUSTERING_KEY");
                    index.setType("CLUSTERING");
                    index.setUnique(false);
                    index.setColumnNames(rs.getString("CLUSTERING_KEY"));
                    indexes.add(index);
                }
            }
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_PRIMARY_KEYS)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_UNIQUE_KEYS)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                String refTable = null;
                List<String> refColumns = new ArrayList<>();
                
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
                        constraints.add(constraint);
                        columns.clear();
                        refColumns.clear();
                    }
                    
                    currentConstraint = constraintName;
                    columns.add(rs.getString("COLUMN_NAME"));
                    refTable = rs.getString("REFERENCED_TABLE_NAME");
                    refColumns.add(rs.getString("REFERENCED_COLUMN_NAME"));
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
                    constraints.add(constraint);
                }
            }
        }
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_VIEWS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("TABLE_NAME"));
                    view.setDefinition(rs.getString("VIEW_DEFINITION"));
                    view.setCreatedAt(rs.getTimestamp("CREATED"));
                    view.setComment(rs.getString("COMMENT"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_PROCEDURES)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("PROCEDURE_NAME"));
                    procedure.setType(rs.getString("PROCEDURE_TYPE"));
                    procedure.setArguments(rs.getString("ARGUMENT_SIGNATURE"));
                    procedure.setCreatedAt(rs.getTimestamp("CREATED"));
                    procedure.setComment(rs.getString("COMMENT"));
                    procedures.add(procedure);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_FUNCTIONS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure function = new Procedure();
                    function.setCatalogName(catalog);
                    function.setSchemaName(schema);
                    function.setName(rs.getString("FUNCTION_NAME"));
                    function.setType("FUNCTION");
                    function.setLanguage(rs.getString("FUNCTION_LANGUAGE"));
                    function.setArguments(rs.getString("ARGUMENT_SIGNATURE"));
                    function.setReturnType(rs.getString("RETURN_TYPE"));
                    function.setCreatedAt(rs.getTimestamp("CREATED"));
                    function.setComment(rs.getString("COMMENT"));
                    procedures.add(function);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_SEQUENCES)) {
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
                    sequence.setCreatedAt(rs.getTimestamp("CREATED"));
                    sequence.setComment(rs.getString("COMMENT"));
                    sequences.add(sequence);
                }
            }
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setRowCount(rs.getLong("ROW_COUNT"));
                    stats.setDataLength(rs.getLong("BYTES"));
                    stats.setLastAnalyzed(rs.getTimestamp("LAST_ALTERED"));
                    return stats;
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        String fullName = catalog + "." + schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_TABLE_DDL)) {
            stmt.setString(1, fullName);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_VIEW_DDL)) {
            stmt.setString(1, catalog);
            stmt.setString(2, schema);
            stmt.setString(3, view);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        String fullName = catalog + "." + schema + "." + procedure;
        
        try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_PROCEDURE_DDL)) {
            stmt.setString(1, fullName);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        } catch (SQLException e) {
            try (PreparedStatement stmt = conn.prepareStatement(SnowflakeQueries.GET_FUNCTION_DDL)) {
                stmt.setString(1, fullName);
                
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        return rs.getString(1);
                    }
                }
            }
        }
        
        return null;
    }
}
