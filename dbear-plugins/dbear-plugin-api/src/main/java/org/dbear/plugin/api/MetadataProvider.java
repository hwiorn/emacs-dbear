package org.dbear.plugin.api;

import org.dbear.plugin.api.model.*;
import org.pf4j.ExtensionPoint;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;

public interface MetadataProvider extends ExtensionPoint {

    String getDriverId();

    default List<SchemaInfo> getSchemas(Connection conn, String catalog) throws SQLException {
        return Collections.emptyList();
    }

    default List<TableInfo> getTables(Connection conn, String catalog, String schema) throws SQLException {
        return Collections.emptyList();
    }

    default List<ColumnInfo> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {
        return Collections.emptyList();
    }

    default List<PrimaryKeyInfo> getPrimaryKeys(Connection conn, String catalog, String schema, String table) throws SQLException {
        return Collections.emptyList();
    }

    default List<IndexInfo> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {
        return Collections.emptyList();
    }

    default List<ForeignKeyInfo> getForeignKeys(Connection conn, String catalog, String schema, String table) throws SQLException {
        return Collections.emptyList();
    }

    default List<ProcedureInfo> getProcedures(Connection conn, String catalog, String schema) throws SQLException {
        return Collections.emptyList();
    }

    default List<SequenceInfo> getSequences(Connection conn, String catalog, String schema) throws SQLException {
        return Collections.emptyList();
    }

    default List<TriggerInfo> getTriggers(Connection conn, String catalog, String schema, String table) throws SQLException {
        return Collections.emptyList();
    }
}
