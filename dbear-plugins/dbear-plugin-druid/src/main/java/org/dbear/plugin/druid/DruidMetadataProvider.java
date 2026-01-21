package org.dbear.plugin.druid;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class DruidMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "druid";
    }

    @Override
    public String getListSchemasQuery() {
        return DruidQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return DruidQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return DruidQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return DruidQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return DruidQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return DruidQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return DruidQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return DruidQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return DruidQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return DruidQueries.GET_TABLE_DDL;
    }
}
