package org.dbear.plugin.gaussdb;

public class GaussDBQueries {
    
    public static final String GET_DATABASES = 
        "SELECT datname, pg_encoding_to_char(encoding) as encoding, " +
        "       datcollate, datctype " +
        "FROM pg_database " +
        "WHERE datistemplate = false " +
        "ORDER BY datname";
    
    public static final String GET_SCHEMAS = 
        "SELECT nspname, pg_catalog.obj_description(oid) as description " +
        "FROM pg_catalog.pg_namespace " +
        "WHERE nspname NOT LIKE 'pg_%' " +
        "AND nspname NOT IN ('information_schema', 'cstore', 'pkg_service') " +
        "ORDER BY nspname";
    
    public static final String GET_TABLES = 
        "SELECT c.relname, c.relkind, " +
        "       pg_catalog.obj_description(c.oid) as description, " +
        "       c.reltuples::bigint as row_count, " +
        "       pg_catalog.pg_table_size(c.oid) as table_size, " +
        "       CASE WHEN c.relkind = 'r' THEN 'TABLE' " +
        "            WHEN c.relkind = 'p' THEN 'PARTITIONED TABLE' " +
        "            WHEN c.relkind = 'f' THEN 'FOREIGN TABLE' " +
        "            ELSE c.relkind::text END as table_type " +
        "FROM pg_catalog.pg_class c " +
        "WHERE c.relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = ?) " +
        "AND c.relkind IN ('r', 'p', 'f') " +
        "ORDER BY c.relname";
    
    public static final String GET_COLUMNS = 
        "SELECT a.attname, a.attnum, " +
        "       pg_catalog.format_type(a.atttypid, a.atttypmod) as data_type, " +
        "       NOT a.attnotnull as is_nullable, " +
        "       pg_catalog.pg_get_expr(d.adbin, d.adrelid) as column_default, " +
        "       col_description(a.attrelid, a.attnum) as description " +
        "FROM pg_catalog.pg_attribute a " +
        "LEFT JOIN pg_catalog.pg_attrdef d ON a.attrelid = d.adrelid AND a.attnum = d.adnum " +
        "WHERE a.attrelid = (SELECT c.oid FROM pg_class c " +
        "                    JOIN pg_namespace n ON c.relnamespace = n.oid " +
        "                    WHERE n.nspname = ? AND c.relname = ?) " +
        "AND a.attnum > 0 AND NOT a.attisdropped " +
        "ORDER BY a.attnum";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT c.conname, a.attname, array_position(c.conkey, a.attnum) as position " +
        "FROM pg_catalog.pg_constraint c " +
        "JOIN pg_catalog.pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey) " +
        "WHERE c.conrelid = (SELECT cl.oid FROM pg_class cl " +
        "                    JOIN pg_namespace n ON cl.relnamespace = n.oid " +
        "                    WHERE n.nspname = ? AND cl.relname = ?) " +
        "AND c.contype = 'p' " +
        "ORDER BY array_position(c.conkey, a.attnum)";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT c.conname, a.attname, " +
        "       nf.nspname as ref_schema, cf.relname as ref_table, " +
        "       af.attname as ref_column, " +
        "       CASE c.confupdtype WHEN 'a' THEN 'NO ACTION' WHEN 'r' THEN 'RESTRICT' " +
        "            WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' END as update_rule, " +
        "       CASE c.confdeltype WHEN 'a' THEN 'NO ACTION' WHEN 'r' THEN 'RESTRICT' " +
        "            WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' END as delete_rule " +
        "FROM pg_catalog.pg_constraint c " +
        "JOIN pg_catalog.pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey) " +
        "JOIN pg_catalog.pg_class cf ON cf.oid = c.confrelid " +
        "JOIN pg_catalog.pg_namespace nf ON nf.oid = cf.relnamespace " +
        "JOIN pg_catalog.pg_attribute af ON af.attrelid = c.confrelid " +
        "  AND af.attnum = c.confkey[array_position(c.conkey, a.attnum)] " +
        "WHERE c.conrelid = (SELECT cl.oid FROM pg_class cl " +
        "                    JOIN pg_namespace n ON cl.relnamespace = n.oid " +
        "                    WHERE n.nspname = ? AND cl.relname = ?) " +
        "AND c.contype = 'f' " +
        "ORDER BY c.conname, array_position(c.conkey, a.attnum)";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT c.conname, a.attname, array_position(c.conkey, a.attnum) as position " +
        "FROM pg_catalog.pg_constraint c " +
        "JOIN pg_catalog.pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey) " +
        "WHERE c.conrelid = (SELECT cl.oid FROM pg_class cl " +
        "                    JOIN pg_namespace n ON cl.relnamespace = n.oid " +
        "                    WHERE n.nspname = ? AND cl.relname = ?) " +
        "AND c.contype = 'u' " +
        "ORDER BY c.conname, array_position(c.conkey, a.attnum)";
    
