package org.dbear.plugin.mongodb;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class MongoDBMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "mongodb";
    }

    @Override
    public String getListSchemasQuery() {
        return MongoDBQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return MongoDBQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return MongoDBQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return MongoDBQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return MongoDBQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return MongoDBQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return MongoDBQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return MongoDBQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return MongoDBQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return MongoDBQueries.GET_TABLE_DDL;
    }
}
