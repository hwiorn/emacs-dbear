package org.dbear.plugin.hsqldb;

public class HsqldbQueries {

    public static final String LIST_SCHEMAS = 
        "SELECT SCHEMA_NAME AS schema_name, " +
        "       NULL AS comment " +
        "FROM INFORMATION_SCHEMA.SCHEMATA " +
        "WHERE SCHEMA_NAME NOT IN ('INFORMATION_SCHEMA', 'SYSTEM_LOBS') " +
        "ORDER BY SCHEMA_NAME";

    public static final String LIST_TABLES = 
        "SELECT TABLE_NAME AS table_name, " +
        "       NULL AS comment, " +
        "       NULL AS owner, " +
        "       NULL AS size " +
        "FROM INFORMATION_SCHEMA.TABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_TYPE = 'BASE TABLE' " +
        "ORDER BY TABLE_NAME";

    public static final String LIST_VIEWS = 
        "SELECT TABLE_NAME AS view_name, " +
        "       NULL AS comment, " +
        "       NULL AS owner, " +
        "       VIEW_DEFINITION AS definition " +
        "FROM INFORMATION_SCHEMA.VIEWS " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";

    public static final String LIST_COLUMNS = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       DATA_TYPE AS data_type, " +
        "       CASE WHEN IS_NULLABLE = 'YES' THEN 'YES' ELSE 'NO' END AS is_nullable, " +
        "       COLUMN_DEFAULT AS default_value, " +
        "       NULL AS comment, " +
        "       ORDINAL_POSITION AS ordinal_position " +
        "FROM INFORMATION_SCHEMA.COLUMNS " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "ORDER BY ORDINAL_POSITION";

    public static final String LIST_INDEXES = 
        "SELECT INDEX_NAME AS index_name, " +
        "       CASE WHEN NON_UNIQUE = FALSE THEN 1 ELSE 0 END AS is_unique, " +
        "       0 AS is_primary, " +
        "       NULL AS definition, " +
        "       NULL AS comment " +
        "FROM INFORMATION_SCHEMA.SYSTEM_INDEXINFO " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND TABLE_NAME = ? " +
        "GROUP BY INDEX_NAME, NON_UNIQUE " +
        "ORDER BY INDEX_NAME";

    public static final String GET_PRIMARY_KEY = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       CONSTRAINT_NAME AS constraint_name " +
        "FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "  AND CONSTRAINT_NAME LIKE 'SYS_PK_%' " +
        "ORDER BY ORDINAL_POSITION";

    public static final String LIST_FOREIGN_KEYS = 
        "SELECT rc.CONSTRAINT_NAME AS constraint_name, " +
        "       kcu.COLUMN_NAME AS column_name, " +
        "       ccu.TABLE_SCHEMA AS foreign_schema, " +
        "       ccu.TABLE_NAME AS foreign_table, " +
        "       ccu.COLUMN_NAME AS foreign_column, " +
        "       rc.UPDATE_RULE AS on_update, " +
        "       rc.DELETE_RULE AS on_delete " +
        "FROM INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS rc " +
        "JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE kcu " +
        "  ON rc.CONSTRAINT_SCHEMA = kcu.CONSTRAINT_SCHEMA " +
        "  AND rc.CONSTRAINT_NAME = kcu.CONSTRAINT_NAME " +
        "JOIN INFORMATION_SCHEMA.CONSTRAINT_COLUMN_USAGE ccu " +
        "  ON rc.UNIQUE_CONSTRAINT_SCHEMA = ccu.CONSTRAINT_SCHEMA " +
        "  AND rc.UNIQUE_CONSTRAINT_NAME = ccu.CONSTRAINT_NAME " +
        "WHERE kcu.TABLE_SCHEMA = ? " +
        "  AND kcu.TABLE_NAME = ? " +
        "ORDER BY rc.CONSTRAINT_NAME, kcu.ORDINAL_POSITION";

    public static final String LIST_PROCEDURES = 
        "SELECT ROUTINE_NAME AS procedure_name, " +
        "       DATA_TYPE AS return_type, " +
        "       NULL AS arguments, " +
        "       NULL AS comment, " +
        "       ROUTINE_TYPE AS procedure_type " +
        "FROM INFORMATION_SCHEMA.ROUTINES " +
        "WHERE ROUTINE_SCHEMA = ? " +
        "ORDER BY ROUTINE_NAME";

    public static final String LIST_SEQUENCES = 
        "SELECT SEQUENCE_NAME AS sequence_name, " +
        "       NULL AS comment " +
        "FROM INFORMATION_SCHEMA.SEQUENCES " +
        "WHERE SEQUENCE_SCHEMA = ? " +
        "ORDER BY SEQUENCE_NAME";

    public static final String GET_TABLE_DDL = 
        "SELECT 'CREATE TABLE ' || TABLE_SCHEMA || '.' || TABLE_NAME AS ddl " +
        "FROM INFORMATION_SCHEMA.TABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ?";
}
