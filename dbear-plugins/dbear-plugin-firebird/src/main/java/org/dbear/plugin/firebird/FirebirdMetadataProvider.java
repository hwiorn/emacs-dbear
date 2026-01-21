package org.dbear.plugin.firebird;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class FirebirdMetadataProvider implements MetadataProvider {
    @Override public List<Schema> getSchemas(Connection connection) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        Schema schema = new Schema();
        schema.setName("");
        schemas.add(schema);
        return schemas;
    }
    @Override public List<Table> getTables(Connection connection, String schemaName) throws SQLException {
        List<Table> tables = new ArrayList<>();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery(FirebirdQueries.LIST_TABLES)) {
            while (rs.next()) { Table t = new Table(); t.setName(rs.getString("table_name")); t.setComment(rs.getString("comment")); t.setOwner(rs.getString("owner")); tables.add(t); }
        }
        return tables;
    }
    @Override public List<View> getViews(Connection connection, String schemaName) throws SQLException {
        List<View> views = new ArrayList<>();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery(FirebirdQueries.LIST_VIEWS)) {
            while (rs.next()) { View v = new View(); v.setName(rs.getString("view_name")); v.setComment(rs.getString("comment")); v.setDefinition(rs.getString("definition")); views.add(v); }
        }
        return views;
    }
    @Override public List<Column> getColumns(Connection connection, String schemaName, String tableName) throws SQLException {
        List<Column> columns = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(FirebirdQueries.LIST_COLUMNS)) {
            stmt.setString(1, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) { Column c = new Column(); c.setName(rs.getString("column_name")); c.setDataType(rs.getString("data_type")); c.setNullable("YES".equals(rs.getString("is_nullable"))); c.setDefaultValue(rs.getString("default_value")); c.setOrdinalPosition(rs.getInt("ordinal_position")); columns.add(c); }
            }
        }
        return columns;
    }
    @Override public List<Index> getIndexes(Connection connection, String schemaName, String tableName) throws SQLException {
        List<Index> indexes = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(FirebirdQueries.LIST_INDEXES)) {
            stmt.setString(1, tableName);
            try (ResultSet rs = stmt.executeQuery()) { while (rs.next()) { Index i = new Index(); i.setName(rs.getString("index_name")); i.setUnique(rs.getBoolean("is_unique")); indexes.add(i); } }
        }
        return indexes;
    }
    @Override public PrimaryKey getPrimaryKey(Connection connection, String schemaName, String tableName) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(FirebirdQueries.GET_PRIMARY_KEY)) {
            stmt.setString(1, tableName);
            try (ResultSet rs = stmt.executeQuery()) {
                List<String> cols = new ArrayList<>(); String name = null;
                while (rs.next()) { if (name == null) name = rs.getString("constraint_name"); cols.add(rs.getString("column_name")); }
                if (!cols.isEmpty()) { PrimaryKey pk = new PrimaryKey(); pk.setName(name); pk.setColumns(cols); return pk; }
            }
        }
        return null;
    }
    @Override public List<ForeignKey> getForeignKeys(Connection connection, String schemaName, String tableName) throws SQLException {
        List<ForeignKey> fks = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement(FirebirdQueries.LIST_FOREIGN_KEYS)) {
            stmt.setString(1, tableName);
            try (ResultSet rs = stmt.executeQuery()) { while (rs.next()) { ForeignKey fk = new ForeignKey(); fk.setName(rs.getString("constraint_name")); fk.setColumnName(rs.getString("column_name")); fk.setReferencedTable(rs.getString("foreign_table")); fk.setReferencedColumn(rs.getString("foreign_column")); fks.add(fk); } }
        }
        return fks;
    }
    @Override public List<Procedure> getProcedures(Connection connection, String schemaName) throws SQLException {
        List<Procedure> procs = new ArrayList<>();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery(FirebirdQueries.LIST_PROCEDURES)) {
            while (rs.next()) { Procedure p = new Procedure(); p.setName(rs.getString("procedure_name")); p.setType("PROCEDURE"); procs.add(p); }
        }
        return procs;
    }
    @Override public List<Sequence> getSequences(Connection connection, String schemaName) throws SQLException {
        List<Sequence> seqs = new ArrayList<>();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery(FirebirdQueries.LIST_SEQUENCES)) {
            while (rs.next()) { Sequence s = new Sequence(); s.setName(rs.getString("sequence_name")); seqs.add(s); }
        }
        return seqs;
    }
    @Override public String getTableDDL(Connection connection, String schemaName, String tableName) throws SQLException { return null; }
    @Override public String getViewDDL(Connection connection, String schemaName, String viewName) throws SQLException { return null; }
    @Override public boolean supportsSchemas() { return false; }
    @Override public boolean supportsCatalogs() { return false; }
}
