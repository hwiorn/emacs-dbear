package org.dbear.plugin.redis;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class RedisMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "redis";
    }

    @Override
    public String getListSchemasQuery() {
        return RedisQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return RedisQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return RedisQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return RedisQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return RedisQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return RedisQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return RedisQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return RedisQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return RedisQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return RedisQueries.GET_TABLE_DDL;
    }
}
