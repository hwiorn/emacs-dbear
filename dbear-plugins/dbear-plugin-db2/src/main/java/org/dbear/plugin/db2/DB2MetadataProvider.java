package org.dbear.plugin.db2;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;

public class DB2MetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(DB2MetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        
        try {
            String currentCatalog = conn.getCatalog();
            if (currentCatalog != null && !currentCatalog.isEmpty()) {
                Catalog catalog = new Catalog(currentCatalog);
                catalogs.add(catalog);
            }
        } catch (SQLException e) {
            log.warn("Failed to get catalog: {}", e.getMessage());
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) {
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(DB2Queries.GET_SCHEMAS)) {
            while (rs.next()) {
                String schemaName = rs.getString("SCHEMANAME").trim();
                Schema schema = new Schema(schemaName, catalog);
                schema.setOwner(rs.getString("OWNER"));
                schema.setDescription(rs.getString("REMARKS"));
                schema.setProperty("definer", rs.getString("DEFINER"));
                schema.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_TABLES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String tableName = rs.getString("TABNAME").trim();
                    Table table = new Table(tableName, schema, catalog);
                    
                    String type = rs.getString("TYPE");
                    table.setTableType(mapTableType(type));
                    table.setTablespace(rs.getString("TBSPACE"));
                    table.setRowCount(rs.getLong("CARD"));
                    table.setDescription(rs.getString("REMARKS"));
                    
                    long npages = rs.getLong("NPAGES");
                    if (!rs.wasNull() && npages > 0) {
                        table.setDataSize(npages * 4096L);
                    }
                    
                    table.setProperty("status", rs.getString("STATUS"));
                    table.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
                    table.setProperty("alterTime", rs.getTimestamp("ALTER_TIME"));
                    table.setProperty("statsTime", rs.getTimestamp("STATS_TIME"));
                    table.setProperty("fpages", rs.getLong("FPAGES"));
                    table.setProperty("overflow", rs.getLong("OVERFLOW"));
                    table.setProperty("indexTbspace", rs.getString("INDEX_TBSPACE"));
                    table.setProperty("longTbspace", rs.getString("LONG_TBSPACE"));
                    table.setProperty("compression", rs.getString("COMPRESSION"));
                    table.setProperty("volatile", rs.getString("VOLATILE"));
                    table.setProperty("locksize", rs.getString("LOCKSIZE"));
                    table.setProperty("tableorg", rs.getString("TABLEORG"));
                    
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("COLNAME").trim();
                    Column column = new Column(columnName, table, schema, catalog);
                    
                    column.setOrdinalPosition(rs.getInt("COLNO") + 1);
                    column.setDataType(rs.getString("TYPENAME").trim());
                    column.setFullTypeName(buildFullTypeName(rs));
                    
                    int length = rs.getInt("LENGTH");
                    if (!rs.wasNull()) {
                        column.setLength(length);
                    }
                    
                    int scale = rs.getInt("SCALE");
                    if (!rs.wasNull()) {
                        column.setScale(scale);
                    }
                    
                    column.setNullable("Y".equals(rs.getString("NULLS")));
                    column.setDefaultValue(rs.getString("DEFAULT"));
                    column.setDescription(rs.getString("REMARKS"));
                    column.setCollation(rs.getString("COLLATIONNAME"));
                    
                    String identity = rs.getString("IDENTITY");
                    column.setAutoIncrement("Y".equals(identity));
                    
                    String generated = rs.getString("GENERATED");
                    column.setGenerated(generated != null && !generated.trim().isEmpty() && !" ".equals(generated));
                    
                    if (column.isGenerated()) {
                        column.setGenerationExpression(rs.getString("TEXT"));
                    }
                    
                    column.setProperty("hidden", rs.getString("HIDDEN"));
                    column.setProperty("codepage", rs.getInt("CODEPAGE"));
                    column.setProperty("colcard", rs.getLong("COLCARD"));
                    column.setProperty("avgcollen", rs.getInt("AVGCOLLEN"));
                    column.setProperty("keyseq", rs.getInt("KEYSEQ"));
                    column.setProperty("compress", rs.getString("COMPRESS"));
                    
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_INDEXES)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String indexName = rs.getString("INDNAME").trim();
                    String indexSchema = rs.getString("INDSCHEMA").trim();
                    Index index = new Index(indexName, table, schema, catalog);
                    
                    String uniqueRule = rs.getString("UNIQUERULE");
                    index.setUnique("U".equals(uniqueRule) || "P".equals(uniqueRule));
                    index.setPrimary("P".equals(uniqueRule));
                    index.setClustered("Y".equals(rs.getString("CLUSTERED")));
                    
                    index.setIndexType(mapIndexType(rs.getString("INDEXTYPE")));
                    index.setDescription(rs.getString("REMARKS"));
                    
                    index.setProperty("indexSchema", indexSchema);
                    index.setProperty("colcount", rs.getInt("COLCOUNT"));
                    index.setProperty("uniqueColcount", rs.getInt("UNIQUE_COLCOUNT"));
                    index.setProperty("pctfree", rs.getInt("PCTFREE"));
                    index.setProperty("reverseScans", rs.getString("REVERSE_SCANS"));
                    index.setProperty("compression", rs.getString("COMPRESSION"));
                    index.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
                    index.setProperty("statsTime", rs.getTimestamp("STATS_TIME"));
                    index.setProperty("density", rs.getDouble("DENSITY"));
                    index.setProperty("clusterratio", rs.getDouble("CLUSTERRATIO"));
                    index.setProperty("nleaf", rs.getLong("NLEAF"));
                    index.setProperty("nlevels", rs.getInt("NLEVELS"));
                    index.setProperty("fullkeycard", rs.getLong("FULLKEYCARD"));
                    
                    loadIndexColumns(conn, indexSchema, indexName, index);
                    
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
        
        Map<String, String> checkDefinitions = loadCheckConstraints(conn, schema, table);
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_CONSTRAINTS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTNAME").trim();
                    Constraint constraint = new Constraint(constraintName, table, schema, catalog);
                    
                    String type = rs.getString("TYPE");
                    constraint.setConstraintType(mapConstraintType(type));
                    constraint.setDescription(rs.getString("REMARKS"));
                    constraint.setProperty("enforced", rs.getString("ENFORCED"));
                    constraint.setProperty("checkExistingData", rs.getString("CHECKEXISTINGDATA"));
                    constraint.setProperty("enableQueryOpt", rs.getString("ENABLEQUERYOPT"));
                    constraint.setProperty("definer", rs.getString("DEFINER"));
                    
                    if ("K".equals(type)) {
                        constraint.setCheckExpression(checkDefinitions.get(constraintName));
                    } else {
                        loadKeyColumns(conn, schema, constraintName, constraint);
                    }
                    
                    constraints.add(constraint);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get constraints for {}.{}: {}", schema, table, e.getMessage());
        }
        
        loadForeignKeys(conn, catalog, schema, table, constraints);
        
        return constraints;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String procName = rs.getString("PROCNAME").trim();
                    Procedure proc = new Procedure(procName, schema, catalog);
                    
                    proc.setProcedureType(Procedure.ProcedureType.PROCEDURE);
                    proc.setLanguage(rs.getString("LANGUAGE"));
                    proc.setDescription(rs.getString("REMARKS"));
                    
                    proc.setProperty("specificName", rs.getString("SPECIFICNAME"));
                    proc.setProperty("definer", rs.getString("DEFINER"));
                    proc.setProperty("parmCount", rs.getInt("PARM_COUNT"));
                    proc.setProperty("dialect", rs.getString("DIALECT"));
                    proc.setProperty("deterministic", rs.getString("DETERMINISTIC"));
                    proc.setProperty("externalAction", rs.getString("EXTERNAL_ACTION"));
                    proc.setProperty("fenced", rs.getString("FENCED"));
                    proc.setProperty("resultSets", rs.getInt("RESULT_SETS"));
                    proc.setProperty("containsSql", rs.getString("CONTAINS_SQL"));
                    proc.setProperty("valid", rs.getString("VALID"));
                    proc.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
                    proc.setProperty("alterTime", rs.getTimestamp("ALTER_TIME"));
                    
                    procedures.add(proc);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get procedures for schema {}: {}", schema, e.getMessage());
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_FUNCTIONS)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String funcName = rs.getString("FUNCNAME").trim();
                    Procedure func = new Procedure(funcName, schema, catalog);
                    
                    String type = rs.getString("TYPE");
                    func.setProcedureType(mapFunctionType(type));
                    func.setReturnType(rs.getString("RETURN_TYPENAME"));
                    func.setLanguage(rs.getString("LANGUAGE"));
                    func.setDescription(rs.getString("REMARKS"));
                    
                    func.setProperty("specificName", rs.getString("SPECIFICNAME"));
                    func.setProperty("definer", rs.getString("DEFINER"));
                    func.setProperty("parmCount", rs.getInt("PARM_COUNT"));
                    func.setProperty("deterministic", rs.getString("DETERMINISTIC"));
                    func.setProperty("valid", rs.getString("VALID"));
                    func.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
                    
                    procedures.add(func);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get functions for schema {}: {}", schema, e.getMessage());
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) {
        List<Sequence> sequences = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String seqName = rs.getString("SEQNAME").trim();
                    Sequence seq = new Sequence(seqName, schema, catalog);
                    
                    seq.setStartValue(rs.getLong("START"));
                    seq.setIncrementBy(rs.getLong("INCREMENT"));
                    seq.setMinValue(rs.getLong("MINVALUE"));
                    seq.setMaxValue(rs.getLong("MAXVALUE"));
                    seq.setCycle("Y".equals(rs.getString("CYCLE")));
                    seq.setCacheSize(rs.getLong("CACHE"));
                    seq.setDescription(rs.getString("REMARKS"));
                    
                    seq.setProperty("seqType", rs.getString("SEQTYPE"));
                    seq.setProperty("order", rs.getString("ORDER"));
                    seq.setProperty("precision", rs.getInt("PRECISION"));
                    seq.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
                    seq.setProperty("alterTime", rs.getTimestamp("ALTER_TIME"));
                    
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_TRIGGERS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String triggerName = rs.getString("TRIGNAME").trim();
                    Trigger trigger = new Trigger(triggerName, table, schema, catalog);
                    
                    String trigTime = rs.getString("TRIGTIME");
                    trigger.setTiming(mapTriggerTiming(trigTime));
                    
                    String trigEvent = rs.getString("TRIGEVENT");
                    trigger.setEvent(mapTriggerEvent(trigEvent));
                    
                    String granularity = rs.getString("GRANULARITY");
                    trigger.setLevel("R".equals(granularity) ? Trigger.TriggerLevel.ROW : Trigger.TriggerLevel.STATEMENT);
                    
                    trigger.setEnabled("Y".equals(rs.getString("ENABLED")));
                    trigger.setSource(rs.getString("TEXT"));
                    trigger.setProperty("valid", rs.getString("VALID"));
                    trigger.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
                    trigger.setProperty("definer", rs.getString("DEFINER"));
                    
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
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_VIEWS)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String viewName = rs.getString("VIEWNAME").trim();
                    View view = new View(viewName, schema, catalog);
                    
                    view.setViewType(View.ViewType.VIEW);
                    view.setDefinition(rs.getString("TEXT"));
                    view.setUpdatable(!"N".equals(rs.getString("READONLY")));
                    view.setDescription(rs.getString("REMARKS"));
                    
                    view.setProperty("viewcheck", rs.getString("VIEWCHECK"));
                    view.setProperty("valid", rs.getString("VALID"));
                    view.setProperty("createTime", rs.getTimestamp("CREATE_TIME"));
                    view.setProperty("alterTime", rs.getTimestamp("ALTER_TIME"));
                    view.setProperty("definer", rs.getString("DEFINER"));
                    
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
        StringBuilder ddl = new StringBuilder();
        
        List<Column> columns = getColumns(conn, catalog, schema, table);
        List<Constraint> constraints = getConstraints(conn, catalog, schema, table);
        
        ddl.append("CREATE TABLE \"").append(schema).append("\".\"").append(table).append("\" (\n");
        
        for (int i = 0; i < columns.size(); i++) {
            Column col = columns.get(i);
            ddl.append("    \"").append(col.getName()).append("\" ").append(col.getFullTypeName());
            
            if (!col.isNullable()) ddl.append(" NOT NULL");
            if (col.getDefaultValue() != null) ddl.append(" DEFAULT ").append(col.getDefaultValue());
            if (col.isAutoIncrement()) ddl.append(" GENERATED ALWAYS AS IDENTITY");
            
            if (i < columns.size() - 1 || !constraints.isEmpty()) ddl.append(",");
            ddl.append("\n");
        }
        
        for (int i = 0; i < constraints.size(); i++) {
            Constraint con = constraints.get(i);
            ddl.append("    CONSTRAINT \"").append(con.getName()).append("\" ");
            ddl.append(formatConstraint(con));
            if (i < constraints.size() - 1) ddl.append(",");
            ddl.append("\n");
        }
        
        ddl.append(")");
        
        return ddl.toString();
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) {
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics(table, schema, catalog);
                    stats.setRowCount(rs.getLong("CARD"));
                    
                    long npages = rs.getLong("NPAGES");
                    if (!rs.wasNull()) {
                        stats.setDataSize(npages * 4096L);
                    }
                    
                    stats.setProperty("fpages", rs.getLong("FPAGES"));
                    stats.setProperty("overflow", rs.getLong("OVERFLOW"));
                    
                    Timestamp statsTime = rs.getTimestamp("STATS_TIME");
                    if (statsTime != null) {
                        stats.setLastAnalyzed(statsTime.toInstant());
                    }
                    
                    return stats;
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get statistics for {}.{}: {}", schema, table, e.getMessage());
        }
        
        return null;
    }
    
    private boolean isSystemSchema(String schemaName) {
        return schemaName.startsWith("SYS") ||
               schemaName.equals("NULLID") ||
               schemaName.equals("SQLJ") ||
               schemaName.equals("DB2INST1");
    }
    
    private Table.TableType mapTableType(String type) {
        if (type == null) return Table.TableType.TABLE;
        return switch (type.trim()) {
            case "T" -> Table.TableType.TABLE;
            case "S" -> Table.TableType.SYSTEM_TABLE;
            case "G" -> Table.TableType.TABLE;
            case "L" -> Table.TableType.TABLE;
            case "A" -> Table.TableType.ALIAS;
            case "V" -> Table.TableType.VIEW;
            default -> Table.TableType.TABLE;
        };
    }
    
    private String buildFullTypeName(ResultSet rs) throws SQLException {
        String typeName = rs.getString("TYPENAME").trim();
        int length = rs.getInt("LENGTH");
        int scale = rs.getInt("SCALE");
        
        StringBuilder fullType = new StringBuilder(typeName);
        
        if (typeName.equals("DECIMAL") || typeName.equals("NUMERIC")) {
            fullType.append("(").append(length).append(",").append(scale).append(")");
        } else if (typeName.contains("CHAR") || typeName.equals("GRAPHIC") || 
                   typeName.equals("VARGRAPHIC") || typeName.equals("BLOB") || 
                   typeName.equals("CLOB") || typeName.equals("DBCLOB")) {
            fullType.append("(").append(length).append(")");
        }
        
        return fullType.toString();
    }
    
    private void loadIndexColumns(Connection conn, String indexSchema, String indexName, Index index) {
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_INDEX_COLUMNS)) {
            stmt.setString(1, indexSchema);
            stmt.setString(2, indexName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("COLNAME").trim();
                    Index.IndexColumn col = new Index.IndexColumn(columnName);
                    col.setOrdinalPosition(rs.getInt("COLSEQ"));
                    col.setAscending("A".equals(rs.getString("COLORDER")));
                    
                    String text = rs.getString("TEXT");
                    if (text != null && !text.trim().isEmpty()) {
                        col.setExpression(text.trim());
                    }
                    
                    index.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get index columns: {}", e.getMessage());
        }
    }
    
    private Map<String, String> loadCheckConstraints(Connection conn, String schema, String table) {
        Map<String, String> checks = new HashMap<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_CHECK_CONSTRAINTS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    checks.put(rs.getString("CONSTNAME").trim(), rs.getString("TEXT"));
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get check constraints: {}", e.getMessage());
        }
        
        return checks;
    }
    
    private void loadKeyColumns(Connection conn, String schema, String constraintName, Constraint constraint) {
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_KEY_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, constraintName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(
                        rs.getString("COLNAME").trim());
                    col.setOrdinalPosition(rs.getInt("COLSEQ"));
                    constraint.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get key columns: {}", e.getMessage());
        }
    }
    
    private void loadForeignKeys(Connection conn, String catalog, String schema, String table,
                                List<Constraint> constraints) {
        try (PreparedStatement stmt = conn.prepareStatement(DB2Queries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("CONSTNAME").trim();
                    Constraint constraint = new Constraint(constraintName, table, schema, catalog);
                    
                    constraint.setConstraintType(Constraint.ConstraintType.FOREIGN_KEY);
                    constraint.setReferencedTableSchema(rs.getString("REFTABSCHEMA").trim());
                    constraint.setReferencedTableName(rs.getString("REFTABNAME").trim());
                    constraint.setOnDelete(mapReferentialAction(rs.getString("DELETERULE")));
                    constraint.setOnUpdate(mapReferentialAction(rs.getString("UPDATERULE")));
                    constraint.setDescription(rs.getString("REMARKS"));
                    
                    String fkColNames = rs.getString("FK_COLNAMES");
                    String pkColNames = rs.getString("PK_COLNAMES");
                    
                    if (fkColNames != null && pkColNames != null) {
                        String[] fkCols = fkColNames.trim().split("\\s+");
                        String[] pkCols = pkColNames.trim().split("\\s+");
                        
                        for (int i = 0; i < fkCols.length && i < pkCols.length; i++) {
                            Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(fkCols[i]);
                            col.setOrdinalPosition(i + 1);
                            col.setReferencedColumnName(pkCols[i]);
                            constraint.addColumn(col);
                        }
                    }
                    
                    constraints.add(constraint);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get foreign keys: {}", e.getMessage());
        }
    }
    
    private Index.IndexType mapIndexType(String indexType) {
        if (indexType == null) return Index.IndexType.BTREE;
        return switch (indexType.trim()) {
            case "REG" -> Index.IndexType.BTREE;
            case "CLUS" -> Index.IndexType.CLUSTERED;
            case "DIM" -> Index.IndexType.OTHER;
            case "BLOK" -> Index.IndexType.OTHER;
            default -> Index.IndexType.BTREE;
        };
    }
    
    private Constraint.ConstraintType mapConstraintType(String type) {
        if (type == null) return Constraint.ConstraintType.CHECK;
        return switch (type.trim()) {
            case "P" -> Constraint.ConstraintType.PRIMARY_KEY;
            case "U" -> Constraint.ConstraintType.UNIQUE;
            case "F" -> Constraint.ConstraintType.FOREIGN_KEY;
            case "K" -> Constraint.ConstraintType.CHECK;
            default -> Constraint.ConstraintType.CHECK;
        };
    }
    
    private Constraint.ReferentialAction mapReferentialAction(String action) {
        if (action == null) return Constraint.ReferentialAction.NO_ACTION;
        return switch (action.trim()) {
            case "A" -> Constraint.ReferentialAction.NO_ACTION;
            case "C" -> Constraint.ReferentialAction.CASCADE;
            case "N" -> Constraint.ReferentialAction.SET_NULL;
            case "R" -> Constraint.ReferentialAction.RESTRICT;
            default -> Constraint.ReferentialAction.NO_ACTION;
        };
    }
    
    private Procedure.ProcedureType mapFunctionType(String type) {
        if (type == null) return Procedure.ProcedureType.FUNCTION;
        return switch (type.trim()) {
            case "S" -> Procedure.ProcedureType.FUNCTION;
            case "T" -> Procedure.ProcedureType.FUNCTION;
            case "C" -> Procedure.ProcedureType.FUNCTION;
            case "R" -> Procedure.ProcedureType.FUNCTION;
            case "A" -> Procedure.ProcedureType.AGGREGATE;
            default -> Procedure.ProcedureType.FUNCTION;
        };
    }
    
    private Trigger.TriggerTiming mapTriggerTiming(String timing) {
        if (timing == null) return Trigger.TriggerTiming.AFTER;
        return switch (timing.trim()) {
            case "B" -> Trigger.TriggerTiming.BEFORE;
            case "A" -> Trigger.TriggerTiming.AFTER;
            case "I" -> Trigger.TriggerTiming.INSTEAD_OF;
            default -> Trigger.TriggerTiming.AFTER;
        };
    }
    
    private Trigger.TriggerEvent mapTriggerEvent(String event) {
        if (event == null) return Trigger.TriggerEvent.INSERT;
        return switch (event.trim()) {
            case "I" -> Trigger.TriggerEvent.INSERT;
            case "U" -> Trigger.TriggerEvent.UPDATE;
            case "D" -> Trigger.TriggerEvent.DELETE;
            default -> Trigger.TriggerEvent.INSERT;
        };
    }
    
    private String formatConstraint(Constraint con) {
        StringBuilder sb = new StringBuilder();
        
        switch (con.getConstraintType()) {
            case PRIMARY_KEY -> {
                sb.append("PRIMARY KEY (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "\"" + c.getColumnName() + "\"").toList()));
                sb.append(")");
            }
            case FOREIGN_KEY -> {
                sb.append("FOREIGN KEY (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "\"" + c.getColumnName() + "\"").toList()));
                sb.append(") REFERENCES \"").append(con.getReferencedTableSchema())
                  .append("\".\"").append(con.getReferencedTableName()).append("\" (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "\"" + c.getReferencedColumnName() + "\"").toList()));
                sb.append(")");
            }
            case UNIQUE -> {
                sb.append("UNIQUE (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "\"" + c.getColumnName() + "\"").toList()));
                sb.append(")");
            }
            case CHECK -> {
                sb.append("CHECK (").append(con.getCheckExpression()).append(")");
            }
            default -> sb.append(con.getConstraintType().name());
        }
        
        return sb.toString();
    }
}
