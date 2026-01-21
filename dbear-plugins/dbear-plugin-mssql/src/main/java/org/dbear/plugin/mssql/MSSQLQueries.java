package org.dbear.plugin.mssql;

public final class MSSQLQueries {
    private MSSQLQueries() {}
    
    public static final String GET_DATABASES = """
        SELECT name, database_id, create_date, collation_name, 
               user_access_desc, state_desc, recovery_model_desc,
               compatibility_level, is_read_only, is_auto_close_on,
               is_auto_shrink_on, is_fulltext_enabled
        FROM sys.databases
        WHERE name NOT IN ('master', 'tempdb', 'model', 'msdb')
        ORDER BY name
        """;
    
    public static final String GET_ALL_DATABASES = """
        SELECT name, database_id, create_date, collation_name,
               user_access_desc, state_desc, recovery_model_desc
        FROM sys.databases
        ORDER BY name
        """;
    
    public static final String GET_SCHEMAS = """
        SELECT s.name AS schema_name, s.schema_id, p.name AS owner_name
        FROM sys.schemas s
        LEFT JOIN sys.database_principals p ON s.principal_id = p.principal_id
        WHERE s.name NOT IN ('sys', 'INFORMATION_SCHEMA', 'guest')
          AND s.name NOT LIKE 'db_%'
        ORDER BY s.name
        """;
    
    public static final String GET_ALL_SCHEMAS = """
        SELECT s.name AS schema_name, s.schema_id, p.name AS owner_name
        FROM sys.schemas s
        LEFT JOIN sys.database_principals p ON s.principal_id = p.principal_id
        ORDER BY s.name
        """;
    
    public static final String GET_TABLES = """
        SELECT t.name AS table_name, t.object_id, t.type_desc,
               t.create_date, t.modify_date, t.is_ms_shipped,
               p.rows AS row_count,
               SUM(a.total_pages) * 8 AS total_space_kb,
               SUM(a.used_pages) * 8 AS used_space_kb,
               (SUM(a.total_pages) - SUM(a.used_pages)) * 8 AS unused_space_kb,
               OBJECTPROPERTY(t.object_id, 'TableHasIdentity') AS has_identity,
               OBJECTPROPERTY(t.object_id, 'TableHasPrimaryKey') AS has_pk,
               OBJECTPROPERTY(t.object_id, 'TableHasForeignKey') AS has_fk
        FROM sys.tables t
        LEFT JOIN sys.partitions p ON t.object_id = p.object_id AND p.index_id IN (0, 1)
        LEFT JOIN sys.allocation_units a ON p.partition_id = a.container_id
        WHERE SCHEMA_NAME(t.schema_id) = ?
        GROUP BY t.name, t.object_id, t.type_desc, t.create_date, t.modify_date, t.is_ms_shipped, p.rows
        ORDER BY t.name
        """;
    
    public static final String GET_COLUMNS = """
        SELECT c.name AS column_name, c.column_id, c.system_type_id, c.user_type_id,
               TYPE_NAME(c.user_type_id) AS type_name, c.max_length, c.precision, c.scale,
               c.collation_name, c.is_nullable, c.is_identity, c.is_computed, c.is_sparse,
               c.is_column_set, c.is_hidden, c.generated_always_type_desc,
               dc.definition AS default_value, cc.definition AS computed_definition,
               ep.value AS description,
               ic.seed_value, ic.increment_value, ic.last_value
        FROM sys.columns c
        LEFT JOIN sys.default_constraints dc ON c.default_object_id = dc.object_id
        LEFT JOIN sys.computed_columns cc ON c.object_id = cc.object_id AND c.column_id = cc.column_id
        LEFT JOIN sys.extended_properties ep ON ep.major_id = c.object_id 
             AND ep.minor_id = c.column_id AND ep.name = 'MS_Description'
        LEFT JOIN sys.identity_columns ic ON c.object_id = ic.object_id AND c.column_id = ic.column_id
        WHERE c.object_id = OBJECT_ID(?)
        ORDER BY c.column_id
        """;
    
