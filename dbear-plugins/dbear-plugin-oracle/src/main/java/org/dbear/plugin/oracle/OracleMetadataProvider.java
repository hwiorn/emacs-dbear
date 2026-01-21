package org.dbear.plugin.oracle;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;

public class OracleMetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(OracleMetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT SYS_CONTEXT('USERENV', 'DB_NAME') FROM DUAL")) {
            if (rs.next()) {
                Catalog catalog = new Catalog(rs.getString(1));
                catalogs.add(catalog);
            }
        } catch (SQLException e) {
            log.warn("Failed to get database name: {}", e.getMessage());
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) {
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(OracleQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                String schemaName = rs.getString("USERNAME");
                Schema schema = new Schema(schemaName, catalog);
                schema.setProperty("userId", rs.getLong("USER_ID"));
                schema.setProperty("created", rs.getTimestamp("CREATED"));
                schema.setProperty("accountStatus", rs.getString("ACCOUNT_STATUS"));
                schema.setProperty("defaultTablespace", rs.getString("DEFAULT_TABLESPACE"));
                schema.setProperty("temporaryTablespace", rs.getString("TEMPORARY_TABLESPACE"));
                
                schema.setSystem(isSystemSchema(schemaName));
                schemas.add(schema);
            }
        } catch (SQLException e) {
            log.warn("Failed to get schemas: {}", e.getMessage());
        }
        
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) {
        List<Table> tables = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String tableName = rs.getString("TABLE_NAME");
                    Table table = new Table(tableName, schema, catalog);
                    
                    table.setTableType(determineTableType(rs));
                    table.setTablespace(rs.getString("TABLESPACE_NAME"));
                    table.setRowCount(rs.getLong("NUM_ROWS"));
                    
                    long blocks = rs.getLong("BLOCKS");
                    if (!rs.wasNull()) {
                        table.setDataSize(blocks * 8192L);
                    }
                    
                    table.setProperty("avgRowLen", rs.getLong("AVG_ROW_LEN"));
                    table.setProperty("lastAnalyzed", rs.getTimestamp("LAST_ANALYZED"));
                    table.setProperty("partitioned", "YES".equals(rs.getString("PARTITIONED")));
                    table.setProperty("iotType", rs.getString("IOT_TYPE"));
                    table.setProperty("temporary", "Y".equals(rs.getString("TEMPORARY")));
                    table.setProperty("nested", "YES".equals(rs.getString("NESTED")));
                    table.setProperty("bufferPool", rs.getString("BUFFER_POOL"));
                    table.setProperty("compression", rs.getString("COMPRESSION"));
                    table.setProperty("compressFor", rs.getString("COMPRESS_FOR"));
                    
                    loadTableComment(conn, schema, tableName, table);
                    
                    tables.add(table);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get tables for schema {}: {}", schema, e.getMessage());
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) {
        List<Column> columns = new ArrayList<>();
        
        Map<String, String> comments = loadColumnComments(conn, schema, table);
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("COLUMN_NAME");
                    Column column = new Column(columnName, table, schema, catalog);
                    
                    column.setOrdinalPosition(rs.getInt("COLUMN_ID"));
                    column.setDataType(rs.getString("DATA_TYPE"));
                    
                    String dataTypeMod = rs.getString("DATA_TYPE_MOD");
                    String dataTypeOwner = rs.getString("DATA_TYPE_OWNER");
                    if (dataTypeOwner != null && !dataTypeOwner.isEmpty()) {
                        column.setFullTypeName(dataTypeOwner + "." + rs.getString("DATA_TYPE"));
                    } else {
                        column.setFullTypeName(buildFullTypeName(rs));
                    }
                    
                    column.setLength(rs.getInt("DATA_LENGTH"));
                    
                    int precision = rs.getInt("DATA_PRECISION");
                    if (!rs.wasNull()) {
                        column.setPrecision(precision);
                    }
                    
                    int scale = rs.getInt("DATA_SCALE");
                    if (!rs.wasNull()) {
                        column.setScale(scale);
                    }
                    
                    column.setNullable("Y".equals(rs.getString("NULLABLE")));
                    column.setDefaultValue(rs.getString("DATA_DEFAULT"));
                    
                    int charLength = rs.getInt("CHAR_LENGTH");
                    if (!rs.wasNull()) {
                        column.setProperty("charLength", charLength);
                        column.setProperty("charUsed", rs.getString("CHAR_USED"));
                    }
                    
                    column.setGenerated("YES".equals(rs.getString("VIRTUAL_COLUMN")));
                    column.setProperty("hidden", "YES".equals(rs.getString("HIDDEN_COLUMN")));
                    column.setProperty("defaultOnNull", "YES".equals(rs.getString("DEFAULT_ON_NULL")));
                    column.setAutoIncrement("YES".equals(rs.getString("IDENTITY_COLUMN")));
                    column.setCollation(rs.getString("COLLATION"));
                    
                    column.setDescription(comments.get(columnName));
                    
                    columns.add(column);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get columns for {}.{}: {}", schema, table, e.getMessage());
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) {
        List<Index> indexes = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_INDEXES)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String indexName = rs.getString("INDEX_NAME");
                    Index index = new Index(indexName, table, schema, catalog);
                    
                    index.setIndexType(mapIndexType(rs.getString("INDEX_TYPE")));
                    index.setUnique("UNIQUE".equals(rs.getString("UNIQUENESS")));
                    index.setTablespace(rs.getString("TABLESPACE_NAME"));
                    
                    index.setProperty("compression", rs.getString("COMPRESSION"));
                    index.setProperty("prefixLength", rs.getInt("PREFIX_LENGTH"));
                    index.setProperty("logging", rs.getString("LOGGING"));
                    index.setProperty("status", rs.getString("STATUS"));
                    index.setProperty("partitioned", "YES".equals(rs.getString("PARTITIONED")));
                    index.setProperty("temporary", "Y".equals(rs.getString("TEMPORARY")));
                    index.setProperty("generated", "Y".equals(rs.getString("GENERATED")));
                    index.setProperty("visibility", rs.getString("VISIBILITY"));
                    
                    loadIndexColumns(conn, schema, indexName, index);
                    
                    indexes.add(index);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get indexes for {}.{}: {}", schema, table, e.getMessage());
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) {
        List<Constraint> constraints = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_CONSTRAINTS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTRAINT_NAME");
                    Constraint constraint = new Constraint(constraintName, table, schema, catalog);
                    
                    String constraintType = rs.getString("CONSTRAINT_TYPE");
                    constraint.setConstraintType(mapConstraintType(constraintType));
                    
                    if ("C".equals(constraintType)) {
                        String searchCondition = rs.getString("SEARCH_CONDITION_VC");
                        if (searchCondition == null) {
                            searchCondition = rs.getString("SEARCH_CONDITION");
                        }
                        constraint.setCheckExpression(searchCondition);
                    }
                    
                    if ("R".equals(constraintType)) {
                        constraint.setReferencedTableSchema(rs.getString("R_OWNER"));
                        String refConstraintName = rs.getString("R_CONSTRAINT_NAME");
                        if (refConstraintName != null) {
                            String refTableName = getTableNameForConstraint(conn, 
                                rs.getString("R_OWNER"), refConstraintName);
                            constraint.setReferencedTableName(refTableName);
                        }
                        constraint.setOnDelete(mapDeleteRule(rs.getString("DELETE_RULE")));
                    }
                    
                    constraint.setProperty("status", rs.getString("STATUS"));
                    constraint.setDeferrable("DEFERRABLE".equals(rs.getString("DEFERRABLE")));
                    constraint.setDeferred("DEFERRED".equals(rs.getString("DEFERRED")));
                    constraint.setValidated("VALIDATED".equals(rs.getString("VALIDATED")));
                    constraint.setProperty("generated", rs.getString("GENERATED"));
                    constraint.setProperty("indexOwner", rs.getString("INDEX_OWNER"));
                    constraint.setProperty("indexName", rs.getString("INDEX_NAME"));
                    
                    if ("R".equals(constraintType)) {
                        loadForeignKeyColumns(conn, schema, constraintName, constraint);
                    } else {
                        loadConstraintColumns(conn, schema, constraintName, constraint);
                    }
                    
                    constraints.add(constraint);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get constraints for {}.{}: {}", schema, table, e.getMessage());
        }
        
        return constraints;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String objectName = rs.getString("OBJECT_NAME");
                    String procedureName = rs.getString("PROCEDURE_NAME");
                    String displayName = procedureName != null ? 
                        objectName + "." + procedureName : objectName;
                    
                    Procedure proc = new Procedure(displayName, schema, catalog);
                    
                    String objectType = rs.getString("OBJECT_TYPE");
                    proc.setProcedureType(mapProcedureType(objectType));
                    proc.setProperty("objectName", objectName);
                    proc.setProperty("procedureName", procedureName);
                    proc.setProperty("status", rs.getString("STATUS"));
                    proc.setProperty("created", rs.getTimestamp("CREATED"));
                    proc.setProperty("lastDdlTime", rs.getTimestamp("LAST_DDL_TIME"));
                    
                    procedures.add(proc);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get procedures for schema {}: {}", schema, e.getMessage());
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String seqName = rs.getString("SEQUENCE_NAME");
                    Sequence seq = new Sequence(seqName, schema, catalog);
                    
                    seq.setMinValue(rs.getLong("MIN_VALUE"));
                    seq.setMaxValue(rs.getLong("MAX_VALUE"));
                    seq.setIncrementBy(rs.getLong("INCREMENT_BY"));
                    seq.setCycle("Y".equals(rs.getString("CYCLE_FLAG")));
                    seq.setCacheSize(rs.getLong("CACHE_SIZE"));
                    seq.setProperty("lastNumber", rs.getLong("LAST_NUMBER"));
                    seq.setProperty("ordered", "Y".equals(rs.getString("ORDER_FLAG")));
                    
                    sequences.add(seq);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get sequences for schema {}: {}", schema, e.getMessage());
        }
        
        return sequences;
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) {
        List<Trigger> triggers = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_TRIGGERS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String triggerName = rs.getString("TRIGGER_NAME");
                    Trigger trigger = new Trigger(triggerName, table, schema, catalog);
                    
                    parseTriggerType(rs.getString("TRIGGER_TYPE"), trigger);
                    trigger.setEvent(mapTriggerEvent(rs.getString("TRIGGERING_EVENT")));
                    trigger.setEnabled("ENABLED".equals(rs.getString("STATUS")));
                    trigger.setSource(rs.getString("TRIGGER_BODY"));
                    trigger.setProperty("description", rs.getString("DESCRIPTION"));
                    trigger.setProperty("whenClause", rs.getString("WHEN_CLAUSE"));
                    trigger.setProperty("baseObjectType", rs.getString("BASE_OBJECT_TYPE"));
                    
                    triggers.add(trigger);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get triggers for {}.{}: {}", schema, table, e.getMessage());
        }
        
        return triggers;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String viewName = rs.getString("VIEW_NAME");
                    View view = new View(viewName, schema, catalog);
                    
                    view.setViewType(View.ViewType.VIEW);
                    view.setDefinition(rs.getString("TEXT_VC"));
                    view.setUpdatable("YES".equals(rs.getString("READ_ONLY")) ? false : true);
                    view.setProperty("editioning", "Y".equals(rs.getString("EDITIONING_VIEW")));
                    
                    views.add(view);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get views for schema {}: {}", schema, e.getMessage());
        }
        
        return views;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM, 'STORAGE', FALSE); END;");
            stmt.execute("BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM, 'TABLESPACE', FALSE); END;");
            stmt.execute("BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM, 'SEGMENT_ATTRIBUTES', FALSE); END;");
            
            String sql = String.format(
                "SELECT DBMS_METADATA.GET_DDL('TABLE', '%s', '%s') FROM DUAL", 
                table, schema);
            
            try (ResultSet rs = stmt.executeQuery(sql)) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get DDL for {}.{}: {}", schema, table, e.getMessage());
        }
        
        return null;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) {
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics(table, schema, catalog);
                    stats.setRowCount(rs.getLong("NUM_ROWS"));
                    
                    long blocks = rs.getLong("BLOCKS");
                    if (!rs.wasNull()) {
                        stats.setDataSize(blocks * 8192L);
                    }
                    
                    stats.setProperty("emptyBlocks", rs.getLong("EMPTY_BLOCKS"));
                    stats.setProperty("avgSpace", rs.getLong("AVG_SPACE"));
                    stats.setProperty("chainCount", rs.getLong("CHAIN_CNT"));
                    stats.setProperty("avgRowLen", rs.getLong("AVG_ROW_LEN"));
                    stats.setProperty("sampleSize", rs.getLong("SAMPLE_SIZE"));
                    stats.setLastAnalyzed(rs.getTimestamp("LAST_ANALYZED").toInstant());
                    
                    return stats;
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get statistics for {}.{}: {}", schema, table, e.getMessage());
        }
        
        return null;
    }
    
    private boolean isSystemSchema(String schemaName) {
        return schemaName.equals("SYS") ||
               schemaName.equals("SYSTEM") ||
               schemaName.equals("OUTLN") ||
               schemaName.equals("DBSNMP") ||
               schemaName.equals("WMSYS") ||
               schemaName.equals("XDB") ||
               schemaName.equals("CTXSYS") ||
               schemaName.equals("MDSYS") ||
               schemaName.equals("ORDSYS") ||
               schemaName.equals("ORDDATA") ||
               schemaName.equals("SI_INFORMTN_SCHEMA") ||
               schemaName.equals("OLAPSYS") ||
               schemaName.equals("OWBSYS") ||
               schemaName.equals("OWBSYS_AUDIT") ||
               schemaName.equals("SYSMAN") ||
               schemaName.equals("EXFSYS") ||
               schemaName.equals("DMSYS") ||
               schemaName.equals("TSMSYS") ||
               schemaName.startsWith("APEX_") ||
               schemaName.startsWith("FLOWS_");
    }
    
    private Table.TableType determineTableType(ResultSet rs) throws SQLException {
        String iotType = rs.getString("IOT_TYPE");
        if (iotType != null && !iotType.isEmpty()) {
            return Table.TableType.TABLE;
        }
        
        String temporary = rs.getString("TEMPORARY");
        if ("Y".equals(temporary)) {
            return Table.TableType.TEMPORARY;
        }
        
        String partitioned = rs.getString("PARTITIONED");
        if ("YES".equals(partitioned)) {
            return Table.TableType.PARTITIONED_TABLE;
        }
        
        return Table.TableType.TABLE;
    }
    
    private String buildFullTypeName(ResultSet rs) throws SQLException {
        String dataType = rs.getString("DATA_TYPE");
        int precision = rs.getInt("DATA_PRECISION");
        int scale = rs.getInt("DATA_SCALE");
        int length = rs.getInt("DATA_LENGTH");
        
        StringBuilder typeName = new StringBuilder(dataType);
        
        if (!rs.wasNull() && precision > 0) {
            typeName.append("(").append(precision);
            if (!rs.wasNull() && scale > 0) {
                typeName.append(",").append(scale);
            }
            typeName.append(")");
        } else if (dataType.contains("CHAR") || dataType.contains("RAW")) {
            int charLength = rs.getInt("CHAR_LENGTH");
            if (!rs.wasNull() && charLength > 0) {
                typeName.append("(").append(charLength);
                String charUsed = rs.getString("CHAR_USED");
                if ("C".equals(charUsed)) {
                    typeName.append(" CHAR");
                } else if ("B".equals(charUsed)) {
                    typeName.append(" BYTE");
                }
                typeName.append(")");
            }
        }
        
        return typeName.toString();
    }
    
    private void loadTableComment(Connection conn, String schema, String table, Table tableObj) {
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_TABLE_COMMENTS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    tableObj.setDescription(rs.getString("COMMENTS"));
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get table comment: {}", e.getMessage());
        }
    }
    
    private Map<String, String> loadColumnComments(Connection conn, String schema, String table) {
        Map<String, String> comments = new HashMap<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_COLUMN_COMMENTS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    comments.put(rs.getString("COLUMN_NAME"), rs.getString("COMMENTS"));
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get column comments: {}", e.getMessage());
        }
        
        return comments;
    }
    
    private void loadIndexColumns(Connection conn, String schema, String indexName, Index index) {
        Map<Integer, String> expressions = loadIndexExpressions(conn, schema, indexName);
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_INDEX_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, indexName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    int position = rs.getInt("COLUMN_POSITION");
                    String columnName = rs.getString("COLUMN_NAME");
                    
                    Index.IndexColumn col;
                    String expression = expressions.get(position);
                    if (expression != null) {
                        col = new Index.IndexColumn(expression);
                        col.setExpression(expression);
                    } else {
                        col = new Index.IndexColumn(columnName);
                    }
                    
                    col.setOrdinalPosition(position);
                    col.setAscending(!"DESC".equals(rs.getString("DESCEND")));
                    
                    index.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get index columns: {}", e.getMessage());
        }
    }
    
    private Map<Integer, String> loadIndexExpressions(Connection conn, String schema, String indexName) {
        Map<Integer, String> expressions = new HashMap<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_INDEX_EXPRESSIONS)) {
            stmt.setString(1, schema);
            stmt.setString(2, indexName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    expressions.put(rs.getInt("COLUMN_POSITION"), 
                                  rs.getString("COLUMN_EXPRESSION"));
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get index expressions: {}", e.getMessage());
        }
        
        return expressions;
    }
    
    private void loadConstraintColumns(Connection conn, String schema, String constraintName, 
                                      Constraint constraint) {
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_CONSTRAINT_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, constraintName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(
                        rs.getString("COLUMN_NAME"));
                    col.setOrdinalPosition(rs.getInt("POSITION"));
                    constraint.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get constraint columns: {}", e.getMessage());
        }
    }
    
    private void loadForeignKeyColumns(Connection conn, String schema, String constraintName,
                                      Constraint constraint) {
        try (PreparedStatement stmt = conn.prepareStatement(OracleQueries.GET_FOREIGN_KEY_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, constraintName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(
                        rs.getString("COLUMN_NAME"));
                    col.setOrdinalPosition(rs.getInt("POSITION"));
                    col.setReferencedColumnName(rs.getString("REFERENCED_COLUMN_NAME"));
                    constraint.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get foreign key columns: {}", e.getMessage());
        }
    }
    
    private String getTableNameForConstraint(Connection conn, String owner, String constraintName) {
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT TABLE_NAME FROM ALL_CONSTRAINTS WHERE OWNER = ? AND CONSTRAINT_NAME = ?")) {
            stmt.setString(1, owner);
            stmt.setString(2, constraintName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("TABLE_NAME");
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get table name for constraint: {}", e.getMessage());
        }
        return null;
    }
    
    private Index.IndexType mapIndexType(String indexType) {
        if (indexType == null) return Index.IndexType.BTREE;
        return switch (indexType.toUpperCase()) {
            case "NORMAL" -> Index.IndexType.BTREE;
            case "BITMAP" -> Index.IndexType.BITMAP;
            case "FUNCTION-BASED NORMAL" -> Index.IndexType.BTREE;
            case "FUNCTION-BASED BITMAP" -> Index.IndexType.BITMAP;
            case "CLUSTER" -> Index.IndexType.CLUSTERED;
            case "IOT - TOP" -> Index.IndexType.CLUSTERED;
            case "DOMAIN" -> Index.IndexType.OTHER;
            default -> Index.IndexType.OTHER;
        };
    }
    
    private Constraint.ConstraintType mapConstraintType(String constraintType) {
        if (constraintType == null) return Constraint.ConstraintType.CHECK;
        return switch (constraintType) {
            case "P" -> Constraint.ConstraintType.PRIMARY_KEY;
            case "R" -> Constraint.ConstraintType.FOREIGN_KEY;
            case "U" -> Constraint.ConstraintType.UNIQUE;
            case "C" -> Constraint.ConstraintType.CHECK;
            default -> Constraint.ConstraintType.CHECK;
        };
    }
    
    private Constraint.ReferentialAction mapDeleteRule(String deleteRule) {
        if (deleteRule == null) return Constraint.ReferentialAction.NO_ACTION;
        return switch (deleteRule.toUpperCase()) {
            case "CASCADE" -> Constraint.ReferentialAction.CASCADE;
            case "SET NULL" -> Constraint.ReferentialAction.SET_NULL;
            case "NO ACTION" -> Constraint.ReferentialAction.NO_ACTION;
            default -> Constraint.ReferentialAction.NO_ACTION;
        };
    }
    
    private Procedure.ProcedureType mapProcedureType(String objectType) {
        if (objectType == null) return Procedure.ProcedureType.PROCEDURE;
        return switch (objectType.toUpperCase()) {
            case "FUNCTION" -> Procedure.ProcedureType.FUNCTION;
            case "PROCEDURE" -> Procedure.ProcedureType.PROCEDURE;
            case "PACKAGE" -> Procedure.ProcedureType.PACKAGE;
            default -> Procedure.ProcedureType.PROCEDURE;
        };
    }
    
    private void parseTriggerType(String triggerType, Trigger trigger) {
        if (triggerType == null) return;
        
        if (triggerType.contains("BEFORE")) {
            trigger.setTiming(Trigger.TriggerTiming.BEFORE);
        } else if (triggerType.contains("AFTER")) {
            trigger.setTiming(Trigger.TriggerTiming.AFTER);
        } else if (triggerType.contains("INSTEAD OF")) {
            trigger.setTiming(Trigger.TriggerTiming.INSTEAD_OF);
        }
        
        if (triggerType.contains("EACH ROW")) {
            trigger.setLevel(Trigger.TriggerLevel.ROW);
        } else {
            trigger.setLevel(Trigger.TriggerLevel.STATEMENT);
        }
    }
    
    private Trigger.TriggerEvent mapTriggerEvent(String event) {
        if (event == null) return Trigger.TriggerEvent.INSERT;
        
        String upper = event.toUpperCase();
        if (upper.contains("INSERT")) return Trigger.TriggerEvent.INSERT;
        if (upper.contains("UPDATE")) return Trigger.TriggerEvent.UPDATE;
        if (upper.contains("DELETE")) return Trigger.TriggerEvent.DELETE;
        
        return Trigger.TriggerEvent.INSERT;
    }
}
