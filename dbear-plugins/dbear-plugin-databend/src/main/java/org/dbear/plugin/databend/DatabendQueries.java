package org.dbear.plugin.databend;

/**
 * SQL queries for Databend metadata.
 * Databend uses INFORMATION_SCHEMA for metadata queries.
 */
public class DatabendQueries {

    // List all databases (schemas)
    public static final String LIST_SCHEMAS = 
        "SELECT SCHEMA_NAME AS schema_name, " +
        "       NULL AS comment " +
        "FROM INFORMATION_SCHEMA.SCHEMATA " +
        "WHERE SCHEMA_NAME NOT IN ('INFORMATION_SCHEMA', 'system') " +
        "ORDER BY SCHEMA_NAME";

    // List tables in a database
    public static final String LIST_TABLES = 
        "SELECT TABLE_NAME AS table_name, " +
        "       TABLE_COMMENT AS comment, " +
        "       NULL AS owner, " +
        "       NULL AS size " +
        "FROM INFORMATION_SCHEMA.TABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_TYPE = 'BASE TABLE' " +
        "ORDER BY TABLE_NAME";

    // List views in a database
    public static final String LIST_VIEWS = 
        "SELECT TABLE_NAME AS view_name, " +
        "       TABLE_COMMENT AS comment, " +
        "       NULL AS owner, " +
        "       VIEW_DEFINITION AS definition " +
        "FROM INFORMATION_SCHEMA.VIEWS " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";

    // List columns for a table
    public static final String LIST_COLUMNS = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       DATA_TYPE AS data_type, " +
        "       IS_NULLABLE AS is_nullable, " +
        "       COLUMN_DEFAULT AS default_value, " +
        "       COLUMN_COMMENT AS comment, " +
        "       ORDINAL_POSITION AS ordinal_position " +
        "FROM INFORMATION_SCHEMA.COLUMNS " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "ORDER BY ORDINAL_POSITION";

    // List indexes for a table (Databend has limited index support)
    public static final String LIST_INDEXES = 
        "SELECT INDEX_NAME AS index_name, " +
        "       NON_UNIQUE = 0 AS is_unique, " +
        "       INDEX_NAME = 'PRIMARY' AS is_primary, " +
        "       NULL AS definition, " +
        "       NULL AS comment " +
        "FROM INFORMATION_SCHEMA.STATISTICS " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "GROUP BY INDEX_NAME, NON_UNIQUE " +
        "ORDER BY INDEX_NAME";

    // List primary key for a table
    public static final String GET_PRIMARY_KEY = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       CONSTRAINT_NAME AS constraint_name " +
        "FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "  AND CONSTRAINT_NAME = 'PRIMARY' " +
        "ORDER BY ORDINAL_POSITION";

    // List foreign keys for a table
    public static final String LIST_FOREIGN_KEYS = 
        "SELECT kcu.CONSTRAINT_NAME AS constraint_name, " +
        "       kcu.COLUMN_NAME AS column_name, " +
        "       kcu.REFERENCED_TABLE_SCHEMA AS foreign_schema, " +
        "       kcu.REFERENCED_TABLE_NAME AS foreign_table, " +
        "       kcu.REFERENCED_COLUMN_NAME AS foreign_column, " +
        "       rc.UPDATE_RULE AS on_update, " +
        "       rc.DELETE_RULE AS on_delete " +
        "FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu " +
        "JOIN INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS rc " +
        "  ON kcu.CONSTRAINT_NAME = rc.CONSTRAINT_NAME " +
        "  AND kcu.TABLE_SCHEMA = rc.CONSTRAINT_SCHEMA " +
        "WHERE kcu.TABLE_SCHEMA = ? " +
        "  AND kcu.TABLE_NAME = ? " +
        "  AND kcu.REFERENCED_TABLE_NAME IS NOT NULL " +
        "ORDER BY kcu.CONSTRAINT_NAME, kcu.ORDINAL_POSITION";

    // List procedures/functions in a database
    public static final String LIST_PROCEDURES = 
        "SELECT ROUTINE_NAME AS procedure_name, " +
        "       DATA_TYPE AS return_type, " +
        "       NULL AS arguments, " +
        "       ROUTINE_COMMENT AS comment, " +
        "       ROUTINE_TYPE AS procedure_type " +
        "FROM INFORMATION_SCHEMA.ROUTINES " +
        "WHERE ROUTINE_SCHEMA = ? " +
        "ORDER BY ROUTINE_NAME";

    // List sequences in a database (Databend may not support sequences)
    public static final String LIST_SEQUENCES = 
        "SELECT '' AS sequence_name, " +
        "       '' AS comment " +
        "WHERE 1 = 0";

    // Get table DDL
    public static final String GET_TABLE_DDL = 
        "SELECT CONCAT('CREATE TABLE ', TABLE_SCHEMA, '.', TABLE_NAME, ' (', " +
        "       GROUP_CONCAT(CONCAT(COLUMN_NAME, ' ', DATA_TYPE, " +
        "                           CASE WHEN IS_NULLABLE = 'NO' THEN ' NOT NULL' ELSE '' END, " +
        "                           CASE WHEN COLUMN_DEFAULT IS NOT NULL THEN CONCAT(' DEFAULT ', COLUMN_DEFAULT) ELSE '' END) " +
        "                    ORDER BY ORDINAL_POSITION SEPARATOR ', '), " +
        "       ')') AS ddl " +
        "FROM INFORMATION_SCHEMA.COLUMNS " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "GROUP BY TABLE_SCHEMA, TABLE_NAME";
}
