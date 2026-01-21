package org.dbear.plugin.couchbase;

public class CouchbaseQueries {
    public static final String LIST_SCHEMAS = "SELECT name AS schema_name, NULL AS comment FROM system:keyspaces ORDER BY name";
    public static final String LIST_TABLES = "SELECT name AS table_name, NULL AS comment, NULL AS owner, NULL AS size FROM system:keyspaces WHERE namespace_id = ? ORDER BY name";
    public static final String LIST_VIEWS = "SELECT name AS view_name, NULL AS comment, NULL AS owner, NULL AS definition FROM system:indexes WHERE keyspace_id = ? AND is_primary = false ORDER BY name";
    public static final String LIST_COLUMNS = "SELECT DISTINCT META().id AS column_name, TYPENAME(v) AS data_type, 'YES' AS is_nullable, NULL AS default_value, NULL AS comment, 0 AS ordinal_position FROM ? AS d UNNEST OBJECT_PAIRS(d) AS v LIMIT 100";
    public static final String LIST_INDEXES = "SELECT name AS index_name, CASE WHEN is_primary THEN 0 ELSE 1 END AS is_unique, CASE WHEN is_primary THEN 1 ELSE 0 END AS is_primary, index_key AS definition, NULL AS comment FROM system:indexes WHERE keyspace_id = ? ORDER BY name";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT name AS procedure_name, NULL AS return_type, NULL AS arguments, NULL AS comment, 'FUNCTION' AS procedure_type FROM system:functions ORDER BY name";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
