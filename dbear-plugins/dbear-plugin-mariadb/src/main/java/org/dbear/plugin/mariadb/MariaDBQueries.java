package org.dbear.plugin.mariadb;

public class MariaDBQueries {
    
    public static final String GET_DATABASES = 
        "SELECT SCHEMA_NAME, DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME " +
        "FROM information_schema.SCHEMATA " +
        "ORDER BY SCHEMA_NAME";
    
    public static final String GET_TABLES = 
        "SELECT TABLE_NAME, TABLE_TYPE, ENGINE, TABLE_ROWS, " +
        "       DATA_LENGTH, INDEX_LENGTH, AUTO_INCREMENT, " +
        "       CREATE_TIME, UPDATE_TIME, TABLE_COMMENT " +
        "FROM information_schema.TABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";
    
    public static final String GET_COLUMNS = 
        "SELECT COLUMN_NAME, ORDINAL_POSITION, COLUMN_DEFAULT, IS_NULLABLE, " +
        "       DATA_TYPE, COLUMN_TYPE, CHARACTER_MAXIMUM_LENGTH, " +
        "       NUMERIC_PRECISION, NUMERIC_SCALE, EXTRA, COLUMN_COMMENT, " +
        "       GENERATION_EXPRESSION " +
        "FROM information_schema.COLUMNS " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "ORDER BY ORDINAL_POSITION";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT CONSTRAINT_NAME, COLUMN_NAME, ORDINAL_POSITION " +
        "FROM information_schema.KEY_COLUMN_USAGE " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "AND CONSTRAINT_NAME = 'PRIMARY' " +
        "ORDER BY ORDINAL_POSITION";
    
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
    
    public static final String GET_CHECK_CONSTRAINTS = 
        "SELECT CONSTRAINT_NAME, CHECK_CLAUSE " +
        "FROM information_schema.CHECK_CONSTRAINTS " +
        "WHERE CONSTRAINT_SCHEMA = ? " +
        "AND CONSTRAINT_NAME IN (" +
        "  SELECT CONSTRAINT_NAME FROM information_schema.TABLE_CONSTRAINTS " +
        "  WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND CONSTRAINT_TYPE = 'CHECK'" +
        ") " +
        "ORDER BY CONSTRAINT_NAME";
    
    public static final String GET_INDEXES = 
        "SELECT INDEX_NAME, NON_UNIQUE, SEQ_IN_INDEX, COLUMN_NAME, " +
        "       COLLATION, CARDINALITY, INDEX_TYPE, COMMENT " +
        "FROM information_schema.STATISTICS " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "ORDER BY INDEX_NAME, SEQ_IN_INDEX";
    
    public static final String GET_VIEWS = 
        "SELECT TABLE_NAME, VIEW_DEFINITION, CHECK_OPTION, " +
        "       IS_UPDATABLE, DEFINER, SECURITY_TYPE " +
        "FROM information_schema.VIEWS " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";
    
    public static final String GET_PROCEDURES = 
        "SELECT ROUTINE_NAME, ROUTINE_TYPE, DTD_IDENTIFIER AS RETURN_TYPE, " +
        "       ROUTINE_DEFINITION, DEFINER, CREATED, LAST_ALTERED, " +
        "       ROUTINE_COMMENT, SQL_DATA_ACCESS, IS_DETERMINISTIC " +
        "FROM information_schema.ROUTINES " +
        "WHERE ROUTINE_SCHEMA = ? " +
        "ORDER BY ROUTINE_NAME";
    
    public static final String GET_TRIGGERS = 
        "SELECT TRIGGER_NAME, EVENT_MANIPULATION, EVENT_OBJECT_TABLE, " +
        "       ACTION_TIMING, ACTION_STATEMENT, DEFINER, CREATED " +
        "FROM information_schema.TRIGGERS " +
        "WHERE TRIGGER_SCHEMA = ? AND EVENT_OBJECT_TABLE = ? " +
        "ORDER BY TRIGGER_NAME";
    
    public static final String GET_EVENTS = 
        "SELECT EVENT_NAME, DEFINER, TIME_ZONE, EVENT_TYPE, " +
        "       EXECUTE_AT, INTERVAL_VALUE, INTERVAL_FIELD, " +
        "       STARTS, ENDS, STATUS, EVENT_DEFINITION, EVENT_COMMENT " +
        "FROM information_schema.EVENTS " +
        "WHERE EVENT_SCHEMA = ? " +
        "ORDER BY EVENT_NAME";
    
    public static final String GET_TABLE_DDL = 
        "SHOW CREATE TABLE %s.%s";
    
    public static final String GET_VIEW_DDL = 
        "SHOW CREATE VIEW %s.%s";
    
    public static final String GET_PROCEDURE_DDL = 
        "SHOW CREATE PROCEDURE %s.%s";
    
    public static final String GET_FUNCTION_DDL = 
        "SHOW CREATE FUNCTION %s.%s";
    
    public static final String GET_VERSION = 
        "SELECT VERSION()";
    
    public static final String GET_SYSTEM_VERSIONED_TABLES = 
        "SELECT TABLE_NAME " +
        "FROM information_schema.TABLES " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'SYSTEM VERSIONED'";
    
    public static final String GET_SEQUENCES = 
        "SELECT SEQUENCE_NAME, START_VALUE, MINIMUM_VALUE, MAXIMUM_VALUE, " +
        "       INCREMENT, CYCLE_OPTION, CACHE_SIZE " +
        "FROM information_schema.SEQUENCES " +
        "WHERE SEQUENCE_SCHEMA = ? " +
        "ORDER BY SEQUENCE_NAME";
}
