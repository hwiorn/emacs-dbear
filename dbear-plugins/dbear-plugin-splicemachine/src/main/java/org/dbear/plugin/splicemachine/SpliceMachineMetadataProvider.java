package org.dbear.plugin.splicemachine;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class SpliceMachineMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "splicemachine";
    }

    @Override
    public String getListSchemasQuery() {
        return SpliceMachineQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return SpliceMachineQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return SpliceMachineQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return SpliceMachineQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return SpliceMachineQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return SpliceMachineQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return SpliceMachineQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return SpliceMachineQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return SpliceMachineQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return SpliceMachineQueries.GET_TABLE_DDL;
    }
}
