package org.dbear.plugin.fauna;

public final class FaunaQueries {

    private FaunaQueries() {}

    public static final String LIST_DATABASES = """
        SELECT name AS database_name
        FROM information_schema.databases
        ORDER BY name
        """;

    public static final String LIST_COLLECTIONS = """
        SELECT 
            name AS table_name,
            database_name AS table_schema,
            'COLLECTION' AS table_type,
            NULL AS remarks
        FROM information_schema.collections
        WHERE database_name = ?
        ORDER BY name
        """;

    public static final String LIST_COLUMNS = """
        SELECT 
            field_name AS column_name,
            field_type AS data_type,
            NULL AS column_size,
            NULL AS decimal_digits,
            1 AS nullable,
            NULL AS remarks,
            NULL AS column_def,
            ordinal_position AS ordinal_position
        FROM information_schema.collection_fields
        WHERE database_name = ? AND collection_name = ?
        ORDER BY ordinal_position
        """;

    public static final String LIST_INDEXES = """
        SELECT 
            name AS index_name,
            collection_name AS table_name,
            source_field AS column_name,
            CASE WHEN unique_constraint THEN 0 ELSE 1 END AS non_unique,
            ordinal_position AS ordinal_position
        FROM information_schema.indexes
        WHERE database_name = ? AND collection_name = ?
        ORDER BY name, ordinal_position
        """;

    public static final String LIST_FUNCTIONS = """
        SELECT 
            name AS routine_name,
            database_name AS routine_schema,
            'FUNCTION' AS routine_type,
            NULL AS remarks
        FROM information_schema.functions
        WHERE database_name = ?
        ORDER BY name
        """;
}
