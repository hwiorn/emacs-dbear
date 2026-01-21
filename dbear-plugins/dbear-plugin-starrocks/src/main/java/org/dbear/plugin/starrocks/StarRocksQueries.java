package org.dbear.plugin.starrocks;

public class StarRocksQueries {
    public static final String LIST_SCHEMAS = "SELECT SCHEMA_NAME AS schema_name, NULL AS comment FROM INFORMATION_SCHEMA.SCHEMATA WHERE SCHEMA_NAME NOT IN ('information_schema', '_statistics_') ORDER BY SCHEMA_NAME";
    public static final String LIST_TABLES = "SELECT TABLE_NAME AS table_name, TABLE_COMMENT AS comment, NULL AS owner, DATA_LENGTH AS size FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE' ORDER BY TABLE_NAME";
    public static final String LIST_VIEWS = "SELECT TABLE_NAME AS view_name, NULL AS comment, NULL AS owner, VIEW_DEFINITION AS definition FROM INFORMATION_SCHEMA.VIEWS WHERE TABLE_SCHEMA = ? ORDER BY TABLE_NAME";
    public static final String LIST_COLUMNS = "SELECT COLUMN_NAME AS column_name, COLUMN_TYPE AS data_type, IS_NULLABLE AS is_nullable, COLUMN_DEFAULT AS default_value, COLUMN_COMMENT AS comment, ORDINAL_POSITION AS ordinal_position FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? ORDER BY ORDINAL_POSITION";
    public static final String LIST_INDEXES = "SELECT INDEX_NAME AS index_name, CASE WHEN NON_UNIQUE = 0 THEN 1 ELSE 0 END AS is_unique, CASE WHEN INDEX_NAME = 'PRIMARY' THEN 1 ELSE 0 END AS is_primary, INDEX_TYPE AS definition, INDEX_COMMENT AS comment FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? GROUP BY INDEX_NAME, NON_UNIQUE, INDEX_TYPE, INDEX_COMMENT ORDER BY INDEX_NAME";
    public static final String GET_PRIMARY_KEY = "SELECT COLUMN_NAME AS column_name, CONSTRAINT_NAME AS constraint_name FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND CONSTRAINT_NAME = 'PRIMARY' ORDER BY ORDINAL_POSITION";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT '' AS procedure_name, '' AS return_type, '' AS arguments, '' AS comment, '' AS procedure_type WHERE 1=0";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SHOW CREATE TABLE ?.?";
}
