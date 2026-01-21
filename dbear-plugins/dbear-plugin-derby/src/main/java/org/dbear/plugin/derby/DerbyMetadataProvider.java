package org.dbear.plugin.derby;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class DerbyMetadataProvider implements MetadataProvider {
    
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
             ResultSet rs = stmt.executeQuery(DerbyQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setCatalogName(catalog);
                schema.setName(rs.getString("SCHEMANAME"));
                schema.setOwner(rs.getString("AUTHORIZATIONID"));
                schemas.add(schema);
            }
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setCatalogName(catalog);
                    table.setSchemaName(schema);
                    table.setName(rs.getString("TABLENAME"));
                    String tableType = rs.getString("TABLETYPE");
                    table.setType("T".equals(tableType) ? "TABLE" : 
                                 "V".equals(tableType) ? "VIEW" : 
                                 "S".equals(tableType) ? "SYSTEM TABLE" : tableType);
                    tables.add(table);
                }
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setCatalogName(catalog);
                    column.setSchemaName(schema);
                    column.setTableName(table);
                    column.setName(rs.getString("COLUMNNAME"));
                    column.setOrdinalPosition(rs.getInt("COLUMNNUMBER"));
                    column.setDataType(rs.getString("COLUMNDATATYPE"));
                    column.setDefaultValue(rs.getString("COLUMNDEFAULT"));
                    
                    Long autoIncValue = rs.getLong("AUTOINCREMENTVALUE");
                    if (!rs.wasNull()) {
                        column.setAutoIncrement(true);
                        column.setComment("AUTO_INCREMENT start=" + rs.getLong("AUTOINCREMENTSTART") + 
                                        " inc=" + rs.getLong("AUTOINCREMENTINC"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_INDEXES)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Index index = new Index();
                    index.setCatalogName(catalog);
                    index.setSchemaName(schema);
                    index.setTableName(table);
                    index.setName(rs.getString("CONGLOMERATENAME"));
                    index.setDefinition(rs.getString("DESCRIPTOR"));
                    indexes.add(index);
                }
            }
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Constraint> constraints = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_PRIMARY_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                String currentConstraint = null;
                List<String> columns = new ArrayList<>();
                
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTRAINTNAME");
                    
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
                    columns.add(rs.getString("COLUMNNAME"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_UNIQUE_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(rs.getString("CONSTRAINTNAME"));
                    constraint.setType("UNIQUE");
                    constraints.add(constraint);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(rs.getString("CONSTRAINTNAME"));
                    constraint.setType("FOREIGN KEY");
                    constraint.setReferencedTableName(rs.getString("REFTABLENAME"));
                    constraint.setDeleteRule(rs.getString("DELETERULE"));
                    constraint.setUpdateRule(rs.getString("UPDATERULE"));
                    constraints.add(constraint);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_CHECK_CONSTRAINTS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint constraint = new Constraint();
                    constraint.setCatalogName(catalog);
                    constraint.setSchemaName(schema);
                    constraint.setTableName(table);
                    constraint.setName(rs.getString("CONSTRAINTNAME"));
                    constraint.setType("CHECK");
                    constraint.setDefinition(rs.getString("CHECKDEFINITION"));
                    constraints.add(constraint);
                }
            }
        }
        
        return constraints;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setCatalogName(catalog);
                    view.setSchemaName(schema);
                    view.setName(rs.getString("TABLENAME"));
                    view.setDefinition(rs.getString("VIEWDEFINITION"));
                    views.add(view);
                }
            }
        }
        
        return views;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Procedure procedure = new Procedure();
                    procedure.setCatalogName(catalog);
                    procedure.setSchemaName(schema);
                    procedure.setName(rs.getString("ALIAS"));
                    String aliasType = rs.getString("ALIASTYPE");
                    procedure.setType("P".equals(aliasType) ? "PROCEDURE" : "FUNCTION");
                    procedure.setLanguage("Java");
                    procedure.setDefinition(rs.getString("JAVACLASSNAME"));
                    procedures.add(procedure);
                }
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setCatalogName(catalog);
                    sequence.setSchemaName(schema);
                    sequence.setName(rs.getString("SEQUENCENAME"));
                    sequence.setStartValue(rs.getLong("STARTVALUE"));
                    sequence.setMinValue(rs.getLong("MINIMUMVALUE"));
                    sequence.setMaxValue(rs.getLong("MAXIMUMVALUE"));
                    sequence.setIncrementBy(rs.getLong("INCREMENT"));
                    sequence.setCycle("Y".equals(rs.getString("CYCLEOPTION")));
                    sequence.setCurrentValue(rs.getLong("CURRENTVALUE"));
                    sequences.add(sequence);
                }
            }
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_TRIGGERS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Trigger trigger = new Trigger();
                    trigger.setCatalogName(catalog);
                    trigger.setSchemaName(schema);
                    trigger.setTableName(table);
                    trigger.setName(rs.getString("TRIGGERNAME"));
                    trigger.setEvent(rs.getString("EVENT"));
                    trigger.setTiming(rs.getString("FIRINGTIME"));
                    trigger.setDefinition(rs.getString("TRIGGERDEFINITION"));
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
        StringBuilder ddl = new StringBuilder();
        ddl.append("CREATE TABLE ").append(schema).append(".").append(table).append(" (\n");
        
        List<Column> columns = getColumns(conn, catalog, schema, table);
        for (int i = 0; i < columns.size(); i++) {
            Column col = columns.get(i);
            ddl.append("  ").append(col.getName()).append(" ").append(col.getDataType());
            if (col.getDefaultValue() != null) {
                ddl.append(" DEFAULT ").append(col.getDefaultValue());
            }
            if (col.isAutoIncrement()) {
                ddl.append(" GENERATED ALWAYS AS IDENTITY");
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
        try (PreparedStatement stmt = conn.prepareStatement(DerbyQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (view.equals(rs.getString("TABLENAME"))) {
                        return "CREATE VIEW " + schema + "." + view + " AS\n" + rs.getString("VIEWDEFINITION");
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
