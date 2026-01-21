package org.dbear.plugin.kylin;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class KylinMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "kylin";
    }

    @Override
    public String getListSchemasQuery() {
        return KylinQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return KylinQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return KylinQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return KylinQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return KylinQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return KylinQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return KylinQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return KylinQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return KylinQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return KylinQueries.GET_TABLE_DDL;
    }
}
