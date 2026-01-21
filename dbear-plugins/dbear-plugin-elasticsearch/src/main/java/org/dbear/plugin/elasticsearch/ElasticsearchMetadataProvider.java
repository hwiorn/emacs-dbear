package org.dbear.plugin.elasticsearch;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class ElasticsearchMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "elasticsearch";
    }

    @Override
    public String getListSchemasQuery() {
        return ElasticsearchQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return ElasticsearchQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return ElasticsearchQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return ElasticsearchQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return ElasticsearchQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return ElasticsearchQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return ElasticsearchQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return ElasticsearchQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return ElasticsearchQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return ElasticsearchQueries.GET_TABLE_DDL;
    }
}
