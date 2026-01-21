package org.dbear.plugin.nuodb;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class NuoDBMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "nuodb";
    }

    @Override
    public String getListSchemasQuery() {
        return NuoDBQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return NuoDBQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return NuoDBQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return NuoDBQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return NuoDBQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return NuoDBQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return NuoDBQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return NuoDBQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return NuoDBQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return NuoDBQueries.GET_TABLE_DDL;
    }
}
