package org.dbear.plugin.databricks;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class DatabricksMetadataProvider implements MetadataProvider {

    @Override
    public List<Schema> getSchemas(Connection connection) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(DatabricksQueries.LIST_SCHEMAS)) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setName(rs.getString(1));
                schemas.add(schema);
            }
        }
        return schemas;
    }

    @Override
    public List<Table> getTables(Connection connection, String schemaName) throws SQLException {
        List<Table> tables = new ArrayList<>();
        String sql = String.format(DatabricksQueries.LIST_TABLES, schemaName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                Table table = new Table();
                table.setName(rs.getString("tableName"));
                table.setSchema(schemaName);
                if (rs.getMetaData().getColumnCount() > 2) {
                    table.setComment(rs.getString("isTemporary"));
                }
                tables.add(table);
            }
        }
        return tables;
    }

    @Override
    public List<View> getViews(Connection connection, String schemaName) throws SQLException {
        List<View> views = new ArrayList<>();
        String sql = String.format(DatabricksQueries.LIST_VIEWS, schemaName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                View view = new View();
                view.setName(rs.getString(1));
                view.setSchema(schemaName);
                views.add(view);
            }
        } catch (SQLException e) {
            // Views might not be supported in all Databricks versions
        }
        return views;
    }

    @Override
    public List<Column> getColumns(Connection connection, String schemaName, String tableName) throws SQLException {
        List<Column> columns = new ArrayList<>();
        String sql = String.format(DatabricksQueries.LIST_COLUMNS, schemaName, tableName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            int ordinal = 1;
            while (rs.next()) {
                String colName = rs.getString("col_name");
                if (colName == null || colName.isEmpty() || colName.startsWith("#")) {
                    continue;
                }
                Column column = new Column();
                column.setName(colName);
                column.setDataType(rs.getString("data_type"));
                column.setComment(rs.getString("comment"));
                column.setOrdinalPosition(ordinal++);
                column.setNullable(true);
                columns.add(column);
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
        List<Procedure> procedures = new ArrayList<>();
        String sql = String.format(DatabricksQueries.LIST_PROCEDURES, schemaName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                Procedure procedure = new Procedure();
                procedure.setName(rs.getString(1));
                procedure.setSchema(schemaName);
                procedure.setType("FUNCTION");
                procedures.add(procedure);
            }
        } catch (SQLException e) {
            // Functions might not be supported
        }
        return procedures;
    }

    @Override
    public List<Sequence> getSequences(Connection connection, String schemaName) throws SQLException {
        return new ArrayList<>();
    }

    @Override
    public String getTableDDL(Connection connection, String schemaName, String tableName) throws SQLException {
        String sql = String.format(DatabricksQueries.GET_TABLE_DDL, schemaName, tableName);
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
        return getTableDDL(connection, schemaName, viewName);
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
