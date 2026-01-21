package org.dbear.plugin.tidb;

/**
 * SQL queries for TiDB metadata retrieval.
 * TiDB is MySQL-compatible with additional system tables in INFORMATION_SCHEMA
 * and TiDB-specific tables like TIDB_*, TIKV_*, and PD_*.
 */
public class TiDBQueries {
    
    // Database/Schema queries (MySQL-compatible)
    public static final String GET_DATABASES = 
        "SELECT SCHEMA_NAME, DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME " +
        "FROM information_schema.SCHEMATA " +
        "ORDER BY SCHEMA_NAME";
    
    // Table queries with TiDB extensions
    public static final String GET_TABLES = 
        "SELECT TABLE_NAME, TABLE_TYPE, ENGINE, TABLE_ROWS, " +
        "       DATA_LENGTH, INDEX_LENGTH, AUTO_INCREMENT, " +
        "       CREATE_TIME, UPDATE_TIME, TABLE_COMMENT, " +
        "       TIDB_ROW_ID_SHARDING_INFO, TIDB_PK_TYPE " +
        "FROM information_schema.TABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";
    
    // Column queries (MySQL-compatible)
    public static final String GET_COLUMNS = 
        "SELECT COLUMN_NAME, ORDINAL_POSITION, COLUMN_DEFAULT, IS_NULLABLE, " +
        "       DATA_TYPE, COLUMN_TYPE, CHARACTER_MAXIMUM_LENGTH, " +
        "       NUMERIC_PRECISION, NUMERIC_SCALE, EXTRA, COLUMN_COMMENT, " +
        "       GENERATION_EXPRESSION " +
        "FROM information_schema.COLUMNS " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "ORDER BY ORDINAL_POSITION";
    
    // Primary key queries
    public static final String GET_PRIMARY_KEYS = 
        "SELECT CONSTRAINT_NAME, COLUMN_NAME, ORDINAL_POSITION " +
        "FROM information_schema.KEY_COLUMN_USAGE " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "AND CONSTRAINT_NAME = 'PRIMARY' " +
        "ORDER BY ORDINAL_POSITION";
    
    // Foreign key queries
    public static final String GET_FOREIGN_KEYS = 
        "SELECT kcu.CONSTRAINT_NAME, kcu.COLUMN_NAME, " +
        "       kcu.REFERENCED_TABLE_SCHEMA, kcu.REFERENCED_TABLE_NAME, " +
        "       kcu.REFERENCED_COLUMN_NAME, " +
        "       rc.UPDATE_RULE, rc.DELETE_RULE " +
        "FROM information_schema.KEY_COLUMN_USAGE kcu " +
        "JOIN information_schema.REFERENTIAL_CONSTRAINTS rc " +
        "  ON kcu.CONSTRAINT_NAME = rc.CONSTRAINT_NAME " +
        "  AND kcu.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA " +
        "WHERE kcu.TABLE_SCHEMA = ? AND kcu.TABLE_NAME = ? " +
        "AND kcu.REFERENCED_TABLE_NAME IS NOT NULL " +
        "ORDER BY kcu.CONSTRAINT_NAME, kcu.ORDINAL_POSITION";
    
    // Unique key queries
    public static final String GET_UNIQUE_KEYS = 
        "SELECT tc.CONSTRAINT_NAME, kcu.COLUMN_NAME, kcu.ORDINAL_POSITION " +
        "FROM information_schema.TABLE_CONSTRAINTS tc " +
        "JOIN information_schema.KEY_COLUMN_USAGE kcu " +
        "  ON tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME " +
        "  AND tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA " +
        "  AND tc.TABLE_NAME = kcu.TABLE_NAME " +
        "WHERE tc.CONSTRAINT_TYPE = 'UNIQUE' " +
        "  AND tc.TABLE_SCHEMA = ? AND tc.TABLE_NAME = ? " +
        "ORDER BY tc.CONSTRAINT_NAME, kcu.ORDINAL_POSITION";
    
    // Index queries
    public static final String GET_INDEXES = 
        "SELECT INDEX_NAME, NON_UNIQUE, SEQ_IN_INDEX, COLUMN_NAME, " +
        "       COLLATION, CARDINALITY, INDEX_TYPE, COMMENT " +
        "FROM information_schema.STATISTICS " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "ORDER BY INDEX_NAME, SEQ_IN_INDEX";
    
    // View queries
    public static final String GET_VIEWS = 
        "SELECT TABLE_NAME, VIEW_DEFINITION, CHECK_OPTION, " +
        "       IS_UPDATABLE, DEFINER, SECURITY_TYPE " +
        "FROM information_schema.VIEWS " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";
    
    // Procedure/Function queries
    public static final String GET_PROCEDURES = 
        "SELECT ROUTINE_NAME, ROUTINE_TYPE, DTD_IDENTIFIER AS RETURN_TYPE, " +
        "       ROUTINE_DEFINITION, DEFINER, CREATED, LAST_ALTERED, " +
        "       ROUTINE_COMMENT, SQL_DATA_ACCESS, IS_DETERMINISTIC " +
        "FROM information_schema.ROUTINES " +
        "WHERE ROUTINE_SCHEMA = ? " +
        "ORDER BY ROUTINE_NAME";
    
