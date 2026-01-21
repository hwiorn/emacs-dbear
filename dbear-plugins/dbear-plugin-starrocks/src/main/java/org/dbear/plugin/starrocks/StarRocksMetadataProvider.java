package org.dbear.plugin.starrocks;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class StarRocksMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "starrocks";
    }

    @Override
    public String getListSchemasQuery() {
        return StarRocksQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return StarRocksQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return StarRocksQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return StarRocksQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return StarRocksQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return StarRocksQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return StarRocksQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return StarRocksQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return StarRocksQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return StarRocksQueries.GET_TABLE_DDL;
    }
}
