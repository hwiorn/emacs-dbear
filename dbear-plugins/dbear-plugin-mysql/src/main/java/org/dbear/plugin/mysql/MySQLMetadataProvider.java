package org.dbear.plugin.mysql;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;

/**
 * MySQL/MariaDB metadata provider using information_schema.
 * Works with MySQL 5.7+, 8.x and MariaDB 10.x, 11.x.
 */
public class MySQLMetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(MySQLMetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(MySQLQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog(rs.getString("SCHEMA_NAME"));
                catalog.setCharacterSet(rs.getString("DEFAULT_CHARACTER_SET_NAME"));
                catalog.setCollation(rs.getString("DEFAULT_COLLATION_NAME"));
                catalogs.add(catalog);
            }
        } catch (SQLException e) {
            log.warn("Failed to get databases: {}", e.getMessage());
            // Fallback to current database
            try {
                String currentDb = conn.getCatalog();
                if (currentDb != null && !currentDb.isEmpty()) {
                    catalogs.add(new Catalog(currentDb));
                }
            } catch (SQLException ignored) {}
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) {
        // MySQL uses database/catalog interchangeably, no separate schema concept
        // Return a single "default" schema representing the database
        List<Schema> schemas = new ArrayList<>();
        
        if (catalog != null) {
            Schema schema = new Schema(catalog, catalog);
            schema.setDescription("Database: " + catalog);
            schemas.add(schema);
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) {
        List<Table> tables = new ArrayList<>();
        String dbName = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_TABLES)) {
            stmt.setString(1, dbName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String tableName = rs.getString("TABLE_NAME");
                    Table table = new Table(tableName, dbName, dbName);
                    
                    String tableType = rs.getString("TABLE_TYPE");
                    table.setTableType(mapTableType(tableType));
                    table.setProperty("engine", rs.getString("ENGINE"));
                    table.setRowCount(rs.getLong("TABLE_ROWS"));
                    table.setDataSize(rs.getLong("DATA_LENGTH"));
                    table.setIndexSize(rs.getLong("INDEX_LENGTH"));
                    table.setProperty("collation", rs.getString("TABLE_COLLATION"));
                    table.setDescription(rs.getString("TABLE_COMMENT"));
                    
                    Timestamp createTime = rs.getTimestamp("CREATE_TIME");
                    if (createTime != null) {
                        table.setProperty("createTime", createTime.toInstant());
                    }
                    
                    Timestamp updateTime = rs.getTimestamp("UPDATE_TIME");
                    if (updateTime != null) {
                        table.setProperty("updateTime", updateTime.toInstant());
                    }
                    
                    long autoIncrement = rs.getLong("AUTO_INCREMENT");
                    if (!rs.wasNull()) {
                        table.setProperty("autoIncrement", autoIncrement);
                    }
                    
                    tables.add(table);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get tables for {}: {}", dbName, e.getMessage());
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) {
        List<Column> columns = new ArrayList<>();
        String dbName = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_COLUMNS)) {
            stmt.setString(1, dbName);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("COLUMN_NAME");
                    Column column = new Column(columnName, table, dbName, dbName);
                    
                    column.setOrdinalPosition(rs.getInt("ORDINAL_POSITION"));
                    column.setDefaultValue(rs.getString("COLUMN_DEFAULT"));
                    column.setNullable("YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")));
                    column.setDataType(rs.getString("DATA_TYPE"));
                    column.setFullTypeName(rs.getString("COLUMN_TYPE"));
                    
                    // Length/precision/scale
                    long charMaxLen = rs.getLong("CHARACTER_MAXIMUM_LENGTH");
                    if (!rs.wasNull()) {
                        column.setLength((int) Math.min(charMaxLen, Integer.MAX_VALUE));
                    }
                    
                    int numPrecision = rs.getInt("NUMERIC_PRECISION");
                    if (!rs.wasNull()) {
                        column.setPrecision(numPrecision);
                    }
                    
                    int numScale = rs.getInt("NUMERIC_SCALE");
                    if (!rs.wasNull()) {
                        column.setScale(numScale);
                    }
                    
                    column.setCharacterSet(rs.getString("CHARACTER_SET_NAME"));
                    column.setCollation(rs.getString("COLLATION_NAME"));
                    column.setDescription(rs.getString("COLUMN_COMMENT"));
                    
                    // Key information
                    String columnKey = rs.getString("COLUMN_KEY");
                    if ("PRI".equals(columnKey)) {
                        column.setPrimaryKey(true);
                    } else if ("UNI".equals(columnKey)) {
                        column.setProperty("unique", true);
                    }
                    
                    // Extra information (auto_increment, generated, etc.)
                    String extra = rs.getString("EXTRA");
                    if (extra != null) {
                        if (extra.contains("auto_increment")) {
                            column.setAutoIncrement(true);
                        }
                        if (extra.contains("VIRTUAL") || extra.contains("STORED") || extra.contains("GENERATED")) {
                            column.setGenerated(true);
                            column.setProperty("generationExpression", rs.getString("GENERATION_EXPRESSION"));
                        }
                        if (extra.contains("DEFAULT_GENERATED")) {
                            column.setProperty("defaultGenerated", true);
                        }
                    }
                    
                    columns.add(column);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get columns for {}.{}: {}", dbName, table, e.getMessage());
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) {
        List<Index> indexes = new ArrayList<>();
        String dbName = catalog != null ? catalog : schema;
        
        // Group index columns by index name
        Map<String, Index> indexMap = new LinkedHashMap<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_INDEXES)) {
            stmt.setString(1, dbName);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String indexName = rs.getString("INDEX_NAME");
                    
                    Index index = indexMap.get(indexName);
                    if (index == null) {
                        index = new Index(indexName, table, dbName, dbName);
                        index.setUnique(!rs.getBoolean("NON_UNIQUE"));
                        index.setPrimary("PRIMARY".equals(indexName));
                        index.setIndexType(mapIndexType(rs.getString("INDEX_TYPE")));
                        index.setDescription(rs.getString("INDEX_COMMENT"));
                        
                        String isVisible = rs.getString("IS_VISIBLE");
                        if (isVisible != null) {
                            index.setProperty("visible", "YES".equals(isVisible));
                        }
                        
                        indexMap.put(indexName, index);
                    }
                    
                    // Add column
                    String columnName = rs.getString("COLUMN_NAME");
                    String expression = rs.getString("EXPRESSION");
                    
                    Index.IndexColumn col;
                    if (expression != null && !expression.isEmpty()) {
                        col = new Index.IndexColumn(expression);
                        col.setExpression(expression);
                    } else {
                        col = new Index.IndexColumn(columnName);
                    }
                    
                    col.setOrdinalPosition(rs.getInt("SEQ_IN_INDEX"));
                    
                    String collation = rs.getString("COLLATION");
                    if ("D".equals(collation)) {
                        col.setAscending(false);
                    }
                    
                    int subPart = rs.getInt("SUB_PART");
                    if (!rs.wasNull()) {
                        index.setProperty("prefixLength_" + columnName, subPart);
                    }
                    
                    index.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get indexes for {}.{}: {}", dbName, table, e.getMessage());
        }
        
        indexes.addAll(indexMap.values());
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) {
        List<Constraint> constraints = new ArrayList<>();
        String dbName = catalog != null ? catalog : schema;
        
        // Group constraint columns by constraint name
        Map<String, Constraint> constraintMap = new LinkedHashMap<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_CONSTRAINTS)) {
            stmt.setString(1, dbName);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTRAINT_NAME");
                    String constraintType = rs.getString("CONSTRAINT_TYPE");
                    
                    Constraint constraint = constraintMap.get(constraintName);
                    if (constraint == null) {
                        constraint = new Constraint(constraintName, table, dbName, dbName);
                        constraint.setConstraintType(mapConstraintType(constraintType));
                        
                        if ("FOREIGN KEY".equals(constraintType)) {
                            constraint.setReferencedTableSchema(rs.getString("REFERENCED_TABLE_SCHEMA"));
                            constraint.setReferencedTableName(rs.getString("REFERENCED_TABLE_NAME"));
                            constraint.setOnUpdate(mapReferentialAction(rs.getString("UPDATE_RULE")));
                            constraint.setOnDelete(mapReferentialAction(rs.getString("DELETE_RULE")));
                        }
                        
                        constraintMap.put(constraintName, constraint);
                    }
                    
                    // Add column
                    String columnName = rs.getString("COLUMN_NAME");
                    if (columnName != null) {
                        Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(columnName);
                        col.setOrdinalPosition(rs.getInt("ORDINAL_POSITION"));
                        
                        String refColumn = rs.getString("REFERENCED_COLUMN_NAME");
                        if (refColumn != null) {
                            col.setReferencedColumnName(refColumn);
                        }
                        
                        constraint.addColumn(col);
                    }
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get constraints for {}.{}: {}", dbName, table, e.getMessage());
        }
        
        // Try to get check constraints (MySQL 8.0.16+)
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_CHECK_CONSTRAINTS)) {
            stmt.setString(1, dbName);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTRAINT_NAME");
                    Constraint constraint = constraintMap.get(constraintName);
                    if (constraint == null) {
                        constraint = new Constraint(constraintName, table, dbName, dbName);
                        constraint.setConstraintType(Constraint.ConstraintType.CHECK);
                        constraintMap.put(constraintName, constraint);
                    }
                    constraint.setCheckExpression(rs.getString("CHECK_CLAUSE"));
                }
            }
        } catch (SQLException e) {
            // CHECK_CONSTRAINTS table may not exist in older MySQL versions
            log.debug("Check constraints not available: {}", e.getMessage());
        }
        
        constraints.addAll(constraintMap.values());
        return constraints;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) {
        List<Procedure> procedures = new ArrayList<>();
        String dbName = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_PROCEDURES)) {
            stmt.setString(1, dbName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String procName = rs.getString("ROUTINE_NAME");
                    Procedure proc = new Procedure(procName, dbName, dbName);
                    
                    String routineType = rs.getString("ROUTINE_TYPE");
                    proc.setProcedureType("FUNCTION".equals(routineType) 
                        ? Procedure.ProcedureType.FUNCTION 
                        : Procedure.ProcedureType.PROCEDURE);
                    
                    proc.setReturnType(rs.getString("DTD_IDENTIFIER"));
                    proc.setSource(rs.getString("ROUTINE_DEFINITION"));
                    proc.setDescription(rs.getString("ROUTINE_COMMENT"));
                    
                    proc.setProperty("isDeterministic", "YES".equals(rs.getString("IS_DETERMINISTIC")));
                    proc.setProperty("sqlDataAccess", rs.getString("SQL_DATA_ACCESS"));
                    proc.setProperty("securityType", rs.getString("SECURITY_TYPE"));
                    proc.setProperty("definer", rs.getString("DEFINER"));
                    
                    Timestamp created = rs.getTimestamp("CREATED");
                    if (created != null) {
                        proc.setProperty("created", created.toInstant());
                    }
                    
                    Timestamp lastAltered = rs.getTimestamp("LAST_ALTERED");
                    if (lastAltered != null) {
                        proc.setProperty("lastAltered", lastAltered.toInstant());
                    }
                    
                    procedures.add(proc);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get procedures for {}: {}", dbName, e.getMessage());
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) {
        // MySQL doesn't have native sequences (until MariaDB 10.3+)
        // AUTO_INCREMENT is used instead
        // For MariaDB, we could query information_schema.sequences if available
        return new ArrayList<>();
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) {
        List<Trigger> triggers = new ArrayList<>();
        String dbName = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_TRIGGERS)) {
            stmt.setString(1, dbName);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String triggerName = rs.getString("TRIGGER_NAME");
                    Trigger trigger = new Trigger(triggerName, table, dbName, dbName);
                    
                    // Timing
                    String timing = rs.getString("ACTION_TIMING");
                    trigger.setTiming(mapTriggerTiming(timing));
                    
                    // Event
                    String event = rs.getString("EVENT_MANIPULATION");
                    trigger.setEvent(mapTriggerEvent(event));
                    
                    trigger.setSource(rs.getString("ACTION_STATEMENT"));
                    trigger.setEnabled(true); // MySQL triggers are always enabled
                    trigger.setProperty("definer", rs.getString("DEFINER"));
                    trigger.setProperty("actionOrder", rs.getInt("ACTION_ORDER"));
                    
                    String condition = rs.getString("ACTION_CONDITION");
                    if (condition != null) {
                        trigger.setProperty("condition", condition);
                    }
                    
                    Timestamp created = rs.getTimestamp("CREATED");
                    if (created != null) {
                        trigger.setProperty("created", created.toInstant());
                    }
                    
                    triggers.add(trigger);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get triggers for {}.{}: {}", dbName, table, e.getMessage());
        }
        
        return triggers;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) {
        List<View> views = new ArrayList<>();
        String dbName = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_VIEWS)) {
            stmt.setString(1, dbName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String viewName = rs.getString("TABLE_NAME");
                    View view = new View(viewName, dbName, dbName);
                    
                    view.setViewType(View.ViewType.VIEW);
                    view.setDefinition(rs.getString("VIEW_DEFINITION"));
                    view.setUpdatable("YES".equals(rs.getString("IS_UPDATABLE")));
                    
                    view.setProperty("checkOption", rs.getString("CHECK_OPTION"));
                    view.setProperty("definer", rs.getString("DEFINER"));
                    view.setProperty("securityType", rs.getString("SECURITY_TYPE"));
                    view.setProperty("characterSetClient", rs.getString("CHARACTER_SET_CLIENT"));
                    view.setProperty("collationConnection", rs.getString("COLLATION_CONNECTION"));
                    
                    views.add(view);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get views for {}: {}", dbName, e.getMessage());
        }
        
        return views;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) {
        String dbName = catalog != null ? catalog : schema;
        String sql = String.format(MySQLQueries.GET_TABLE_DDL, dbName, table);
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                return rs.getString(2); // Second column is the CREATE TABLE statement
            }
        } catch (SQLException e) {
            log.warn("Failed to get DDL for {}.{}: {}", dbName, table, e.getMessage());
        }
        
        return null;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) {
        String dbName = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(MySQLQueries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, dbName);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics(table, dbName, dbName);
                    stats.setRowCount(rs.getLong("TABLE_ROWS"));
                    stats.setDataSize(rs.getLong("DATA_LENGTH"));
                    stats.setIndexSize(rs.getLong("INDEX_LENGTH"));
                    stats.setTotalSize(rs.getLong("DATA_LENGTH") + rs.getLong("INDEX_LENGTH"));
                    
                    stats.setProperty("avgRowLength", rs.getLong("AVG_ROW_LENGTH"));
                    stats.setProperty("maxDataLength", rs.getLong("MAX_DATA_LENGTH"));
                    stats.setProperty("dataFree", rs.getLong("DATA_FREE"));
                    
                    long autoIncrement = rs.getLong("AUTO_INCREMENT");
                    if (!rs.wasNull()) {
                        stats.setProperty("autoIncrement", autoIncrement);
                    }
                    
                    Timestamp createTime = rs.getTimestamp("CREATE_TIME");
                    if (createTime != null) {
                        stats.setProperty("createTime", createTime.toInstant());
                    }
                    
                    Timestamp updateTime = rs.getTimestamp("UPDATE_TIME");
                    if (updateTime != null) {
                        stats.setProperty("updateTime", updateTime.toInstant());
                    }
                    
                    Timestamp checkTime = rs.getTimestamp("CHECK_TIME");
                    if (checkTime != null) {
                        stats.setProperty("checkTime", checkTime.toInstant());
                    }
                    
                    return stats;
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get statistics for {}.{}: {}", dbName, table, e.getMessage());
        }
        
        return null;
    }
    
    // Helper methods
    
    private Table.TableType mapTableType(String tableType) {
        if (tableType == null) return Table.TableType.TABLE;
        return switch (tableType.toUpperCase()) {
            case "BASE TABLE" -> Table.TableType.TABLE;
            case "VIEW" -> Table.TableType.VIEW;
            case "SYSTEM VIEW" -> Table.TableType.SYSTEM_VIEW;
            case "TEMPORARY" -> Table.TableType.TEMPORARY;
            default -> Table.TableType.TABLE;
        };
    }
    
    private Index.IndexType mapIndexType(String indexType) {
        if (indexType == null) return Index.IndexType.BTREE;
        return switch (indexType.toUpperCase()) {
            case "BTREE" -> Index.IndexType.BTREE;
            case "HASH" -> Index.IndexType.HASH;
            case "FULLTEXT" -> Index.IndexType.FULLTEXT;
            case "SPATIAL", "RTREE" -> Index.IndexType.SPATIAL;
            default -> Index.IndexType.OTHER;
        };
    }
    
    private Constraint.ConstraintType mapConstraintType(String constraintType) {
        if (constraintType == null) return Constraint.ConstraintType.CHECK;
        return switch (constraintType.toUpperCase()) {
            case "PRIMARY KEY" -> Constraint.ConstraintType.PRIMARY_KEY;
            case "FOREIGN KEY" -> Constraint.ConstraintType.FOREIGN_KEY;
            case "UNIQUE" -> Constraint.ConstraintType.UNIQUE;
            case "CHECK" -> Constraint.ConstraintType.CHECK;
            default -> Constraint.ConstraintType.CHECK;
        };
    }
    
    private Constraint.ReferentialAction mapReferentialAction(String action) {
        if (action == null) return Constraint.ReferentialAction.NO_ACTION;
        return switch (action.toUpperCase()) {
            case "CASCADE" -> Constraint.ReferentialAction.CASCADE;
            case "SET NULL" -> Constraint.ReferentialAction.SET_NULL;
            case "SET DEFAULT" -> Constraint.ReferentialAction.SET_DEFAULT;
            case "RESTRICT" -> Constraint.ReferentialAction.RESTRICT;
            case "NO ACTION" -> Constraint.ReferentialAction.NO_ACTION;
            default -> Constraint.ReferentialAction.NO_ACTION;
        };
    }
    
    private Trigger.TriggerTiming mapTriggerTiming(String timing) {
        if (timing == null) return Trigger.TriggerTiming.BEFORE;
        return switch (timing.toUpperCase()) {
            case "BEFORE" -> Trigger.TriggerTiming.BEFORE;
            case "AFTER" -> Trigger.TriggerTiming.AFTER;
            default -> Trigger.TriggerTiming.BEFORE;
        };
    }
    
    private Trigger.TriggerEvent mapTriggerEvent(String event) {
        if (event == null) return Trigger.TriggerEvent.INSERT;
        return switch (event.toUpperCase()) {
            case "INSERT" -> Trigger.TriggerEvent.INSERT;
            case "UPDATE" -> Trigger.TriggerEvent.UPDATE;
            case "DELETE" -> Trigger.TriggerEvent.DELETE;
            default -> Trigger.TriggerEvent.INSERT;
        };
    }
}
