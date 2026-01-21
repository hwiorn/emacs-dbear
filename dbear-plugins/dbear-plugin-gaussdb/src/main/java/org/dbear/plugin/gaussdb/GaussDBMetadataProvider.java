package org.dbear.plugin.gaussdb;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class GaussDBMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(GaussDBQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog();
                catalog.setName(rs.getString("datname"));
                catalog.setComment(rs.getString("encoding"));
                catalogs.add(catalog);
            }
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(GaussDBQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setCatalogName(catalog);
                schema.setName(rs.getString("nspname"));
                schema.setComment(rs.getString("description"));
                schemas.add(schema);
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("relname"));
                    table.setType(rs.getString("table_type"));
                    table.setRowCount(rs.getLong("row_count"));
                    table.setDataLength(rs.getLong("table_size"));
                    table.setComment(rs.getString("description"));
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("attname"));
                    column.setOrdinalPosition(rs.getInt("attnum"));
                    column.setDataType(rs.getString("data_type"));
                    column.setNullable(rs.getBoolean("is_nullable"));
                    column.setDefaultValue(rs.getString("column_default"));
                    column.setComment(rs.getString("description"));
                    columns.add(column);
                }
            }
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Index> indexes = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_INDEXES)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Index index = new Index();
                    index.setCatalogName(catalog);
                    index.setSchemaName(schema);
                    index.setTableName(table);
                    index.setName(rs.getString("index_name"));
                    index.setUnique(rs.getBoolean("indisunique"));
                    index.setType(rs.getString("index_type"));
                    index.setComment(rs.getString("index_def"));
                    indexes.add(index);
                }
            }
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String constraintName = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    constraintName = rs.getString("conname");
                    columns.add(rs.getString("attname"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    String constraintName = rs.getString("conname");
                    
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
                    columns.add(rs.getString("attname"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                List<String> refColumns = new ArrayList<>();
                String refTable = null;
                String updateRule = null;
                String deleteRule = null;
                
                while (rs.next()) {
                    String constraintName = rs.getString("conname");
                    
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
                    columns.add(rs.getString("attname"));
                    refTable = rs.getString("ref_table");
                    refColumns.add(rs.getString("ref_column"));
                    updateRule = rs.getString("update_rule");
                    deleteRule = rs.getString("delete_rule");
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
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("relname"));
                    view.setDefinition(rs.getString("definition"));
                    view.setComment(rs.getString("description"));
                    views.add(view);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_MATERIALIZED_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("relname"));
                    view.setDefinition(rs.getString("definition"));
                    view.setComment(rs.getString("description"));
                    view.setMaterialized(true);
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("proname"));
                    
                    String kind = rs.getString("prokind");
                    procedure.setType("f".equals(kind) ? "FUNCTION" : "PROCEDURE");
                    procedure.setReturnType(rs.getString("return_type"));
                    procedure.setDefinition(rs.getString("definition"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("relname"));
                    sequence.setStartValue(rs.getLong("start_value"));
                    sequence.setMinValue(rs.getLong("min_value"));
                    sequence.setMaxValue(rs.getLong("max_value"));
                    sequence.setIncrementBy(rs.getLong("increment_by"));
                    sequence.setCycle(rs.getBoolean("cycle"));
                    sequence.setCacheSize(rs.getLong("cache_size"));
                    sequence.setCurrentValue(rs.getLong("last_value"));
                    sequences.add(sequence);
                }
            }
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_TRIGGERS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Trigger trigger = new Trigger();
                    trigger.setCatalogName(catalog);
                    trigger.setSchemaName(schema);
                    trigger.setTableName(table);
                    trigger.setName(rs.getString("tgname"));
                    trigger.setTiming(rs.getString("timing"));
                    trigger.setEvent(rs.getString("event"));
                    trigger.setDefinition(rs.getString("definition"));
                    triggers.add(trigger);
                }
            }
        }
        
        return triggers;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = "SELECT reltuples::bigint as row_count, " +
                      "pg_catalog.pg_table_size(c.oid) as data_length " +
                      "FROM pg_class c JOIN pg_namespace n ON c.relnamespace = n.oid " +
                      "WHERE n.nspname = ? AND c.relname = ?";
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setRowCount(rs.getLong("row_count"));
                    stats.setDataLength(rs.getLong("data_length"));
                    return stats;
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = String.format(GaussDBQueries.GET_TABLE_DDL, schema, table);
        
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
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_VIEWS + " AND c.relname = ?")) {
            stmt.setString(1, schema);
            stmt.setString(2, view);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return "CREATE VIEW " + schema + "." + view + " AS\n" + rs.getString("definition");
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(GaussDBQueries.GET_PROCEDURES + " AND p.proname = ?")) {
            stmt.setString(1, schema);
            stmt.setString(2, procedure);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("definition");
                }
            }
        }
        
        return null;
    }
}
