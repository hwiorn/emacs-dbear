package org.dbear.plugin.cubrid;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class CUBRIDMetadataProvider implements MetadataProvider {
    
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
             ResultSet rs = stmt.executeQuery(CUBRIDQueries.GET_USERS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setCatalogName(catalog);
                schema.setName(rs.getString("name"));
                schemas.add(schema);
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("class_name"));
                    table.setType("TABLE");
                    table.setComment(rs.getString("comment"));
                    
                    String partitioned = rs.getString("partitioned");
                    if ("YES".equalsIgnoreCase(partitioned)) {
                        table.setComment((table.getComment() != null ? table.getComment() + " " : "") + "[PARTITIONED]");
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
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_COLUMNS)) {
            stmt.setString(1, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("attr_name"));
                    column.setOrdinalPosition(rs.getInt("def_order"));
                    column.setDataType(rs.getString("data_type"));
                    column.setNumericPrecision(rs.getInt("prec"));
                    column.setNumericScale(rs.getInt("scale"));
                    column.setNullable("YES".equalsIgnoreCase(rs.getString("is_nullable")));
                    column.setDefaultValue(rs.getString("default_value"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_INDEXES)) {
            stmt.setString(1, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentIndex = null;
                Index index = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    String indexName = rs.getString("index_name");
                    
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
                        index.setUnique("YES".equalsIgnoreCase(rs.getString("is_unique")));
                        index.setComment(rs.getString("comment"));
                        
                        String type = "BTREE";
                        if ("YES".equalsIgnoreCase(rs.getString("is_reverse"))) {
                            type = "REVERSE";
                        }
                        if ("YES".equalsIgnoreCase(rs.getString("is_primary_key"))) {
                            type = "PRIMARY";
                        }
                        if ("YES".equalsIgnoreCase(rs.getString("is_foreign_key"))) {
                            type = "FOREIGN";
                        }
                        index.setType(type);
                        currentIndex = indexName;
                    }
                    
                    String colName = rs.getString("key_attr_name");
                    String ascDesc = rs.getString("asc_desc");
                    columns.add(colName + ("D".equalsIgnoreCase(ascDesc) ? " DESC" : ""));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, table);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String constraintName = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    constraintName = rs.getString("index_name");
                    columns.add(rs.getString("key_attr_name"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, table);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    String constraintName = rs.getString("index_name");
                    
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
                    columns.add(rs.getString("key_attr_name"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, table);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                List<String> refColumns = new ArrayList<>();
                String refTable = null;
                String updateRule = null;
                String deleteRule = null;
                
                while (rs.next()) {
                    String constraintName = rs.getString("index_name");
                    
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
                    columns.add(rs.getString("key_attr_name"));
                    refTable = rs.getString("ref_class_name");
                    refColumns.add(rs.getString("ref_attr_name"));
                    updateRule = rs.getString("on_update");
                    deleteRule = rs.getString("on_delete");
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
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("class_name"));
                    view.setDefinition(rs.getString("vclass_def"));
                    view.setOwner(rs.getString("owner_name"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("sp_name"));
                    procedure.setType(rs.getString("sp_type"));
                    procedure.setReturnType(rs.getString("return_type"));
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
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_SERIALS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("name"));
                    sequence.setCurrentValue(rs.getLong("current_val"));
                    sequence.setIncrementBy(rs.getLong("increment_val"));
                    sequence.setMinValue(rs.getLong("min_val"));
                    sequence.setMaxValue(rs.getLong("max_val"));
                    sequence.setCycle("1".equals(rs.getString("cyclic")));
                    sequence.setCacheSize(rs.getLong("cached_num"));
                    sequence.setComment(rs.getString("comment"));
                    sequences.add(sequence);
                }
            }
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(CUBRIDQueries.GET_TRIGGERS)) {
            stmt.setString(1, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Trigger trigger = new Trigger();
                    trigger.setCatalogName(catalog);
                    trigger.setSchemaName(schema);
                    trigger.setTableName(table);
                    trigger.setName(rs.getString("name"));
                    trigger.setEvent(rs.getString("event"));
                    trigger.setTiming(rs.getString("action_time"));
                    trigger.setDefinition(rs.getString("action_definition"));
                    trigger.setComment(rs.getString("comment"));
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
        String query = String.format(CUBRIDQueries.GET_TABLE_DDL, table);
        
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
        String query = String.format(CUBRIDQueries.GET_VIEW_DDL, view);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                return "CREATE VIEW [" + view + "] AS\n" + rs.getString(1);
            }
        }
        
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        return null;
    }
}
