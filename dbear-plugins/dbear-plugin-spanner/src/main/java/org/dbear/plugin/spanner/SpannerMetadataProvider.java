package org.dbear.plugin.spanner;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class SpannerMetadataProvider implements MetadataProvider {

    @Override
    public List<Schema> getSchemas(Connection connection) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_SCHEMAS);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                Schema schema = new Schema();
                schema.setName(rs.getString("schema_name"));
                schema.setComment(rs.getString("comment"));
                schemas.add(schema);
            }
        }
        if (schemas.isEmpty()) {
            Schema defaultSchema = new Schema();
            defaultSchema.setName("");
            schemas.add(defaultSchema);
        }
        return schemas;
    }

    @Override
    public List<Table> getTables(Connection connection, String schemaName) throws SQLException {
        List<Table> tables = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_TABLES)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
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
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_VIEWS)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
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
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_COLUMNS)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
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
        List<Index> indexes = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_INDEXES)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
            stmt.setString(2, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Index index = new Index();
                    index.setName(rs.getString("index_name"));
                    index.setUnique(rs.getBoolean("is_unique"));
                    index.setPrimary(rs.getBoolean("is_primary"));
                    index.setDefinition(rs.getString("definition"));
                    index.setComment(rs.getString("comment"));
                    indexes.add(index);
                }
            }
        }
        return indexes;
    }

    @Override
    public PrimaryKey getPrimaryKey(Connection connection, String schemaName, String tableName) throws SQLException {
        PrimaryKey pk = null;
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.GET_PRIMARY_KEY)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
            stmt.setString(2, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                List<String> columns = new ArrayList<>();
                String constraintName = null;
                while (rs.next()) {
                    if (constraintName == null) {
                        constraintName = rs.getString("constraint_name");
                    }
                    columns.add(rs.getString("column_name"));
                }
                if (!columns.isEmpty()) {
                    pk = new PrimaryKey();
                    pk.setName(constraintName);
                    pk.setColumns(columns);
                }
            }
        }
        return pk;
    }

    @Override
    public List<ForeignKey> getForeignKeys(Connection connection, String schemaName, String tableName) throws SQLException {
        List<ForeignKey> foreignKeys = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_FOREIGN_KEYS)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
            stmt.setString(2, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    ForeignKey fk = new ForeignKey();
                    fk.setName(rs.getString("constraint_name"));
                    fk.setColumnName(rs.getString("column_name"));
                    fk.setReferencedSchema(rs.getString("foreign_schema"));
                    fk.setReferencedTable(rs.getString("foreign_table"));
                    fk.setReferencedColumn(rs.getString("foreign_column"));
                    fk.setOnUpdate(rs.getString("on_update"));
                    fk.setOnDelete(rs.getString("on_delete"));
                    foreignKeys.add(fk);
                }
            }
        }
        return foreignKeys;
    }

    @Override
    public List<Procedure> getProcedures(Connection connection, String schemaName) throws SQLException {
        return new ArrayList<>();
    }

    @Override
    public List<Sequence> getSequences(Connection connection, String schemaName) throws SQLException {
        List<Sequence> sequences = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_SEQUENCES)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Sequence sequence = new Sequence();
                    sequence.setName(rs.getString("sequence_name"));
                    sequence.setSchema(schemaName);
                    sequence.setComment(rs.getString("comment"));
                    sequences.add(sequence);
                }
            }
        }
        return sequences;
    }

    @Override
    public String getTableDDL(Connection connection, String schemaName, String tableName) throws SQLException {
        return null;
    }

    @Override
    public String getViewDDL(Connection connection, String schemaName, String viewName) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(SpannerQueries.LIST_VIEWS)) {
            stmt.setString(1, schemaName != null ? schemaName : "");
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
        return false;
    }
}
