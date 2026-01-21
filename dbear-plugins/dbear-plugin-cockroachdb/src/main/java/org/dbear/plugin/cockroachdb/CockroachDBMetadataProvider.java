package org.dbear.plugin.cockroachdb;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class CockroachDBMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(CockroachDBQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog();
                catalog.setName(rs.getString("datname"));
                catalogs.add(catalog);
            }
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(CockroachDBQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setCatalogName(catalog);
                schema.setName(rs.getString("nspname"));
                schema.setOwner(rs.getString("owner"));
                schemas.add(schema);
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("relname"));
                    table.setType(rs.getString("table_type"));
                    table.setOwner(rs.getString("owner"));
                    table.setComment(rs.getString("comment"));
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        String fullName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_COLUMNS)) {
            stmt.setString(1, fullName);
            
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
                    column.setComment(rs.getString("comment"));
                    columns.add(column);
                }
            }
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Index> indexes = new ArrayList<>();
        String fullName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_INDEXES)) {
            stmt.setString(1, fullName);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Index index = new Index();
                    index.setCatalogName(catalog);
                    index.setSchemaName(schema);
                    index.setTableName(table);
                    index.setName(rs.getString("index_name"));
                    index.setUnique(rs.getBoolean("indisunique"));
                    index.setPrimary(rs.getBoolean("indisprimary"));
                    index.setDefinition(rs.getString("definition"));
                    indexes.add(index);
                }
            }
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();
        String fullName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, fullName);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(rs.getString("conname"));
                    constraint.setType("PRIMARY KEY");
                    constraint.setDefinition(rs.getString("definition"));
                    constraints.add(constraint);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, fullName);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(rs.getString("conname"));
                    constraint.setType("UNIQUE");
                    constraint.setDefinition(rs.getString("definition"));
                    constraints.add(constraint);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, fullName);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(rs.getString("conname"));
                    constraint.setType("FOREIGN KEY");
                    constraint.setDefinition(rs.getString("definition"));
                    constraint.setReferencedTableName(rs.getString("referenced_table"));
                    constraints.add(constraint);
                }
            }
        }
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("relname"));
                    view.setDefinition(rs.getString("definition"));
                    view.setOwner(rs.getString("owner"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_FUNCTIONS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("proname"));
                    procedure.setType("FUNCTION");
                    procedure.setArguments(rs.getString("arguments"));
                    procedure.setReturnType(rs.getString("return_type"));
                    procedure.setLanguage(rs.getString("language"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("sequence_name"));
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
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setRowCount(rs.getLong("estimated_row_count"));
                    stats.setComment("Ranges: " + rs.getInt("range_count"));
                    return stats;
                }
            }
        } catch (SQLException ignored) {
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = "SHOW CREATE TABLE " + schema + "." + table;
        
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
        try (PreparedStatement stmt = conn.prepareStatement(CockroachDBQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (view.equals(rs.getString("relname"))) {
                        return "CREATE VIEW " + schema + "." + view + " AS\n" + rs.getString("definition");
                    }
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        return null;
    }
}
