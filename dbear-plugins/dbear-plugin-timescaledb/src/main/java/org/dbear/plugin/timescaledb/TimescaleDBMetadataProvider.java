package org.dbear.plugin.timescaledb;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class TimescaleDBMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT datname FROM pg_database WHERE datname NOT IN ('template0','template1')")) {
            while (rs.next()) {
                Catalog c = new Catalog();
                c.setName(rs.getString("datname"));
                catalogs.add(c);
            }
        }
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT nspname FROM pg_namespace WHERE nspname NOT LIKE 'pg_%' AND nspname != 'information_schema'")) {
            while (rs.next()) {
                Schema s = new Schema();
                s.setCatalogName(catalog);
                s.setName(rs.getString("nspname"));
                schemas.add(s);
            }
        }
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        String query = "SELECT c.relname, CASE c.relkind WHEN 'r' THEN 'TABLE' WHEN 'v' THEN 'VIEW' END AS type " +
                      "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace " +
                      "WHERE n.nspname = ? AND c.relkind IN ('r','v') ORDER BY c.relname";
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Table t = new Table();
                    t.setCatalogName(catalog);
                    t.setSchemaName(schema);
                    t.setName(rs.getString("relname"));
                    t.setType(rs.getString("type"));
                    tables.add(t);
                }
            }
        }
        
        try (PreparedStatement stmt = conn.prepareStatement(TimescaleDBQueries.GET_HYPERTABLES)) {
            stmt.setString(1, schema);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String htName = rs.getString("hypertable_name");
                    for (Table t : tables) {
                        if (t.getName().equals(htName)) {
                            t.setType("HYPERTABLE");
                            t.setComment("Chunks: " + rs.getInt("num_chunks") + 
                                       ", Compression: " + rs.getBoolean("compression_enabled"));
                            break;
                        }
                    }
                }
            }
        } catch (SQLException ignored) {
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        String query = "SELECT a.attname, a.attnum, format_type(a.atttypid, a.atttypmod) AS type, NOT a.attnotnull AS nullable " +
                      "FROM pg_attribute a WHERE a.attrelid = ?::regclass AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum";
        try (PreparedStatement stmt = conn.prepareStatement(query)) {
            stmt.setString(1, schema + "." + table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    Column c = new Column();
                    c.setCatalogName(catalog);
                    c.setSchemaName(schema);
                    c.setTableName(table);
                    c.setName(rs.getString("attname"));
                    c.setOrdinalPosition(rs.getInt("attnum"));
                    c.setDataType(rs.getString("type"));
                    c.setNullable(rs.getBoolean("nullable"));
                    columns.add(c);
                }
            }
        }
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        return null;
    }
    
    @Override
    public String getViewDDL(Connection conn, String catalog, String schema, String view) throws SQLException {
        return null;
    }
    
    @Override
    public String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) throws SQLException {
        return null;
    }
}
