package org.dbear.plugin.altibase;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class AltibaseMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        Catalog catalog = new Catalog();
        catalog.setName(conn.getCatalog());
        catalogs.add(catalog);
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(AltibaseQueries.GET_USERS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setCatalogName(catalog);
                schema.setName(rs.getString("USER_NAME"));
                schemas.add(schema);
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("TABLE_NAME"));
                    table.setType(rs.getString("TYPE_DESC"));
                    
                    String tablespace = rs.getString("TABLESPACE_NAME");
                    if (tablespace != null) {
                        table.setComment("Tablespace: " + tablespace);
                    }
                    
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("COLUMN_NAME"));
                    column.setOrdinalPosition(rs.getInt("COLUMN_ORDER"));
                    column.setDataType(rs.getString("DATA_TYPE"));
                    column.setNumericPrecision(rs.getInt("PRECISION"));
                    column.setNumericScale(rs.getInt("SCALE"));
                    column.setNullable("T".equalsIgnoreCase(rs.getString("IS_NULLABLE")));
                    column.setDefaultValue(rs.getString("DEFAULT_VAL"));
                    columns.add(column);
                }
            }
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Index> indexes = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_INDEXES)) {
            stmt.setString(1, schema);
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
                        index.setUnique("T".equalsIgnoreCase(rs.getString("IS_UNIQUE")));
                        index.setType(rs.getString("INDEX_TYPE"));
                        currentIndex = indexName;
                    }
                    
                    String colName = rs.getString("COLUMN_NAME");
                    String sortOrder = rs.getString("SORT_ORDER");
                    columns.add(colName + ("D".equalsIgnoreCase(sortOrder) ? " DESC" : ""));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String constraintName = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    constraintName = rs.getString("CONSTRAINT_NAME");
                    columns.add(rs.getString("COLUMN_NAME"));
                }
                
                if (constraintName != null) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(constraintName);
                    constraint.setType("PRIMARY KEY");
                    constraint.setColumnNames(String.join(", ", columns));
                    constraints.add(constraint);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, schema);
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
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("TABLE_NAME"));
                    view.setDefinition(rs.getString("VIEW_TEXT"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("PROC_NAME"));
                    procedure.setType(rs.getString("TYPE_DESC"));
                    procedure.setDefinition(rs.getString("PARSE"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("SEQ_NAME"));
                    sequence.setCurrentValue(rs.getLong("CURRENT_SEQ"));
                    sequence.setStartValue(rs.getLong("START_SEQ"));
                    sequence.setIncrementBy(rs.getLong("INCREMENT_SEQ"));
                    sequence.setMinValue(rs.getLong("MIN_SEQ"));
                    sequence.setMaxValue(rs.getLong("MAX_SEQ"));
                    sequence.setCycle("T".equalsIgnoreCase(rs.getString("IS_CYCLE")));
                    sequence.setCacheSize(rs.getLong("CACHE_SIZE"));
                    sequences.add(sequence);
                }
            }
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(AltibaseQueries.GET_TRIGGERS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Trigger trigger = new Trigger();
                    trigger.setCatalogName(catalog);
                    trigger.setSchemaName(schema);
                    trigger.setTableName(table);
                    trigger.setName(rs.getString("TRIGGER_NAME"));
                    trigger.setEvent(rs.getString("EVENT_TYPE"));
                    trigger.setTiming(rs.getString("EVENT_TIME"));
                    triggers.add(trigger);
                }
            }
        }
        
        return triggers;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = String.format(AltibaseQueries.GET_TABLE_DDL, table, schema);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                return rs.getString(1);
            }
        } catch (SQLException ignored) {
        }
        
        return null;
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        String query = String.format(AltibaseQueries.GET_VIEW_DDL, schema, view);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                return "CREATE VIEW " + schema + "." + view + " AS\n" + rs.getString(1);
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        return null;
    }
}