    public static final String GET_INDEXES = """
        SELECT i.name AS index_name, i.index_id, i.type_desc, i.is_unique, i.is_primary_key,
               i.is_unique_constraint, i.is_disabled, i.fill_factor, i.is_padded,
               i.has_filter, i.filter_definition, i.allow_row_locks, i.allow_page_locks,
               ds.name AS filegroup_name,
               ps.used_page_count * 8 AS size_kb, ps.row_count
        FROM sys.indexes i
        LEFT JOIN sys.data_spaces ds ON i.data_space_id = ds.data_space_id
        LEFT JOIN sys.dm_db_partition_stats ps ON i.object_id = ps.object_id AND i.index_id = ps.index_id
        WHERE i.object_id = OBJECT_ID(?) AND i.type > 0
        ORDER BY i.index_id
        """;
    
    public static final String GET_INDEX_COLUMNS = """
        SELECT c.name AS column_name, ic.key_ordinal, ic.is_descending_key, ic.is_included_column
        FROM sys.index_columns ic
        JOIN sys.columns c ON ic.object_id = c.object_id AND ic.column_id = c.column_id
        WHERE ic.object_id = OBJECT_ID(?) AND ic.index_id = ?
        ORDER BY ic.key_ordinal, ic.index_column_id
        """;
    
    public static final String GET_CONSTRAINTS = """
        SELECT kc.name AS constraint_name, kc.type_desc,
               OBJECT_NAME(kc.parent_object_id) AS table_name,
               kc.is_disabled, kc.is_not_trusted, kc.is_system_named,
               kc.unique_index_id
        FROM sys.key_constraints kc
        WHERE kc.parent_object_id = OBJECT_ID(?)
        UNION ALL
        SELECT cc.name, 'CHECK_CONSTRAINT', OBJECT_NAME(cc.parent_object_id),
               cc.is_disabled, cc.is_not_trusted, cc.is_system_named, NULL
        FROM sys.check_constraints cc
        WHERE cc.parent_object_id = OBJECT_ID(?)
        UNION ALL
        SELECT dc.name, 'DEFAULT_CONSTRAINT', OBJECT_NAME(dc.parent_object_id),
               0, 0, dc.is_system_named, NULL
        FROM sys.default_constraints dc
        WHERE dc.parent_object_id = OBJECT_ID(?)
        ORDER BY constraint_name
        """;
    
    public static final String GET_FOREIGN_KEYS = """
        SELECT fk.name AS constraint_name, fk.object_id,
               OBJECT_SCHEMA_NAME(fk.referenced_object_id) AS ref_schema,
               OBJECT_NAME(fk.referenced_object_id) AS ref_table,
               fk.delete_referential_action_desc, fk.update_referential_action_desc,
               fk.is_disabled, fk.is_not_trusted, fk.is_system_named
        FROM sys.foreign_keys fk
        WHERE fk.parent_object_id = OBJECT_ID(?)
        ORDER BY fk.name
        """;
    
    public static final String GET_FOREIGN_KEY_COLUMNS = """
        SELECT COL_NAME(fkc.parent_object_id, fkc.parent_column_id) AS column_name,
               COL_NAME(fkc.referenced_object_id, fkc.referenced_column_id) AS ref_column_name,
               fkc.constraint_column_id
        FROM sys.foreign_key_columns fkc
        WHERE fkc.constraint_object_id = ?
        ORDER BY fkc.constraint_column_id
        """;
    
    public static final String GET_CHECK_CONSTRAINT_DEFINITION = """
        SELECT definition FROM sys.check_constraints WHERE name = ? AND parent_object_id = OBJECT_ID(?)
        """;
    
    public static final String GET_CONSTRAINT_COLUMNS = """
        SELECT COL_NAME(ic.object_id, ic.column_id) AS column_name, ic.key_ordinal
        FROM sys.index_columns ic
        JOIN sys.key_constraints kc ON ic.object_id = kc.parent_object_id AND ic.index_id = kc.unique_index_id
        WHERE kc.name = ? AND kc.parent_object_id = OBJECT_ID(?)
        ORDER BY ic.key_ordinal
        """;
    
    public static final String GET_PROCEDURES = """
        SELECT p.name AS procedure_name, p.object_id, p.type_desc,
               p.create_date, p.modify_date, p.is_ms_shipped,
               m.definition, m.uses_ansi_nulls, m.uses_quoted_identifier
        FROM sys.procedures p
        LEFT JOIN sys.sql_modules m ON p.object_id = m.object_id
        WHERE SCHEMA_NAME(p.schema_id) = ?
        ORDER BY p.name
        """;
    
