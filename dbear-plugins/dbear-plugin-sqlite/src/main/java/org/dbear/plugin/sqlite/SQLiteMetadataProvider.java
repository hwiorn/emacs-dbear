package org.dbear.plugin.sqlite;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SQLiteMetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(SQLiteMetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        catalogs.add(new Catalog("main"));
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA database_list")) {
            while (rs.next()) {
                String name = rs.getString("name");
                if (!"main".equals(name) && !"temp".equals(name)) {
                    catalogs.add(new Catalog(name));
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get database list: {}", e.getMessage());
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) {
        List<Schema> schemas = new ArrayList<>();
        schemas.add(new Schema("main", catalog));
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) {
        List<Table> tables = new ArrayList<>();
        String sql = """
            SELECT name, type, sql FROM sqlite_master 
            WHERE type IN ('table', 'view') 
            AND name NOT LIKE 'sqlite_%'
            ORDER BY name
            """;
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String name = rs.getString("name");
                String type = rs.getString("type");
                String ddl = rs.getString("sql");
                
                Table table = new Table(name, schema, catalog);
                table.setTableType("view".equals(type) ? Table.TableType.VIEW : Table.TableType.TABLE);
                table.setProperty("ddl", ddl);
                
                tables.add(table);
            }
        } catch (SQLException e) {
            log.warn("Failed to get tables: {}", e.getMessage());
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) {
        List<Column> columns = new ArrayList<>();
        String sql = "PRAGMA table_info('" + escapeIdentifier(table) + "')";
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String name = rs.getString("name");
                Column column = new Column(name, table, schema, catalog);
                
                column.setOrdinalPosition(rs.getInt("cid") + 1);
                String typeName = rs.getString("type");
                column.setDataType(typeName);
                column.setFullTypeName(typeName);
                parseTypeInfo(typeName, column);
                column.setNullable(rs.getInt("notnull") == 0);
                column.setDefaultValue(rs.getString("dflt_value"));
                column.setPrimaryKey(rs.getInt("pk") > 0);
                
                columns.add(column);
            }
        } catch (SQLException e) {
            log.warn("Failed to get columns for {}: {}", table, e.getMessage());
        }
        
        checkAutoIncrement(conn, table, columns);
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) {
        List<Index> indexes = new ArrayList<>();
        
        String listSql = "PRAGMA index_list('" + escapeIdentifier(table) + "')";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(listSql)) {
            while (rs.next()) {
                String indexName = rs.getString("name");
                boolean unique = rs.getInt("unique") == 1;
                String origin = rs.getString("origin");
                
                Index index = new Index(indexName, table, schema, catalog);
                index.setUnique(unique);
                index.setPrimary("pk".equals(origin));
                
                String ddl = getIndexDDL(conn, indexName);
                index.setDdl(ddl);
                
                loadIndexColumns(conn, index);
                
                indexes.add(index);
            }
        } catch (SQLException e) {
            log.warn("Failed to get indexes for {}: {}", table, e.getMessage());
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) {
        List<Constraint> constraints = new ArrayList<>();
        
        addPrimaryKeyConstraint(conn, catalog, schema, table, constraints);
        addForeignKeyConstraints(conn, catalog, schema, table, constraints);
        addUniqueConstraints(conn, catalog, schema, table, constraints);
        
        return constraints;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) {
        List<Trigger> triggers = new ArrayList<>();
        String sql = "SELECT name, sql FROM sqlite_master WHERE type = 'trigger' AND tbl_name = ?";
        
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString("name");
                    String ddl = rs.getString("sql");
                    
                    Trigger trigger = new Trigger(name, table, schema, catalog);
                    trigger.setSource(ddl);
                    parseTriggerInfo(ddl, trigger);
                    
                    triggers.add(trigger);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get triggers for {}: {}", table, e.getMessage());
        }
        
        return triggers;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) {
        List<View> views = new ArrayList<>();
        String sql = "SELECT name, sql FROM sqlite_master WHERE type = 'view' ORDER BY name";
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String name = rs.getString("name");
                String ddl = rs.getString("sql");
                
                View view = new View(name, schema, catalog);
                view.setDefinition(ddl);
                
                views.add(view);
            }
        } catch (SQLException e) {
            log.warn("Failed to get views: {}", e.getMessage());
        }
        
        return views;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) {
        String sql = "SELECT sql FROM sqlite_master WHERE type IN ('table', 'view') AND name = ?";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, table);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("sql");
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get DDL for {}: {}", table, e.getMessage());
        }
        return null;
    }
    
    @Override
    public String getIndexDDL(Connection conn, String catalog, String schema, String table, String index) {
        return getIndexDDL(conn, index);
    }
    
    private String getIndexDDL(Connection conn, String indexName) {
        String sql = "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = ?";
        try (PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, indexName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("sql");
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get index DDL for {}: {}", indexName, e.getMessage());
        }
        return null;
    }
    
    private void loadIndexColumns(Connection conn, Index index) {
        String sql = "PRAGMA index_info('" + escapeIdentifier(index.getName()) + "')";
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String columnName = rs.getString("name");
                if (columnName != null) {
                    Index.IndexColumn col = new Index.IndexColumn(columnName);
                    col.setOrdinalPosition(rs.getInt("seqno") + 1);
                    index.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get index columns for {}: {}", index.getName(), e.getMessage());
        }
    }
    
    private void addPrimaryKeyConstraint(Connection conn, String catalog, String schema, 
                                         String table, List<Constraint> constraints) {
        List<String> pkColumns = new ArrayList<>();
        String sql = "PRAGMA table_info('" + escapeIdentifier(table) + "')";
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                if (rs.getInt("pk") > 0) {
                    pkColumns.add(rs.getString("name"));
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get PK columns: {}", e.getMessage());
        }
        
        if (!pkColumns.isEmpty()) {
            Constraint pk = new Constraint("PRIMARY", table, schema, catalog);
            pk.setConstraintType(Constraint.ConstraintType.PRIMARY_KEY);
            for (int i = 0; i < pkColumns.size(); i++) {
                Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(pkColumns.get(i));
                col.setOrdinalPosition(i + 1);
                pk.addColumn(col);
            }
            constraints.add(pk);
        }
    }
    
    private void addForeignKeyConstraints(Connection conn, String catalog, String schema,
                                          String table, List<Constraint> constraints) {
        String sql = "PRAGMA foreign_key_list('" + escapeIdentifier(table) + "')";
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            int currentId = -1;
            Constraint fk = null;
            
            while (rs.next()) {
                int id = rs.getInt("id");
                
                if (id != currentId) {
                    if (fk != null) {
                        constraints.add(fk);
                    }
                    
                    String refTable = rs.getString("table");
                    fk = new Constraint("fk_" + table + "_" + id, table, schema, catalog);
                    fk.setConstraintType(Constraint.ConstraintType.FOREIGN_KEY);
                    fk.setReferencedTableName(refTable);
                    fk.setReferencedTableSchema(schema);
                    fk.setOnUpdate(mapAction(rs.getString("on_update")));
                    fk.setOnDelete(mapAction(rs.getString("on_delete")));
                    currentId = id;
                }
                
                if (fk != null) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(rs.getString("from"));
                    col.setOrdinalPosition(rs.getInt("seq") + 1);
                    col.setReferencedColumnName(rs.getString("to"));
                    fk.addColumn(col);
                }
            }
            
            if (fk != null) {
                constraints.add(fk);
            }
        } catch (SQLException e) {
            log.debug("Failed to get FK constraints: {}", e.getMessage());
        }
    }
    
    private void addUniqueConstraints(Connection conn, String catalog, String schema,
                                      String table, List<Constraint> constraints) {
        String sql = "PRAGMA index_list('" + escapeIdentifier(table) + "')";
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                if (rs.getInt("unique") == 1 && !"pk".equals(rs.getString("origin"))) {
                    String indexName = rs.getString("name");
                    
                    Constraint unique = new Constraint(indexName, table, schema, catalog);
                    unique.setConstraintType(Constraint.ConstraintType.UNIQUE);
                    
                    String colSql = "PRAGMA index_info('" + escapeIdentifier(indexName) + "')";
                    try (Statement colStmt = conn.createStatement();
                         ResultSet colRs = colStmt.executeQuery(colSql)) {
                        while (colRs.next()) {
                            String colName = colRs.getString("name");
                            if (colName != null) {
                                Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(colName);
                                col.setOrdinalPosition(colRs.getInt("seqno") + 1);
                                unique.addColumn(col);
                            }
                        }
                    }
                    
                    if (!unique.getColumns().isEmpty()) {
                        constraints.add(unique);
                    }
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get unique constraints: {}", e.getMessage());
        }
    }
    
    private void checkAutoIncrement(Connection conn, String table, List<Column> columns) {
        String ddl = getTableDDL(conn, null, null, table);
        if (ddl != null && ddl.toUpperCase().contains("AUTOINCREMENT")) {
            for (Column col : columns) {
                if (col.isPrimaryKey()) {
                    col.setAutoIncrement(true);
                }
            }
        }
    }
    
    private void parseTypeInfo(String typeName, Column column) {
        if (typeName == null || typeName.isEmpty()) {
            return;
        }
        
        Pattern pattern = Pattern.compile("(\\w+)\\s*\\(\\s*(\\d+)\\s*(?:,\\s*(\\d+))?\\s*\\)");
        Matcher matcher = pattern.matcher(typeName);
        
        if (matcher.find()) {
            column.setDataType(matcher.group(1));
            column.setPrecision(Integer.parseInt(matcher.group(2)));
            if (matcher.group(3) != null) {
                column.setScale(Integer.parseInt(matcher.group(3)));
            }
        }
    }
    
    private void parseTriggerInfo(String ddl, Trigger trigger) {
        if (ddl == null) return;
        
        String upper = ddl.toUpperCase();
        
        if (upper.contains("BEFORE")) {
            trigger.setTiming(Trigger.TriggerTiming.BEFORE);
        } else if (upper.contains("AFTER")) {
            trigger.setTiming(Trigger.TriggerTiming.AFTER);
        } else if (upper.contains("INSTEAD OF")) {
            trigger.setTiming(Trigger.TriggerTiming.INSTEAD_OF);
        }
        
        if (upper.contains("INSERT")) {
            trigger.setEvent(Trigger.TriggerEvent.INSERT);
        } else if (upper.contains("UPDATE")) {
            trigger.setEvent(Trigger.TriggerEvent.UPDATE);
        } else if (upper.contains("DELETE")) {
            trigger.setEvent(Trigger.TriggerEvent.DELETE);
        }
        
        trigger.setLevel(upper.contains("FOR EACH ROW") ? 
            Trigger.TriggerLevel.ROW : Trigger.TriggerLevel.STATEMENT);
    }
    
    private Constraint.ReferentialAction mapAction(String action) {
        if (action == null) return Constraint.ReferentialAction.NO_ACTION;
        return switch (action.toUpperCase()) {
            case "CASCADE" -> Constraint.ReferentialAction.CASCADE;
            case "SET NULL" -> Constraint.ReferentialAction.SET_NULL;
            case "SET DEFAULT" -> Constraint.ReferentialAction.SET_DEFAULT;
            case "RESTRICT" -> Constraint.ReferentialAction.RESTRICT;
            default -> Constraint.ReferentialAction.NO_ACTION;
        };
    }
    
    private String escapeIdentifier(String identifier) {
        return identifier.replace("'", "''");
    }
}
