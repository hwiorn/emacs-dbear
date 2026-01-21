package org.dbear.plugin.ignite;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class IgniteMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "ignite";
    }

    @Override
    public String getListSchemasQuery() {
        return IgniteQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return IgniteQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return IgniteQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return IgniteQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return IgniteQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return IgniteQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return IgniteQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return IgniteQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return IgniteQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return IgniteQueries.GET_TABLE_DDL;
    }
}
