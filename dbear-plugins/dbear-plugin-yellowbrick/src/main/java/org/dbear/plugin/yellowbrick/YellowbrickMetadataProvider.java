package org.dbear.plugin.yellowbrick;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class YellowbrickMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "yellowbrick";
    }

    @Override
    public String getListSchemasQuery() {
        return YellowbrickQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return YellowbrickQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return YellowbrickQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return YellowbrickQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return YellowbrickQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return YellowbrickQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return YellowbrickQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return YellowbrickQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return YellowbrickQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return YellowbrickQueries.GET_TABLE_DDL;
    }
}
