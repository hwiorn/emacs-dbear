package org.dbear.plugin.supabase;

public final class SupabaseQueries {

    private SupabaseQueries() {}

    public static final String LIST_SCHEMAS = """
        SELECT nspname AS schema_name
        FROM pg_catalog.pg_namespace
        WHERE nspname NOT LIKE 'pg_%'
          AND nspname NOT IN ('information_schema', 'supabase_functions', 'supabase_migrations')
        ORDER BY nspname
        """;

    public static final String LIST_TABLES = """
        SELECT 
            c.relname AS table_name,
            n.nspname AS table_schema,
            CASE c.relkind 
                WHEN 'r' THEN 'TABLE'
                WHEN 'v' THEN 'VIEW'
                WHEN 'm' THEN 'MATERIALIZED VIEW'
                WHEN 'f' THEN 'FOREIGN TABLE'
                WHEN 'p' THEN 'PARTITIONED TABLE'
            END AS table_type,
            obj_description(c.oid) AS remarks
        FROM pg_catalog.pg_class c
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = ?
          AND c.relkind IN ('r', 'v', 'm', 'f', 'p')
        ORDER BY c.relname
        """;

    public static final String LIST_COLUMNS = """
        SELECT 
            a.attname AS column_name,
            pg_catalog.format_type(a.atttypid, a.atttypmod) AS data_type,
            CASE WHEN a.atttypmod > 0 THEN a.atttypmod - 4 ELSE NULL END AS column_size,
            CASE WHEN a.atttypid IN (1700) THEN (a.atttypmod - 4) & 65535 ELSE NULL END AS decimal_digits,
            CASE WHEN a.attnotnull THEN 0 ELSE 1 END AS nullable,
            col_description(c.oid, a.attnum) AS remarks,
            pg_get_expr(d.adbin, d.adrelid) AS column_def,
            a.attnum AS ordinal_position
        FROM pg_catalog.pg_attribute a
        JOIN pg_catalog.pg_class c ON c.oid = a.attrelid
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        LEFT JOIN pg_catalog.pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
        WHERE n.nspname = ? AND c.relname = ?
          AND a.attnum > 0 AND NOT a.attisdropped
        ORDER BY a.attnum
        """;

    public static final String LIST_PRIMARY_KEYS = """
        SELECT 
            a.attname AS column_name,
            array_position(i.indkey, a.attnum) AS key_seq,
            c2.relname AS pk_name
        FROM pg_catalog.pg_index i
        JOIN pg_catalog.pg_class c ON c.oid = i.indrelid
        JOIN pg_catalog.pg_class c2 ON c2.oid = i.indexrelid
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY(i.indkey)
        WHERE n.nspname = ? AND c.relname = ? AND i.indisprimary
        ORDER BY array_position(i.indkey, a.attnum)
        """;

    public static final String LIST_INDEXES = """
        SELECT 
            c2.relname AS index_name,
            c.relname AS table_name,
            a.attname AS column_name,
            NOT i.indisunique AS non_unique,
            array_position(i.indkey, a.attnum) AS ordinal_position,
            am.amname AS type
        FROM pg_catalog.pg_index i
        JOIN pg_catalog.pg_class c ON c.oid = i.indrelid
        JOIN pg_catalog.pg_class c2 ON c2.oid = i.indexrelid
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_catalog.pg_am am ON am.oid = c2.relam
        JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY(i.indkey)
        WHERE n.nspname = ? AND c.relname = ?
        ORDER BY c2.relname, array_position(i.indkey, a.attnum)
        """;

    public static final String LIST_FOREIGN_KEYS = """
        SELECT 
            con.conname AS fk_name,
            a.attname AS fkcolumn_name,
            c2.relname AS pktable_name,
            a2.attname AS pkcolumn_name,
            array_position(con.conkey, a.attnum) AS key_seq,
            CASE con.confupdtype WHEN 'a' THEN 'NO ACTION' WHEN 'r' THEN 'RESTRICT' WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' END AS update_rule,
            CASE con.confdeltype WHEN 'a' THEN 'NO ACTION' WHEN 'r' THEN 'RESTRICT' WHEN 'c' THEN 'CASCADE' WHEN 'n' THEN 'SET NULL' WHEN 'd' THEN 'SET DEFAULT' END AS delete_rule
        FROM pg_catalog.pg_constraint con
        JOIN pg_catalog.pg_class c ON c.oid = con.conrelid
        JOIN pg_catalog.pg_class c2 ON c2.oid = con.confrelid
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY(con.conkey)
        JOIN pg_catalog.pg_attribute a2 ON a2.attrelid = c2.oid AND a2.attnum = ANY(con.confkey)
        WHERE n.nspname = ? AND c.relname = ? AND con.contype = 'f'
        ORDER BY con.conname, array_position(con.conkey, a.attnum)
        """;

    public static final String LIST_PROCEDURES = """
        SELECT 
            p.proname AS routine_name,
            n.nspname AS routine_schema,
            CASE p.prokind WHEN 'f' THEN 'FUNCTION' WHEN 'p' THEN 'PROCEDURE' WHEN 'a' THEN 'AGGREGATE' WHEN 'w' THEN 'WINDOW' END AS routine_type,
            obj_description(p.oid) AS remarks
        FROM pg_catalog.pg_proc p
        JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = ?
        ORDER BY p.proname
        """;

    public static final String LIST_RLS_POLICIES = """
        SELECT 
            pol.polname AS policy_name,
            c.relname AS table_name,
            n.nspname AS schema_name,
            CASE pol.polcmd WHEN 'r' THEN 'SELECT' WHEN 'a' THEN 'INSERT' WHEN 'w' THEN 'UPDATE' WHEN 'd' THEN 'DELETE' WHEN '*' THEN 'ALL' END AS command,
            pol.polpermissive AS permissive,
            pg_get_expr(pol.polqual, pol.polrelid) AS using_expression,
            pg_get_expr(pol.polwithcheck, pol.polrelid) AS with_check_expression
        FROM pg_catalog.pg_policy pol
        JOIN pg_catalog.pg_class c ON c.oid = pol.polrelid
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = ?
        ORDER BY c.relname, pol.polname
        """;

    public static final String LIST_TRIGGERS = """
        SELECT 
            t.tgname AS trigger_name,
            c.relname AS table_name,
            n.nspname AS schema_name,
            p.proname AS function_name,
            CASE WHEN t.tgtype & 2 = 2 THEN 'BEFORE' ELSE 'AFTER' END AS timing,
            CASE 
                WHEN t.tgtype & 4 = 4 THEN 'INSERT'
                WHEN t.tgtype & 8 = 8 THEN 'DELETE'
                WHEN t.tgtype & 16 = 16 THEN 'UPDATE'
            END AS event
        FROM pg_catalog.pg_trigger t
        JOIN pg_catalog.pg_class c ON c.oid = t.tgrelid
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_catalog.pg_proc p ON p.oid = t.tgfoid
        WHERE n.nspname = ? AND NOT t.tgisinternal
        ORDER BY c.relname, t.tgname
        """;
}
