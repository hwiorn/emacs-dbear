package org.dbear.plugin.aerospike;

public class AerospikeQueries {
    public static final String LIST_SCHEMAS = "SELECT namespace AS schema_name, NULL AS comment FROM namespaces ORDER BY namespace";
    public static final String LIST_TABLES = "SELECT set_name AS table_name, NULL AS comment, NULL AS owner, objects AS size FROM sets WHERE namespace = ? ORDER BY set_name";
    public static final String LIST_VIEWS = "SELECT '' AS view_name, '' AS comment, '' AS owner, '' AS definition WHERE 1=0";
    public static final String LIST_COLUMNS = "SELECT bin_name AS column_name, bin_type AS data_type, 'YES' AS is_nullable, NULL AS default_value, NULL AS comment, 0 AS ordinal_position FROM bins WHERE namespace = ? AND set_name = ? ORDER BY bin_name";
    public static final String LIST_INDEXES = "SELECT indexname AS index_name, 0 AS is_unique, 0 AS is_primary, bin AS definition, NULL AS comment FROM sindex WHERE ns = ? AND set = ? ORDER BY indexname";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT '' AS procedure_name, '' AS return_type, '' AS arguments, '' AS comment, '' AS procedure_type WHERE 1=0";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
