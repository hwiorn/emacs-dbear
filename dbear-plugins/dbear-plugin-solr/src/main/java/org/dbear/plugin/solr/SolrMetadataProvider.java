package org.dbear.plugin.solr;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class SolrMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "solr";
    }

    @Override
    public String getListSchemasQuery() {
        return SolrQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return SolrQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return SolrQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return SolrQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return SolrQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return SolrQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return SolrQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return SolrQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return SolrQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return SolrQueries.GET_TABLE_DDL;
    }
}
