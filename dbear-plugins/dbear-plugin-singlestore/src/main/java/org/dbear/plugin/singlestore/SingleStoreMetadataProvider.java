package org.dbear.plugin.singlestore;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class SingleStoreMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "singlestore";
    }

    @Override
    public String getListSchemasQuery() {
        return SingleStoreQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return SingleStoreQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return SingleStoreQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return SingleStoreQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return SingleStoreQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return SingleStoreQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return SingleStoreQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return SingleStoreQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return SingleStoreQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return SingleStoreQueries.GET_TABLE_DDL;
    }
}
