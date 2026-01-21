package org.dbear.plugin.informix;

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class InformixMetadataProvider implements MetadataProvider {
    @Override public List<Schema> getSchemas(Connection c) throws SQLException { List<Schema> l = new ArrayList<>(); try (PreparedStatement s = c.prepareStatement(InformixQueries.LIST_SCHEMAS); ResultSet r = s.executeQuery()) { while (r.next()) { Schema x = new Schema(); x.setName(r.getString("schema_name")); l.add(x); } } return l; }
    @Override public List<Table> getTables(Connection c, String schema) throws SQLException { List<Table> l = new ArrayList<>(); try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(InformixQueries.LIST_TABLES)) { while (r.next()) { Table x = new Table(); x.setName(r.getString("table_name")); x.setSchema(schema); x.setOwner(r.getString("owner")); l.add(x); } } return l; }
    @Override public List<View> getViews(Connection c, String schema) throws SQLException { List<View> l = new ArrayList<>(); try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(InformixQueries.LIST_VIEWS)) { while (r.next()) { View x = new View(); x.setName(r.getString("view_name")); x.setDefinition(r.getString("definition")); l.add(x); } } return l; }
    @Override public List<Column> getColumns(Connection c, String schema, String table) throws SQLException { List<Column> l = new ArrayList<>(); try (PreparedStatement s = c.prepareStatement(InformixQueries.LIST_COLUMNS)) { s.setString(1, table); try (ResultSet r = s.executeQuery()) { while (r.next()) { Column x = new Column(); x.setName(r.getString("column_name")); x.setDataType(r.getString("data_type")); x.setNullable(true); x.setOrdinalPosition(r.getInt("ordinal_position")); l.add(x); } } } return l; }
    @Override public List<Index> getIndexes(Connection c, String schema, String table) throws SQLException { List<Index> l = new ArrayList<>(); try (PreparedStatement s = c.prepareStatement(InformixQueries.LIST_INDEXES)) { s.setString(1, table); try (ResultSet r = s.executeQuery()) { while (r.next()) { Index x = new Index(); x.setName(r.getString("index_name")); x.setUnique(r.getBoolean("is_unique")); l.add(x); } } } return l; }
    @Override public PrimaryKey getPrimaryKey(Connection c, String schema, String table) throws SQLException { try (PreparedStatement s = c.prepareStatement(InformixQueries.GET_PRIMARY_KEY)) { s.setString(1, table); try (ResultSet r = s.executeQuery()) { List<String> cols = new ArrayList<>(); String name = null; while (r.next()) { if (name == null) name = r.getString("constraint_name"); cols.add(r.getString("column_name")); } if (!cols.isEmpty()) { PrimaryKey pk = new PrimaryKey(); pk.setName(name); pk.setColumns(cols); return pk; } } } return null; }
    @Override public List<ForeignKey> getForeignKeys(Connection c, String schema, String table) throws SQLException { return new ArrayList<>(); }
    @Override public List<Procedure> getProcedures(Connection c, String schema) throws SQLException { List<Procedure> l = new ArrayList<>(); try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(InformixQueries.LIST_PROCEDURES)) { while (r.next()) { Procedure x = new Procedure(); x.setName(r.getString("procedure_name")); x.setType(r.getString("procedure_type")); l.add(x); } } return l; }
    @Override public List<Sequence> getSequences(Connection c, String schema) throws SQLException { List<Sequence> l = new ArrayList<>(); try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(InformixQueries.LIST_SEQUENCES)) { while (r.next()) { Sequence x = new Sequence(); x.setName(r.getString("sequence_name")); l.add(x); } } return l; }
    @Override public String getTableDDL(Connection c, String schema, String table) throws SQLException { return null; }
    @Override public String getViewDDL(Connection c, String schema, String view) throws SQLException { return null; }
    @Override public boolean supportsSchemas() { return false; }
    @Override public boolean supportsCatalogs() { return true; }
}
