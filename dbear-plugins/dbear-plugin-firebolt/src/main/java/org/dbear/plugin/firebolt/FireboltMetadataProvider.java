package org.dbear.plugin.firebolt;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class FireboltMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "firebolt";
    }

    @Override
    public String getListSchemasQuery() {
        return FireboltQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return FireboltQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return FireboltQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return FireboltQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return FireboltQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return FireboltQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return FireboltQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return FireboltQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return FireboltQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return FireboltQueries.GET_TABLE_DDL;
    }
}
