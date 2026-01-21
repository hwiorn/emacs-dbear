package org.dbear.plugin.duckdb;

public class DuckDBQueries {
    
    public static final String GET_DATABASES = 
        "SELECT database_name FROM duckdb_databases() ORDER BY database_name";
    
    public static final String GET_SCHEMAS = 
        "SELECT schema_name FROM information_schema.schemata " +
        "WHERE catalog_name = ? " +
        "ORDER BY schema_name";
    
    public static final String GET_TABLES = 
        "SELECT table_name, table_type, estimated_size, comment " +
        "FROM duckdb_tables() " +
        "WHERE database_name = ? AND schema_name = ? " +
        "ORDER BY table_name";
    
    public static final String GET_COLUMNS = 
        "SELECT column_name, column_index, data_type, is_nullable, " +
        "       column_default, comment " +
        "FROM duckdb_columns() " +
        "WHERE database_name = ? AND schema_name = ? AND table_name = ? " +
        "ORDER BY column_index";
    
    public static final String GET_CONSTRAINTS = 
        "SELECT constraint_text, constraint_type, constraint_column_names " +
        "FROM duckdb_constraints() " +
        "WHERE database_name = ? AND schema_name = ? AND table_name = ? " +
        "ORDER BY constraint_type";
    
    public static final String GET_INDEXES = 
        "SELECT index_name, is_unique, is_primary, sql " +
        "FROM duckdb_indexes() " +
        "WHERE database_name = ? AND schema_name = ? AND table_name = ? " +
        "ORDER BY index_name";
    
    public static final String GET_VIEWS = 
        "SELECT view_name, sql, comment " +
        "FROM duckdb_views() " +
        "WHERE database_name = ? AND schema_name = ? " +
        "ORDER BY view_name";
    
    public static final String GET_SEQUENCES = 
        "SELECT sequence_name, start_value, min_value, max_value, " +
        "       increment_by, cycle, last_value " +
        "FROM duckdb_sequences() " +
        "WHERE database_name = ? AND schema_name = ? " +
        "ORDER BY sequence_name";
    
    public static final String GET_FUNCTIONS = 
        "SELECT function_name, function_type, return_type, parameters, " +
        "       parameter_types, description " +
        "FROM duckdb_functions() " +
        "WHERE database_name = ? AND schema_name = ? " +
        "ORDER BY function_name";
    
    public static final String GET_EXTENSIONS = 
        "SELECT extension_name, loaded, installed, description " +
        "FROM duckdb_extensions() " +
        "ORDER BY extension_name";
    
    public static final String GET_SETTINGS = 
        "SELECT name, value, description, input_type " +
        "FROM duckdb_settings() " +
        "ORDER BY name";
    
    public static final String GET_TABLE_STATISTICS = 
        "SELECT estimated_size, column_count " +
        "FROM duckdb_tables() " +
        "WHERE database_name = ? AND schema_name = ? AND table_name = ?";
    
    public static final String GET_VERSION = 
        "SELECT version()";
    
    public static final String GET_PLATFORM = 
        "SELECT platform FROM pragma_platform()";
}
