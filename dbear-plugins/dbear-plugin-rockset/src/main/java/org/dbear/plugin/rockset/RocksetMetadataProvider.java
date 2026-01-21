package org.dbear.plugin.rockset;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;
import org.pf4j.Extension;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Metadata provider for Rockset real-time analytics database.
 * Extracts workspaces, collections, views, and query lambdas.
 */
@Extension
public class RocksetMetadataProvider implements MetadataProvider {

    @Override
    public String getDriverId() {
        return "rockset";
    }

    @Override
    public List<SchemaInfo> getSchemas(Connection conn, String catalog) throws SQLException {
        List<SchemaInfo> schemas = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(RocksetQueries.LIST_WORKSPACES);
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
        
        // Get collections
        try (PreparedStatement stmt = conn.prepareStatement(RocksetQueries.LIST_COLLECTIONS)) {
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
        
        // Get views
        try (PreparedStatement stmt = conn.prepareStatement(RocksetQueries.LIST_VIEWS)) {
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
        try (PreparedStatement stmt = conn.prepareStatement(RocksetQueries.LIST_COLUMNS)) {
            stmt.setString(1, schema);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    columns.add(ColumnInfo.builder()
                        .name(rs.getString("column_name"))
                        .dataType(rs.getString("data_type"))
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
    public List<ProcedureInfo> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        List<ProcedureInfo> procedures = new ArrayList<>();
        try (PreparedStatement stmt = conn.prepareStatement(RocksetQueries.LIST_QUERY_LAMBDAS)) {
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
