package org.dbear.plugin.cassandra;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class CassandraMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "cassandra";
    }

    @Override
    public String getListSchemasQuery() {
        return CassandraQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return CassandraQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return CassandraQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return CassandraQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return CassandraQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return CassandraQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return CassandraQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return CassandraQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return CassandraQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return CassandraQueries.GET_TABLE_DDL;
    }
}
