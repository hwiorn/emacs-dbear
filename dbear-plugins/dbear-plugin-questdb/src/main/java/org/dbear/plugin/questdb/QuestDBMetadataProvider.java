package org.dbear.plugin.questdb;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class QuestDBMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "questdb";
    }

    @Override
    public String getListSchemasQuery() {
        return QuestDBQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return QuestDBQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return QuestDBQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return QuestDBQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return QuestDBQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return QuestDBQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return QuestDBQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return QuestDBQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return QuestDBQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return QuestDBQueries.GET_TABLE_DDL;
    }
}
