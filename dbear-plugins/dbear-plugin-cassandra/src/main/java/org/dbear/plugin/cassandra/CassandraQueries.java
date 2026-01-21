package org.dbear.plugin.cassandra;

public class CassandraQueries {
    public static final String LIST_SCHEMAS = "SELECT keyspace_name AS schema_name, NULL AS comment FROM system_schema.keyspaces ORDER BY keyspace_name";
    public static final String LIST_TABLES = "SELECT table_name AS table_name, comment AS comment, NULL AS owner, NULL AS size FROM system_schema.tables WHERE keyspace_name = ? ORDER BY table_name";
    public static final String LIST_VIEWS = "SELECT view_name AS view_name, comment AS comment, NULL AS owner, NULL AS definition FROM system_schema.views WHERE keyspace_name = ? ORDER BY view_name";
    public static final String LIST_COLUMNS = "SELECT column_name AS column_name, type AS data_type, 'YES' AS is_nullable, NULL AS default_value, NULL AS comment, position AS ordinal_position FROM system_schema.columns WHERE keyspace_name = ? AND table_name = ? ORDER BY position";
    public static final String LIST_INDEXES = "SELECT index_name AS index_name, 0 AS is_unique, 0 AS is_primary, options AS definition, NULL AS comment FROM system_schema.indexes WHERE keyspace_name = ? AND table_name = ? ORDER BY index_name";
    public static final String GET_PRIMARY_KEY = "SELECT column_name AS column_name, 'PRIMARY' AS constraint_name FROM system_schema.columns WHERE keyspace_name = ? AND table_name = ? AND kind = 'partition_key' ORDER BY position";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT function_name AS procedure_name, return_type AS return_type, argument_types AS arguments, NULL AS comment, 'FUNCTION' AS procedure_type FROM system_schema.functions WHERE keyspace_name = ? ORDER BY function_name";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
