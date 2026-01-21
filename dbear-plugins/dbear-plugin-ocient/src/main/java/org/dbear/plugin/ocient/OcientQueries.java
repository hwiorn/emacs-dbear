package org.dbear.plugin.ocient;

public class OcientQueries {

    public static final String LIST_SCHEMAS = 
        "SELECT schema_name, " +
        "       NULL AS comment " +
        "FROM sys.schemas " +
        "WHERE schema_name NOT IN ('sys', 'information_schema') " +
        "ORDER BY schema_name";

    public static final String LIST_TABLES = 
        "SELECT table_name, " +
        "       NULL AS comment, " +
        "       NULL AS owner, " +
        "       NULL AS size " +
        "FROM sys.tables " +
        "WHERE schema_name = ? " +
        "ORDER BY table_name";

    public static final String LIST_VIEWS = 
        "SELECT view_name, " +
        "       NULL AS comment, " +
        "       NULL AS owner, " +
        "       view_definition AS definition " +
        "FROM sys.views " +
        "WHERE schema_name = ? " +
        "ORDER BY view_name";

    public static final String LIST_COLUMNS = 
        "SELECT column_name, " +
        "       data_type, " +
        "       CASE WHEN is_nullable THEN 'YES' ELSE 'NO' END AS is_nullable, " +
        "       column_default AS default_value, " +
        "       NULL AS comment, " +
        "       ordinal_position " +
        "FROM sys.columns " +
        "WHERE schema_name = ? " +
        "  AND table_name = ? " +
        "ORDER BY ordinal_position";

    public static final String LIST_INDEXES = 
        "SELECT index_name, " +
        "       is_unique, " +
        "       is_primary, " +
        "       NULL AS definition, " +
        "       NULL AS comment " +
        "FROM sys.indexes " +
        "WHERE schema_name = ? " +
        "  AND table_name = ? " +
        "ORDER BY index_name";

    public static final String GET_PRIMARY_KEY = 
        "SELECT column_name, " +
        "       constraint_name " +
        "FROM sys.key_column_usage " +
        "WHERE schema_name = ? " +
        "  AND table_name = ? " +
        "  AND constraint_type = 'PRIMARY KEY' " +
        "ORDER BY ordinal_position";

    public static final String LIST_FOREIGN_KEYS = 
        "SELECT constraint_name, " +
        "       column_name, " +
        "       referenced_schema AS foreign_schema, " +
        "       referenced_table AS foreign_table, " +
        "       referenced_column AS foreign_column, " +
        "       'NO ACTION' AS on_update, " +
        "       'NO ACTION' AS on_delete " +
        "FROM sys.foreign_keys " +
        "WHERE schema_name = ? " +
        "  AND table_name = ? " +
        "ORDER BY constraint_name, ordinal_position";

    public static final String LIST_PROCEDURES = 
        "SELECT routine_name AS procedure_name, " +
        "       data_type AS return_type, " +
        "       NULL AS arguments, " +
        "       NULL AS comment, " +
        "       routine_type AS procedure_type " +
        "FROM sys.routines " +
        "WHERE schema_name = ? " +
        "ORDER BY routine_name";

    public static final String LIST_SEQUENCES = 
        "SELECT sequence_name, " +
        "       NULL AS comment " +
        "FROM sys.sequences " +
        "WHERE schema_name = ? " +
        "ORDER BY sequence_name";

    public static final String GET_TABLE_DDL = 
        "SELECT 'CREATE TABLE ' || schema_name || '.' || table_name || ' (' || " +
        "       '-- Use SHOW CREATE TABLE for full DDL' || ')' AS ddl " +
        "FROM sys.tables " +
        "WHERE schema_name = ? " +
        "  AND table_name = ?";

    public static final String LIST_PARTITIONS = 
        "SELECT partition_name, " +
        "       partition_ordinal_position, " +
        "       partition_method, " +
        "       partition_expression " +
        "FROM sys.partitions " +
        "WHERE schema_name = ? " +
        "  AND table_name = ? " +
        "ORDER BY partition_ordinal_position";

    public static final String GET_TABLE_STATS = 
        "SELECT row_count, " +
        "       data_size_bytes, " +
        "       index_size_bytes " +
        "FROM sys.table_stats " +
        "WHERE schema_name = ? " +
        "  AND table_name = ?";
}
