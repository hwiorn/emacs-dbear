package org.dbear.plugin.cockroachdb;

public class CockroachDBQueries {
    
    public static final String GET_DATABASES = 
        "SELECT datname FROM pg_catalog.pg_database " +
        "WHERE datname NOT IN ('template0', 'template1') " +
        "ORDER BY datname";
    
    public static final String GET_SCHEMAS = 
        "SELECT nspname, nspowner::regrole AS owner " +
        "FROM pg_catalog.pg_namespace " +
        "WHERE nspname NOT LIKE 'pg_%' " +
        "AND nspname NOT IN ('information_schema', 'crdb_internal') " +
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
    
    public static final String GET_TABLE_RANGES = 
        "SELECT range_id, start_key, end_key, lease_holder, replicas " +
        "FROM crdb_internal.ranges_no_leases " +
        "WHERE table_name = ? " +
        "ORDER BY start_key";
    
    public static final String GET_TABLE_STATISTICS = 
        "SELECT estimated_row_count, range_count " +
        "FROM crdb_internal.table_row_statistics " +
        "WHERE table_name = ?";
    
    public static final String GET_CLUSTER_NODES = 
        "SELECT node_id, address, is_live, locality " +
        "FROM crdb_internal.gossip_nodes " +
        "ORDER BY node_id";
    
    public static final String GET_JOBS = 
        "SELECT job_id, job_type, status, created, started, finished, description " +
        "FROM crdb_internal.jobs " +
        "ORDER BY created DESC LIMIT 100";
    
    public static final String GET_VERSION = 
        "SELECT version()";
    
    public static final String GET_CLUSTER_ID = 
        "SELECT crdb_internal.cluster_id()";
}
