package org.dbear.plugin.postgresql;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PostgreSQLMetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(PostgreSQLMetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(PostgreSQLQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog(rs.getString("datname"));
                catalog.setCharacterSet(rs.getString("encoding"));
                catalog.setCollation(rs.getString("datcollate"));
                catalog.setDescription(rs.getString("description"));
                catalogs.add(catalog);
            }
        } catch (SQLException e) {
            log.warn("Failed to get databases: {}", e.getMessage());
            try {
                String currentDb = conn.getCatalog();
                if (currentDb != null) {
                    catalogs.add(new Catalog(currentDb));
                }
            } catch (SQLException ignored) {}
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) {
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(PostgreSQLQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                String schemaName = rs.getString("nspname");
                Schema schema = new Schema(schemaName, catalog);
                schema.setOwner(rs.getString("owner"));
                schema.setDescription(rs.getString("description"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String tableName = rs.getString("relname");
                    Table table = new Table(tableName, schema, catalog);
                    
                    char relkind = rs.getString("relkind").charAt(0);
                    table.setTableType(mapRelkind(relkind));
                    table.setDescription(rs.getString("description"));
                    table.setDataSize(rs.getLong("table_size"));
                    table.setIndexSize(rs.getLong("index_size"));
                    table.setRowCount(rs.getLong("row_estimate"));
                    table.setTablespace(rs.getString("tablespace"));
                    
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
        String fullTableName = (schema != null ? schema + "." : "") + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_COLUMNS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("attname");
                    Column column = new Column(columnName, table, schema, catalog);
                    
                    column.setOrdinalPosition(rs.getInt("attnum"));
                    column.setFullTypeName(rs.getString("type_name"));
                    column.setDataType(extractBaseType(rs.getString("type_name")));
                    column.setNullable(!rs.getBoolean("attnotnull"));
                    column.setDefaultValue(rs.getString("default_value"));
                    column.setDescription(rs.getString("description"));
                    column.setPrimaryKey(rs.getBoolean("is_pk"));
                    
                    String identity = rs.getString("attidentity");
                    if (identity != null && !identity.isEmpty()) {
                        column.setAutoIncrement(true);
                        column.setGenerated(true);
                    }
                    
                    String generated = rs.getString("attgenerated");
                    if (generated != null && !generated.isEmpty()) {
                        column.setGenerated(true);
                    }
                    
                    parseTypeModifier(rs.getInt("atttypmod"), column);
                    
                    columns.add(column);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get columns for {}: {}", fullTableName, e.getMessage());
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) {
        List<Index> indexes = new ArrayList<>();
        String fullTableName = (schema != null ? schema + "." : "") + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_INDEXES)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String indexName = rs.getString("index_name");
                    Index index = new Index(indexName, table, schema, catalog);
                    
                    index.setUnique(rs.getBoolean("indisunique"));
                    index.setPrimary(rs.getBoolean("indisprimary"));
                    index.setClustered(rs.getBoolean("indisclustered"));
                    index.setIndexType(mapIndexType(rs.getString("index_type")));
                    index.setDdl(rs.getString("index_def"));
                    index.setDescription(rs.getString("description"));
                    index.setProperty("size", rs.getLong("index_size"));
                    
                    loadIndexColumns(conn, schema, index);
                    
                    indexes.add(index);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get indexes for {}: {}", fullTableName, e.getMessage());
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) {
        List<Constraint> constraints = new ArrayList<>();
        String fullTableName = (schema != null ? schema + "." : "") + table;
        
        Map<Integer, String> columnNames = getColumnNameMap(conn, fullTableName);
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_CONSTRAINTS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("conname");
                    Constraint constraint = new Constraint(constraintName, table, schema, catalog);
                    
                    char contype = rs.getString("contype").charAt(0);
                    constraint.setConstraintType(mapConstraintType(contype));
                    constraint.setDeferrable(rs.getBoolean("condeferrable"));
                    constraint.setDeferred(rs.getBoolean("condeferred"));
                    constraint.setValidated(rs.getBoolean("convalidated"));
                    constraint.setDescription(rs.getString("description"));
                    
                    if (contype == 'c') {
                        constraint.setCheckExpression(rs.getString("definition"));
                    }
                    
                    if (contype == 'f') {
                        constraint.setReferencedTableSchema(rs.getString("ref_schema"));
                        constraint.setReferencedTableName(rs.getString("ref_table"));
                        constraint.setOnUpdate(mapReferentialAction(rs.getString("confupdtype")));
                        constraint.setOnDelete(mapReferentialAction(rs.getString("confdeltype")));
                        
                        addForeignKeyColumns(rs, constraint, columnNames, conn);
                    } else {
                        addConstraintColumns(rs, constraint, columnNames);
                    }
                    
                    constraints.add(constraint);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get constraints for {}: {}", fullTableName, e.getMessage());
        }
        
        return constraints;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) {
        List<Procedure> procedures = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String procName = rs.getString("proname");
                    Procedure proc = new Procedure(procName, schema, catalog);
                    
                    char prokind = rs.getString("prokind").charAt(0);
                    proc.setProcedureType(mapProcedureKind(prokind));
                    proc.setReturnType(rs.getString("return_type"));
                    proc.setLanguage(rs.getString("language"));
                    proc.setDescription(rs.getString("description"));
                    proc.setProperty("security_definer", rs.getBoolean("security_definer"));
                    proc.setProperty("arguments", rs.getString("arguments"));
                    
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
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String seqName = rs.getString("relname");
                    Sequence seq = new Sequence(seqName, schema, catalog);
                    
                    seq.setStartValue(rs.getLong("seqstart"));
                    seq.setMinValue(rs.getLong("seqmin"));
                    seq.setMaxValue(rs.getLong("seqmax"));
                    seq.setIncrementBy(rs.getLong("seqincrement"));
                    seq.setCacheSize(rs.getLong("seqcache"));
                    seq.setCycle(rs.getBoolean("seqcycle"));
                    seq.setDescription(rs.getString("description"));
                    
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
        String fullTableName = (schema != null ? schema + "." : "") + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_TRIGGERS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String triggerName = rs.getString("tgname");
                    Trigger trigger = new Trigger(triggerName, table, schema, catalog);
                    
                    int tgtype = rs.getInt("tgtype");
                    parseTriggerType(tgtype, trigger);
                    
                    char tgenabled = rs.getString("tgenabled").charAt(0);
                    trigger.setEnabled(tgenabled != 'D');
                    
                    trigger.setSource(rs.getString("definition"));
                    trigger.setFunctionName(rs.getString("function_name"));
                    
                    triggers.add(trigger);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get triggers for {}: {}", fullTableName, e.getMessage());
        }
        
        return triggers;
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) {
        List<View> views = new ArrayList<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String viewName = rs.getString("relname");
                    View view = new View(viewName, schema, catalog);
                    
                    char relkind = rs.getString("relkind").charAt(0);
                    view.setViewType(relkind == 'm' ? View.ViewType.MATERIALIZED_VIEW : View.ViewType.VIEW);
                    view.setDefinition(rs.getString("definition"));
                    view.setDescription(rs.getString("description"));
                    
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
        String fullTableName = (schema != null ? schema + "." : "") + table;
        
        List<Column> columns = getColumns(conn, catalog, schema, table);
        List<Constraint> constraints = getConstraints(conn, catalog, schema, table);
        
        ddl.append("CREATE TABLE ").append(fullTableName).append(" (\n");
        
        for (int i = 0; i < columns.size(); i++) {
            Column col = columns.get(i);
            ddl.append("    ").append(col.getName()).append(" ").append(col.getFullTypeName());
            if (!col.isNullable()) ddl.append(" NOT NULL");
            if (col.getDefaultValue() != null) ddl.append(" DEFAULT ").append(col.getDefaultValue());
            if (i < columns.size() - 1 || !constraints.isEmpty()) ddl.append(",");
            ddl.append("\n");
        }
        
        for (int i = 0; i < constraints.size(); i++) {
            Constraint con = constraints.get(i);
            ddl.append("    CONSTRAINT ").append(con.getName()).append(" ");
            ddl.append(formatConstraint(con));
            if (i < constraints.size() - 1) ddl.append(",");
            ddl.append("\n");
        }
        
        ddl.append(");");
        
        return ddl.toString();
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) {
        String fullTableName = (schema != null ? schema + "." : "") + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics(table, schema, catalog);
                    stats.setRowCount(rs.getLong("row_count"));
                    stats.setDataSize(rs.getLong("data_size"));
                    stats.setIndexSize(rs.getLong("index_size"));
                    stats.setTotalSize(rs.getLong("total_size"));
                    stats.setDeadTuples(rs.getLong("dead_tuples"));
                    stats.setModificationCount(rs.getLong("modifications"));
                    
                    Timestamp lastAnalyze = rs.getTimestamp("last_analyze");
                    if (lastAnalyze != null) stats.setLastAnalyzed(lastAnalyze.toInstant());
                    
                    Timestamp lastVacuum = rs.getTimestamp("last_vacuum");
                    if (lastVacuum != null) stats.setLastVacuumed(lastVacuum.toInstant());
                    
                    Timestamp lastAutoVacuum = rs.getTimestamp("last_autovacuum");
                    if (lastAutoVacuum != null) stats.setLastAutoVacuumed(lastAutoVacuum.toInstant());
                    
                    return stats;
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get statistics for {}: {}", fullTableName, e.getMessage());
        }
        
        return null;
    }
    
    private void loadIndexColumns(Connection conn, String schema, Index index) {
        String fullIndexName = (schema != null ? schema + "." : "") + index.getName();
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_INDEX_COLUMNS)) {
            stmt.setString(1, fullIndexName);
            try (ResultSet rs = stmt.executeQuery()) {
                int ordinal = 1;
                while (rs.next()) {
                    String columnName = rs.getString("attname");
                    Index.IndexColumn col = new Index.IndexColumn(columnName);
                    col.setOrdinalPosition(ordinal++);
                    index.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get index columns for {}: {}", index.getName(), e.getMessage());
        }
    }
    
    private Map<Integer, String> getColumnNameMap(Connection conn, String fullTableName) {
        Map<Integer, String> columnNames = new HashMap<>();
        
        try (PreparedStatement stmt = conn.prepareStatement(PostgreSQLQueries.GET_COLUMN_NAMES)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                int ordinal = 1;
                while (rs.next()) {
                    columnNames.put(ordinal++, rs.getString("attname"));
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get column names: {}", e.getMessage());
        }
        
        return columnNames;
    }
    
    private void addConstraintColumns(ResultSet rs, Constraint constraint, Map<Integer, String> columnNames) 
            throws SQLException {
        Array conkeyArray = rs.getArray("conkey");
        if (conkeyArray != null) {
            Integer[] conkey = (Integer[]) conkeyArray.getArray();
            for (int i = 0; i < conkey.length; i++) {
                String colName = columnNames.get(conkey[i]);
                if (colName != null) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(colName);
                    col.setOrdinalPosition(i + 1);
                    constraint.addColumn(col);
                }
            }
        }
    }
    
    private void addForeignKeyColumns(ResultSet rs, Constraint constraint, 
                                      Map<Integer, String> columnNames, Connection conn) throws SQLException {
        Array conkeyArray = rs.getArray("conkey");
        Array confkeyArray = rs.getArray("confkey");
        long confrelid = rs.getLong("confrelid");
        
        Map<Integer, String> refColumnNames = new HashMap<>();
        if (confrelid > 0) {
            try (PreparedStatement stmt = conn.prepareStatement(
                    "SELECT attnum, attname FROM pg_attribute WHERE attrelid = ? AND attnum > 0")) {
                stmt.setLong(1, confrelid);
                try (ResultSet refRs = stmt.executeQuery()) {
                    while (refRs.next()) {
                        refColumnNames.put(refRs.getInt("attnum"), refRs.getString("attname"));
                    }
                }
            }
        }
        
        if (conkeyArray != null && confkeyArray != null) {
            Integer[] conkey = (Integer[]) conkeyArray.getArray();
            Integer[] confkey = (Integer[]) confkeyArray.getArray();
            
            for (int i = 0; i < conkey.length; i++) {
                String colName = columnNames.get(conkey[i]);
                String refColName = refColumnNames.get(confkey[i]);
                
                if (colName != null) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(colName);
                    col.setOrdinalPosition(i + 1);
                    col.setReferencedColumnName(refColName);
                    constraint.addColumn(col);
                }
            }
        }
    }
    
    private boolean isSystemSchema(String schemaName) {
        return schemaName.equals("pg_catalog") ||
               schemaName.equals("information_schema") ||
               schemaName.startsWith("pg_toast") ||
               schemaName.startsWith("pg_temp");
    }
    
    private Table.TableType mapRelkind(char relkind) {
        return switch (relkind) {
            case 'r' -> Table.TableType.TABLE;
            case 'v' -> Table.TableType.VIEW;
            case 'm' -> Table.TableType.MATERIALIZED_VIEW;
            case 'f' -> Table.TableType.FOREIGN_TABLE;
            case 'p' -> Table.TableType.PARTITIONED_TABLE;
            default -> Table.TableType.TABLE;
        };
    }
    
    private Index.IndexType mapIndexType(String amname) {
        if (amname == null) return Index.IndexType.BTREE;
        return switch (amname.toLowerCase()) {
            case "btree" -> Index.IndexType.BTREE;
            case "hash" -> Index.IndexType.HASH;
            case "gist" -> Index.IndexType.GIST;
            case "gin" -> Index.IndexType.GIN;
            case "spgist" -> Index.IndexType.SPGIST;
            case "brin" -> Index.IndexType.BRIN;
            default -> Index.IndexType.OTHER;
        };
    }
    
    private Constraint.ConstraintType mapConstraintType(char contype) {
        return switch (contype) {
            case 'p' -> Constraint.ConstraintType.PRIMARY_KEY;
            case 'f' -> Constraint.ConstraintType.FOREIGN_KEY;
            case 'u' -> Constraint.ConstraintType.UNIQUE;
            case 'c' -> Constraint.ConstraintType.CHECK;
            case 'x' -> Constraint.ConstraintType.EXCLUSION;
            default -> Constraint.ConstraintType.CHECK;
        };
    }
    
    private Constraint.ReferentialAction mapReferentialAction(String action) {
        if (action == null || action.isEmpty()) return Constraint.ReferentialAction.NO_ACTION;
        return switch (action.charAt(0)) {
            case 'a' -> Constraint.ReferentialAction.NO_ACTION;
            case 'r' -> Constraint.ReferentialAction.RESTRICT;
            case 'c' -> Constraint.ReferentialAction.CASCADE;
            case 'n' -> Constraint.ReferentialAction.SET_NULL;
            case 'd' -> Constraint.ReferentialAction.SET_DEFAULT;
            default -> Constraint.ReferentialAction.NO_ACTION;
        };
    }
    
    private Procedure.ProcedureType mapProcedureKind(char prokind) {
        return switch (prokind) {
            case 'f' -> Procedure.ProcedureType.FUNCTION;
            case 'p' -> Procedure.ProcedureType.PROCEDURE;
            case 'a' -> Procedure.ProcedureType.AGGREGATE;
            case 'w' -> Procedure.ProcedureType.WINDOW;
            default -> Procedure.ProcedureType.FUNCTION;
        };
    }
    
    private void parseTriggerType(int tgtype, Trigger trigger) {
        if ((tgtype & 0x02) != 0) {
            trigger.setTiming(Trigger.TriggerTiming.BEFORE);
        } else if ((tgtype & 0x40) != 0) {
            trigger.setTiming(Trigger.TriggerTiming.INSTEAD_OF);
        } else {
            trigger.setTiming(Trigger.TriggerTiming.AFTER);
        }
        
        if ((tgtype & 0x04) != 0) {
            trigger.setEvent(Trigger.TriggerEvent.INSERT);
        } else if ((tgtype & 0x08) != 0) {
            trigger.setEvent(Trigger.TriggerEvent.DELETE);
        } else if ((tgtype & 0x10) != 0) {
            trigger.setEvent(Trigger.TriggerEvent.UPDATE);
        } else if ((tgtype & 0x20) != 0) {
            trigger.setEvent(Trigger.TriggerEvent.TRUNCATE);
        }
        
        trigger.setLevel((tgtype & 0x01) != 0 ? Trigger.TriggerLevel.ROW : Trigger.TriggerLevel.STATEMENT);
    }
    
    private String extractBaseType(String fullTypeName) {
        if (fullTypeName == null) return null;
        int parenIndex = fullTypeName.indexOf('(');
        int bracketIndex = fullTypeName.indexOf('[');
        int endIndex = fullTypeName.length();
        if (parenIndex > 0) endIndex = Math.min(endIndex, parenIndex);
        if (bracketIndex > 0) endIndex = Math.min(endIndex, bracketIndex);
        return fullTypeName.substring(0, endIndex).trim();
    }
    
    private void parseTypeModifier(int typmod, Column column) {
        if (typmod < 0) return;
        
        String dataType = column.getDataType();
        if (dataType == null) return;
        
        dataType = dataType.toLowerCase();
        
        if (dataType.contains("numeric") || dataType.contains("decimal")) {
            int precision = ((typmod - 4) >> 16) & 0xFFFF;
            int scale = (typmod - 4) & 0xFFFF;
            column.setPrecision(precision);
            column.setScale(scale);
        } else if (dataType.contains("char") || dataType.contains("bit")) {
            column.setLength(typmod - 4);
        } else if (dataType.contains("time") || dataType.contains("interval")) {
            column.setPrecision(typmod);
        }
    }
    
    private String formatConstraint(Constraint con) {
        StringBuilder sb = new StringBuilder();
        
        switch (con.getConstraintType()) {
            case PRIMARY_KEY -> {
                sb.append("PRIMARY KEY (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(Constraint.ConstraintColumn::getColumnName).toList()));
                sb.append(")");
            }
            case FOREIGN_KEY -> {
                sb.append("FOREIGN KEY (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(Constraint.ConstraintColumn::getColumnName).toList()));
                sb.append(") REFERENCES ");
                if (con.getReferencedTableSchema() != null) {
                    sb.append(con.getReferencedTableSchema()).append(".");
                }
                sb.append(con.getReferencedTableName()).append(" (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(Constraint.ConstraintColumn::getReferencedColumnName).toList()));
                sb.append(")");
            }
            case UNIQUE -> {
                sb.append("UNIQUE (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(Constraint.ConstraintColumn::getColumnName).toList()));
                sb.append(")");
            }
            case CHECK -> {
                sb.append("CHECK ").append(con.getCheckExpression());
            }
            default -> sb.append(con.getConstraintType().name());
        }
        
        return sb.toString();
    }
}
