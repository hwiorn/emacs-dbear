package org.dbear.plugin.mysql;

/**
 * MySQL/MariaDB metadata queries using information_schema.
 * These queries work on both MySQL 8.x and MariaDB 10.x/11.x.
 */
public final class MySQLQueries {
    private MySQLQueries() {}
    
    /**
     * Get all databases (catalogs).
     * Excludes system databases by default.
     */
    public static final String GET_DATABASES = """
        SELECT SCHEMA_NAME, DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME
        FROM INFORMATION_SCHEMA.SCHEMATA
        WHERE SCHEMA_NAME NOT IN ('information_schema', 'performance_schema', 'mysql', 'sys')
        ORDER BY SCHEMA_NAME
        """;
    
    /**
     * Get all databases including system databases.
     */
    public static final String GET_ALL_DATABASES = """
        SELECT SCHEMA_NAME, DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME
        FROM INFORMATION_SCHEMA.SCHEMATA
        ORDER BY SCHEMA_NAME
        """;
    
    /**
     * Get tables in a schema.
     * Includes tables, views, and system views.
     */
    public static final String GET_TABLES = """
        SELECT TABLE_NAME, TABLE_TYPE, ENGINE, TABLE_ROWS, DATA_LENGTH, INDEX_LENGTH,
               AUTO_INCREMENT, TABLE_COLLATION, TABLE_COMMENT, CREATE_TIME, UPDATE_TIME
        FROM INFORMATION_SCHEMA.TABLES
        WHERE TABLE_SCHEMA = ?
        ORDER BY TABLE_NAME
        """;
    
    /**
     * Get columns for a table.
     */
    public static final String GET_COLUMNS = """
        SELECT COLUMN_NAME, ORDINAL_POSITION, COLUMN_DEFAULT, IS_NULLABLE,
               DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE,
               DATETIME_PRECISION, CHARACTER_SET_NAME, COLLATION_NAME,
               COLUMN_TYPE, COLUMN_KEY, EXTRA, PRIVILEGES, COLUMN_COMMENT, GENERATION_EXPRESSION
        FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
        ORDER BY ORDINAL_POSITION
        """;
    
    /**
     * Get indexes for a table.
     */
    public static final String GET_INDEXES = """
        SELECT INDEX_NAME, NON_UNIQUE, SEQ_IN_INDEX, COLUMN_NAME,
               COLLATION, CARDINALITY, SUB_PART, PACKED, NULLABLE,
               INDEX_TYPE, COMMENT, INDEX_COMMENT, IS_VISIBLE, EXPRESSION
        FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
        ORDER BY INDEX_NAME, SEQ_IN_INDEX
        """;
    
    /**
     * Get constraints for a table.
     */
    public static final String GET_CONSTRAINTS = """
        SELECT tc.CONSTRAINT_NAME, tc.CONSTRAINT_TYPE,
               kcu.COLUMN_NAME, kcu.ORDINAL_POSITION,
               kcu.REFERENCED_TABLE_SCHEMA, kcu.REFERENCED_TABLE_NAME, kcu.REFERENCED_COLUMN_NAME,
               rc.UPDATE_RULE, rc.DELETE_RULE
        FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
        LEFT JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu
            ON tc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA
            AND tc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME
            AND tc.TABLE_NAME = kcu.TABLE_NAME
        LEFT JOIN INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS rc
            ON tc.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA
            AND tc.CONSTRAINT_NAME = rc.CONSTRAINT_NAME
        WHERE tc.TABLE_SCHEMA = ? AND tc.TABLE_NAME = ?
        ORDER BY tc.CONSTRAINT_NAME, kcu.ORDINAL_POSITION
        """;
    
    /**
     * Get check constraints (MySQL 8.0.16+).
     */
    public static final String GET_CHECK_CONSTRAINTS = """
        SELECT cc.CONSTRAINT_NAME, cc.CHECK_CLAUSE
        FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc
        JOIN INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc
            ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
            AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
        WHERE tc.TABLE_SCHEMA = ? AND tc.TABLE_NAME = ?
        """;
    
    /**
     * Get stored procedures and functions.
     */
    public static final String GET_PROCEDURES = """
        SELECT ROUTINE_NAME, ROUTINE_TYPE, DATA_TYPE, DTD_IDENTIFIER,
               ROUTINE_DEFINITION, IS_DETERMINISTIC, SQL_DATA_ACCESS,
               SECURITY_TYPE, DEFINER, ROUTINE_COMMENT, CREATED, LAST_ALTERED
        FROM INFORMATION_SCHEMA.ROUTINES
        WHERE ROUTINE_SCHEMA = ?
        ORDER BY ROUTINE_TYPE, ROUTINE_NAME
        """;
    
    /**
     * Get procedure/function parameters.
     */
    public static final String GET_PROCEDURE_PARAMETERS = """
        SELECT PARAMETER_NAME, ORDINAL_POSITION, PARAMETER_MODE,
               DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, NUMERIC_PRECISION, NUMERIC_SCALE,
               DTD_IDENTIFIER
        FROM INFORMATION_SCHEMA.PARAMETERS
        WHERE SPECIFIC_SCHEMA = ? AND SPECIFIC_NAME = ?
        ORDER BY ORDINAL_POSITION
        """;
    
    /**
     * Get triggers for a table.
     */
    public static final String GET_TRIGGERS = """
        SELECT TRIGGER_NAME, EVENT_MANIPULATION, EVENT_OBJECT_TABLE,
               ACTION_ORDER, ACTION_CONDITION, ACTION_STATEMENT,
               ACTION_TIMING, DEFINER, CREATED
        FROM INFORMATION_SCHEMA.TRIGGERS
        WHERE TRIGGER_SCHEMA = ? AND EVENT_OBJECT_TABLE = ?
        ORDER BY ACTION_TIMING, EVENT_MANIPULATION, ACTION_ORDER
        """;
    
