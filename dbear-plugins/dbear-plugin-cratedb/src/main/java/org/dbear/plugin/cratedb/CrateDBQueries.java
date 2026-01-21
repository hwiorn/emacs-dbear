package org.dbear.plugin.cratedb;

public class CrateDBQueries {
    
    public static final String GET_SCHEMAS = 
        "SELECT schema_name " +
        "FROM information_schema.schemata " +
        "WHERE schema_name NOT IN ('sys', 'information_schema', 'pg_catalog') " +
        "ORDER BY schema_name";
    
    public static final String GET_TABLES = 
        "SELECT table_name, table_type, number_of_shards, number_of_replicas, " +
        "       clustered_by, partitioned_by, blobs_path " +
        "FROM information_schema.tables " +
        "WHERE table_schema = ? " +
        "ORDER BY table_name";
    
    public static final String GET_COLUMNS = 
        "SELECT column_name, ordinal_position, data_type, is_nullable, " +
        "       column_default, is_generated, generation_expression " +
        "FROM information_schema.columns " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY ordinal_position";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT constraint_name, column_name, ordinal_position " +
        "FROM information_schema.key_column_usage " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY ordinal_position";
    
    public static final String GET_INDEXES = 
        "SELECT constraint_name, constraint_type " +
        "FROM information_schema.table_constraints " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY constraint_name";
    
    public static final String GET_VIEWS = 
        "SELECT table_name, view_definition " +
        "FROM information_schema.views " +
        "WHERE table_schema = ? " +
        "ORDER BY table_name";
    
    public static final String GET_ROUTINES = 
        "SELECT routine_name, routine_type, routine_definition, " +
        "       data_type as return_type, routine_body " +
        "FROM information_schema.routines " +
        "WHERE routine_schema = ? " +
        "ORDER BY routine_name";
    
    public static final String GET_CLUSTER_NODES = 
        "SELECT id, name, hostname, port, heap, fs, load, version " +
        "FROM sys.nodes " +
        "ORDER BY name";
    
    public static final String GET_SHARDS = 
        "SELECT id, table_name, schema_name, partition_ident, " +
        "       num_docs, primary, relocating_node, routing_state, state, size " +
        "FROM sys.shards " +
        "WHERE schema_name = ? AND table_name = ? " +
        "ORDER BY id";
    
    public static final String GET_JOBS = 
        "SELECT id, node, started, stmt " +
        "FROM sys.jobs " +
        "ORDER BY started DESC " +
        "LIMIT 100";
    
    public static final String GET_JOBS_LOG = 
        "SELECT id, node, started, ended, error, stmt " +
        "FROM sys.jobs_log " +
        "ORDER BY ended DESC " +
        "LIMIT 100";
    
    public static final String GET_OPERATIONS = 
        "SELECT id, job_id, name, node " +
        "FROM sys.operations " +
        "ORDER BY job_id";
    
    public static final String GET_CLUSTER_INFO = 
        "SELECT id, name, master_node, settings " +
        "FROM sys.cluster";
    
    public static final String GET_REPOSITORIES = 
        "SELECT name, type, settings " +
        "FROM sys.repositories " +
        "ORDER BY name";
    
    public static final String GET_SNAPSHOTS = 
        "SELECT name, repository, concrete_indices, started, finished, " +
        "       version, state " +
        "FROM sys.snapshots " +
        "ORDER BY started DESC";
    
    public static final String GET_ALLOCATIONS = 
        "SELECT table_schema, table_name, shard_id, partition_ident, " +
        "       num_docs, primary, current_state, decisions, node_id " +
        "FROM sys.allocations " +
        "WHERE table_schema = ? AND table_name = ? " +
        "ORDER BY shard_id";
    
    public static final String GET_HEALTH = 
        "SELECT table_schema, table_name, partition_ident, health, " +
        "       missing_shards, underreplicated_shards " +
        "FROM sys.health " +
        "WHERE table_schema = ? " +
        "ORDER BY table_name";
    
    public static final String GET_TABLE_DDL = 
        "SHOW CREATE TABLE \"%s\".\"%s\"";
    
    public static final String GET_VERSION = 
        "SELECT version['number'] FROM sys.nodes LIMIT 1";
    
    public static final String CHECK_CRATEDB = 
        "SELECT version['number'] FROM sys.nodes LIMIT 1";
}
