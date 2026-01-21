package org.dbear.plugin.snowflake;

/**
 * SQL queries for Snowflake metadata extraction.
 * Uses INFORMATION_SCHEMA and ACCOUNT_USAGE views.
 */
public class SnowflakeQueries {
    
    // ==================== Database/Schema Queries ====================
    
    public static final String GET_DATABASES = 
        "SELECT DATABASE_NAME, DATABASE_OWNER, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.DATABASES " +
        "ORDER BY DATABASE_NAME";
    
    public static final String GET_SCHEMAS = 
        "SELECT SCHEMA_NAME, SCHEMA_OWNER, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.SCHEMATA " +
        "WHERE CATALOG_NAME = ? " +
        "ORDER BY SCHEMA_NAME";
    
    // ==================== Table Queries ====================
    
    public static final String GET_TABLES = 
        "SELECT TABLE_NAME, TABLE_TYPE, ROW_COUNT, BYTES, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.TABLES " +
        "WHERE TABLE_CATALOG = ? AND TABLE_SCHEMA = ? " +
        "AND TABLE_TYPE IN ('BASE TABLE', 'VIEW') " +
        "ORDER BY TABLE_NAME";
    
    public static final String GET_COLUMNS = 
        "SELECT COLUMN_NAME, ORDINAL_POSITION, DATA_TYPE, " +
        "       IS_NULLABLE, COLUMN_DEFAULT, CHARACTER_MAXIMUM_LENGTH, " +
        "       NUMERIC_PRECISION, NUMERIC_SCALE, COMMENT " +
        "FROM INFORMATION_SCHEMA.COLUMNS " +
        "WHERE TABLE_CATALOG = ? AND TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "ORDER BY ORDINAL_POSITION";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT tc.CONSTRAINT_NAME, kcu.COLUMN_NAME, kcu.ORDINAL_POSITION " +
        "FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc " +
        "JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu " +
        "  ON tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME " +
        "  AND tc.CONSTRAINT_CATALOG = kcu.CONSTRAINT_CATALOG " +
        "  AND tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA " +
        "WHERE tc.CONSTRAINT_TYPE = 'PRIMARY KEY' " +
        "  AND tc.TABLE_CATALOG = ? AND tc.TABLE_SCHEMA = ? AND tc.TABLE_NAME = ? " +
        "ORDER BY kcu.ORDINAL_POSITION";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT rc.CONSTRAINT_NAME, " +
        "       kcu.COLUMN_NAME, " +
        "       rc.UNIQUE_CONSTRAINT_CATALOG, " +
        "       rc.UNIQUE_CONSTRAINT_SCHEMA, " +
        "       rc.UNIQUE_CONSTRAINT_NAME, " +
        "       kcu2.TABLE_NAME AS REFERENCED_TABLE_NAME, " +
        "       kcu2.COLUMN_NAME AS REFERENCED_COLUMN_NAME " +
        "FROM INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS rc " +
        "JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu " +
        "  ON rc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME " +
        "  AND rc.CONSTRAINT_CATALOG = kcu.CONSTRAINT_CATALOG " +
        "  AND rc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA " +
        "JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu2 " +
        "  ON rc.UNIQUE_CONSTRAINT_NAME = kcu2.CONSTRAINT_NAME " +
        "  AND rc.UNIQUE_CONSTRAINT_CATALOG = kcu2.CONSTRAINT_CATALOG " +
        "  AND rc.UNIQUE_CONSTRAINT_SCHEMA = kcu2.CONSTRAINT_SCHEMA " +
        "WHERE rc.CONSTRAINT_CATALOG = ? AND rc.CONSTRAINT_SCHEMA = ? " +
        "  AND kcu.TABLE_NAME = ? " +
        "ORDER BY rc.CONSTRAINT_NAME, kcu.ORDINAL_POSITION";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT tc.CONSTRAINT_NAME, kcu.COLUMN_NAME, kcu.ORDINAL_POSITION " +
        "FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc " +
        "JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu " +
        "  ON tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME " +
        "  AND tc.CONSTRAINT_CATALOG = kcu.CONSTRAINT_CATALOG " +
        "  AND tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA " +
        "WHERE tc.CONSTRAINT_TYPE = 'UNIQUE' " +
        "  AND tc.TABLE_CATALOG = ? AND tc.TABLE_SCHEMA = ? AND tc.TABLE_NAME = ? " +
        "ORDER BY tc.CONSTRAINT_NAME, kcu.ORDINAL_POSITION";
    
    // ==================== View Queries ====================
    
    public static final String GET_VIEWS = 
        "SELECT TABLE_NAME, VIEW_DEFINITION, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.VIEWS " +
        "WHERE TABLE_CATALOG = ? AND TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";
    
    public static final String GET_VIEW_DDL = 
        "SELECT 'CREATE OR REPLACE VIEW ' || TABLE_SCHEMA || '.' || TABLE_NAME || ' AS\\n' || VIEW_DEFINITION " +
        "FROM INFORMATION_SCHEMA.VIEWS " +
        "WHERE TABLE_CATALOG = ? AND TABLE_SCHEMA = ? AND TABLE_NAME = ?";
    
