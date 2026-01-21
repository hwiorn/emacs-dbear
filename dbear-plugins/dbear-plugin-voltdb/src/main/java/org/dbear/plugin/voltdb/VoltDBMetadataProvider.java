package org.dbear.plugin.voltdb;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class VoltDBMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "voltdb";
    }

    @Override
    public String getListSchemasQuery() {
        return VoltDBQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return VoltDBQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return VoltDBQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return VoltDBQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return VoltDBQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return VoltDBQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return VoltDBQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return VoltDBQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return VoltDBQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return VoltDBQueries.GET_TABLE_DDL;
    }
}
