package org.dbear.plugin.phoenix;

public class PhoenixQueries {

    public static final String LIST_SCHEMAS = 
        "SELECT DISTINCT TABLE_SCHEM AS schema_name, " +
        "       NULL AS comment " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM IS NOT NULL " +
        "  AND TABLE_SCHEM NOT LIKE 'SYSTEM%' " +
        "ORDER BY TABLE_SCHEM";

    public static final String LIST_TABLES = 
        "SELECT DISTINCT TABLE_NAME AS table_name, " +
        "       NULL AS comment, " +
        "       NULL AS owner, " +
        "       NULL AS size " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND TABLE_TYPE = 'u' " +
        "  AND COLUMN_NAME IS NULL " +
        "ORDER BY TABLE_NAME";

    public static final String LIST_VIEWS = 
        "SELECT DISTINCT TABLE_NAME AS view_name, " +
        "       NULL AS comment, " +
        "       NULL AS owner, " +
        "       NULL AS definition " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND TABLE_TYPE = 'v' " +
        "  AND COLUMN_NAME IS NULL " +
        "ORDER BY TABLE_NAME";

    public static final String LIST_COLUMNS = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       DATA_TYPE AS data_type, " +
        "       CASE WHEN NULLABLE = 1 THEN 'YES' ELSE 'NO' END AS is_nullable, " +
        "       NULL AS default_value, " +
        "       NULL AS comment, " +
        "       ORDINAL_POSITION AS ordinal_position " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND TABLE_NAME = ? " +
        "  AND COLUMN_NAME IS NOT NULL " +
        "ORDER BY ORDINAL_POSITION";

    public static final String LIST_INDEXES = 
        "SELECT DISTINCT DATA_TABLE_NAME AS index_name, " +
        "       0 AS is_unique, " +
        "       0 AS is_primary, " +
        "       INDEX_TYPE AS definition, " +
        "       NULL AS comment " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND LINK_TYPE = 1 " +
        "  AND TABLE_NAME = ? " +
        "ORDER BY DATA_TABLE_NAME";

    public static final String GET_PRIMARY_KEY = 
        "SELECT COLUMN_NAME AS column_name, " +
        "       'PK_' || TABLE_NAME AS constraint_name " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND TABLE_NAME = ? " +
        "  AND KEY_SEQ IS NOT NULL " +
        "ORDER BY KEY_SEQ";

    public static final String LIST_FOREIGN_KEYS = 
        "SELECT '' AS constraint_name, " +
        "       '' AS column_name, " +
        "       '' AS foreign_schema, " +
        "       '' AS foreign_table, " +
        "       '' AS foreign_column, " +
        "       '' AS on_update, " +
        "       '' AS on_delete " +
        "WHERE 1 = 0";

    public static final String LIST_PROCEDURES = 
        "SELECT FUNCTION_NAME AS procedure_name, " +
        "       RETURN_TYPE AS return_type, " +
        "       NULL AS arguments, " +
        "       NULL AS comment, " +
        "       'FUNCTION' AS procedure_type " +
        "FROM SYSTEM.FUNCTION " +
        "WHERE TENANT_ID IS NULL " +
        "ORDER BY FUNCTION_NAME";

    public static final String LIST_SEQUENCES = 
        "SELECT SEQUENCE_NAME AS sequence_name, " +
        "       NULL AS comment " +
        "FROM SYSTEM.SEQUENCE " +
        "WHERE SEQUENCE_SCHEMA = ? " +
        "ORDER BY SEQUENCE_NAME";

    public static final String GET_TABLE_DDL = 
        "SELECT 'CREATE TABLE ' || TABLE_SCHEM || '.' || TABLE_NAME || ' (' || " +
        "       '-- Use Phoenix sqlline for full DDL' || ')' AS ddl " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND TABLE_NAME = ? " +
        "  AND COLUMN_NAME IS NULL " +
        "LIMIT 1";

    public static final String LIST_COLUMN_FAMILIES = 
        "SELECT DISTINCT COLUMN_FAMILY AS family_name " +
        "FROM SYSTEM.CATALOG " +
        "WHERE TABLE_SCHEM = ? " +
        "  AND TABLE_NAME = ? " +
        "  AND COLUMN_FAMILY IS NOT NULL " +
        "ORDER BY COLUMN_FAMILY";

    public static final String GET_TABLE_STATS = 
        "SELECT GUIDE_POSTS_WIDTH, " +
        "       GUIDE_POSTS_ROW_COUNT " +
        "FROM SYSTEM.STATS " +
        "WHERE PHYSICAL_NAME = ?";
}