    /**
     * Get all triggers in a schema.
     */
    public static final String GET_SCHEMA_TRIGGERS = """
        SELECT TRIGGER_NAME, EVENT_MANIPULATION, EVENT_OBJECT_TABLE,
               ACTION_ORDER, ACTION_CONDITION, ACTION_STATEMENT,
               ACTION_TIMING, DEFINER, CREATED
        FROM INFORMATION_SCHEMA.TRIGGERS
        WHERE TRIGGER_SCHEMA = ?
        ORDER BY EVENT_OBJECT_TABLE, ACTION_TIMING, EVENT_MANIPULATION
        """;
    
    /**
     * Get views in a schema.
     */
    public static final String GET_VIEWS = """
        SELECT TABLE_NAME, VIEW_DEFINITION, CHECK_OPTION, IS_UPDATABLE,
               DEFINER, SECURITY_TYPE, CHARACTER_SET_CLIENT, COLLATION_CONNECTION
        FROM INFORMATION_SCHEMA.VIEWS
        WHERE TABLE_SCHEMA = ?
        ORDER BY TABLE_NAME
        """;
    
    /**
     * Get events (scheduled tasks).
     */
    public static final String GET_EVENTS = """
        SELECT EVENT_NAME, DEFINER, TIME_ZONE, EVENT_TYPE,
               EXECUTE_AT, INTERVAL_VALUE, INTERVAL_FIELD,
               STARTS, ENDS, STATUS, ON_COMPLETION,
               EVENT_DEFINITION, EVENT_COMMENT, CREATED, LAST_ALTERED
        FROM INFORMATION_SCHEMA.EVENTS
        WHERE EVENT_SCHEMA = ?
        ORDER BY EVENT_NAME
        """;
    
    /**
     * Get table statistics.
     */
    public static final String GET_TABLE_STATISTICS = """
        SELECT TABLE_ROWS, AVG_ROW_LENGTH, DATA_LENGTH, MAX_DATA_LENGTH,
               INDEX_LENGTH, DATA_FREE, AUTO_INCREMENT,
               CREATE_TIME, UPDATE_TIME, CHECK_TIME
        FROM INFORMATION_SCHEMA.TABLES
        WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
        """;
    
    /**
     * Get table DDL using SHOW CREATE TABLE.
     * Note: This is executed separately as it returns a different result format.
     */
    public static final String GET_TABLE_DDL = "SHOW CREATE TABLE `%s`.`%s`";
    
    /**
     * Get view DDL using SHOW CREATE VIEW.
     */
    public static final String GET_VIEW_DDL = "SHOW CREATE VIEW `%s`.`%s`";
    
    /**
     * Get procedure DDL using SHOW CREATE PROCEDURE.
     */
    public static final String GET_PROCEDURE_DDL = "SHOW CREATE PROCEDURE `%s`.`%s`";
    
    /**
     * Get function DDL using SHOW CREATE FUNCTION.
     */
    public static final String GET_FUNCTION_DDL = "SHOW CREATE FUNCTION `%s`.`%s`";
    
    /**
     * Get trigger DDL using SHOW CREATE TRIGGER.
     */
    public static final String GET_TRIGGER_DDL = "SHOW CREATE TRIGGER `%s`.`%s`";
    
    /**
     * Get user-defined functions (UDFs).
     */
    public static final String GET_UDFS = """
        SELECT name, ret, dl FROM mysql.func ORDER BY name
        """;
    
    /**
     * Get character sets.
     */
    public static final String GET_CHARSETS = """
        SELECT CHARACTER_SET_NAME, DEFAULT_COLLATE_NAME, DESCRIPTION, MAXLEN
        FROM INFORMATION_SCHEMA.CHARACTER_SETS
        ORDER BY CHARACTER_SET_NAME
        """;
    
    /**
     * Get collations.
     */
    public static final String GET_COLLATIONS = """
        SELECT COLLATION_NAME, CHARACTER_SET_NAME, ID, IS_DEFAULT, IS_COMPILED, SORTLEN
        FROM INFORMATION_SCHEMA.COLLATIONS
        ORDER BY CHARACTER_SET_NAME, COLLATION_NAME
        """;
    
    /**
     * Get server version.
     */
    public static final String GET_VERSION = "SELECT VERSION()";
    
    /**
     * Get server variables.
     */
    public static final String GET_VARIABLES = "SHOW VARIABLES";
    
    /**
     * Get global status.
     */
    public static final String GET_STATUS = "SHOW GLOBAL STATUS";
    
    /**
     * Get process list.
     */
    public static final String GET_PROCESSLIST = """
        SELECT ID, USER, HOST, DB, COMMAND, TIME, STATE, INFO
        FROM INFORMATION_SCHEMA.PROCESSLIST
        ORDER BY ID
        """;
    
    /**
     * Get partitions for a table.
     */
    public static final String GET_PARTITIONS = """
        SELECT PARTITION_NAME, SUBPARTITION_NAME, PARTITION_ORDINAL_POSITION,
               SUBPARTITION_ORDINAL_POSITION, PARTITION_METHOD, SUBPARTITION_METHOD,
               PARTITION_EXPRESSION, SUBPARTITION_EXPRESSION, PARTITION_DESCRIPTION,
               TABLE_ROWS, AVG_ROW_LENGTH, DATA_LENGTH, INDEX_LENGTH, PARTITION_COMMENT
        FROM INFORMATION_SCHEMA.PARTITIONS
        WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
          AND PARTITION_NAME IS NOT NULL
        ORDER BY PARTITION_ORDINAL_POSITION, SUBPARTITION_ORDINAL_POSITION
        """;
}
