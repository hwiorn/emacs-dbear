package org.dbear.plugin.planetscale;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;
import org.pf4j.Extension;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

@Extension
public class PlanetScaleMetadataProvider implements MetadataProvider {

    @Override
    public String getDriverId() {
        return "planetscale";
    }

    @Override
    public List<SchemaInfo> getSchemas(Connection conn, String catalog) throws SQLException {
        List<SchemaInfo> schemas = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(PlanetScaleQueries.LIST_SCHEMAS);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                schemas.add(SchemaInfo.builder()
                    .name(rs.getString("schema_name"))
                    .catalog(catalog)
                    .build());
            }
        }
        return schemas;
    }

    @Override
    public List<TableInfo> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<TableInfo> tables = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(PlanetScaleQueries.LIST_TABLES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    tables.add(TableInfo.builder()
                        .name(rs.getString("table_name"))
                        .schema(rs.getString("table_schema"))
                        .catalog(catalog)
                        .type(rs.getString("table_type"))
                        .remarks(rs.getString("remarks"))
                        .build());
                }
            }
        }
        return tables;
    }

    @Override
    public List<ColumnInfo> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<ColumnInfo> columns = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(PlanetScaleQueries.LIST_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    columns.add(ColumnInfo.builder()
                        .name(rs.getString("column_name"))
                        .dataType(rs.getString("data_type"))
                        .typeName(rs.getString("type_name"))
                        .size(rs.getObject("column_size") != null ? rs.getInt("column_size") : null)
                        .decimalDigits(rs.getObject("decimal_digits") != null ? rs.getInt("decimal_digits") : null)
                        .nullable(rs.getInt("nullable") == 1)
                        .remarks(rs.getString("remarks"))
                        .defaultValue(rs.getString("column_def"))
                        .ordinalPosition(rs.getInt("ordinal_position"))
                        .build());
                }
            }
        }
        return columns;
    }

    @Override
    public List<PrimaryKeyInfo> getPrimaryKeys(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<PrimaryKeyInfo> keys = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(PlanetScaleQueries.LIST_PRIMARY_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    keys.add(PrimaryKeyInfo.builder()
                        .columnName(rs.getString("column_name"))
                        .keySeq(rs.getInt("key_seq"))
                        .pkName(rs.getString("pk_name"))
                        .build());
                }
            }
        }
        return keys;
    }

    @Override
    public List<IndexInfo> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<IndexInfo> indexes = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(PlanetScaleQueries.LIST_INDEXES)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    indexes.add(IndexInfo.builder()
                        .name(rs.getString("index_name"))
                        .tableName(rs.getString("table_name"))
                        .columnName(rs.getString("column_name"))
                        .nonUnique(rs.getBoolean("non_unique"))
                        .ordinalPosition(rs.getInt("ordinal_position"))
                        .type(rs.getString("type"))
                        .build());
                }
            }
        }
        return indexes;
    }

    @Override
    public List<ForeignKeyInfo> getForeignKeys(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<ForeignKeyInfo> keys = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(PlanetScaleQueries.LIST_FOREIGN_KEYS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    keys.add(ForeignKeyInfo.builder()
                        .fkName(rs.getString("fk_name"))
                        .fkColumnName(rs.getString("fkcolumn_name"))
                        .pkTableName(rs.getString("pktable_name"))
                        .pkColumnName(rs.getString("pkcolumn_name"))
                        .keySeq(rs.getInt("key_seq"))
                        .updateRule(rs.getString("update_rule"))
                        .deleteRule(rs.getString("delete_rule"))
                        .build());
                }
            }
        }
        return keys;
    }

    @Override
    public List<ProcedureInfo> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<ProcedureInfo> procedures = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(PlanetScaleQueries.LIST_PROCEDURES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    procedures.add(ProcedureInfo.builder()
                        .name(rs.getString("routine_name"))
                        .schema(rs.getString("routine_schema"))
                        .catalog(catalog)
                        .type(rs.getString("routine_type"))
                        .remarks(rs.getString("remarks"))
                        .build());
                }
            }
        }
        return procedures;
    }
}
