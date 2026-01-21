package org.dbear.plugin.yugabytedb;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class YugabyteDBMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(YugabyteDBQueries.GET_DATABASES)) {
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
             ResultSet rs = stmt.executeQuery(YugabyteDBQueries.GET_SCHEMAS)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_TABLES)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_COLUMNS)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_INDEXES)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, fullName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint c = new Constraint();
                    c.setCatalogName(catalog);
                    c.setSchemaName(schema);
                    c.setTableName(table);
                    c.setName(rs.getString("conname"));
                    c.setType("PRIMARY KEY");
                    c.setDefinition(rs.getString("definition"));
                    constraints.add(c);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, fullName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint c = new Constraint();
                    c.setCatalogName(catalog);
                    c.setSchemaName(schema);
                    c.setTableName(table);
                    c.setName(rs.getString("conname"));
                    c.setType("UNIQUE");
                    c.setDefinition(rs.getString("definition"));
                    constraints.add(c);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, fullName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint c = new Constraint();
                    c.setCatalogName(catalog);
                    c.setSchemaName(schema);
                    c.setTableName(table);
                    c.setName(rs.getString("conname"));
                    c.setType("FOREIGN KEY");
                    c.setDefinition(rs.getString("definition"));
                    c.setReferencedTableName(rs.getString("referenced_table"));
                    constraints.add(c);
                }
            }
        }
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_VIEWS)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_FUNCTIONS)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure p = new Procedure();
                    p.setCatalogName(catalog);
                    p.setSchemaName(schema);
                    p.setName(rs.getString("proname"));
                    p.setType("FUNCTION");
                    p.setArguments(rs.getString("arguments"));
                    p.setReturnType(rs.getString("return_type"));
                    p.setLanguage(rs.getString("language"));
                    procedures.add(p);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence s = new Sequence();
                    s.setCatalogName(catalog);
                    s.setSchemaName(schema);
                    s.setName(rs.getString("sequence_name"));
                    sequences.add(s);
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
        String fullName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_TABLE_PROPERTIES)) {
            stmt.setString(1, fullName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setComment("Tablets: " + rs.getInt("num_tablets") + 
                                   ", Hash keys: " + rs.getInt("num_hash_key_columns") +
                                   ", Colocated: " + rs.getBoolean("is_colocated"));
                    return stats;
                }
            }
        } catch (SQLException ignored) {
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        StringBuilder ddl = new StringBuilder();
        ddl.append("CREATE TABLE ").append(schema).append(".").append(table).append(" (\n");
        
        List<Column> columns = getColumns(conn, catalog, schema, table);
        for (int i = 0; i < columns.size(); i++) {
            Column col = columns.get(i);
            ddl.append("  ").append(col.getName()).append(" ").append(col.getDataType());
            if (!col.isNullable()) ddl.append(" NOT NULL");
            if (col.getDefaultValue() != null) ddl.append(" DEFAULT ").append(col.getDefaultValue());
            if (i < columns.size() - 1) ddl.append(",");
            ddl.append("\n");
        }
        
        ddl.append(")");
        return ddl.toString();
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(YugabyteDBQueries.GET_VIEWS)) {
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
