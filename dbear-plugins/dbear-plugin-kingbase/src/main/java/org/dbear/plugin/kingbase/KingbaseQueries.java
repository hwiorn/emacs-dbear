package org.dbear.plugin.kingbase;

/**
 * SQL queries for Kingbase ES metadata.
 * Kingbase ES is PostgreSQL-compatible, uses pg_catalog system views.
 */
public class KingbaseQueries {

    // List all schemas
    public static final String LIST_SCHEMAS = 
        "SELECT nspname AS schema_name, " +
        "       obj_description(oid, 'pg_namespace') AS comment " +
        "FROM pg_catalog.pg_namespace " +
        "WHERE nspname NOT IN ('pg_catalog', 'information_schema', 'pg_toast') " +
        "  AND nspname NOT LIKE 'pg_temp_%' " +
        "  AND nspname NOT LIKE 'pg_toast_temp_%' " +
        "ORDER BY nspname";

    // List tables in a schema
    public static final String LIST_TABLES = 
        "SELECT c.relname AS table_name, " +
        "       obj_description(c.oid, 'pg_class') AS comment, " +
        "       pg_catalog.pg_get_userbyid(c.relowner) AS owner, " +
        "       pg_catalog.pg_size_pretty(pg_catalog.pg_total_relation_size(c.oid)) AS size " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? " +
        "  AND c.relkind = 'r' " +
        "ORDER BY c.relname";

    // List views in a schema
    public static final String LIST_VIEWS = 
        "SELECT c.relname AS view_name, " +
        "       obj_description(c.oid, 'pg_class') AS comment, " +
        "       pg_catalog.pg_get_userbyid(c.relowner) AS owner, " +
        "       pg_catalog.pg_get_viewdef(c.oid, true) AS definition " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? " +
        "  AND c.relkind = 'v' " +
        "ORDER BY c.relname";

    // List columns for a table
    public static final String LIST_COLUMNS = 
        "SELECT a.attname AS column_name, " +
        "       pg_catalog.format_type(a.atttypid, a.atttypmod) AS data_type, " +
        "       a.attnotnull AS is_not_null, " +
        "       pg_catalog.pg_get_expr(d.adbin, d.adrelid) AS default_value, " +
        "       col_description(a.attrelid, a.attnum) AS comment, " +
        "       a.attnum AS ordinal_position " +
        "FROM pg_catalog.pg_attribute a " +
        "JOIN pg_catalog.pg_class c ON c.oid = a.attrelid " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "LEFT JOIN pg_catalog.pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum " +
        "WHERE n.nspname = ? " +
        "  AND c.relname = ? " +
        "  AND a.attnum > 0 " +
        "  AND NOT a.attisdropped " +
        "ORDER BY a.attnum";

    // List indexes for a table
    public static final String LIST_INDEXES = 
        "SELECT i.relname AS index_name, " +
        "       ix.indisunique AS is_unique, " +
        "       ix.indisprimary AS is_primary, " +
        "       pg_catalog.pg_get_indexdef(ix.indexrelid, 0, true) AS definition, " +
        "       obj_description(i.oid, 'pg_class') AS comment " +
        "FROM pg_catalog.pg_index ix " +
        "JOIN pg_catalog.pg_class i ON i.oid = ix.indexrelid " +
        "JOIN pg_catalog.pg_class t ON t.oid = ix.indrelid " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace " +
        "WHERE n.nspname = ? " +
        "  AND t.relname = ? " +
        "ORDER BY i.relname";

    // List primary key for a table
    public static final String GET_PRIMARY_KEY = 
        "SELECT a.attname AS column_name, " +
        "       i.relname AS constraint_name " +
        "FROM pg_catalog.pg_index ix " +
        "JOIN pg_catalog.pg_class i ON i.oid = ix.indexrelid " +
        "JOIN pg_catalog.pg_class t ON t.oid = ix.indrelid " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace " +
        "JOIN pg_catalog.pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(ix.indkey) " +
        "WHERE n.nspname = ? " +
        "  AND t.relname = ? " +
        "  AND ix.indisprimary " +
        "ORDER BY array_position(ix.indkey, a.attnum)";

    // List foreign keys for a table
    public static final String LIST_FOREIGN_KEYS = 
        "SELECT c.conname AS constraint_name, " +
        "       a.attname AS column_name, " +
        "       nf.nspname AS foreign_schema, " +
        "       tf.relname AS foreign_table, " +
        "       af.attname AS foreign_column, " +
        "       c.confupdtype AS on_update, " +
        "       c.confdeltype AS on_delete " +
        "FROM pg_catalog.pg_constraint c " +
        "JOIN pg_catalog.pg_class t ON t.oid = c.conrelid " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace " +
        "JOIN pg_catalog.pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(c.conkey) " +
        "JOIN pg_catalog.pg_class tf ON tf.oid = c.confrelid " +
        "JOIN pg_catalog.pg_namespace nf ON nf.oid = tf.relnamespace " +
        "JOIN pg_catalog.pg_attribute af ON af.attrelid = tf.oid AND af.attnum = ANY(c.confkey) " +
        "WHERE n.nspname = ? " +
        "  AND t.relname = ? " +
        "  AND c.contype = 'f' " +
        "ORDER BY c.conname, array_position(c.conkey, a.attnum)";

    // List procedures/functions in a schema
    public static final String LIST_PROCEDURES = 
        "SELECT p.proname AS procedure_name, " +
        "       pg_catalog.pg_get_function_result(p.oid) AS return_type, " +
        "       pg_catalog.pg_get_function_arguments(p.oid) AS arguments, " +
        "       obj_description(p.oid, 'pg_proc') AS comment, " +
        "       CASE p.prokind " +
        "           WHEN 'f' THEN 'FUNCTION' " +
        "           WHEN 'p' THEN 'PROCEDURE' " +
        "           WHEN 'a' THEN 'AGGREGATE' " +
        "           WHEN 'w' THEN 'WINDOW' " +
        "           ELSE 'UNKNOWN' " +
        "       END AS procedure_type " +
        "FROM pg_catalog.pg_proc p " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace " +
        "WHERE n.nspname = ? " +
        "ORDER BY p.proname";

    // List sequences in a schema
    public static final String LIST_SEQUENCES = 
        "SELECT c.relname AS sequence_name, " +
        "       obj_description(c.oid, 'pg_class') AS comment " +
        "FROM pg_catalog.pg_class c " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "WHERE n.nspname = ? " +
        "  AND c.relkind = 'S' " +
        "ORDER BY c.relname";

    // Get table DDL (simplified)
    public static final String GET_TABLE_DDL = 
        "SELECT 'CREATE TABLE ' || quote_ident(?) || '.' || quote_ident(?) || ' (' || " +
        "       string_agg(quote_ident(a.attname) || ' ' || " +
        "                  pg_catalog.format_type(a.atttypid, a.atttypmod) || " +
        "                  CASE WHEN a.attnotnull THEN ' NOT NULL' ELSE '' END || " +
        "                  CASE WHEN d.adbin IS NOT NULL THEN ' DEFAULT ' || pg_catalog.pg_get_expr(d.adbin, d.adrelid) ELSE '' END, " +
        "                  ', ' ORDER BY a.attnum) || ')' AS ddl " +
        "FROM pg_catalog.pg_attribute a " +
        "JOIN pg_catalog.pg_class c ON c.oid = a.attrelid " +
        "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace " +
        "LEFT JOIN pg_catalog.pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum " +
        "WHERE n.nspname = ? " +
        "  AND c.relname = ? " +
        "  AND a.attnum > 0 " +
        "  AND NOT a.attisdropped";
}