    // ==================== Procedure/Function Queries ====================
    
    public static final String GET_PROCEDURES = 
        "SELECT PROCEDURE_NAME, PROCEDURE_TYPE, ARGUMENT_SIGNATURE, " +
        "       CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.PROCEDURES " +
        "WHERE PROCEDURE_CATALOG = ? AND PROCEDURE_SCHEMA = ? " +
        "ORDER BY PROCEDURE_NAME";
    
    public static final String GET_FUNCTIONS = 
        "SELECT FUNCTION_NAME, FUNCTION_LANGUAGE, ARGUMENT_SIGNATURE, " +
        "       DATA_TYPE AS RETURN_TYPE, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.FUNCTIONS " +
        "WHERE FUNCTION_CATALOG = ? AND FUNCTION_SCHEMA = ? " +
        "ORDER BY FUNCTION_NAME";
    
    // ==================== Sequence Queries ====================
    
    public static final String GET_SEQUENCES = 
        "SELECT SEQUENCE_NAME, START_VALUE, MINIMUM_VALUE, MAXIMUM_VALUE, " +
        "       INCREMENT, CYCLE_OPTION, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.SEQUENCES " +
        "WHERE SEQUENCE_CATALOG = ? AND SEQUENCE_SCHEMA = ? " +
        "ORDER BY SEQUENCE_NAME";
    
    // ==================== Stage Queries (Snowflake-specific) ====================
    
    public static final String GET_STAGES = 
        "SELECT STAGE_NAME, STAGE_URL, STAGE_TYPE, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.STAGES " +
        "WHERE STAGE_CATALOG = ? AND STAGE_SCHEMA = ? " +
        "ORDER BY STAGE_NAME";
    
    // ==================== File Format Queries (Snowflake-specific) ====================
    
    public static final String GET_FILE_FORMATS = 
        "SELECT FILE_FORMAT_NAME, FILE_FORMAT_TYPE, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.FILE_FORMATS " +
        "WHERE FILE_FORMAT_CATALOG = ? AND FILE_FORMAT_SCHEMA = ? " +
        "ORDER BY FILE_FORMAT_NAME";
    
    // ==================== Pipe Queries (Snowflake-specific) ====================
    
    public static final String GET_PIPES = 
        "SELECT PIPE_NAME, DEFINITION, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.PIPES " +
        "WHERE PIPE_CATALOG = ? AND PIPE_SCHEMA = ? " +
        "ORDER BY PIPE_NAME";
    
    // ==================== Stream Queries (Snowflake-specific) ====================
    
    public static final String GET_STREAMS = 
        "SELECT TABLE_NAME AS STREAM_NAME, TABLE_OWNER, CREATED, COMMENT " +
        "FROM INFORMATION_SCHEMA.TABLES " +
        "WHERE TABLE_CATALOG = ? AND TABLE_SCHEMA = ? " +
        "AND TABLE_TYPE = 'STREAM' " +
        "ORDER BY TABLE_NAME";
    
    // ==================== Task Queries (Snowflake-specific) ====================
    
    public static final String GET_TASKS = 
        "SELECT NAME AS TASK_NAME, DATABASE_NAME, SCHEMA_NAME, " +
        "       SCHEDULE, STATE, DEFINITION, CREATED_ON, COMMENT " +
        "FROM SNOWFLAKE.ACCOUNT_USAGE.TASKS " +
        "WHERE DATABASE_NAME = ? AND SCHEMA_NAME = ? " +
        "AND DELETED IS NULL " +
        "ORDER BY NAME";
    
    // ==================== Table Statistics ====================
    
    public static final String GET_TABLE_STATISTICS = 
        "SELECT t.TABLE_NAME, t.ROW_COUNT, t.BYTES, " +
        "       t.LAST_ALTERED, t.AUTO_CLUSTERING_ON " +
        "FROM INFORMATION_SCHEMA.TABLES t " +
        "WHERE t.TABLE_CATALOG = ? AND t.TABLE_SCHEMA = ? AND t.TABLE_NAME = ?";
    
    // ==================== Clustering Keys ====================
    
    public static final String GET_CLUSTERING_KEYS = 
        "SELECT CLUSTERING_KEY " +
        "FROM INFORMATION_SCHEMA.TABLES " +
        "WHERE TABLE_CATALOG = ? AND TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "AND CLUSTERING_KEY IS NOT NULL";
    
    // ==================== DDL Generation ====================
    
    public static final String GET_TABLE_DDL = 
        "SELECT GET_DDL('TABLE', ?)";
    
    public static final String GET_PROCEDURE_DDL = 
        "SELECT GET_DDL('PROCEDURE', ?)";
    
    public static final String GET_FUNCTION_DDL = 
        "SELECT GET_DDL('FUNCTION', ?)";
    
    // ==================== Server Version ====================
    
    public static final String GET_VERSION = 
        "SELECT CURRENT_VERSION()";
    
    public static final String GET_ACCOUNT_INFO = 
        "SELECT CURRENT_ACCOUNT(), CURRENT_REGION(), CURRENT_ORGANIZATION_NAME()";
}
