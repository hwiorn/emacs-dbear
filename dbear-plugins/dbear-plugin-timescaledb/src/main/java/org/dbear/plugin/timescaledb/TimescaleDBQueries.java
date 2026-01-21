package org.dbear.plugin.timescaledb;

public class TimescaleDBQueries {
    
    public static final String GET_HYPERTABLES = 
        "SELECT hypertable_schema, hypertable_name, owner, " +
        "       num_dimensions, num_chunks, compression_enabled " +
        "FROM timescaledb_information.hypertables " +
        "WHERE hypertable_schema = ? " +
        "ORDER BY hypertable_name";
    
    public static final String GET_CHUNKS = 
        "SELECT chunk_schema, chunk_name, hypertable_schema, hypertable_name, " +
        "       range_start, range_end, is_compressed " +
        "FROM timescaledb_information.chunks " +
        "WHERE hypertable_schema = ? AND hypertable_name = ? " +
        "ORDER BY range_start";
    
    public static final String GET_DIMENSIONS = 
        "SELECT hypertable_schema, hypertable_name, dimension_number, " +
        "       column_name, column_type, dimension_type, " +
        "       time_interval, integer_interval, num_partitions " +
        "FROM timescaledb_information.dimensions " +
        "WHERE hypertable_schema = ? AND hypertable_name = ? " +
        "ORDER BY dimension_number";
    
    public static final String GET_CONTINUOUS_AGGREGATES = 
        "SELECT view_schema, view_name, view_owner, " +
        "       materialization_hypertable_schema, materialization_hypertable_name, " +
        "       view_definition, finalized " +
        "FROM timescaledb_information.continuous_aggregates " +
        "WHERE view_schema = ? " +
        "ORDER BY view_name";
    
    public static final String GET_COMPRESSION_SETTINGS = 
        "SELECT hypertable_schema, hypertable_name, attname, " +
        "       segmentby_column_index, orderby_column_index, orderby_asc, orderby_nullsfirst " +
        "FROM timescaledb_information.compression_settings " +
        "WHERE hypertable_schema = ? AND hypertable_name = ? " +
        "ORDER BY segmentby_column_index, orderby_column_index";
    
    public static final String GET_POLICIES = 
        "SELECT application_name, schedule_interval, max_runtime, " +
        "       max_retries, retry_period, proc_schema, proc_name, " +
        "       hypertable_schema, hypertable_name, config " +
        "FROM timescaledb_information.jobs " +
        "WHERE hypertable_schema = ? " +
        "ORDER BY application_name";
    
    public static final String GET_DATA_NODES = 
        "SELECT node_name, host, port, dbname, node_created, local " +
        "FROM timescaledb_information.data_nodes " +
        "ORDER BY node_name";
    
    public static final String GET_VERSION = 
        "SELECT extversion FROM pg_extension WHERE extname = 'timescaledb'";
}
