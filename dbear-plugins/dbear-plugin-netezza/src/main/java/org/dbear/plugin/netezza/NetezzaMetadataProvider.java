package org.dbear.plugin.netezza;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class NetezzaMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "netezza";
    }

    @Override
    public String getListSchemasQuery() {
        return NetezzaQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return NetezzaQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return NetezzaQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return NetezzaQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return NetezzaQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return NetezzaQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return NetezzaQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return NetezzaQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return NetezzaQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return NetezzaQueries.GET_TABLE_DDL;
    }
}
