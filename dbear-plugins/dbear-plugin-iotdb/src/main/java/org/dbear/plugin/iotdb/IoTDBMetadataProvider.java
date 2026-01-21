package org.dbear.plugin.iotdb;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class IoTDBMetadataProvider implements MetadataProvider {
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) throws SQLException {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(IoTDBQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog();
                catalog.setName(rs.getString(1));
                catalogs.add(catalog);
            }
        } catch (SQLException e) {
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(IoTDBQueries.GET_STORAGE_GROUPS)) {
                while (rs.next()) {
                    Catalog catalog = new Catalog();
                    catalog.setName(rs.getString(1));
                    catalogs.add(catalog);
                }
            }
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) throws SQLException {
        List<Schema> schemas = new ArrayList<>();
        Schema schema = new Schema();
        schema.setCatalogName(catalog);
        schema.setName(catalog);
        schemas.add(schema);
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) throws SQLException {
        List<Table> tables = new ArrayList<>();
        
        String query = String.format(IoTDBQueries.GET_DEVICES, catalog);
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            while (rs.next()) {
                Table table = new Table();
                table.setCatalogName(catalog);
                table.setSchemaName(schema);
                table.setName(rs.getString("devices"));
                table.setType("DEVICE");
                
                if (rs.getMetaData().getColumnCount() > 1) {
                    try {
                        String isAligned = rs.getString("isAligned");
                        if ("true".equalsIgnoreCase(isAligned)) {
                            table.setComment("Aligned");
                        }
                    } catch (SQLException ignored) {
                    }
                }
                
                tables.add(table);
            }
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Column> columns = new ArrayList<>();
        
        String query = String.format(IoTDBQueries.GET_TIMESERIES_IN_DEVICE, table);
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            int position = 1;
            while (rs.next()) {
                Column column = new Column();
                column.setCatalogName(catalog);
                column.setSchemaName(schema);
                column.setTableName(table);
                
                String timeseries = rs.getString("timeseries");
                String columnName = timeseries.substring(timeseries.lastIndexOf('.') + 1);
                column.setName(columnName);
                column.setOrdinalPosition(position++);
                column.setDataType(rs.getString("dataType"));
                
                try {
                    column.setComment("encoding=" + rs.getString("encoding") + 
                                    ", compression=" + rs.getString("compression"));
                } catch (SQLException ignored) {
                }
                
                columns.add(column);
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
        List<Procedure> procedures = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(IoTDBQueries.GET_FUNCTIONS)) {
            while (rs.next()) {
                Procedure procedure = new Procedure();
                procedure.setCatalogName(catalog);
                procedure.setSchemaName(schema);
                procedure.setName(rs.getString("function name"));
                procedure.setType("FUNCTION");
                
                try {
                    procedure.setComment("class=" + rs.getString("class name"));
                } catch (SQLException ignored) {
                }
                
                procedures.add(procedure);
            }
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        return new ArrayList<>();
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        List<Trigger> triggers = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(IoTDBQueries.GET_TRIGGERS)) {
            while (rs.next()) {
                Trigger trigger = new Trigger();
                trigger.setCatalogName(catalog);
                trigger.setSchemaName(schema);
                trigger.setName(rs.getString("TriggerName"));
                
                try {
                    trigger.setEvent(rs.getString("Event"));
                    trigger.setTiming(rs.getString("State"));
                    trigger.setTableName(rs.getString("PathPattern"));
                } catch (SQLException ignored) {
                }
                
                triggers.add(trigger);
            }
        }
        
        return triggers;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) throws SQLException {
        String query = String.format(IoTDBQueries.COUNT_TIMESERIES, table + ".*");
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                TableStatistics stats = new TableStatistics();
                stats.setCatalogName(catalog);
                stats.setSchemaName(schema);
                stats.setTableName(table);
                stats.setRowCount(rs.getLong(1));
                return stats;
            }
        }
        
        return null;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) throws SQLException {
        StringBuilder ddl = new StringBuilder();
        ddl.append("-- Device: ").append(table).append("\n\n");
        
        String query = String.format(IoTDBQueries.GET_TIMESERIES_IN_DEVICE, table);
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            while (rs.next()) {
                String timeseries = rs.getString("timeseries");
                String dataType = rs.getString("dataType");
                String encoding = rs.getString("encoding");
                String compression = rs.getString("compression");
                
                ddl.append("CREATE TIMESERIES ").append(timeseries)
                   .append(" WITH DATATYPE=").append(dataType)
                   .append(", ENCODING=").append(encoding)
                   .append(", COMPRESSION=").append(compression)
                   .append(";\n");
            }
        }
        
        return ddl.toString();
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