    public static final String GET_FUNCTIONS = """
        SELECT o.name AS function_name, o.object_id, o.type_desc,
               o.create_date, o.modify_date, o.is_ms_shipped,
               m.definition, m.uses_ansi_nulls, m.uses_quoted_identifier,
               TYPE_NAME(p.user_type_id) AS return_type
        FROM sys.objects o
        LEFT JOIN sys.sql_modules m ON o.object_id = m.object_id
        LEFT JOIN sys.parameters p ON o.object_id = p.object_id AND p.parameter_id = 0
        WHERE o.type IN ('FN', 'IF', 'TF', 'AF')
          AND SCHEMA_NAME(o.schema_id) = ?
        ORDER BY o.name
        """;
    
    public static final String GET_PROCEDURE_PARAMETERS = """
        SELECT p.name AS parameter_name, p.parameter_id, TYPE_NAME(p.user_type_id) AS type_name,
               p.max_length, p.precision, p.scale, p.is_output, p.has_default_value,
               p.default_value, p.is_readonly
        FROM sys.parameters p
        WHERE p.object_id = OBJECT_ID(?)
        ORDER BY p.parameter_id
        """;
    
    public static final String GET_TRIGGERS = """
        SELECT t.name AS trigger_name, t.object_id, t.parent_id,
               OBJECT_NAME(t.parent_id) AS table_name,
               t.type_desc, t.create_date, t.modify_date, t.is_disabled,
               t.is_instead_of_trigger, t.is_ms_shipped,
               m.definition,
               OBJECTPROPERTY(t.object_id, 'ExecIsInsertTrigger') AS is_insert,
               OBJECTPROPERTY(t.object_id, 'ExecIsUpdateTrigger') AS is_update,
               OBJECTPROPERTY(t.object_id, 'ExecIsDeleteTrigger') AS is_delete,
               OBJECTPROPERTY(t.object_id, 'ExecIsAfterTrigger') AS is_after
        FROM sys.triggers t
        LEFT JOIN sys.sql_modules m ON t.object_id = m.object_id
        WHERE t.parent_id = OBJECT_ID(?)
        ORDER BY t.name
        """;
    
    public static final String GET_SCHEMA_TRIGGERS = """
        SELECT t.name AS trigger_name, t.object_id, t.parent_id,
               OBJECT_NAME(t.parent_id) AS table_name,
               t.type_desc, t.is_disabled, t.is_instead_of_trigger
        FROM sys.triggers t
        JOIN sys.tables tb ON t.parent_id = tb.object_id
        WHERE SCHEMA_NAME(tb.schema_id) = ?
        ORDER BY table_name, t.name
        """;
    
    public static final String GET_VIEWS = """
        SELECT v.name AS view_name, v.object_id, v.type_desc,
               v.create_date, v.modify_date, v.is_ms_shipped,
               m.definition, m.uses_ansi_nulls, m.uses_quoted_identifier,
               OBJECTPROPERTY(v.object_id, 'IsIndexed') AS is_indexed,
               OBJECTPROPERTY(v.object_id, 'IsIndexable') AS is_indexable
        FROM sys.views v
        LEFT JOIN sys.sql_modules m ON v.object_id = m.object_id
        WHERE SCHEMA_NAME(v.schema_id) = ?
        ORDER BY v.name
        """;
    
    public static final String GET_SEQUENCES = """
        SELECT s.name AS sequence_name, s.object_id,
               TYPE_NAME(s.user_type_id) AS data_type,
               s.start_value, s.increment, s.minimum_value, s.maximum_value,
               s.is_cycling, s.is_cached, s.cache_size, s.current_value,
               s.create_date, s.modify_date
        FROM sys.sequences s
        WHERE SCHEMA_NAME(s.schema_id) = ?
        ORDER BY s.name
        """;
    
    public static final String GET_SYNONYMS = """
        SELECT s.name AS synonym_name, s.object_id,
               s.base_object_name, s.create_date, s.modify_date
        FROM sys.synonyms s
        WHERE SCHEMA_NAME(s.schema_id) = ?
        ORDER BY s.name
        """;
    
    public static final String GET_USER_TYPES = """
        SELECT t.name AS type_name, t.user_type_id, t.schema_id,
               TYPE_NAME(t.system_type_id) AS base_type,
               t.max_length, t.precision, t.scale, t.collation_name,
               t.is_nullable, t.is_assembly_type, t.is_table_type
        FROM sys.types t
        WHERE t.is_user_defined = 1 AND SCHEMA_NAME(t.schema_id) = ?
        ORDER BY t.name
        """;
    
