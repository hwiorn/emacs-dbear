package org.dbear.plugin.neo4j;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class Neo4jMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "neo4j";
    }

    @Override
    public String getListSchemasQuery() {
        return Neo4jQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return Neo4jQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return Neo4jQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return Neo4jQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return Neo4jQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return Neo4jQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return Neo4jQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return Neo4jQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return Neo4jQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return Neo4jQueries.GET_TABLE_DDL;
    }
}
