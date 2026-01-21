package org.dbear.plugin.kylin;

public class KylinQueries {
    public static final String LIST_SCHEMAS = "SELECT TABLE_SCHEM AS schema_name, NULL AS comment FROM SYSTEM.SCHEMAS ORDER BY TABLE_SCHEM";
    public static final String LIST_TABLES = "SELECT TABLE_NAME AS table_name, REMARKS AS comment, NULL AS owner, NULL AS size FROM SYSTEM.TABLES WHERE TABLE_SCHEM = ? ORDER BY TABLE_NAME";
    public static final String LIST_VIEWS = "SELECT '' AS view_name, '' AS comment, '' AS owner, '' AS definition WHERE 1=0";
    public static final String LIST_COLUMNS = "SELECT COLUMN_NAME AS column_name, TYPE_NAME AS data_type, CASE WHEN NULLABLE = 1 THEN 'YES' ELSE 'NO' END AS is_nullable, COLUMN_DEF AS default_value, REMARKS AS comment, ORDINAL_POSITION AS ordinal_position FROM SYSTEM.COLUMNS WHERE TABLE_SCHEM = ? AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION";
    public static final String LIST_INDEXES = "SELECT '' AS index_name, 0 AS is_unique, 0 AS is_primary, '' AS definition, '' AS comment WHERE 1=0";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT '' AS procedure_name, '' AS return_type, '' AS arguments, '' AS comment, '' AS procedure_type WHERE 1=0";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
