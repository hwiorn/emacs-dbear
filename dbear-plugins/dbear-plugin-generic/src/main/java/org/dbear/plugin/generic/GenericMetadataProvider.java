package org.dbear.plugin.generic;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class GenericMetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(GenericMetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        try {
            DatabaseMetaData meta = conn.getMetaData();
            try (ResultSet rs = meta.getCatalogs()) {
                while (rs.next()) {
                    String name = rs.getString("TABLE_CAT");
                    if (name != null) {
                        catalogs.add(new Catalog(name));
                    }
                }
            }
            
            if (catalogs.isEmpty()) {
                String currentCatalog = conn.getCatalog();
                if (currentCatalog != null && !currentCatalog.isEmpty()) {
                    catalogs.add(new Catalog(currentCatalog));
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get catalogs: {}", e.getMessage());
        }
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) {
        List<Schema> schemas = new ArrayList<>();
        try {
            DatabaseMetaData meta = conn.getMetaData();
            try (ResultSet rs = meta.getSchemas(catalog, null)) {
                while (rs.next()) {
                    String schemaName = rs.getString("TABLE_SCHEM");
                    String catalogName = rs.getString("TABLE_CATALOG");
                    Schema schema = new Schema(schemaName, catalogName);
                    
                    if (schemaName != null) {
                        boolean isSystem = schemaName.equalsIgnoreCase("information_schema") ||
                                          schemaName.equalsIgnoreCase("pg_catalog") ||
                                          schemaName.equalsIgnoreCase("sys") ||
                                          schemaName.equalsIgnoreCase("mysql") ||
                                          schemaName.startsWith("pg_");
                        schema.setSystem(isSystem);
                    }
                    
                    schemas.add(schema);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get schemas: {}", e.getMessage());
        }
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) {
        List<Table> tables = new ArrayList<>();
        try {
            DatabaseMetaData meta = conn.getMetaData();
            String[] types = {"TABLE", "VIEW", "MATERIALIZED VIEW", "SYSTEM TABLE", "FOREIGN TABLE"};
            
            try (ResultSet rs = meta.getTables(catalog, schema, null, types)) {
                while (rs.next()) {
                    String tableName = rs.getString("TABLE_NAME");
                    String tableSchema = rs.getString("TABLE_SCHEM");
                    String tableCatalog = rs.getString("TABLE_CAT");
                    String tableType = rs.getString("TABLE_TYPE");
                    String remarks = rs.getString("REMARKS");
                    
                    Table table = new Table(tableName, tableSchema, tableCatalog);
                    table.setDescription(remarks);
                    table.setTableType(mapTableType(tableType));
                    
                    tables.add(table);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get tables: {}", e.getMessage());
        }
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) {
        List<Column> columns = new ArrayList<>();
        try {
            DatabaseMetaData meta = conn.getMetaData();
            
            List<String> pkColumns = getPrimaryKeyColumns(meta, catalog, schema, table);
            
            try (ResultSet rs = meta.getColumns(catalog, schema, table, null)) {
                while (rs.next()) {
                    String columnName = rs.getString("COLUMN_NAME");
                    Column column = new Column(columnName, table, schema, catalog);
                    
                    column.setOrdinalPosition(rs.getInt("ORDINAL_POSITION"));
                    column.setDataType(rs.getString("TYPE_NAME"));
                    column.setFullTypeName(buildFullTypeName(rs));
                    column.setPrecision(getIntOrNull(rs, "COLUMN_SIZE"));
                    column.setScale(getIntOrNull(rs, "DECIMAL_DIGITS"));
                    column.setNullable("YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")));
                    column.setDefaultValue(rs.getString("COLUMN_DEF"));
                    column.setDescription(rs.getString("REMARKS"));
                    column.setAutoIncrement("YES".equalsIgnoreCase(rs.getString("IS_AUTOINCREMENT")));
                    column.setGenerated("YES".equalsIgnoreCase(rs.getString("IS_GENERATEDCOLUMN")));
                    column.setPrimaryKey(pkColumns.contains(columnName));
                    
                    columns.add(column);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get columns: {}", e.getMessage());
        }
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) {
        List<Index> indexes = new ArrayList<>();
        try {
            DatabaseMetaData meta = conn.getMetaData();
            
            try (ResultSet rs = meta.getIndexInfo(catalog, schema, table, false, true)) {
                String currentIndexName = null;
                Index currentIndex = null;
                
                while (rs.next()) {
                    String indexName = rs.getString("INDEX_NAME");
                    if (indexName == null) continue;
                    
                    if (!indexName.equals(currentIndexName)) {
                        if (currentIndex != null) {
                            indexes.add(currentIndex);
                        }
                        
                        currentIndex = new Index(indexName, table, schema, catalog);
                        currentIndex.setUnique(!rs.getBoolean("NON_UNIQUE"));
                        currentIndex.setIndexType(mapIndexType(rs.getShort("TYPE")));
                        currentIndexName = indexName;
                    }
                    
                    String columnName = rs.getString("COLUMN_NAME");
                    if (columnName != null && currentIndex != null) {
                        Index.IndexColumn col = new Index.IndexColumn(columnName);
                        col.setOrdinalPosition(rs.getInt("ORDINAL_POSITION"));
                        col.setAscending(!"D".equalsIgnoreCase(rs.getString("ASC_OR_DESC")));
                        currentIndex.addColumn(col);
                    }
                }
                
                if (currentIndex != null) {
                    indexes.add(currentIndex);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get indexes: {}", e.getMessage());
        }
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) {
        List<Constraint> constraints = new ArrayList<>();
        
        try {
            DatabaseMetaData meta = conn.getMetaData();
            
            addPrimaryKeyConstraint(meta, catalog, schema, table, constraints);
            addForeignKeyConstraints(meta, catalog, schema, table, constraints);
            
        } catch (SQLException e) {
            log.warn("Failed to get constraints: {}", e.getMessage());
        }
        return constraints;
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) {
        List<Procedure> procedures = new ArrayList<>();
        try {
            DatabaseMetaData meta = conn.getMetaData();
            
            try (ResultSet rs = meta.getProcedures(catalog, schema, null)) {
                while (rs.next()) {
                    String procName = rs.getString("PROCEDURE_NAME");
                    String procSchema = rs.getString("PROCEDURE_SCHEM");
                    String procCatalog = rs.getString("PROCEDURE_CAT");
                    
                    Procedure proc = new Procedure(procName, procSchema, procCatalog);
                    proc.setDescription(rs.getString("REMARKS"));
                    
                    int procType = rs.getInt("PROCEDURE_TYPE");
                    if (procType == DatabaseMetaData.procedureReturnsResult) {
                        proc.setProcedureType(Procedure.ProcedureType.FUNCTION);
                    } else {
                        proc.setProcedureType(Procedure.ProcedureType.PROCEDURE);
                    }
                    
                    procedures.add(proc);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get procedures: {}", e.getMessage());
        }
        return procedures;
    }
    
    private List<String> getPrimaryKeyColumns(DatabaseMetaData meta, String catalog, String schema, String table) {
        List<String> pkColumns = new ArrayList<>();
        try (ResultSet rs = meta.getPrimaryKeys(catalog, schema, table)) {
            while (rs.next()) {
                pkColumns.add(rs.getString("COLUMN_NAME"));
            }
        } catch (SQLException e) {
            log.debug("Failed to get primary keys: {}", e.getMessage());
        }
        return pkColumns;
    }
    
    private void addPrimaryKeyConstraint(DatabaseMetaData meta, String catalog, String schema, 
                                         String table, List<Constraint> constraints) throws SQLException {
        try (ResultSet rs = meta.getPrimaryKeys(catalog, schema, table)) {
            String pkName = null;
            Constraint pk = null;
            
            while (rs.next()) {
                String constraintName = rs.getString("PK_NAME");
                if (constraintName == null) constraintName = "PRIMARY";
                
                if (!constraintName.equals(pkName)) {
                    if (pk != null) {
                        constraints.add(pk);
                    }
                    pk = new Constraint(constraintName, table, schema, catalog);
                    pk.setConstraintType(Constraint.ConstraintType.PRIMARY_KEY);
                    pkName = constraintName;
                }
                
                if (pk != null) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(rs.getString("COLUMN_NAME"));
                    col.setOrdinalPosition(rs.getInt("KEY_SEQ"));
                    pk.addColumn(col);
                }
            }
            
            if (pk != null) {
                constraints.add(pk);
            }
        }
    }
    
    private void addForeignKeyConstraints(DatabaseMetaData meta, String catalog, String schema,
                                          String table, List<Constraint> constraints) throws SQLException {
        try (ResultSet rs = meta.getImportedKeys(catalog, schema, table)) {
            String fkName = null;
            Constraint fk = null;
            
            while (rs.next()) {
                String constraintName = rs.getString("FK_NAME");
                if (constraintName == null) continue;
                
                if (!constraintName.equals(fkName)) {
                    if (fk != null) {
                        constraints.add(fk);
                    }
                    fk = new Constraint(constraintName, table, schema, catalog);
                    fk.setConstraintType(Constraint.ConstraintType.FOREIGN_KEY);
                    fk.setReferencedTableCatalog(rs.getString("PKTABLE_CAT"));
                    fk.setReferencedTableSchema(rs.getString("PKTABLE_SCHEM"));
                    fk.setReferencedTableName(rs.getString("PKTABLE_NAME"));
                    fk.setOnUpdate(mapReferentialAction(rs.getInt("UPDATE_RULE")));
                    fk.setOnDelete(mapReferentialAction(rs.getInt("DELETE_RULE")));
                    fkName = constraintName;
                }
                
                if (fk != null) {
                    Constraint.ConstraintColumn col = new Constraint.ConstraintColumn(rs.getString("FKCOLUMN_NAME"));
                    col.setOrdinalPosition(rs.getInt("KEY_SEQ"));
                    col.setReferencedColumnName(rs.getString("PKCOLUMN_NAME"));
                    fk.addColumn(col);
                }
            }
            
            if (fk != null) {
                constraints.add(fk);
            }
        }
    }
    
    private Table.TableType mapTableType(String jdbcType) {
        if (jdbcType == null) return Table.TableType.TABLE;
        return switch (jdbcType.toUpperCase()) {
            case "TABLE" -> Table.TableType.TABLE;
            case "VIEW" -> Table.TableType.VIEW;
            case "MATERIALIZED VIEW" -> Table.TableType.MATERIALIZED_VIEW;
            case "SYSTEM TABLE" -> Table.TableType.SYSTEM_TABLE;
            case "FOREIGN TABLE" -> Table.TableType.FOREIGN_TABLE;
            case "ALIAS", "SYNONYM" -> Table.TableType.SYNONYM;
            case "LOCAL TEMPORARY", "GLOBAL TEMPORARY" -> Table.TableType.TEMPORARY;
            default -> Table.TableType.TABLE;
        };
    }
    
    private Index.IndexType mapIndexType(short jdbcType) {
        return switch (jdbcType) {
            case DatabaseMetaData.tableIndexHashed -> Index.IndexType.HASH;
            case DatabaseMetaData.tableIndexClustered -> Index.IndexType.CLUSTERED;
            default -> Index.IndexType.BTREE;
        };
    }
    
    private Constraint.ReferentialAction mapReferentialAction(int action) {
        return switch (action) {
            case DatabaseMetaData.importedKeyCascade -> Constraint.ReferentialAction.CASCADE;
            case DatabaseMetaData.importedKeySetNull -> Constraint.ReferentialAction.SET_NULL;
            case DatabaseMetaData.importedKeySetDefault -> Constraint.ReferentialAction.SET_DEFAULT;
            case DatabaseMetaData.importedKeyRestrict -> Constraint.ReferentialAction.RESTRICT;
            default -> Constraint.ReferentialAction.NO_ACTION;
        };
    }
    
    private String buildFullTypeName(ResultSet rs) throws SQLException {
        String typeName = rs.getString("TYPE_NAME");
        int size = rs.getInt("COLUMN_SIZE");
        int scale = rs.getInt("DECIMAL_DIGITS");
        
        if (size > 0) {
            if (scale > 0) {
                return String.format("%s(%d,%d)", typeName, size, scale);
            }
            if (typeName.toLowerCase().contains("char") || 
                typeName.toLowerCase().contains("binary") ||
                typeName.toLowerCase().contains("bit")) {
                return String.format("%s(%d)", typeName, size);
            }
        }
        return typeName;
    }
    
    private Integer getIntOrNull(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
