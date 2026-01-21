package org.dbear.plugin.postgresql;

public final class PostgreSQLQueries {
    private PostgreSQLQueries() {}
    
    public static final String GET_DATABASES = """
        SELECT datname, pg_catalog.pg_encoding_to_char(encoding) as encoding,
               datcollate, datctype, pg_catalog.shobj_description(oid, 'pg_database') as description
        FROM pg_catalog.pg_database
        WHERE datistemplate = false
        ORDER BY datname
        """;
    
    public static final String GET_SCHEMAS = """
        SELECT n.nspname, r.rolname as owner,
               pg_catalog.obj_description(n.oid, 'pg_namespace') as description
        FROM pg_catalog.pg_namespace n
        LEFT JOIN pg_catalog.pg_roles r ON n.nspowner = r.oid
        WHERE n.nspname NOT LIKE 'pg_toast%'
          AND n.nspname NOT LIKE 'pg_temp%'
        ORDER BY n.nspname
        """;
    
    public static final String GET_TABLES = """
        SELECT c.relname, c.relkind,
               pg_catalog.obj_description(c.oid, 'pg_class') as description,
               pg_catalog.pg_table_size(c.oid) as table_size,
               pg_catalog.pg_indexes_size(c.oid) as index_size,
               pg_catalog.pg_total_relation_size(c.oid) as total_size,
               c.reltuples::bigint as row_estimate,
               t.spcname as tablespace
        FROM pg_catalog.pg_class c
        LEFT JOIN pg_catalog.pg_tablespace t ON c.reltablespace = t.oid
        WHERE c.relnamespace = (SELECT oid FROM pg_catalog.pg_namespace WHERE nspname = ?)
          AND c.relkind IN ('r', 'p', 'f', 'v', 'm')
        ORDER BY c.relname
        """;
    
    public static final String GET_COLUMNS = """
        SELECT a.attname, a.attnum, a.atttypid, a.atttypmod, a.attnotnull, a.atthasdef,
               pg_catalog.format_type(a.atttypid, a.atttypmod) as type_name,
               pg_catalog.pg_get_expr(d.adbin, d.adrelid) as default_value,
               pg_catalog.col_description(a.attrelid, a.attnum) as description,
               a.attidentity, a.attgenerated,
               CASE WHEN pk.contype = 'p' THEN true ELSE false END as is_pk
        FROM pg_catalog.pg_attribute a
        LEFT JOIN pg_catalog.pg_attrdef d ON a.attrelid = d.adrelid AND a.attnum = d.adnum
        LEFT JOIN pg_catalog.pg_constraint pk ON pk.conrelid = a.attrelid 
             AND pk.contype = 'p' AND a.attnum = ANY(pk.conkey)
        WHERE a.attrelid = ?::regclass
          AND a.attnum > 0
          AND NOT a.attisdropped
        ORDER BY a.attnum
        """;
    
    public static final String GET_INDEXES = """
        SELECT i.relname as index_name, x.indisunique, x.indisprimary, x.indisclustered,
               am.amname as index_type,
               pg_catalog.pg_get_indexdef(i.oid) as index_def,
               pg_catalog.obj_description(i.oid, 'pg_class') as description,
               pg_catalog.pg_relation_size(i.oid) as index_size
        FROM pg_catalog.pg_index x
        JOIN pg_catalog.pg_class i ON i.oid = x.indexrelid
        JOIN pg_catalog.pg_am am ON am.oid = i.relam
        WHERE x.indrelid = ?::regclass
        ORDER BY i.relname
        """;
    
    public static final String GET_INDEX_COLUMNS = """
        SELECT a.attname, x.indkey, x.indoption
        FROM pg_catalog.pg_index x
        JOIN pg_catalog.pg_attribute a ON a.attrelid = x.indrelid AND a.attnum = ANY(x.indkey)
        WHERE x.indexrelid = ?::regclass
        ORDER BY array_position(x.indkey, a.attnum)
        """;
    
