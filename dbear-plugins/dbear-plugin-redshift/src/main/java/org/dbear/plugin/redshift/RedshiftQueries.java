package org.dbear.plugin.redshift;

public class RedshiftQueries {
    
    public static final String GET_DATABASES = 
        "SELECT datname, datdba::regrole AS owner, " +
        "       pg_catalog.pg_encoding_to_char(encoding) AS encoding " +
        "FROM pg_catalog.pg_database " +
        "WHERE datname NOT IN ('template0', 'template1', 'padb_harvest') " +
        "ORDER BY datname";
    
    public static final String GET_SCHEMAS = 
        "SELECT nspname, nspowner::regrole AS owner " +
        "FROM pg_catalog.pg_namespace " +
        "WHERE nspname NOT LIKE 'pg_%' AND nspname != 'information_schema' " +
        "ORDER BY nspname";
    
    public static final String GET_TABLES = 
        "SELECT c.relname, " +
        "       CASE c.relkind " +
        "           WHEN 'r' THEN 'TABLE' " +
        "           WHEN 'v' THEN 'VIEW' " +
        "           WHEN 'm' THEN 'MATERIALIZED VIEW' " +
        "           WHEN 'f' THEN 'FOREIGN TABLE' " +
        "       END AS table_type, " +
        "       c.relowner::regrole AS owner, " +
        "       obj_description(c.oid, 'pg_class') AS comment " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? " +
        "  AND c.relkind IN ('r', 'v', 'm', 'f') " +
        "ORDER BY c.relname";
    
    public static final String GET_COLUMNS = 
        "SELECT a.attname, a.attnum, " +
        "       pg_catalog.format_type(a.atttypid, a.atttypmod) AS data_type, " +
        "       NOT a.attnotnull AS is_nullable, " +
        "       pg_catalog.pg_get_expr(d.adbin, d.adrelid) AS column_default, " +
        "       col_description(a.attrelid, a.attnum) AS comment, " +
        "       a.attisdistkey AS is_distkey, " +
        "       a.attsortkeyord AS sortkey_order, " +
        "       a.attencoding AS encoding " +
        "FROM pg_catalog.pg_attribute a " +
        "LEFT JOIN pg_catalog.pg_attrdef d ON (a.attrelid, a.attnum) = (d.adrelid, d.adnum) " +
        "WHERE a.attrelid = ?::regclass " +
        "  AND a.attnum > 0 " +
        "  AND NOT a.attisdropped " +
        "ORDER BY a.attnum";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT conname, " +
        "       pg_catalog.pg_get_constraintdef(oid, true) AS definition " +
        "FROM pg_catalog.pg_constraint " +
        "WHERE conrelid = ?::regclass " +
        "  AND contype = 'p'";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT conname, " +
        "       pg_catalog.pg_get_constraintdef(oid, true) AS definition, " +
        "       confrelid::regclass AS referenced_table " +
        "FROM pg_catalog.pg_constraint " +
        "WHERE conrelid = ?::regclass " +
        "  AND contype = 'f'";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT conname, " +
        "       pg_catalog.pg_get_constraintdef(oid, true) AS definition " +
        "FROM pg_catalog.pg_constraint " +
        "WHERE conrelid = ?::regclass " +
        "  AND contype = 'u'";
    
    public static final String GET_VIEWS = 
        "SELECT c.relname, " +
        "       pg_catalog.pg_get_viewdef(c.oid, true) AS definition, " +
        "       c.relowner::regrole AS owner, " +
        "       obj_description(c.oid, 'pg_class') AS comment " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? " +
        "  AND c.relkind = 'v' " +
        "ORDER BY c.relname";
    
    public static final String GET_MATERIALIZED_VIEWS = 
        "SELECT c.relname, " +
        "       pg_catalog.pg_get_viewdef(c.oid, true) AS definition, " +
        "       c.relowner::regrole AS owner, " +
        "       obj_description(c.oid, 'pg_class') AS comment " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? " +
        "  AND c.relkind = 'm' " +
        "ORDER BY c.relname";
    
    public static final String GET_PROCEDURES = 
        "SELECT p.proname, " +
        "       CASE p.prokind " +
        "           WHEN 'f' THEN 'FUNCTION' " +
        "           WHEN 'p' THEN 'PROCEDURE' " +
        "       END AS routine_type, " +
        "       pg_catalog.pg_get_function_arguments(p.oid) AS arguments, " +
        "       pg_catalog.pg_get_function_result(p.oid) AS return_type, " +
        "       l.lanname AS language, " +
        "       p.proowner::regrole AS owner, " +
        "       obj_description(p.oid, 'pg_proc') AS comment " +
        "FROM pg_catalog.pg_proc p " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace " +
        "JOIN pg_catalog.pg_language l ON l.oid = p.prolang " +
        "WHERE n.nspname = ? " +
        "ORDER BY p.proname";
    
    public static final String GET_TABLE_STATISTICS = 
        "SELECT t.tbl_rows AS row_count, " +
        "       t.size AS data_length, " +
        "       t.diststyle, " +
        "       t.sortkey1 " +
        "FROM svv_table_info t " +
        "WHERE t.schema = ? AND t.table = ?";
    
    public static final String GET_TABLE_DISTRIBUTION = 
        "SELECT distkey, diststyle " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? AND c.relname = ?";
    
    public static final String GET_TABLE_SORT_KEYS = 
        "SELECT attname, attsortkeyord " +
        "FROM pg_catalog.pg_attribute " +
        "WHERE attrelid = ?::regclass " +
        "  AND attsortkeyord > 0 " +
        "ORDER BY attsortkeyord";
    
    public static final String GET_EXTERNAL_SCHEMAS = 
        "SELECT schemaname, databasename, esoptions " +
        "FROM svv_external_schemas " +
        "ORDER BY schemaname";
    
    public static final String GET_EXTERNAL_TABLES = 
        "SELECT tablename, location, input_format, output_format, " +
        "       serialization_lib, compressed " +
        "FROM svv_external_tables " +
        "WHERE schemaname = ? " +
        "ORDER BY tablename";
    
    public static final String GET_SPECTRUM_TABLES = 
        "SELECT tablename, location, parameters " +
        "FROM svv_external_tables " +
        "WHERE schemaname = ? " +
        "ORDER BY tablename";
    
    public static final String GET_VERSION = 
        "SELECT version()";
    
    public static final String GET_CLUSTER_INFO = 
        "SELECT node, slice, host, region " +
        "FROM stv_slices " +
        "ORDER BY node, slice";
}
