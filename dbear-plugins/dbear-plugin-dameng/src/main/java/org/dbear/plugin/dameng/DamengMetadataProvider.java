package org.dbear.plugin.dameng;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class DamengMetadataProvider implements MetadataProvider {
    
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
             ResultSet rs = stmt.executeQuery(DamengQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setCatalogName(catalog);
                schema.setName(rs.getString("USERNAME"));
                schemas.add(schema);
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("TABLE_NAME"));
                    table.setType("TABLE");
                    table.setRowCount(rs.getLong("NUM_ROWS"));
                    table.setComment(rs.getString("COMMENTS"));
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("COLUMN_NAME"));
                    column.setOrdinalPosition(rs.getInt("COLUMN_ID"));
                    
                    String dataType = rs.getString("DATA_TYPE");
                    int precision = rs.getInt("DATA_PRECISION");
                    int scale = rs.getInt("DATA_SCALE");
                    if (precision > 0) {
                        dataType += "(" + precision + (scale > 0 ? "," + scale : "") + ")";
                    }
                    column.setDataType(dataType);
                    
                    column.setNumericPrecision(precision);
                    column.setNumericScale(scale);
                    column.setNullable("Y".equalsIgnoreCase(rs.getString("NULLABLE")));
                    column.setDefaultValue(rs.getString("DATA_DEFAULT"));
                    column.setComment(rs.getString("COMMENTS"));
                    columns.add(column);
                }
            }
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Index> indexes = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_INDEXES)) {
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
                        index.setUnique("UNIQUE".equalsIgnoreCase(rs.getString("UNIQUENESS")));
                        index.setType(rs.getString("INDEX_TYPE"));
                        currentIndex = indexName;
                    }
                    
                    String colName = rs.getString("COLUMN_NAME");
                    String descend = rs.getString("DESCEND");
                    columns.add(colName + ("DESC".equalsIgnoreCase(descend) ? " DESC" : ""));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_PRIMARY_KEYS)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_UNIQUE_KEYS)) {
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                List<String> refColumns = new ArrayList<>();
                String refTable = null;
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
                        constraint.setDeleteRule(deleteRule);
                        constraints.add(constraint);
                        columns.clear();
                        refColumns.clear();
                    }
                    
                    currentConstraint = constraintName;
                    columns.add(rs.getString("COLUMN_NAME"));
                    refTable = rs.getString("REF_TABLE");
                    refColumns.add(rs.getString("REF_COLUMN"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("VIEW_NAME"));
                    view.setDefinition(rs.getString("TEXT"));
                    view.setComment(rs.getString("COMMENTS"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("OBJECT_NAME"));
                    procedure.setType(rs.getString("OBJECT_TYPE"));
                    procedure.setCreatedAt(rs.getTimestamp("CREATED"));
                    procedure.setModifiedAt(rs.getTimestamp("LAST_DDL_TIME"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("SEQUENCE_NAME"));
                    sequence.setMinValue(rs.getLong("MIN_VALUE"));
                    sequence.setMaxValue(rs.getLong("MAX_VALUE"));
                    sequence.setIncrementBy(rs.getLong("INCREMENT_BY"));
                    sequence.setCycle("Y".equalsIgnoreCase(rs.getString("CYCLE_FLAG")));
                    sequence.setCacheSize(rs.getLong("CACHE_SIZE"));
                    sequence.setCurrentValue(rs.getLong("LAST_NUMBER"));
                    sequences.add(sequence);
                }
            }
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_TRIGGERS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Trigger trigger = new Trigger();
                    trigger.setCatalogName(catalog);
                    trigger.setSchemaName(schema);
                    trigger.setTableName(table);
                    trigger.setName(rs.getString("TRIGGER_NAME"));
                    trigger.setEvent(rs.getString("TRIGGERING_EVENT"));
                    trigger.setTiming(rs.getString("TRIGGER_TYPE"));
                    trigger.setDefinition(rs.getString("TRIGGER_BODY"));
                    triggers.add(trigger);
                }
            }
        }
        
        return triggers;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = "SELECT NUM_ROWS, BLOCKS, AVG_ROW_LEN, LAST_ANALYZED " +
                      "FROM ALL_TABLES WHERE OWNER = ? AND TABLE_NAME = ?";
        
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics();
                    stats.setCatalogName(catalog);
                    stats.setSchemaName(schema);
                    stats.setTableName(table);
                    stats.setRowCount(rs.getLong("NUM_ROWS"));
                    stats.setLastAnalyzed(rs.getTimestamp("LAST_ANALYZED"));
                    return stats;
                }
            }
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = String.format(DamengQueries.GET_TABLE_DDL, table, schema);
        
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
        String query = String.format(DamengQueries.GET_VIEW_DDL, schema, view);
        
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
        StringBuilder ddl = new StringBuilder();
        
        try (PreparedStatement stmt = conn.prepareStatement(DamengQueries.GET_PROCEDURE_SOURCE)) {
            stmt.setString(1, schema);
            stmt.setString(2, procedure);
            stmt.setString(3, "PROCEDURE");
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ddl.append(rs.getString("TEXT"));
                }
            }
        }
        
        return ddl.length() > 0 ? ddl.toString() : null;
    }
}
