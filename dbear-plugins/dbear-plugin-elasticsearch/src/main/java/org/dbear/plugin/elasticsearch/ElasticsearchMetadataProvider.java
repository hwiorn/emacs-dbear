package org.dbear.plugin.elasticsearch;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;
import org.pf4j.Extension;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

@Extension
public class ElasticsearchMetadataProvider implements MetadataProvider {

    @Override
    public String getDriverId() {
        return "elasticsearch";
    }

    @Override
    public List<SchemaInfo> getSchemas(Connection conn, String catalog) throws SQLException {
        List<SchemaInfo> schemas = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getSchemas(catalog, null)) {
            while (rs.next()) {
                schemas.add(SchemaInfo.builder()
                    .name(rs.getString("TABLE_SCHEM"))
                    .catalog(rs.getString("TABLE_CATALOG"))
                    .build());
            }
        }
        return schemas;
    }

    @Override
    public List<TableInfo> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<TableInfo> tables = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                tables.add(TableInfo.builder()
                    .name(rs.getString("TABLE_NAME"))
                    .schema(rs.getString("TABLE_SCHEM"))
                    .catalog(rs.getString("TABLE_CAT"))
                    .type(rs.getString("TABLE_TYPE"))
                    .remarks(rs.getString("REMARKS"))
                    .build());
            }
        }
        return tables;
    }

    @Override
    public List<ColumnInfo> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<ColumnInfo> columns = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getColumns(catalog, schema, table, "%")) {
            while (rs.next()) {
                columns.add(ColumnInfo.builder()
                    .name(rs.getString("COLUMN_NAME"))
                    .dataType(rs.getString("TYPE_NAME"))
                    .size(rs.getInt("COLUMN_SIZE"))
                    .decimalDigits(rs.getInt("DECIMAL_DIGITS"))
                    .nullable(rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable)
                    .remarks(rs.getString("REMARKS"))
                    .defaultValue(rs.getString("COLUMN_DEF"))
                    .ordinalPosition(rs.getInt("ORDINAL_POSITION"))
                    .build());
            }
        }
        return columns;
    }

    @Override
    public List<PrimaryKeyInfo> getPrimaryKeys(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<PrimaryKeyInfo> keys = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getPrimaryKeys(catalog, schema, table)) {
            while (rs.next()) {
                keys.add(PrimaryKeyInfo.builder()
                    .columnName(rs.getString("COLUMN_NAME"))
                    .keySeq(rs.getInt("KEY_SEQ"))
                    .pkName(rs.getString("PK_NAME"))
                    .build());
            }
        }
        return keys;
    }

    @Override
    public List<IndexInfo> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<IndexInfo> indexes = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getIndexInfo(catalog, schema, table, false, false)) {
            while (rs.next()) {
                String indexName = rs.getString("INDEX_NAME");
                if (indexName != null) {
                    indexes.add(IndexInfo.builder()
                        .name(indexName)
                        .tableName(rs.getString("TABLE_NAME"))
                        .columnName(rs.getString("COLUMN_NAME"))
                        .nonUnique(rs.getBoolean("NON_UNIQUE"))
                        .ordinalPosition(rs.getInt("ORDINAL_POSITION"))
                        .type(String.valueOf(rs.getShort("TYPE")))
                        .build());
                }
            }
        }
        return indexes;
    }

    @Override
    public List<ForeignKeyInfo> getForeignKeys(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<ForeignKeyInfo> keys = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getImportedKeys(catalog, schema, table)) {
            while (rs.next()) {
                keys.add(ForeignKeyInfo.builder()
                    .fkName(rs.getString("FK_NAME"))
                    .fkColumnName(rs.getString("FKCOLUMN_NAME"))
                    .pkTableName(rs.getString("PKTABLE_NAME"))
                    .pkColumnName(rs.getString("PKCOLUMN_NAME"))
                    .keySeq(rs.getInt("KEY_SEQ"))
                    .updateRule(String.valueOf(rs.getShort("UPDATE_RULE")))
                    .deleteRule(String.valueOf(rs.getShort("DELETE_RULE")))
                    .build());
            }
        }
        return keys;
    }
}
