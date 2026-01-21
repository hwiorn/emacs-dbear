package org.dbear.plugin;

import org.dbear.plugin.model.*;
import org.pf4j.ExtensionPoint;
import java.sql.Connection;
import java.util.List;
import java.util.Collections;

public interface MetadataProvider extends ExtensionPoint {
    
    List<Catalog> getCatalogs(Connection conn);
    
    List<Schema> getSchemas(Connection conn, String catalog);
    
    List<Table> getTables(Connection conn, String catalog, String schema);
    
    List<Column> getColumns(Connection conn, String catalog, String schema, String table);
    
    List<Index> getIndexes(Connection conn, String catalog, String schema, String table);
    
    List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table);
    
    default List<Procedure> getProcedures(Connection conn, String catalog, String schema) {
        return Collections.emptyList();
    }
    
    default List<Sequence> getSequences(Connection conn, String catalog, String schema) {
        return Collections.emptyList();
    }
    
    default List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) {
        return Collections.emptyList();
    }
    
    default List<View> getViews(Connection conn, String catalog, String schema) {
        return Collections.emptyList();
    }
    
    default String getTableDDL(Connection conn, String catalog, String schema, String table) {
        return null;
    }
    
    default String getViewDDL(Connection conn, String catalog, String schema, String view) {
        return null;
    }
    
    default String getProcedureDDL(Connection conn, String catalog, String schema, String procedure) {
        return null;
    }
    
    default String getIndexDDL(Connection conn, String catalog, String schema, String table, String index) {
        return null;
    }
    
    default TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) {
        return null;
    }
}
