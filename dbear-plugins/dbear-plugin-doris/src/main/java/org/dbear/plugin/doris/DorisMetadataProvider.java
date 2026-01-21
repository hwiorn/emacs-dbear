package org.dbear.plugin.doris;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class DorisMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "doris";
    }

    @Override
    public String getListSchemasQuery() {
        return DorisQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return DorisQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return DorisQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return DorisQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return DorisQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return DorisQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return DorisQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return DorisQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return DorisQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return DorisQueries.GET_TABLE_DDL;
    }
}