    public static final String GET_INDEXES = 
        "SELECT i.relname as index_name, ix.indisunique, " +
        "       am.amname as index_type, " +
        "       pg_catalog.pg_get_indexdef(ix.indexrelid) as index_def " +
        "FROM pg_catalog.pg_index ix " +
        "JOIN pg_catalog.pg_class i ON i.oid = ix.indexrelid " +
        "JOIN pg_catalog.pg_am am ON am.oid = i.relam " +
        "WHERE ix.indrelid = (SELECT c.oid FROM pg_class c " +
        "                     JOIN pg_namespace n ON c.relnamespace = n.oid " +
        "                     WHERE n.nspname = ? AND c.relname = ?) " +
        "ORDER BY i.relname";
    
    public static final String GET_VIEWS = 
        "SELECT c.relname, pg_catalog.pg_get_viewdef(c.oid) as definition, " +
        "       pg_catalog.obj_description(c.oid) as description " +
        "FROM pg_catalog.pg_class c " +
        "WHERE c.relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = ?) " +
        "AND c.relkind = 'v' " +
        "ORDER BY c.relname";
    
    public static final String GET_MATERIALIZED_VIEWS = 
        "SELECT c.relname, pg_catalog.pg_get_viewdef(c.oid) as definition, " +
        "       pg_catalog.obj_description(c.oid) as description " +
        "FROM pg_catalog.pg_class c " +
        "WHERE c.relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = ?) " +
        "AND c.relkind = 'm' " +
        "ORDER BY c.relname";
    
    public static final String GET_PROCEDURES = 
        "SELECT p.proname, p.prokind, " +
        "       pg_catalog.pg_get_function_result(p.oid) as return_type, " +
        "       pg_catalog.pg_get_functiondef(p.oid) as definition " +
        "FROM pg_catalog.pg_proc p " +
        "WHERE p.pronamespace = (SELECT oid FROM pg_namespace WHERE nspname = ?) " +
        "ORDER BY p.proname";
    
    public static final String GET_TRIGGERS = 
        "SELECT t.tgname, " +
        "       CASE WHEN t.tgtype & 2 = 2 THEN 'BEFORE' " +
        "            WHEN t.tgtype & 2 = 0 THEN 'AFTER' END as timing, " +
        "       CASE WHEN t.tgtype & 4 = 4 THEN 'INSERT' " +
        "            WHEN t.tgtype & 8 = 8 THEN 'DELETE' " +
        "            WHEN t.tgtype & 16 = 16 THEN 'UPDATE' END as event, " +
        "       pg_catalog.pg_get_triggerdef(t.oid) as definition " +
        "FROM pg_catalog.pg_trigger t " +
        "WHERE t.tgrelid = (SELECT c.oid FROM pg_class c " +
        "                   JOIN pg_namespace n ON c.relnamespace = n.oid " +
        "                   WHERE n.nspname = ? AND c.relname = ?) " +
        "AND NOT t.tgisinternal " +
        "ORDER BY t.tgname";
    
    public static final String GET_SEQUENCES = 
        "SELECT c.relname, " +
        "       s.start_value, s.min_value, s.max_value, " +
        "       s.increment_by, s.cycle, s.cache_size, s.last_value " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_sequences s ON c.relname = s.sequencename " +
        "  AND c.relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = s.schemaname) " +
        "WHERE c.relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = ?) " +
        "AND c.relkind = 'S' " +
        "ORDER BY c.relname";
    
    public static final String GET_PARTITIONS = 
        "SELECT c.relname as partition_name, " +
        "       pg_catalog.pg_get_expr(c.relpartbound, c.oid) as partition_bound " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_inherits i ON c.oid = i.inhrelid " +
        "WHERE i.inhparent = (SELECT cl.oid FROM pg_class cl " +
        "                     JOIN pg_namespace n ON cl.relnamespace = n.oid " +
        "                     WHERE n.nspname = ? AND cl.relname = ?) " +
        "ORDER BY c.relname";
    
    public static final String GET_CLUSTER_STATE = 
        "SELECT * FROM pg_stat_get_wal_senders()";
    
    public static final String GET_TABLE_DDL = 
        "SELECT pg_catalog.pg_get_tabledef('%s.%s')";
    
    public static final String GET_VERSION = 
        "SELECT version()";
    
    public static final String CHECK_GAUSSDB = 
        "SELECT version() WHERE version() LIKE '%GaussDB%' OR version() LIKE '%openGauss%'";
}
