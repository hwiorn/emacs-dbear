package org.dbear.plugin.hive;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class HiveMetadataProvider implements MetadataProvider {

    @Override
    public List<Schema> getSchemas(Connection connection) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(HiveQueries.LIST_SCHEMAS)) {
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
        String sql = String.format(HiveQueries.LIST_TABLES, schemaName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                Table table = new Table();
                table.setName(rs.getString(1));
                table.setSchema(schemaName);
                tables.add(table);
            }
        }
        return tables;
    }

    @Override
    public List<View> getViews(Connection connection, String schemaName) throws SQLException {
        List<View> views = new ArrayList<>();
        String sql = String.format(HiveQueries.LIST_VIEWS, schemaName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                View view = new View();
                view.setName(rs.getString(1));
                view.setSchema(schemaName);
                views.add(view);
            }
        } catch (SQLException e) {
            // SHOW VIEWS might not be supported in older Hive versions
        }
        return views;
    }

    @Override
    public List<Column> getColumns(Connection connection, String schemaName, String tableName) throws SQLException {
        List<Column> columns = new ArrayList<>();
        String sql = String.format(HiveQueries.LIST_COLUMNS, schemaName, tableName);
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
        List<Index> indexes = new ArrayList<>();
        String sql = String.format(HiveQueries.LIST_INDEXES, schemaName, tableName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                Index index = new Index();
                index.setName(rs.getString(1));
                indexes.add(index);
            }
        } catch (SQLException e) {
            // Indexes might not be supported
        }
        return indexes;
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
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(HiveQueries.LIST_PROCEDURES)) {
            while (rs.next()) {
                Procedure procedure = new Procedure();
                procedure.setName(rs.getString(1));
                procedure.setSchema(schemaName);
                procedure.setType("FUNCTION");
                procedures.add(procedure);
            }
        }
        return procedures;
    }

    @Override
    public List<Sequence> getSequences(Connection connection, String schemaName) throws SQLException {
        return new ArrayList<>();
    }

    @Override
    public String getTableDDL(Connection connection, String schemaName, String tableName) throws SQLException {
        StringBuilder ddl = new StringBuilder();
        String sql = String.format(HiveQueries.GET_TABLE_DDL, schemaName, tableName);
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                ddl.append(rs.getString(1)).append("\n");
            }
        }
        return ddl.length() > 0 ? ddl.toString() : null;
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
        return false;
    }
}
