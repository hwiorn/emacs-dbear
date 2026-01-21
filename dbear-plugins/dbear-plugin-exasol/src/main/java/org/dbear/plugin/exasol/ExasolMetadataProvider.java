package org.dbear.plugin.exasol;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class ExasolMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "exasol";
    }

    @Override
    public String getListSchemasQuery() {
        return ExasolQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return ExasolQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return ExasolQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return ExasolQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return ExasolQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return ExasolQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return ExasolQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return ExasolQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return ExasolQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return ExasolQueries.GET_TABLE_DDL;
    }
}
