package org.dbear.plugin.tdengine;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class TDengineMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "tdengine";
    }

    @Override
    public String getListSchemasQuery() {
        return TDengineQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return TDengineQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return TDengineQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return TDengineQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return TDengineQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return TDengineQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return TDengineQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return TDengineQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return TDengineQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return TDengineQueries.GET_TABLE_DDL;
    }
}
