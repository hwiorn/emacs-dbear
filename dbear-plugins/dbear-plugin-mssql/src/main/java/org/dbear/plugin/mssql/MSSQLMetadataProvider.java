package org.dbear.plugin.mssql;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;

public class MSSQLMetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(MSSQLMetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(MSSQLQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog(rs.getString("name"));
                catalog.setCollation(rs.getString("collation_name"));
                catalog.setProperty("databaseId", rs.getInt("database_id"));
                catalog.setProperty("createDate", rs.getTimestamp("create_date"));
                catalog.setProperty("userAccess", rs.getString("user_access_desc"));
                catalog.setProperty("state", rs.getString("state_desc"));
                catalog.setProperty("recoveryModel", rs.getString("recovery_model_desc"));
                catalog.setProperty("compatibilityLevel", rs.getInt("compatibility_level"));
                catalog.setProperty("readOnly", rs.getBoolean("is_read_only"));
                catalogs.add(catalog);
            }
        } catch (SQLException e) {
            log.warn("Failed to get databases: {}", e.getMessage());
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
        List<Schema> schemas = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(MSSQLQueries.GET_SCHEMAS)) {
            while (rs.next()) {
                String schemaName = rs.getString("schema_name");
                Schema schema = new Schema(schemaName, catalog);
                schema.setOwner(rs.getString("owner_name"));
                schema.setProperty("schemaId", rs.getInt("schema_id"));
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
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_TABLES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String tableName = rs.getString("table_name");
                    Table table = new Table(tableName, schema, catalog);
                    
                    table.setTableType(Table.TableType.TABLE);
                    table.setRowCount(rs.getLong("row_count"));
                    table.setDataSize(rs.getLong("used_space_kb") * 1024);
                    table.setIndexSize((rs.getLong("total_space_kb") - rs.getLong("used_space_kb")) * 1024);
                    
                    table.setProperty("objectId", rs.getInt("object_id"));
                    table.setProperty("createDate", rs.getTimestamp("create_date"));
                    table.setProperty("modifyDate", rs.getTimestamp("modify_date"));
                    table.setProperty("hasIdentity", rs.getInt("has_identity") == 1);
                    table.setProperty("hasPrimaryKey", rs.getInt("has_pk") == 1);
                    table.setProperty("hasForeignKey", rs.getInt("has_fk") == 1);
                    table.setProperty("totalSpaceKb", rs.getLong("total_space_kb"));
                    table.setProperty("unusedSpaceKb", rs.getLong("unused_space_kb"));
                    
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
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_COLUMNS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("column_name");
                    Column column = new Column(columnName, table, schema, catalog);
                    
                    column.setOrdinalPosition(rs.getInt("column_id"));
                    column.setDataType(rs.getString("type_name"));
                    column.setFullTypeName(buildFullTypeName(rs));
                    
                    int maxLength = rs.getInt("max_length");
                    String typeName = rs.getString("type_name").toLowerCase();
                    if (typeName.contains("char") || typeName.contains("binary")) {
                        if (typeName.startsWith("n")) {
                            column.setLength(maxLength / 2);
                        } else {
                            column.setLength(maxLength);
                        }
                    }
                    
                    int precision = rs.getInt("precision");
                    if (!rs.wasNull() && precision > 0) {
                        column.setPrecision(precision);
                    }
                    
                    int scale = rs.getInt("scale");
                    if (!rs.wasNull()) {
                        column.setScale(scale);
                    }
                    
                    column.setNullable(rs.getBoolean("is_nullable"));
                    column.setAutoIncrement(rs.getBoolean("is_identity"));
                    column.setGenerated(rs.getBoolean("is_computed"));
                    column.setDefaultValue(rs.getString("default_value"));
                    column.setDescription(rs.getString("description"));
                    column.setCollation(rs.getString("collation_name"));
                    
                    if (column.isGenerated()) {
                        column.setGenerationExpression(rs.getString("computed_definition"));
                    }
                    
                    if (column.isAutoIncrement()) {
                        column.setProperty("seedValue", rs.getLong("seed_value"));
                        column.setProperty("incrementValue", rs.getLong("increment_value"));
                        column.setProperty("lastValue", rs.getLong("last_value"));
                    }
                    
                    column.setProperty("sparse", rs.getBoolean("is_sparse"));
                    column.setProperty("hidden", rs.getBoolean("is_hidden"));
                    column.setProperty("generatedAlwaysType", rs.getString("generated_always_type_desc"));
                    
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
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_INDEXES)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String indexName = rs.getString("index_name");
                    if (indexName == null) continue;
                    
                    Index index = new Index(indexName, table, schema, catalog);
                    
                    index.setIndexType(mapIndexType(rs.getString("type_desc")));
                    index.setUnique(rs.getBoolean("is_unique"));
                    index.setPrimary(rs.getBoolean("is_primary_key"));
                    index.setClustered("CLUSTERED".equals(rs.getString("type_desc")));
                    
                    index.setProperty("indexId", rs.getInt("index_id"));
                    index.setProperty("isUniqueConstraint", rs.getBoolean("is_unique_constraint"));
                    index.setProperty("isDisabled", rs.getBoolean("is_disabled"));
                    index.setProperty("fillFactor", rs.getInt("fill_factor"));
                    index.setProperty("hasFilter", rs.getBoolean("has_filter"));
                    index.setFilterCondition(rs.getString("filter_definition"));
                    index.setProperty("filegroup", rs.getString("filegroup_name"));
                    index.setProperty("sizeKb", rs.getLong("size_kb"));
                    index.setProperty("rowCount", rs.getLong("row_count"));
                    
                    loadIndexColumns(conn, fullTableName, rs.getInt("index_id"), index);
                    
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
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_CONSTRAINTS)) {
            stmt.setString(1, fullTableName);
            stmt.setString(2, fullTableName);
            stmt.setString(3, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("constraint_name");
                    Constraint constraint = new Constraint(constraintName, table, schema, catalog);
                    
                    String typeDesc = rs.getString("type_desc");
                    constraint.setConstraintType(mapConstraintType(typeDesc));
                    constraint.setProperty("isDisabled", rs.getBoolean("is_disabled"));
                    constraint.setProperty("isNotTrusted", rs.getBoolean("is_not_trusted"));
                    constraint.setProperty("isSystemNamed", rs.getBoolean("is_system_named"));
                    
                    if ("CHECK_CONSTRAINT".equals(typeDesc)) {
                        loadCheckConstraintDefinition(conn, constraintName, fullTableName, constraint);
                    } else if (!"DEFAULT_CONSTRAINT".equals(typeDesc)) {
                        loadConstraintColumns(conn, constraintName, fullTableName, constraint);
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
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_PROCEDURES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String procName = rs.getString("procedure_name");
                    Procedure proc = new Procedure(procName, schema, catalog);
                    
                    proc.setProcedureType(Procedure.ProcedureType.PROCEDURE);
                    proc.setSource(rs.getString("definition"));
                    proc.setProperty("objectId", rs.getInt("object_id"));
                    proc.setProperty("createDate", rs.getTimestamp("create_date"));
                    proc.setProperty("modifyDate", rs.getTimestamp("modify_date"));
                    proc.setProperty("usesAnsiNulls", rs.getBoolean("uses_ansi_nulls"));
                    proc.setProperty("usesQuotedIdentifier", rs.getBoolean("uses_quoted_identifier"));
                    
                    procedures.add(proc);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get procedures for schema {}: {}", schema, e.getMessage());
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_FUNCTIONS)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String funcName = rs.getString("function_name");
                    Procedure func = new Procedure(funcName, schema, catalog);
                    
                    String typeDesc = rs.getString("type_desc");
                    func.setProcedureType(mapFunctionType(typeDesc));
                    func.setReturnType(rs.getString("return_type"));
                    func.setSource(rs.getString("definition"));
                    func.setProperty("objectId", rs.getInt("object_id"));
                    func.setProperty("createDate", rs.getTimestamp("create_date"));
                    func.setProperty("modifyDate", rs.getTimestamp("modify_date"));
                    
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
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_SEQUENCES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String seqName = rs.getString("sequence_name");
                    Sequence seq = new Sequence(seqName, schema, catalog);
                    
                    seq.setStartValue(rs.getLong("start_value"));
                    seq.setIncrementBy(rs.getLong("increment"));
                    seq.setMinValue(rs.getLong("minimum_value"));
                    seq.setMaxValue(rs.getLong("maximum_value"));
                    seq.setCycle(rs.getBoolean("is_cycling"));
                    seq.setCacheSize(rs.getLong("cache_size"));
                    seq.setProperty("currentValue", rs.getLong("current_value"));
                    seq.setProperty("dataType", rs.getString("data_type"));
                    seq.setProperty("isCached", rs.getBoolean("is_cached"));
                    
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
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_TRIGGERS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String triggerName = rs.getString("trigger_name");
                    Trigger trigger = new Trigger(triggerName, table, schema, catalog);
                    
                    boolean isInsteadOf = rs.getBoolean("is_instead_of_trigger");
                    boolean isAfter = rs.getInt("is_after") == 1;
                    
                    if (isInsteadOf) {
                        trigger.setTiming(Trigger.TriggerTiming.INSTEAD_OF);
                    } else if (isAfter) {
                        trigger.setTiming(Trigger.TriggerTiming.AFTER);
                    } else {
                        trigger.setTiming(Trigger.TriggerTiming.BEFORE);
                    }
                    
                    if (rs.getInt("is_insert") == 1) {
                        trigger.setEvent(Trigger.TriggerEvent.INSERT);
                    } else if (rs.getInt("is_update") == 1) {
                        trigger.setEvent(Trigger.TriggerEvent.UPDATE);
                    } else if (rs.getInt("is_delete") == 1) {
                        trigger.setEvent(Trigger.TriggerEvent.DELETE);
                    }
                    
                    trigger.setEnabled(!rs.getBoolean("is_disabled"));
                    trigger.setSource(rs.getString("definition"));
                    trigger.setProperty("objectId", rs.getInt("object_id"));
                    trigger.setProperty("createDate", rs.getTimestamp("create_date"));
                    trigger.setProperty("modifyDate", rs.getTimestamp("modify_date"));
                    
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
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_VIEWS)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String viewName = rs.getString("view_name");
                    View view = new View(viewName, schema, catalog);
                    
                    view.setViewType(View.ViewType.VIEW);
                    view.setDefinition(rs.getString("definition"));
                    view.setProperty("objectId", rs.getInt("object_id"));
                    view.setProperty("createDate", rs.getTimestamp("create_date"));
                    view.setProperty("modifyDate", rs.getTimestamp("modify_date"));
                    view.setProperty("isIndexed", rs.getInt("is_indexed") == 1);
                    view.setProperty("isIndexable", rs.getInt("is_indexable") == 1);
                    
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
        String fullTableName = schema + "." + table;
        
        List<Column> columns = getColumns(conn, catalog, schema, table);
        List<Constraint> constraints = getConstraints(conn, catalog, schema, table);
        
        ddl.append("CREATE TABLE [").append(schema).append("].[").append(table).append("] (\n");
        
        for (int i = 0; i < columns.size(); i++) {
            Column col = columns.get(i);
            ddl.append("    [").append(col.getName()).append("] ").append(col.getFullTypeName());
            
            if (col.isAutoIncrement()) {
                Long seed = (Long) col.getProperties().get("seedValue");
                Long increment = (Long) col.getProperties().get("incrementValue");
                ddl.append(" IDENTITY(").append(seed != null ? seed : 1)
                   .append(",").append(increment != null ? increment : 1).append(")");
            }
            
            if (!col.isNullable()) ddl.append(" NOT NULL");
            if (col.getDefaultValue() != null) ddl.append(" DEFAULT ").append(col.getDefaultValue());
            
            if (i < columns.size() - 1 || !constraints.isEmpty()) ddl.append(",");
            ddl.append("\n");
        }
        
        for (int i = 0; i < constraints.size(); i++) {
            Constraint con = constraints.get(i);
            if (con.getConstraintType() == Constraint.ConstraintType.CHECK ||
                con.getConstraintType() == Constraint.ConstraintType.PRIMARY_KEY ||
                con.getConstraintType() == Constraint.ConstraintType.UNIQUE ||
                con.getConstraintType() == Constraint.ConstraintType.FOREIGN_KEY) {
                
                ddl.append("    CONSTRAINT [").append(con.getName()).append("] ");
                ddl.append(formatConstraint(con));
                if (i < constraints.size() - 1) ddl.append(",");
                ddl.append("\n");
            }
        }
        
        ddl.append(")");
        
        return ddl.toString();
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) {
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics(table, schema, catalog);
                    stats.setRowCount(rs.getLong("row_count"));
                    stats.setDataSize(rs.getLong("used_space_kb") * 1024);
                    stats.setTotalSize(rs.getLong("total_space_kb") * 1024);
                    stats.setProperty("unusedSpaceKb", rs.getLong("unused_space_kb"));
                    
                    Timestamp lastUpdate = rs.getTimestamp("last_stats_update");
                    if (lastUpdate != null) {
                        stats.setLastAnalyzed(lastUpdate.toInstant());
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
        return schemaName.equals("sys") ||
               schemaName.equals("INFORMATION_SCHEMA") ||
               schemaName.equals("guest") ||
               schemaName.startsWith("db_");
    }
    
    private String buildFullTypeName(ResultSet rs) throws SQLException {
        String typeName = rs.getString("type_name");
        int maxLength = rs.getInt("max_length");
        int precision = rs.getInt("precision");
        int scale = rs.getInt("scale");
        
        StringBuilder fullType = new StringBuilder(typeName);
        String lowerType = typeName.toLowerCase();
        
        if (lowerType.contains("char") || lowerType.contains("binary")) {
            if (maxLength == -1) {
                fullType.append("(MAX)");
            } else {
                int displayLength = lowerType.startsWith("n") ? maxLength / 2 : maxLength;
                fullType.append("(").append(displayLength).append(")");
            }
        } else if (lowerType.equals("decimal") || lowerType.equals("numeric")) {
            fullType.append("(").append(precision).append(",").append(scale).append(")");
        } else if (lowerType.equals("float")) {
            if (precision != 53) {
                fullType.append("(").append(precision).append(")");
            }
        } else if (lowerType.equals("datetime2") || lowerType.equals("datetimeoffset") || lowerType.equals("time")) {
            if (scale != 7) {
                fullType.append("(").append(scale).append(")");
            }
        }
        
        return fullType.toString();
    }
    
    private void loadIndexColumns(Connection conn, String fullTableName, int indexId, Index index) {
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_INDEX_COLUMNS)) {
            stmt.setString(1, fullTableName);
            stmt.setInt(2, indexId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("column_name");
                    Index.IndexColumn col = new Index.IndexColumn(columnName);
                    col.setOrdinalPosition(rs.getInt("key_ordinal"));
                    col.setAscending(!rs.getBoolean("is_descending_key"));
                    
                    if (rs.getBoolean("is_included_column")) {
                        index.setProperty("includedColumn_" + columnName, true);
                    }
                    
                    index.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get index columns: {}", e.getMessage());
        }
    }
    
    private void loadConstraintColumns(Connection conn, String constraintName, String fullTableName, 
                                      Constraint constraint) {
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_CONSTRAINT_COLUMNS)) {
            stmt.setString(1, constraintName);
            stmt.setString(2, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(
                        rs.getString("column_name"));
                    col.setOrdinalPosition(rs.getInt("key_ordinal"));
                    constraint.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get constraint columns: {}", e.getMessage());
        }
    }
    
    private void loadCheckConstraintDefinition(Connection conn, String constraintName, 
                                              String fullTableName, Constraint constraint) {
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_CHECK_CONSTRAINT_DEFINITION)) {
            stmt.setString(1, constraintName);
            stmt.setString(2, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    constraint.setCheckExpression(rs.getString("definition"));
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get check constraint definition: {}", e.getMessage());
        }
    }
    
    private void loadForeignKeys(Connection conn, String catalog, String schema, String table,
                                List<Constraint> constraints) {
        String fullTableName = schema + "." + table;
        
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_FOREIGN_KEYS)) {
            stmt.setString(1, fullTableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String constraintName = rs.getString("constraint_name");
                    Constraint constraint = new Constraint(constraintName, table, schema, catalog);
                    
                    constraint.setConstraintType(Constraint.ConstraintType.FOREIGN_KEY);
                    constraint.setReferencedTableSchema(rs.getString("ref_schema"));
                    constraint.setReferencedTableName(rs.getString("ref_table"));
                    constraint.setOnDelete(mapReferentialAction(rs.getString("delete_referential_action_desc")));
                    constraint.setOnUpdate(mapReferentialAction(rs.getString("update_referential_action_desc")));
                    constraint.setProperty("isDisabled", rs.getBoolean("is_disabled"));
                    constraint.setProperty("isNotTrusted", rs.getBoolean("is_not_trusted"));
                    
                    loadForeignKeyColumns(conn, rs.getInt("object_id"), constraint);
                    
                    constraints.add(constraint);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get foreign keys: {}", e.getMessage());
        }
    }
    
    private void loadForeignKeyColumns(Connection conn, int constraintObjectId, Constraint constraint) {
        try (PreparedStatement stmt = conn.prepareStatement(MSSQLQueries.GET_FOREIGN_KEY_COLUMNS)) {
            stmt.setInt(1, constraintObjectId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(
                        rs.getString("column_name"));
                    col.setOrdinalPosition(rs.getInt("constraint_column_id"));
                    col.setReferencedColumnName(rs.getString("ref_column_name"));
                    constraint.addColumn(col);
                }
            }
        } catch (SQLException e) {
            log.debug("Failed to get foreign key columns: {}", e.getMessage());
        }
    }
    
    private Index.IndexType mapIndexType(String typeDesc) {
        if (typeDesc == null) return Index.IndexType.BTREE;
        return switch (typeDesc.toUpperCase()) {
            case "CLUSTERED" -> Index.IndexType.CLUSTERED;
            case "NONCLUSTERED" -> Index.IndexType.NONCLUSTERED;
            case "HEAP" -> Index.IndexType.OTHER;
            case "XML" -> Index.IndexType.OTHER;
            case "SPATIAL" -> Index.IndexType.SPATIAL;
            case "CLUSTERED COLUMNSTORE" -> Index.IndexType.CLUSTERED;
            case "NONCLUSTERED COLUMNSTORE" -> Index.IndexType.NONCLUSTERED;
            default -> Index.IndexType.BTREE;
        };
    }
    
    private Constraint.ConstraintType mapConstraintType(String typeDesc) {
        if (typeDesc == null) return Constraint.ConstraintType.CHECK;
        return switch (typeDesc.toUpperCase()) {
            case "PRIMARY_KEY_CONSTRAINT" -> Constraint.ConstraintType.PRIMARY_KEY;
            case "UNIQUE_CONSTRAINT" -> Constraint.ConstraintType.UNIQUE;
            case "FOREIGN_KEY_CONSTRAINT" -> Constraint.ConstraintType.FOREIGN_KEY;
            case "CHECK_CONSTRAINT" -> Constraint.ConstraintType.CHECK;
            case "DEFAULT_CONSTRAINT" -> Constraint.ConstraintType.CHECK;
            default -> Constraint.ConstraintType.CHECK;
        };
    }
    
    private Constraint.ReferentialAction mapReferentialAction(String action) {
        if (action == null) return Constraint.ReferentialAction.NO_ACTION;
        return switch (action.toUpperCase()) {
            case "CASCADE" -> Constraint.ReferentialAction.CASCADE;
            case "SET_NULL" -> Constraint.ReferentialAction.SET_NULL;
            case "SET_DEFAULT" -> Constraint.ReferentialAction.SET_DEFAULT;
            case "NO_ACTION" -> Constraint.ReferentialAction.NO_ACTION;
            default -> Constraint.ReferentialAction.NO_ACTION;
        };
    }
    
    private Procedure.ProcedureType mapFunctionType(String typeDesc) {
        if (typeDesc == null) return Procedure.ProcedureType.FUNCTION;
        return switch (typeDesc.toUpperCase()) {
            case "SQL_SCALAR_FUNCTION" -> Procedure.ProcedureType.FUNCTION;
            case "SQL_INLINE_TABLE_VALUED_FUNCTION" -> Procedure.ProcedureType.FUNCTION;
            case "SQL_TABLE_VALUED_FUNCTION" -> Procedure.ProcedureType.FUNCTION;
            case "AGGREGATE_FUNCTION" -> Procedure.ProcedureType.AGGREGATE;
            default -> Procedure.ProcedureType.FUNCTION;
        };
    }
    
    private String formatConstraint(Constraint con) {
        StringBuilder sb = new StringBuilder();
        
        switch (con.getConstraintType()) {
            case PRIMARY_KEY -> {
                sb.append("PRIMARY KEY (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "[" + c.getColumnName() + "]").toList()));
                sb.append(")");
            }
            case FOREIGN_KEY -> {
                sb.append("FOREIGN KEY (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "[" + c.getColumnName() + "]").toList()));
                sb.append(") REFERENCES [").append(con.getReferencedTableSchema())
                  .append("].[").append(con.getReferencedTableName()).append("] (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "[" + c.getReferencedColumnName() + "]").toList()));
                sb.append(")");
            }
            case UNIQUE -> {
                sb.append("UNIQUE (");
                sb.append(String.join(", ", con.getColumns().stream()
                    .map(c -> "[" + c.getColumnName() + "]").toList()));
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
