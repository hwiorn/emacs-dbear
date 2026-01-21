package org.dbear.plugin.couchbase;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class CouchbaseMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "couchbase";
    }

    @Override
    public String getListSchemasQuery() {
        return CouchbaseQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return CouchbaseQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return CouchbaseQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return CouchbaseQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return CouchbaseQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return CouchbaseQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return CouchbaseQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return CouchbaseQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return CouchbaseQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return CouchbaseQueries.GET_TABLE_DDL;
    }
}