    public static final String GET_TABLE_STATISTICS = """
        SELECT p.rows AS row_count,
               SUM(a.total_pages) * 8 AS total_space_kb,
               SUM(a.used_pages) * 8 AS used_space_kb,
               (SUM(a.total_pages) - SUM(a.used_pages)) * 8 AS unused_space_kb,
               MAX(STATS_DATE(i.object_id, i.index_id)) AS last_stats_update
        FROM sys.tables t
        JOIN sys.partitions p ON t.object_id = p.object_id AND p.index_id IN (0, 1)
        JOIN sys.allocation_units a ON p.partition_id = a.container_id
        LEFT JOIN sys.indexes i ON t.object_id = i.object_id
        WHERE t.object_id = OBJECT_ID(?)
        GROUP BY p.rows
        """;
    
    public static final String GET_PARTITIONS = """
        SELECT p.partition_number, p.rows, p.data_compression_desc,
               fg.name AS filegroup_name,
               pf.name AS partition_function,
               ps.name AS partition_scheme,
               prv.value AS boundary_value
        FROM sys.partitions p
        JOIN sys.allocation_units au ON p.partition_id = au.container_id
        JOIN sys.filegroups fg ON au.data_space_id = fg.data_space_id
        LEFT JOIN sys.indexes i ON p.object_id = i.object_id AND p.index_id = i.index_id
        LEFT JOIN sys.partition_schemes ps ON i.data_space_id = ps.data_space_id
        LEFT JOIN sys.partition_functions pf ON ps.function_id = pf.function_id
        LEFT JOIN sys.partition_range_values prv ON pf.function_id = prv.function_id 
             AND p.partition_number = prv.boundary_id + 1
        WHERE p.object_id = OBJECT_ID(?) AND p.index_id IN (0, 1)
        ORDER BY p.partition_number
        """;
    
    public static final String GET_EXTENDED_PROPERTIES = """
        SELECT ep.name, ep.value, ep.minor_id
        FROM sys.extended_properties ep
        WHERE ep.major_id = OBJECT_ID(?) AND ep.class = 1
        ORDER BY ep.minor_id, ep.name
        """;
    
    public static final String GET_VERSION = """
        SELECT @@VERSION AS version, SERVERPROPERTY('ProductVersion') AS product_version,
               SERVERPROPERTY('ProductLevel') AS product_level,
               SERVERPROPERTY('Edition') AS edition,
               SERVERPROPERTY('EngineEdition') AS engine_edition,
               SERVERPROPERTY('ServerName') AS server_name,
               SERVERPROPERTY('MachineName') AS machine_name,
               SERVERPROPERTY('IsClustered') AS is_clustered,
               SERVERPROPERTY('IsHadrEnabled') AS is_hadr_enabled,
               SERVERPROPERTY('Collation') AS collation
        """;
    
    public static final String GET_FILEGROUPS = """
        SELECT fg.name, fg.data_space_id, fg.type_desc, fg.is_default, fg.is_read_only,
               SUM(df.size) * 8 AS size_kb, SUM(df.max_size) * 8 AS max_size_kb
        FROM sys.filegroups fg
        LEFT JOIN sys.database_files df ON fg.data_space_id = df.data_space_id
        GROUP BY fg.name, fg.data_space_id, fg.type_desc, fg.is_default, fg.is_read_only
        ORDER BY fg.name
        """;
    
    public static final String GET_DATABASE_FILES = """
        SELECT name, file_id, type_desc, physical_name, state_desc,
               size * 8 AS size_kb, max_size * 8 AS max_size_kb,
               growth, is_percent_growth, is_read_only
        FROM sys.database_files
        ORDER BY file_id
        """;
    
    public static final String GET_LOGINS = """
        SELECT name, principal_id, type_desc, create_date, modify_date,
               default_database_name, default_language_name, is_disabled
        FROM sys.server_principals
        WHERE type IN ('S', 'U', 'G')
        ORDER BY name
        """;
    
    public static final String GET_DATABASE_USERS = """
        SELECT name, principal_id, type_desc, create_date, modify_date,
               default_schema_name, authentication_type_desc
        FROM sys.database_principals
        WHERE type IN ('S', 'U', 'G', 'E', 'X')
        ORDER BY name
        """;
    
    public static final String GET_ROLES = """
        SELECT name, principal_id, type_desc, create_date, modify_date, is_fixed_role
        FROM sys.database_principals
        WHERE type = 'R'
        ORDER BY name
        """;
}
