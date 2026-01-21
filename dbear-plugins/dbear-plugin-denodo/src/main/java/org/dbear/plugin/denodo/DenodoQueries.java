package org.dbear.plugin.denodo;

public class DenodoQueries {

    public static final String LIST_SCHEMAS = 
        "SELECT database_name AS schema_name, " +
        "       NULL AS comment " +
        "FROM CATALOG_VDP_METADATA_VIEWS() " +
        "WHERE input_database_name IS NULL " +
        "GROUP BY database_name " +
        "ORDER BY database_name";

    public static final String LIST_TABLES = 
        "SELECT view_name AS table_name, " +
        "       description AS comment, " +
        "       NULL AS owner, " +
        "       NULL AS size " +
        "FROM CATALOG_VDP_METADATA_VIEWS() " +
        "WHERE database_name = ? " +
        "  AND view_type IN ('BASE VIEW', 'DERIVED VIEW') " +
        "ORDER BY view_name";

    public static final String LIST_VIEWS = 
        "SELECT view_name, " +
        "       description AS comment, " +
        "       NULL AS owner, " +
        "       NULL AS definition " +
        "FROM CATALOG_VDP_METADATA_VIEWS() " +
        "WHERE database_name = ? " +
        "  AND view_type = 'INTERFACE VIEW' " +
        "ORDER BY view_name";

    public static final String LIST_COLUMNS = 
        "SELECT column_name, " +
        "       column_vdp_type AS data_type, " +
        "       CASE WHEN column_is_nullable = 'true' THEN 'YES' ELSE 'NO' END AS is_nullable, " +
        "       NULL AS default_value, " +
        "       column_description AS comment, " +
        "       column_position AS ordinal_position " +
        "FROM CATALOG_VDP_METADATA_VIEWS() " +
        "WHERE database_name = ? " +
        "  AND view_name = ? " +
        "ORDER BY column_position";

    public static final String LIST_INDEXES = 
        "SELECT '' AS index_name, " +
        "       0 AS is_unique, " +
        "       0 AS is_primary, " +
        "       NULL AS definition, " +
        "       NULL AS comment " +
        "WHERE 1 = 0";

    public static final String GET_PRIMARY_KEY = 
        "SELECT column_name, " +
        "       'PK_' || view_name AS constraint_name " +
        "FROM CATALOG_VDP_METADATA_VIEWS() " +
        "WHERE database_name = ? " +
        "  AND view_name = ? " +
        "  AND column_is_primary_key = 'true' " +
        "ORDER BY column_position";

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
        "SELECT procedure_name, " +
        "       NULL AS return_type, " +
        "       NULL AS arguments, " +
        "       description AS comment, " +
        "       'PROCEDURE' AS procedure_type " +
        "FROM CATALOG_VDP_METADATA_STORED_PROCEDURES() " +
        "WHERE database_name = ? " +
        "ORDER BY procedure_name";

    public static final String LIST_SEQUENCES = 
        "SELECT '' AS sequence_name, " +
        "       '' AS comment " +
        "WHERE 1 = 0";

    public static final String GET_TABLE_DDL = 
        "SELECT 'DESC VQL VIEW ' || ? || '.' || ? AS ddl";

    public static final String LIST_DATA_SOURCES = 
        "SELECT datasource_name, " +
        "       datasource_type, " +
        "       datasource_database_type, " +
        "       description " +
        "FROM CATALOG_VDP_METADATA_DATA_SOURCES() " +
        "WHERE database_name = ? " +
        "ORDER BY datasource_name";

    public static final String LIST_WRAPPERS = 
        "SELECT wrapper_name, " +
        "       wrapper_type, " +
        "       datasource_name " +
        "FROM CATALOG_VDP_METADATA_WRAPPERS() " +
        "WHERE database_name = ? " +
        "ORDER BY wrapper_name";
}
