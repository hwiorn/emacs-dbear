package org.dbear.plugin.redshift;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class RedshiftMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(RedshiftQueries.GET_DATABASES)) {
            
            while (rs.next()) {
                Catalog catalog = new Catalog();
                catalog.setName(rs.getString("datname"));
                catalog.setOwner(rs.getString("owner"));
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
             ResultSet rs = stmt.executeQuery(RedshiftQueries.GET_SCHEMAS)) {
            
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
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_TABLES)) {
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
        
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_COLUMNS)) {
            stmt.setString(1, fullTableName);
            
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
                    
                    boolean isDistKey = rs.getBoolean("is_distkey");
                    int sortKeyOrder = rs.getInt("sortkey_order");
                    String encoding = rs.getString("encoding");
                    
                    StringBuilder extras = new StringBuilder();
                    if (isDistKey) extras.append("DISTKEY ");
                    if (sortKeyOrder > 0) extras.append("SORTKEY(").append(sortKeyOrder).append(") ");
                    if (encoding != null && !encoding.isEmpty()) extras.append("ENCODING ").append(encoding);
                    
                    if (extras.length() > 0) {
                        column.setComment((column.getComment() != null ? column.getComment() + " " : "") + extras.toString().trim());
                    }
                    
                    columns.add(column);
                }
            }
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();
        
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, fullTableName);
            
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
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, fullTableName);
            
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
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, fullTableName);
            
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
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("relname"));
                    view.setDefinition(rs.getString("definition"));
                    view.setOwner(rs.getString("owner"));
                    view.setComment(rs.getString("comment"));
                    views.add(view);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_MATERIALIZED_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("relname"));
                    view.setDefinition(rs.getString("definition"));
                    view.setOwner(rs.getString("owner"));
                    view.setComment("MATERIALIZED VIEW - " + rs.getString("comment"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("proname"));
                    procedure.setType(rs.getString("routine_type"));
                    procedure.setArguments(rs.getString("arguments"));
                    procedure.setReturnType(rs.getString("return_type"));
                    procedure.setLanguage(rs.getString("language"));
                    procedure.setOwner(rs.getString("owner"));
                    procedure.setComment(rs.getString("comment"));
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
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_TABLE_STATISTICS)) {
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
                    
                    String distStyle = rs.getString("diststyle");
                    String sortKey = rs.getString("sortkey1");
                    stats.setComment("Distribution: " + distStyle + ", Sort Key: " + sortKey);
                    
                    return stats;
                }
            }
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
            if (!col.isNullable()) {
                ddl.append(" NOT NULL");
            }
            if (col.getDefaultValue() != null) {
                ddl.append(" DEFAULT ").append(col.getDefaultValue());
            }
            if (i < columns.size() - 1) {
                ddl.append(",");
            }
            ddl.append("\n");
        }
        
        ddl.append(")");
        
        return ddl.toString();
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_VIEWS)) {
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
        try (PreparedStatement stmt = conn.prepareStatement(RedshiftQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (procedure.equals(rs.getString("proname"))) {
                        String type = rs.getString("routine_type");
                        String args = rs.getString("arguments");
                        String returnType = rs.getString("return_type");
                        String language = rs.getString("language");
                        
                        return "CREATE " + type + " " + schema + "." + procedure + "(" + args + ")\n" +
                               "RETURNS " + returnType + "\n" +
                               "LANGUAGE " + language;
                    }
                }
            }
        }
        
        return null;
    }
}
