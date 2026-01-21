package org.dbear.plugin.rockset;

/**
 * SQL queries for Rockset metadata extraction.
 * Rockset uses a SQL-compatible interface with information_schema.
 */
public final class RocksetQueries {

    private RocksetQueries() {}

    // Rockset organizes data into workspaces (similar to schemas)
    public static final String LIST_WORKSPACES = """
        SELECT workspace AS schema_name
        FROM information_schema.collections
        GROUP BY workspace
        ORDER BY workspace
        """;

    // Collections are Rockset's equivalent of tables
    public static final String LIST_COLLECTIONS = """
        SELECT 
            collection_name AS table_name,
            workspace AS table_schema,
            'COLLECTION' AS table_type,
            description AS remarks
        FROM information_schema.collections
        WHERE workspace = ?
        ORDER BY collection_name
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
        WHERE workspace = ? AND collection_name = ?
        ORDER BY ordinal_position
        """;

    // Rockset Query Lambdas (saved queries)
    public static final String LIST_QUERY_LAMBDAS = """
        SELECT 
            name AS routine_name,
            workspace AS routine_schema,
            'QUERY_LAMBDA' AS routine_type,
            description AS remarks
        FROM information_schema.query_lambdas
        WHERE workspace = ?
        ORDER BY name
        """;

    // Rockset views
    public static final String LIST_VIEWS = """
        SELECT 
            view_name AS table_name,
            workspace AS table_schema,
            'VIEW' AS table_type,
            description AS remarks
        FROM information_schema.views
        WHERE workspace = ?
        ORDER BY view_name
        """;

    // Rockset aliases (virtual collections)
    public static final String LIST_ALIASES = """
        SELECT 
            alias_name,
            workspace,
            collection_path,
            description
        FROM information_schema.aliases
        WHERE workspace = ?
        ORDER BY alias_name
        """;
}
