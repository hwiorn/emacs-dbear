package org.dbear.plugin.risingwave;

public class RisingWaveQueries {
    
    public static final String GET_DATABASES = 
        "SELECT datname FROM pg_catalog.pg_database " +
        "WHERE datname NOT IN ('template0', 'template1') " +
        "ORDER BY datname";
    
    public static final String GET_SCHEMAS = 
        "SELECT nspname " +
        "FROM pg_catalog.pg_namespace " +
        "WHERE nspname NOT LIKE 'pg_%' " +
        "AND nspname NOT IN ('information_schema', 'rw_catalog') " +
        "ORDER BY nspname";
    
    public static final String GET_TABLES = 
        "SELECT c.relname, " +
        "       CASE c.relkind " +
        "           WHEN 'r' THEN 'TABLE' " +
        "           WHEN 'v' THEN 'VIEW' " +
        "           WHEN 'm' THEN 'MATERIALIZED VIEW' " +
        "           ELSE c.relkind::text " +
        "       END as table_type, " +
        "       d.description " +
        "FROM pg_catalog.pg_class c " +
        "LEFT JOIN pg_catalog.pg_description d ON d.objoid = c.oid AND d.objsubid = 0 " +
        "WHERE c.relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = ?) " +
        "AND c.relkind IN ('r', 'p') " +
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
    
    public static final String GET_INDEXES = 
        "SELECT i.relname as index_name, " +
        "       ix.indisunique as is_unique, " +
        "       pg_catalog.pg_get_indexdef(ix.indexrelid) as index_def " +
        "FROM pg_catalog.pg_index ix " +
        "JOIN pg_catalog.pg_class i ON i.oid = ix.indexrelid " +
        "WHERE ix.indrelid = (SELECT c.oid FROM pg_class c " +
        "                     JOIN pg_namespace n ON c.relnamespace = n.oid " +
        "                     WHERE n.nspname = ? AND c.relname = ?) " +
        "ORDER BY i.relname";
    
    public static final String GET_VIEWS = 
        "SELECT c.relname, pg_catalog.pg_get_viewdef(c.oid) as definition " +
        "FROM pg_catalog.pg_class c " +
        "WHERE c.relnamespace = (SELECT oid FROM pg_namespace WHERE nspname = ?) " +
        "AND c.relkind = 'v' " +
        "ORDER BY c.relname";
    
    public static final String GET_MATERIALIZED_VIEWS = 
        "SELECT id, name, schema_id, owner, definition " +
        "FROM rw_catalog.rw_materialized_views " +
        "WHERE schema_id = (SELECT id FROM rw_catalog.rw_schemas WHERE name = ?) " +
        "ORDER BY name";
    
    public static final String GET_SOURCES = 
        "SELECT id, name, schema_id, owner, connector, definition " +
        "FROM rw_catalog.rw_sources " +
        "WHERE schema_id = (SELECT id FROM rw_catalog.rw_schemas WHERE name = ?) " +
        "ORDER BY name";
    
    public static final String GET_SINKS = 
        "SELECT id, name, schema_id, owner, connector, definition " +
        "FROM rw_catalog.rw_sinks " +
        "WHERE schema_id = (SELECT id FROM rw_catalog.rw_schemas WHERE name = ?) " +
        "ORDER BY name";
    
    public static final String GET_FUNCTIONS = 
        "SELECT id, name, schema_id, owner, language, body, return_type " +
        "FROM rw_catalog.rw_functions " +
        "WHERE schema_id = (SELECT id FROM rw_catalog.rw_schemas WHERE name = ?) " +
        "ORDER BY name";
    
    public static final String GET_CONNECTIONS = 
        "SELECT id, name, schema_id, owner, type " +
        "FROM rw_catalog.rw_connections " +
        "WHERE schema_id = (SELECT id FROM rw_catalog.rw_schemas WHERE name = ?) " +
        "ORDER BY name";
    
    public static final String GET_STREAMING_JOBS = 
        "SELECT id, name, status, parallelism " +
        "FROM rw_catalog.rw_streaming_jobs " +
        "ORDER BY name";
    
    public static final String GET_FRAGMENTS = 
        "SELECT fragment_id, table_id, distribution_type, state_table_ids " +
        "FROM rw_catalog.rw_fragments " +
        "ORDER BY fragment_id";
    
    public static final String GET_ACTORS = 
        "SELECT actor_id, fragment_id, status, parallel_unit_id " +
        "FROM rw_catalog.rw_actors " +
        "ORDER BY actor_id";
    
    public static final String GET_WORKER_NODES = 
        "SELECT id, host, port, type, state, parallelism " +
        "FROM rw_catalog.rw_worker_nodes " +
        "ORDER BY id";
    
    public static final String GET_TABLE_DDL = 
        "SHOW CREATE TABLE %s.%s";
    
    public static final String GET_VIEW_DDL = 
        "SHOW CREATE VIEW %s.%s";
    
    public static final String GET_MATERIALIZED_VIEW_DDL = 
        "SHOW CREATE MATERIALIZED VIEW %s.%s";
    
    public static final String GET_SOURCE_DDL = 
        "SHOW CREATE SOURCE %s.%s";
    
    public static final String GET_SINK_DDL = 
        "SHOW CREATE SINK %s.%s";
    
    public static final String GET_VERSION = 
        "SELECT version()";
    
    public static final String CHECK_RISINGWAVE = 
        "SELECT * FROM rw_catalog.rw_worker_nodes LIMIT 1";
}
