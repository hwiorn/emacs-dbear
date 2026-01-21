package org.dbear.plugin.materialize;

public class MaterializeQueries {
    
    public static final String GET_DATABASES = 
        "SELECT name FROM mz_catalog.mz_databases ORDER BY name";
    
    public static final String GET_SCHEMAS = 
        "SELECT s.name, d.name as database_name " +
        "FROM mz_catalog.mz_schemas s " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? " +
        "ORDER BY s.name";
    
    public static final String GET_TABLES = 
        "SELECT t.name, t.id, s.name as schema_name, " +
        "       CASE WHEN t.id LIKE 's%' THEN 'SOURCE' " +
        "            WHEN t.id LIKE 't%' THEN 'TABLE' " +
        "            ELSE 'TABLE' END as table_type " +
        "FROM mz_catalog.mz_tables t " +
        "JOIN mz_catalog.mz_schemas s ON t.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? " +
        "ORDER BY t.name";
    
    public static final String GET_COLUMNS = 
        "SELECT c.name, c.position, c.type, c.nullable " +
        "FROM mz_catalog.mz_columns c " +
        "JOIN mz_catalog.mz_tables t ON c.id = t.id " +
        "JOIN mz_catalog.mz_schemas s ON t.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? AND t.name = ? " +
        "ORDER BY c.position";
    
    public static final String GET_INDEXES = 
        "SELECT i.name, i.id, t.name as on_table " +
        "FROM mz_catalog.mz_indexes i " +
        "JOIN mz_catalog.mz_tables t ON i.on_id = t.id " +
        "JOIN mz_catalog.mz_schemas s ON t.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? AND t.name = ? " +
        "ORDER BY i.name";
    
    public static final String GET_VIEWS = 
        "SELECT v.name, v.id, v.definition " +
        "FROM mz_catalog.mz_views v " +
        "JOIN mz_catalog.mz_schemas s ON v.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? " +
        "ORDER BY v.name";
    
    public static final String GET_MATERIALIZED_VIEWS = 
        "SELECT mv.name, mv.id, mv.definition, mv.cluster_id " +
        "FROM mz_catalog.mz_materialized_views mv " +
        "JOIN mz_catalog.mz_schemas s ON mv.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? " +
        "ORDER BY mv.name";
    
    public static final String GET_SOURCES = 
        "SELECT src.name, src.id, src.type, src.connection_id, " +
        "       src.envelope_type, src.cluster_id " +
        "FROM mz_catalog.mz_sources src " +
        "JOIN mz_catalog.mz_schemas s ON src.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? " +
        "ORDER BY src.name";
    
    public static final String GET_SINKS = 
        "SELECT sk.name, sk.id, sk.type, sk.connection_id, " +
        "       sk.envelope_type, sk.cluster_id " +
        "FROM mz_catalog.mz_sinks sk " +
        "JOIN mz_catalog.mz_schemas s ON sk.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? " +
        "ORDER BY sk.name";
    
    public static final String GET_CONNECTIONS = 
        "SELECT c.name, c.id, c.type " +
        "FROM mz_catalog.mz_connections c " +
        "JOIN mz_catalog.mz_schemas s ON c.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? " +
        "ORDER BY c.name";
    
    public static final String GET_CLUSTERS = 
        "SELECT id, name, managed, size, replication_factor " +
        "FROM mz_catalog.mz_clusters " +
        "ORDER BY name";
    
    public static final String GET_CLUSTER_REPLICAS = 
        "SELECT r.id, r.name, r.cluster_id, c.name as cluster_name, r.size " +
        "FROM mz_catalog.mz_cluster_replicas r " +
        "JOIN mz_catalog.mz_clusters c ON r.cluster_id = c.id " +
        "ORDER BY c.name, r.name";
    
    public static final String GET_SECRETS = 
        "SELECT sec.name, sec.id " +
        "FROM mz_catalog.mz_secrets sec " +
        "JOIN mz_catalog.mz_schemas s ON sec.schema_id = s.id " +
        "JOIN mz_catalog.mz_databases d ON s.database_id = d.id " +
        "WHERE d.name = ? AND s.name = ? " +
        "ORDER BY sec.name";
    
    public static final String GET_ROLES = 
        "SELECT id, name, inherit " +
        "FROM mz_catalog.mz_roles " +
        "ORDER BY name";
    
    public static final String GET_TABLE_DDL = 
        "SHOW CREATE TABLE %s.%s.%s";
    
    public static final String GET_VIEW_DDL = 
        "SHOW CREATE VIEW %s.%s.%s";
    
    public static final String GET_MATERIALIZED_VIEW_DDL = 
        "SHOW CREATE MATERIALIZED VIEW %s.%s.%s";
    
    public static final String GET_SOURCE_DDL = 
        "SHOW CREATE SOURCE %s.%s.%s";
    
    public static final String GET_SINK_DDL = 
        "SHOW CREATE SINK %s.%s.%s";
    
    public static final String GET_VERSION = 
        "SELECT mz_version()";
    
    public static final String CHECK_MATERIALIZE = 
        "SELECT mz_version()";
}
