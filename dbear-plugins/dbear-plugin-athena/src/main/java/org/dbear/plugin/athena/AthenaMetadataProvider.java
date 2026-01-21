package org.dbear.plugin.athena;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class AthenaMetadataProvider implements MetadataProvider {

    @Override
    public List<Schema> getSchemas(Connection connection) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(AthenaQueries.LIST_SCHEMAS);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setName(rs.getString("schema_name"));
                schema.setComment(rs.getString("comment"));
                schemas.add(schema);
            }
        }
        return schemas;
    }

    @Override
    public List<Table> getTables(Connection connection, String schemaName) throws SQLException {
        List<Table> tables = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(AthenaQueries.LIST_TABLES)) {
            stmt.setString(1, schemaName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table table = new Table();
                    table.setName(rs.getString("table_name"));
                    table.setSchema(schemaName);
                    table.setComment(rs.getString("comment"));
                    table.setOwner(rs.getString("owner"));
                    table.setSize(rs.getString("size"));
                    tables.add(table);
                }
            }
        }
        return tables;
    }

    @Override
    public List<View> getViews(Connection connection, String schemaName) throws SQLException {
        List<View> views = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(AthenaQueries.LIST_VIEWS)) {
            stmt.setString(1, schemaName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    View view = new View();
                    view.setName(rs.getString("view_name"));
                    view.setSchema(schemaName);
                    view.setComment(rs.getString("comment"));
                    view.setOwner(rs.getString("owner"));
                    view.setDefinition(rs.getString("definition"));
                    views.add(view);
                }
            }
        }
        return views;
    }

    @Override
    public List<Column> getColumns(Connection connection, String schemaName, String tableName) throws SQLException {
        List<Column> columns = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(AthenaQueries.LIST_COLUMNS)) {
            stmt.setString(1, schemaName);
            stmt.setString(2, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column column = new Column();
                    column.setName(rs.getString("column_name"));
                    column.setDataType(rs.getString("data_type"));
                    column.setNullable("YES".equalsIgnoreCase(rs.getString("is_nullable")));
                    column.setDefaultValue(rs.getString("default_value"));
                    column.setComment(rs.getString("comment"));
                    column.setOrdinalPosition(rs.getInt("ordinal_position"));
                    columns.add(column);
                }
            }
        }
        return columns;
    }

    @Override
    public List<Index> getIndexes(Connection connection, String schemaName, String tableName) throws SQLException {
        return new ArrayList<>();
    }

    @Override
    public PrimaryKey getPrimaryKey(Connection connection, String schemaName, String tableName) throws SQLException {
        return null;
    }

    @Override
    public List<ForeignKey> getForeignKeys(Connection connection, String schemaName, String tableName) throws SQLException {
        return new ArrayList<>();
    }

    @Override
    public List<Procedure> getProcedures(Connection connection, String schemaName) throws SQLException {
        return new ArrayList<>();
    }

    @Override
    public List<Sequence> getSequences(Connection connection, String schemaName) throws SQLException {
        return new ArrayList<>();
    }

    @Override
    public String getTableDDL(Connection connection, String schemaName, String tableName) throws SQLException {
        String sql = String.format(AthenaQueries.GET_TABLE_DDL, schemaName, tableName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                return rs.getString(1);
            }
        }
        return null;
    }

    @Override
    public String getViewDDL(Connection connection, String schemaName, String viewName) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(AthenaQueries.LIST_VIEWS)) {
            stmt.setString(1, schemaName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    if (viewName.equals(rs.getString("view_name"))) {
                        return rs.getString("definition");
                    }
                }
            }
        }
        return null;
    }

    @Override
    public boolean supportsSchemas() {
        return true;
    }

    @Override
    public boolean supportsCatalogs() {
        return true;
    }
}
