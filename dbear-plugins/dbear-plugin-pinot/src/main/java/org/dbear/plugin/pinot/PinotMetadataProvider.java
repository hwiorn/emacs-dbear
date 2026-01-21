package org.dbear.plugin.pinot;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class PinotMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "pinot";
    }

    @Override
    public String getListSchemasQuery() {
        return PinotQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return PinotQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return PinotQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return PinotQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return PinotQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return PinotQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return PinotQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return PinotQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return PinotQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return PinotQueries.GET_TABLE_DDL;
    }
}
