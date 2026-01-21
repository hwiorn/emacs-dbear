package org.dbear.plugin.db2i;

public class DB2iQueries {

    public static final String LIST_SCHEMAS = 
        "SELECT SCHEMA_NAME AS schema_name, " +
        "       SCHEMA_TEXT AS comment " +
        "FROM QSYS2.SYSSCHEMAS " +
        "WHERE SCHEMA_NAME NOT LIKE 'Q%' " +
        "  AND SCHEMA_NAME NOT LIKE 'SYS%' " +
        "ORDER BY SCHEMA_NAME";

    public static final String LIST_TABLES = 
        "SELECT TABLE_NAME AS table_name, " +
        "       TABLE_TEXT AS comment, " +
        "       TABLE_OWNER AS owner, " +
        "       NULL AS size " +
        "FROM QSYS2.SYSTABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_TYPE = 'T' " +
        "ORDER BY TABLE_NAME";

    public static final String LIST_VIEWS = 
        "SELECT TABLE_NAME AS view_name, " +
        "       TABLE_TEXT AS comment, " +
        "       TABLE_OWNER AS owner, " +
        "       VIEW_DEFINITION AS definition " +
        "FROM QSYS2.SYSTABLES t " +
        "LEFT JOIN QSYS2.SYSVIEWS v ON t.TABLE_SCHEMA = v.TABLE_SCHEMA AND t.TABLE_NAME = v.TABLE_NAME " +
        "WHERE t.TABLE_SCHEMA = ? " +
        "  AND t.TABLE_TYPE = 'V' " +
        "ORDER BY t.TABLE_NAME";

    public static final String LIST_COLUMNS = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       DATA_TYPE AS data_type, " +
        "       CASE WHEN IS_NULLABLE = 'Y' THEN 'YES' ELSE 'NO' END AS is_nullable, " +
        "       COLUMN_DEFAULT AS default_value, " +
        "       COLUMN_TEXT AS comment, " +
        "       ORDINAL_POSITION AS ordinal_position " +
        "FROM QSYS2.SYSCOLUMNS " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "ORDER BY ORDINAL_POSITION";

    public static final String LIST_INDEXES = 
        "SELECT INDEX_NAME AS index_name, " +
        "       CASE WHEN IS_UNIQUE = 'U' THEN 1 ELSE 0 END AS is_unique, " +
        "       0 AS is_primary, " +
        "       NULL AS definition, " +
        "       INDEX_TEXT AS comment " +
        "FROM QSYS2.SYSINDEXES " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "ORDER BY INDEX_NAME";

    public static final String GET_PRIMARY_KEY = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       CONSTRAINT_NAME AS constraint_name " +
        "FROM QSYS2.SYSKEYCST " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ? " +
        "  AND CONSTRAINT_TYPE = 'PRIMARY KEY' " +
        "ORDER BY ORDINAL_POSITION";

    public static final String LIST_FOREIGN_KEYS = 
        "SELECT r.CONSTRAINT_NAME AS constraint_name, " +
        "       k.COLUMN_NAME AS column_name, " +
        "       r.UNIQUE_CONSTRAINT_SCHEMA AS foreign_schema, " +
        "       r.UNIQUE_CONSTRAINT_NAME AS foreign_table, " +
        "       NULL AS foreign_column, " +
        "       r.UPDATE_RULE AS on_update, " +
        "       r.DELETE_RULE AS on_delete " +
        "FROM QSYS2.SYSREFCST r " +
        "JOIN QSYS2.SYSKEYCST k ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA " +
        "  AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME " +
        "WHERE r.CONSTRAINT_SCHEMA = ? " +
        "  AND k.TABLE_NAME = ? " +
        "ORDER BY r.CONSTRAINT_NAME, k.ORDINAL_POSITION";

    public static final String LIST_PROCEDURES = 
        "SELECT ROUTINE_NAME AS procedure_name, " +
        "       DATA_TYPE AS return_type, " +
        "       NULL AS arguments, " +
        "       ROUTINE_TEXT AS comment, " +
        "       ROUTINE_TYPE AS procedure_type " +
        "FROM QSYS2.SYSROUTINES " +
        "WHERE ROUTINE_SCHEMA = ? " +
        "ORDER BY ROUTINE_NAME";

    public static final String LIST_SEQUENCES = 
        "SELECT SEQUENCE_NAME AS sequence_name, " +
        "       SEQUENCE_TEXT AS comment " +
        "FROM QSYS2.SYSSEQUENCES " +
        "WHERE SEQUENCE_SCHEMA = ? " +
        "ORDER BY SEQUENCE_NAME";

    public static final String GET_TABLE_DDL = 
        "SELECT 'CREATE TABLE ' || TABLE_SCHEMA || '.' || TABLE_NAME AS ddl " +
        "FROM QSYS2.SYSTABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "  AND TABLE_NAME = ?";
}
