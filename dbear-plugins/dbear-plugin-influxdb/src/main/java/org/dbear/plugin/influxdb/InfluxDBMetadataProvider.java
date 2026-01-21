package org.dbear.plugin.influxdb;

import org.dbear.plugin.api.MetadataProvider;
import org.pf4j.Extension;

@Extension
public class InfluxDBMetadataProvider implements MetadataProvider {
    @Override
    public String getDriverId() {
        return "influxdb";
    }

    @Override
    public String getListSchemasQuery() {
        return InfluxDBQueries.LIST_SCHEMAS;
    }

    @Override
    public String getListTablesQuery() {
        return InfluxDBQueries.LIST_TABLES;
    }

    @Override
    public String getListViewsQuery() {
        return InfluxDBQueries.LIST_VIEWS;
    }

    @Override
    public String getListColumnsQuery() {
        return InfluxDBQueries.LIST_COLUMNS;
    }

    @Override
    public String getListIndexesQuery() {
        return InfluxDBQueries.LIST_INDEXES;
    }

    @Override
    public String getPrimaryKeyQuery() {
        return InfluxDBQueries.GET_PRIMARY_KEY;
    }

    @Override
    public String getListForeignKeysQuery() {
        return InfluxDBQueries.LIST_FOREIGN_KEYS;
    }

    @Override
    public String getListProceduresQuery() {
        return InfluxDBQueries.LIST_PROCEDURES;
    }

    @Override
    public String getListSequencesQuery() {
        return InfluxDBQueries.LIST_SEQUENCES;
    }

    @Override
    public String getTableDdlQuery() {
        return InfluxDBQueries.GET_TABLE_DDL;
    }
}
