package org.dbear.plugin.aerospike;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class AerospikeMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "aerospike";
    }

    @Override
    public String getListSchemasQuery() {
        return AerospikeQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return AerospikeQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return AerospikeQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return AerospikeQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return AerospikeQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return AerospikeQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return AerospikeQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return AerospikeQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return AerospikeQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return AerospikeQueries.GET_TABLE_DDL;
    }
}
