package org.dbear.plugin.elasticsearch;

public class ElasticsearchQueries {
    public static final String LIST_SCHEMAS = "SHOW CATALOGS";
    public static final String LIST_TABLES = "SHOW TABLES";
    public static final String LIST_VIEWS = "SELECT '' AS view_name, '' AS comment, '' AS owner, '' AS definition WHERE 1=0";
    public static final String LIST_COLUMNS = "DESCRIBE ?";
    public static final String LIST_INDEXES = "SELECT '' AS index_name, 0 AS is_unique, 0 AS is_primary, '' AS definition, '' AS comment WHERE 1=0";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SHOW FUNCTIONS";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