    // Trigger queries
    public static final String GET_TRIGGERS = 
        "SELECT TRIGGER_NAME, EVENT_MANIPULATION, EVENT_OBJECT_TABLE, " +
        "       ACTION_TIMING, ACTION_STATEMENT, DEFINER, CREATED " +
        "FROM information_schema.TRIGGERS " +
        "WHERE TRIGGER_SCHEMA = ? AND EVENT_OBJECT_TABLE = ? " +
        "ORDER BY TRIGGER_NAME";
    
    // TiDB-specific: Cluster info
    public static final String GET_CLUSTER_INFO = 
        "SELECT TYPE, INSTANCE, STATUS_ADDRESS, VERSION, GIT_HASH, START_TIME, UPTIME " +
        "FROM information_schema.CLUSTER_INFO " +
        "ORDER BY TYPE, INSTANCE";
    
    // TiDB-specific: TiKV region info
    public static final String GET_TIKV_REGION_STATUS = 
        "SELECT REGION_ID, START_KEY, END_KEY, TABLE_ID, DB_NAME, TABLE_NAME, " +
        "       IS_INDEX, INDEX_ID, INDEX_NAME, EPOCH_CONF_VER, EPOCH_VERSION, " +
        "       WRITTEN_BYTES, READ_BYTES, APPROXIMATE_SIZE, APPROXIMATE_KEYS " +
        "FROM information_schema.TIKV_REGION_STATUS " +
        "WHERE DB_NAME = ? AND TABLE_NAME = ? " +
        "ORDER BY REGION_ID";
    
    // TiDB-specific: Hot regions
    public static final String GET_TIDB_HOT_REGIONS = 
        "SELECT TABLE_ID, INDEX_ID, DB_NAME, TABLE_NAME, INDEX_NAME, " +
        "       REGION_ID, TYPE, MAX_HOT_DEGREE, REGION_COUNT, FLOW_BYTES " +
        "FROM information_schema.TIDB_HOT_REGIONS " +
        "ORDER BY FLOW_BYTES DESC " +
        "LIMIT 100";
    
    // TiDB-specific: Slow query log
    public static final String GET_SLOW_QUERIES = 
        "SELECT Time, Query_time, Parse_time, Compile_time, " +
        "       Rewrite_time, Preproc_subqueries_time, Optimize_time, " +
        "       Wait_TS, Cop_time, Process_time, Wait_time, " +
        "       Backoff_time, LockKeys_time, Request_count, " +
        "       Total_keys, Process_keys, DB, Index_names, " +
        "       Is_internal, Digest, Stats, Query " +
        "FROM information_schema.SLOW_QUERY " +
        "ORDER BY Time DESC " +
        "LIMIT 100";
    
    // TiDB-specific: DDL jobs
    public static final String GET_DDL_JOBS = 
        "SELECT JOB_ID, DB_NAME, TABLE_NAME, JOB_TYPE, SCHEMA_STATE, " +
        "       SCHEMA_ID, TABLE_ID, ROW_COUNT, CREATE_TIME, START_TIME, " +
        "       END_TIME, STATE, QUERY " +
        "FROM information_schema.DDL_JOBS " +
        "ORDER BY JOB_ID DESC " +
        "LIMIT 100";
    
    // TiDB-specific: Placement policies
    public static final String GET_PLACEMENT_POLICIES = 
        "SELECT POLICY_ID, CATALOG_NAME, POLICY_NAME, PRIMARY_REGION, " +
        "       REGIONS, CONSTRAINTS, LEADER_CONSTRAINTS, FOLLOWER_CONSTRAINTS, " +
        "       LEARNER_CONSTRAINTS, SCHEDULE, FOLLOWERS, LEARNERS " +
        "FROM information_schema.PLACEMENT_POLICIES " +
        "ORDER BY POLICY_NAME";
    
    // TiDB-specific: Sequences
    public static final String GET_SEQUENCES = 
        "SELECT SEQUENCE_SCHEMA, SEQUENCE_NAME, CACHE, CACHE_VALUE, CYCLE, " +
        "       INCREMENT, MAX_VALUE, MIN_VALUE, START, COMMENT " +
        "FROM information_schema.SEQUENCES " +
        "WHERE SEQUENCE_SCHEMA = ? " +
        "ORDER BY SEQUENCE_NAME";
    
    // DDL queries
    public static final String GET_TABLE_DDL = 
        "SHOW CREATE TABLE %s.%s";
    
    public static final String GET_VIEW_DDL = 
        "SHOW CREATE VIEW %s.%s";
    
    public static final String GET_PROCEDURE_DDL = 
        "SHOW CREATE PROCEDURE %s.%s";
    
    public static final String GET_FUNCTION_DDL = 
        "SHOW CREATE FUNCTION %s.%s";
    
    // Version query
    public static final String GET_VERSION = 
        "SELECT VERSION(), TIDB_VERSION()";
    
    // TiDB-specific: Check if TiDB
    public static final String CHECK_TIDB = 
        "SELECT TIDB_VERSION()";
}