    public static final String GET_CONSTRAINTS = """
        SELECT c.conname, c.contype, c.condeferrable, c.condeferred, c.convalidated,
               pg_catalog.pg_get_constraintdef(c.oid) as definition,
               c.conkey, c.confkey, c.confrelid,
               ref.relname as ref_table, refns.nspname as ref_schema,
               c.confupdtype, c.confdeltype,
               pg_catalog.obj_description(c.oid, 'pg_constraint') as description
        FROM pg_catalog.pg_constraint c
        LEFT JOIN pg_catalog.pg_class ref ON ref.oid = c.confrelid
        LEFT JOIN pg_catalog.pg_namespace refns ON refns.oid = ref.relnamespace
        WHERE c.conrelid = ?::regclass
        ORDER BY c.conname
        """;
    
    public static final String GET_PROCEDURES = """
        SELECT p.proname, p.prokind, p.prorettype,
               pg_catalog.pg_get_function_result(p.oid) as return_type,
               pg_catalog.pg_get_function_arguments(p.oid) as arguments,
               l.lanname as language,
               pg_catalog.obj_description(p.oid, 'pg_proc') as description,
               p.prosecdef as security_definer
        FROM pg_catalog.pg_proc p
        JOIN pg_catalog.pg_language l ON l.oid = p.prolang
        WHERE p.pronamespace = (SELECT oid FROM pg_catalog.pg_namespace WHERE nspname = ?)
          AND p.prokind IN ('f', 'p', 'a', 'w')
        ORDER BY p.proname
        """;
    
    public static final String GET_SEQUENCES = """
        SELECT c.relname, s.seqstart, s.seqmin, s.seqmax, s.seqincrement,
               s.seqcache, s.seqcycle,
               pg_catalog.obj_description(c.oid, 'pg_class') as description
        FROM pg_catalog.pg_class c
        JOIN pg_catalog.pg_sequence s ON s.seqrelid = c.oid
        WHERE c.relnamespace = (SELECT oid FROM pg_catalog.pg_namespace WHERE nspname = ?)
          AND c.relkind = 'S'
        ORDER BY c.relname
        """;
    
    public static final String GET_TRIGGERS = """
        SELECT t.tgname, t.tgtype, t.tgenabled,
               pg_catalog.pg_get_triggerdef(t.oid) as definition,
               p.proname as function_name
        FROM pg_catalog.pg_trigger t
        JOIN pg_catalog.pg_proc p ON p.oid = t.tgfoid
        WHERE t.tgrelid = ?::regclass
          AND NOT t.tgisinternal
        ORDER BY t.tgname
        """;
    
    public static final String GET_VIEWS = """
        SELECT c.relname, c.relkind,
               pg_catalog.pg_get_viewdef(c.oid) as definition,
               pg_catalog.obj_description(c.oid, 'pg_class') as description
        FROM pg_catalog.pg_class c
        WHERE c.relnamespace = (SELECT oid FROM pg_catalog.pg_namespace WHERE nspname = ?)
          AND c.relkind IN ('v', 'm')
        ORDER BY c.relname
        """;
    
    public static final String GET_TABLE_STATISTICS = """
        SELECT c.reltuples::bigint as row_count,
               pg_catalog.pg_table_size(c.oid) as data_size,
               pg_catalog.pg_indexes_size(c.oid) as index_size,
               pg_catalog.pg_total_relation_size(c.oid) as total_size,
               s.n_dead_tup as dead_tuples,
               s.n_mod_since_analyze as modifications,
               s.last_analyze, s.last_autoanalyze,
               s.last_vacuum, s.last_autovacuum
        FROM pg_catalog.pg_class c
        LEFT JOIN pg_catalog.pg_stat_user_tables s ON s.relid = c.oid
        WHERE c.oid = ?::regclass
        """;
    
    public static final String GET_COLUMN_NAMES = """
        SELECT a.attname
        FROM pg_catalog.pg_attribute a
        WHERE a.attrelid = ?::regclass
          AND a.attnum > 0
          AND NOT a.attisdropped
        ORDER BY a.attnum
        """;
}
