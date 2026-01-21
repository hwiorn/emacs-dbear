package org.dbear.plugin.yugabytedb;

public class YugabyteDBQueries {
    
    public static final String GET_DATABASES = 
        "SELECT datname FROM pg_catalog.pg_database " +
        "WHERE datname NOT IN ('template0', 'template1', 'system_platform') " +
        "ORDER BY datname";
    
    public static final String GET_SCHEMAS = 
        "SELECT nspname, nspowner::regrole AS owner " +
        "FROM pg_catalog.pg_namespace " +
        "WHERE nspname NOT LIKE 'pg_%' AND nspname != 'information_schema' " +
        "ORDER BY nspname";
    
    public static final String GET_TABLES = 
        "SELECT c.relname, " +
        "       CASE c.relkind WHEN 'r' THEN 'TABLE' WHEN 'v' THEN 'VIEW' " +
        "                      WHEN 'm' THEN 'MATERIALIZED VIEW' END AS table_type, " +
        "       c.relowner::regrole AS owner, " +
        "       obj_description(c.oid, 'pg_class') AS comment " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? AND c.relkind IN ('r', 'v', 'm') " +
        "ORDER BY c.relname";
    
    public static final String GET_COLUMNS = 
        "SELECT a.attname, a.attnum, " +
        "       pg_catalog.format_type(a.atttypid, a.atttypmod) AS data_type, " +
        "       NOT a.attnotnull AS is_nullable, " +
        "       pg_catalog.pg_get_expr(d.adbin, d.adrelid) AS column_default, " +
        "       col_description(a.attrelid, a.attnum) AS comment " +
        "FROM pg_catalog.pg_attribute a " +
        "LEFT JOIN pg_catalog.pg_attrdef d ON (a.attrelid, a.attnum) = (d.adrelid, d.adnum) " +
        "WHERE a.attrelid = ?::regclass AND a.attnum > 0 AND NOT a.attisdropped " +
        "ORDER BY a.attnum";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT conname, pg_catalog.pg_get_constraintdef(oid, true) AS definition " +
        "FROM pg_catalog.pg_constraint " +
        "WHERE conrelid = ?::regclass AND contype = 'p'";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT conname, pg_catalog.pg_get_constraintdef(oid, true) AS definition, " +
        "       confrelid::regclass AS referenced_table " +
        "FROM pg_catalog.pg_constraint " +
        "WHERE conrelid = ?::regclass AND contype = 'f'";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT conname, pg_catalog.pg_get_constraintdef(oid, true) AS definition " +
        "FROM pg_catalog.pg_constraint " +
        "WHERE conrelid = ?::regclass AND contype = 'u'";
    
    public static final String GET_INDEXES = 
        "SELECT i.relname AS index_name, " +
        "       ix.indisunique, ix.indisprimary, " +
        "       pg_catalog.pg_get_indexdef(ix.indexrelid, 0, true) AS definition " +
        "FROM pg_catalog.pg_index ix " +
        "JOIN pg_catalog.pg_class i ON i.oid = ix.indexrelid " +
        "WHERE ix.indrelid = ?::regclass " +
        "ORDER BY i.relname";
    
    public static final String GET_VIEWS = 
        "SELECT c.relname, pg_catalog.pg_get_viewdef(c.oid, true) AS definition, " +
        "       c.relowner::regrole AS owner " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? AND c.relkind = 'v' " +
        "ORDER BY c.relname";
    
    public static final String GET_SEQUENCES = 
        "SELECT c.relname AS sequence_name " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? AND c.relkind = 'S' " +
        "ORDER BY c.relname";
    
    public static final String GET_FUNCTIONS = 
        "SELECT p.proname, " +
        "       pg_catalog.pg_get_function_arguments(p.oid) AS arguments, " +
        "       pg_catalog.pg_get_function_result(p.oid) AS return_type, " +
        "       l.lanname AS language " +
        "FROM pg_catalog.pg_proc p " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace " +
        "JOIN pg_catalog.pg_language l ON l.oid = p.prolang " +
        "WHERE n.nspname = ? " +
        "ORDER BY p.proname";
    
    public static final String GET_TABLETS = 
        "SELECT tablet_id, table_name, partition_key_start, partition_key_end, " +
        "       state, num_sst_files " +
        "FROM yb_local_tablets " +
        "WHERE table_name = ? " +
        "ORDER BY partition_key_start";
    
    public static final String GET_TABLE_PROPERTIES = 
        "SELECT num_tablets, num_hash_key_columns, is_colocated " +
        "FROM yb_table_properties(?::regclass)";
    
    public static final String GET_SERVERS = 
        "SELECT host, port, node_type, cloud, region, zone " +
        "FROM yb_servers() " +
        "ORDER BY host";
    
    public static final String GET_VERSION = 
        "SELECT version()";
    
    public static final String GET_CLUSTER_UUID = 
        "SELECT yb_get_current_cluster_uuid()";
}
