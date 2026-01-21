package org.dbear.plugin.starburst;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class StarburstMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "starburst";
    }

    @Override
    public String getListSchemasQuery() {
        return StarburstQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return StarburstQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return StarburstQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return StarburstQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return StarburstQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return StarburstQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return StarburstQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return StarburstQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return StarburstQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return StarburstQueries.GET_TABLE_DDL;
    }
}
