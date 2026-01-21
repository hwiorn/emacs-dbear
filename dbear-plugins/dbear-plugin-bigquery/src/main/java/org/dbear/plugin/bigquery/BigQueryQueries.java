package org.dbear.plugin.bigquery;

public class BigQueryQueries {
    
    public static final String GET_DATASETS = 
        "SELECT schema_name, catalog_name, location, creation_time " +
        "FROM `INFORMATION_SCHEMA.SCHEMATA` " +
        "ORDER BY schema_name";
    
    public static final String GET_TABLES = 
        "SELECT table_name, table_type, creation_time, " +
        "       CAST(TIMESTAMP_DIFF(CURRENT_TIMESTAMP(), creation_time, DAY) AS STRING) AS table_age_days " +
        "FROM `%s.INFORMATION_SCHEMA.TABLES` " +
        "WHERE table_schema = ? " +
        "ORDER BY table_name";
    
    public static final String GET_COLUMNS = 
        "SELECT column_name, ordinal_position, is_nullable, data_type, " +
        "       is_partitioning_column, clustering_ordinal_position " +
        "FROM `%s.INFORMATION_SCHEMA.COLUMNS` " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY ordinal_position";
    
    public static final String GET_TABLE_OPTIONS = 
        "SELECT option_name, option_type, option_value " +
        "FROM `%s.INFORMATION_SCHEMA.TABLE_OPTIONS` " +
        "WHERE table_schema = ? AND table_name = ?";
    
    public static final String GET_VIEWS = 
        "SELECT table_name, view_definition, use_standard_sql " +
        "FROM `%s.INFORMATION_SCHEMA.VIEWS` " +
        "WHERE table_schema = ? " +
        "ORDER BY table_name";
    
    public static final String GET_ROUTINES = 
        "SELECT routine_name, routine_type, routine_definition, " +
        "       data_type AS return_type, created, last_altered " +
        "FROM `%s.INFORMATION_SCHEMA.ROUTINES` " +
        "WHERE routine_schema = ? " +
        "ORDER BY routine_name";
    
    public static final String GET_ROUTINE_PARAMETERS = 
        "SELECT parameter_name, parameter_mode, data_type, ordinal_position " +
        "FROM `%s.INFORMATION_SCHEMA.PARAMETERS` " +
        "WHERE specific_schema = ? AND specific_name = ? " +
        "ORDER BY ordinal_position";
    
    public static final String GET_TABLE_CONSTRAINTS = 
        "SELECT constraint_name, constraint_type, enforced " +
        "FROM `%s.INFORMATION_SCHEMA.TABLE_CONSTRAINTS` " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY constraint_name";
    
    public static final String GET_KEY_COLUMN_USAGE = 
        "SELECT constraint_name, column_name, ordinal_position " +
        "FROM `%s.INFORMATION_SCHEMA.KEY_COLUMN_USAGE` " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY constraint_name, ordinal_position";
    
    public static final String GET_PARTITIONS = 
        "SELECT partition_id, total_rows, total_logical_bytes, " +
        "       last_modified_time " +
        "FROM `%s.INFORMATION_SCHEMA.PARTITIONS` " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY partition_id";
    
    public static final String GET_TABLE_STORAGE = 
        "SELECT table_name, active_logical_bytes, long_term_logical_bytes, " +
        "       total_logical_bytes, active_physical_bytes, total_physical_bytes " +
        "FROM `%s.INFORMATION_SCHEMA.TABLE_STORAGE` " +
        "WHERE table_schema = ? AND table_name = ?";
    
    public static final String GET_JOBS_BY_PROJECT = 
        "SELECT job_id, user_email, statement_type, start_time, end_time, " +
        "       total_bytes_processed, total_slot_ms, error_result " +
        "FROM `region-us.INFORMATION_SCHEMA.JOBS_BY_PROJECT` " +
        "WHERE creation_time >= TIMESTAMP_SUB(CURRENT_TIMESTAMP(), INTERVAL 1 DAY) " +
        "ORDER BY creation_time DESC " +
        "LIMIT 100";
    
    public static final String GET_VERSION = 
        "SELECT @@version.version AS version";
}
