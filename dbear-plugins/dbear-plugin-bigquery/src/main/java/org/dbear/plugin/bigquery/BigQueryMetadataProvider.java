package org.dbear.plugin.bigquery;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class BigQueryMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT CATALOG_NAME FROM INFORMATION_SCHEMA.SCHEMATA GROUP BY CATALOG_NAME")) {
            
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
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(BigQueryQueries.GET_DATASETS)) {
            
            while (rs.next()) {
                String catalogName = rs.getString("catalog_name");
                if (catalog == null || catalog.equals(catalogName)) {
                    Schema schema = new Schema();
                    schema.setCatalogName(catalogName);
                    schema.setName(rs.getString("schema_name"));
                    schema.setComment(rs.getString("location"));
                    schema.setCreatedAt(rs.getTimestamp("creation_time"));
                    schemas.add(schema);
                }
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        String query = String.format(BigQueryQueries.GET_TABLES, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("table_name"));
                    table.setType(rs.getString("table_type"));
                    table.setCreatedAt(rs.getTimestamp("creation_time"));
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        String query = String.format(BigQueryQueries.GET_COLUMNS, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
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
                    
                    String isPartitioning = rs.getString("is_partitioning_column");
                    if ("YES".equalsIgnoreCase(isPartitioning)) {
                        column.setComment("Partitioning column");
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
        
        String constraintsQuery = String.format(BigQueryQueries.GET_TABLE_CONSTRAINTS, catalog);
        String columnsQuery = String.format(BigQueryQueries.GET_KEY_COLUMN_USAGE, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(constraintsQuery)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("constraint_name");
                    String constraintType = rs.getString("constraint_type");
                    String enforced = rs.getString("enforced");
                    
                    List<String> columnNames = new ArrayList<>();
                    try (PreparedStatement colStmt = conn.prepareStatement(columnsQuery)) {
                        colStmt.setString(1, schema);
                        colStmt.setString(2, table);
                        
                        try (ResultSet colRs = colStmt.executeQuery()) {
                            while (colRs.next()) {
                                if (constraintName.equals(colRs.getString("constraint_name"))) {
                                    columnNames.add(colRs.getString("column_name"));
                                }
                            }
                        }
                    }
                    
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(constraintName);
                    constraint.setType(constraintType);
                    constraint.setColumnNames(String.join(", ", columnNames));
                    constraint.setComment("Enforced: " + enforced);
                    constraints.add(constraint);
                }
            }
        }
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        String query = String.format(BigQueryQueries.GET_VIEWS, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("table_name"));
                    view.setDefinition(rs.getString("view_definition"));
                    view.setComment("Standard SQL: " + rs.getString("use_standard_sql"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        String query = String.format(BigQueryQueries.GET_ROUTINES, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("routine_name"));
                    procedure.setType(rs.getString("routine_type"));
                    procedure.setDefinition(rs.getString("routine_definition"));
                    procedure.setReturnType(rs.getString("return_type"));
                    procedure.setCreatedAt(rs.getTimestamp("created"));
                    procedure.setModifiedAt(rs.getTimestamp("last_altered"));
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
        String query = String.format(BigQueryQueries.GET_TABLE_STORAGE, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setDataLength(rs.getLong("total_logical_bytes"));
                    return stats;
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        StringBuilder ddl = new StringBuilder();
        ddl.append("CREATE TABLE `").append(catalog).append(".").append(schema).append(".").append(table).append("` (\n");
        
        List<Column> columns = getColumns(conn, catalog, schema, table);
        for (int i = 0; i < columns.size(); i++) {
            Column col = columns.get(i);
            ddl.append("  ").append(col.getName()).append(" ").append(col.getDataType());
            if (!col.isNullable()) {
                ddl.append(" NOT NULL");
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
        String query = String.format(BigQueryQueries.GET_VIEWS, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (view.equals(rs.getString("table_name"))) {
                        return "CREATE VIEW `" + catalog + "." + schema + "." + view + "` AS\n" +
                               rs.getString("view_definition");
                    }
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        String query = String.format(BigQueryQueries.GET_ROUTINES, catalog);
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (procedure.equals(rs.getString("routine_name"))) {
                        return rs.getString("routine_definition");
                    }
                }
            }
        }
        
        return null;
    }
}
