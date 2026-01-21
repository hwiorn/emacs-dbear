package org.dbear.plugin.firebolt;

public class FireboltQueries {
    public static final String LIST_SCHEMAS = "SELECT schema_name AS schema_name, NULL AS comment FROM information_schema.schemata ORDER BY schema_name";
    public static final String LIST_TABLES = "SELECT table_name AS table_name, NULL AS comment, NULL AS owner, NULL AS size FROM information_schema.tables WHERE table_schema = ? AND table_type = 'BASE TABLE' ORDER BY table_name";
    public static final String LIST_VIEWS = "SELECT table_name AS view_name, NULL AS comment, NULL AS owner, view_definition AS definition FROM information_schema.views WHERE table_schema = ? ORDER BY table_name";
    public static final String LIST_COLUMNS = "SELECT column_name AS column_name, data_type AS data_type, is_nullable AS is_nullable, column_default AS default_value, NULL AS comment, ordinal_position AS ordinal_position FROM information_schema.columns WHERE table_schema = ? AND table_name = ? ORDER BY ordinal_position";
    public static final String LIST_INDEXES = "SELECT index_name AS index_name, 0 AS is_unique, 0 AS is_primary, index_type AS definition, NULL AS comment FROM information_schema.indexes WHERE table_schema = ? AND table_name = ? ORDER BY index_name";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT '' AS procedure_name, '' AS return_type, '' AS arguments, '' AS comment, '' AS procedure_type WHERE 1=0";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
