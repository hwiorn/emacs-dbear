package org.dbear.plugin.planetscale;

public final class PlanetScaleQueries {

    private PlanetScaleQueries() {}

    public static final String LIST_SCHEMAS = """
        SELECT SCHEMA_NAME AS schema_name
        FROM information_schema.SCHEMATA
        WHERE SCHEMA_NAME NOT IN ('information_schema', 'performance_schema', 'mysql', 'sys')
        ORDER BY SCHEMA_NAME
        """;

    public static final String LIST_TABLES = """
        SELECT 
            TABLE_NAME AS table_name,
            TABLE_SCHEMA AS table_schema,
            TABLE_TYPE AS table_type,
            TABLE_COMMENT AS remarks
        FROM information_schema.TABLES
        WHERE TABLE_SCHEMA = ?
        ORDER BY TABLE_NAME
        """;

    public static final String LIST_COLUMNS = """
        SELECT 
            COLUMN_NAME AS column_name,
            DATA_TYPE AS data_type,
            CHARACTER_MAXIMUM_LENGTH AS column_size,
            NUMERIC_SCALE AS decimal_digits,
            CASE WHEN IS_NULLABLE = 'YES' THEN 1 ELSE 0 END AS nullable,
            COLUMN_COMMENT AS remarks,
            COLUMN_DEFAULT AS column_def,
            ORDINAL_POSITION AS ordinal_position,
            COLUMN_TYPE AS type_name,
            EXTRA AS extra
        FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
        ORDER BY ORDINAL_POSITION
        """;

    public static final String LIST_PRIMARY_KEYS = """
        SELECT 
            COLUMN_NAME AS column_name,
            ORDINAL_POSITION AS key_seq,
            CONSTRAINT_NAME AS pk_name
        FROM information_schema.KEY_COLUMN_USAGE
        WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? AND CONSTRAINT_NAME = 'PRIMARY'
        ORDER BY ORDINAL_POSITION
        """;

    public static final String LIST_INDEXES = """
        SELECT 
            INDEX_NAME AS index_name,
            TABLE_NAME AS table_name,
            COLUMN_NAME AS column_name,
            NON_UNIQUE AS non_unique,
            SEQ_IN_INDEX AS ordinal_position,
            INDEX_TYPE AS type
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?
        ORDER BY INDEX_NAME, SEQ_IN_INDEX
        """;

    public static final String LIST_FOREIGN_KEYS = """
        SELECT 
            kcu.CONSTRAINT_NAME AS fk_name,
            kcu.COLUMN_NAME AS fkcolumn_name,
            kcu.REFERENCED_TABLE_NAME AS pktable_name,
            kcu.REFERENCED_COLUMN_NAME AS pkcolumn_name,
            kcu.ORDINAL_POSITION AS key_seq,
            rc.UPDATE_RULE AS update_rule,
            rc.DELETE_RULE AS delete_rule
        FROM information_schema.KEY_COLUMN_USAGE kcu
        JOIN information_schema.REFERENTIAL_CONSTRAINTS rc
            ON kcu.CONSTRAINT_NAME = rc.CONSTRAINT_NAME
            AND kcu.TABLE_SCHEMA = rc.CONSTRAINT_SCHEMA
        WHERE kcu.TABLE_SCHEMA = ? AND kcu.TABLE_NAME = ?
            AND kcu.REFERENCED_TABLE_NAME IS NOT NULL
        ORDER BY kcu.CONSTRAINT_NAME, kcu.ORDINAL_POSITION
        """;

    public static final String LIST_PROCEDURES = """
        SELECT 
            ROUTINE_NAME AS routine_name,
            ROUTINE_SCHEMA AS routine_schema,
            ROUTINE_TYPE AS routine_type,
            ROUTINE_COMMENT AS remarks
        FROM information_schema.ROUTINES
        WHERE ROUTINE_SCHEMA = ?
        ORDER BY ROUTINE_NAME
        """;

    public static final String LIST_BRANCHES = """
        SHOW BRANCHES
        """;
}
