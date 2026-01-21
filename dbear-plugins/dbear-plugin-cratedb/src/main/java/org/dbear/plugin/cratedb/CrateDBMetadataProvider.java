package org.dbear.plugin.cratedb;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class CrateDBMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        Catalog catalog = new Catalog();
        catalog.setName("crate");
        catalogs.add(catalog);
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(CrateDBQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setCatalogName(catalog);
                schema.setName(rs.getString("schema_name"));
                schemas.add(schema);
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("table_name"));
                    table.setType(rs.getString("table_type"));
                    
                    String comment = String.format("shards=%s, replicas=%s",
                        rs.getString("number_of_shards"),
                        rs.getString("number_of_replicas"));
                    String clusteredBy = rs.getString("clustered_by");
                    if (clusteredBy != null) {
                        comment += ", clustered_by=" + clusteredBy;
                    }
                    table.setComment(comment);
                    
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("column_name"));
                    column.setOrdinalPosition(rs.getInt("ordinal_position"));
                    column.setDataType(rs.getString("data_type"));
                    column.setNullable("YES".equalsIgnoreCase(rs.getString("is_nullable")));
                    column.setDefaultValue(rs.getString("column_default"));
                    
                    String isGenerated = rs.getString("is_generated");
                    if ("ALWAYS".equalsIgnoreCase(isGenerated)) {
                        column.setGenerated(true);
                        column.setGenerationExpression(rs.getString("generation_expression"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_INDEXES)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Index index = new Index();
                    index.setCatalogName(catalog);
                    index.setSchemaName(schema);
                    index.setTableName(table);
                    index.setName(rs.getString("constraint_name"));
                    index.setType(rs.getString("constraint_type"));
                    indexes.add(index);
                }
            }
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                List<String> columns = new ArrayList<>();
                String constraintName = null;
                
                while (rs.next()) {
                    constraintName = rs.getString("constraint_name");
                    columns.add(rs.getString("column_name"));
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
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("table_name"));
                    view.setDefinition(rs.getString("view_definition"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_ROUTINES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("routine_name"));
                    procedure.setType(rs.getString("routine_type"));
                    procedure.setReturnType(rs.getString("return_type"));
                    procedure.setDefinition(rs.getString("routine_definition"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = "SELECT SUM(num_docs) as row_count, SUM(size) as data_length " +
                      "FROM sys.shards " +
                      "WHERE schema_name = ? AND table_name = ? AND \"primary\" = true";
        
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
        String query = String.format(CrateDBQueries.GET_TABLE_DDL, schema, table);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                return rs.getString(1);
            }
        }
        
        return null;
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_VIEWS + " AND table_name = ?")) {
            stmt.setString(1, schema);
            stmt.setString(2, view);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return "CREATE VIEW \"" + schema + "\".\"" + view + "\" AS\n" + 
                           rs.getString("view_definition");
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(CrateDBQueries.GET_ROUTINES + " AND routine_name = ?")) {
            stmt.setString(1, schema);
            stmt.setString(2, procedure);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("routine_definition");
                }
            }
        }
        
        return null;
    }
}
