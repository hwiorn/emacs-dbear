package org.dbear.plugin.vertica;

public class VerticaQueries {
    public static final String LIST_SCHEMAS = "SELECT schema_name, NULL AS comment FROM v_catalog.schemata WHERE NOT is_system_schema ORDER BY schema_name";
    public static final String LIST_TABLES = "SELECT table_name, NULL AS comment, owner_name AS owner, NULL AS size FROM v_catalog.tables WHERE table_schema = ? ORDER BY table_name";
    public static final String LIST_VIEWS = "SELECT table_name AS view_name, NULL AS comment, owner_name AS owner, view_definition AS definition FROM v_catalog.views WHERE table_schema = ? ORDER BY table_name";
    public static final String LIST_COLUMNS = "SELECT column_name, data_type, CASE WHEN is_nullable THEN 'YES' ELSE 'NO' END AS is_nullable, column_default AS default_value, NULL AS comment, ordinal_position FROM v_catalog.columns WHERE table_schema = ? AND table_name = ? ORDER BY ordinal_position";
    public static final String LIST_INDEXES = "SELECT '' AS index_name, 0 AS is_unique, 0 AS is_primary, NULL AS definition, NULL AS comment WHERE 1=0";
    public static final String GET_PRIMARY_KEY = "SELECT column_name, constraint_name FROM v_catalog.primary_keys WHERE table_schema = ? AND table_name = ? ORDER BY ordinal_position";
    public static final String LIST_FOREIGN_KEYS = "SELECT constraint_name, column_name, reference_table_schema AS foreign_schema, reference_table_name AS foreign_table, reference_column_name AS foreign_column, 'NO ACTION' AS on_update, 'NO ACTION' AS on_delete FROM v_catalog.foreign_keys WHERE table_schema = ? AND table_name = ? ORDER BY constraint_name, ordinal_position";
    public static final String LIST_PROCEDURES = "SELECT function_name AS procedure_name, function_return_type AS return_type, function_argument_type AS arguments, NULL AS comment, 'FUNCTION' AS procedure_type FROM v_catalog.user_functions WHERE schema_name = ? ORDER BY function_name";
    public static final String LIST_SEQUENCES = "SELECT sequence_name, NULL AS comment FROM v_catalog.sequences WHERE sequence_schema = ? ORDER BY sequence_name";
    public static final String GET_TABLE_DDL = "SELECT EXPORT_TABLES('', '" + "?.?" + "')";
}
