package org.dbear.plugin.dremio;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class DremioMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "dremio";
    }

    @Override
    public String getListSchemasQuery() {
        return DremioQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return DremioQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return DremioQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return DremioQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return DremioQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return DremioQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return DremioQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return DremioQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return DremioQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return DremioQueries.GET_TABLE_DDL;
    }
}
