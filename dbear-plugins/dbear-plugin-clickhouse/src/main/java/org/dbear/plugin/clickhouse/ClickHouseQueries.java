package org.dbear.plugin.clickhouse;

public final class ClickHouseQueries {
    private ClickHouseQueries() {}
    
    public static final String GET_DATABASES = """
        SELECT name, engine, data_path, metadata_path, uuid, comment
        FROM system.databases
        WHERE name NOT IN ('system', 'INFORMATION_SCHEMA', 'information_schema')
        ORDER BY name
        """;
    
    public static final String GET_ALL_DATABASES = """
        SELECT name, engine, data_path, metadata_path, uuid, comment
        FROM system.databases
        ORDER BY name
        """;
    
    public static final String GET_TABLES = """
        SELECT name, uuid, engine, engine_full, is_temporary, data_paths, metadata_path,
               metadata_modification_time, dependencies_database, dependencies_table,
               create_table_query, partition_key, sorting_key, primary_key, sampling_key,
               storage_policy, total_rows, total_bytes, total_bytes_uncompressed,
               parts, active_parts, total_marks, lifetime_rows, lifetime_bytes, comment,
               has_own_data, loading_dependencies_database, loading_dependencies_table,
               loading_dependent_database, loading_dependent_table
        FROM system.tables
        WHERE database = ?
        ORDER BY name
        """;
    
    public static final String GET_COLUMNS = """
        SELECT name, type, default_kind, default_expression, data_compressed_bytes,
               data_uncompressed_bytes, marks_bytes, comment, is_in_partition_key,
               is_in_sorting_key, is_in_primary_key, is_in_sampling_key,
               compression_codec, character_octet_length, numeric_precision,
               numeric_precision_radix, numeric_scale, datetime_precision
        FROM system.columns
        WHERE database = ? AND table = ?
        ORDER BY position
        """;
    
    public static final String GET_PARTITIONS = """
        SELECT partition, name, uuid, part_type, active, marks, rows, bytes_on_disk,
               data_compressed_bytes, data_uncompressed_bytes, marks_bytes,
               secondary_indices_compressed_bytes, secondary_indices_uncompressed_bytes,
               secondary_indices_marks_bytes, modification_time, remove_time,
               refcount, min_date, max_date, min_time, max_time, partition_id,
               min_block_number, max_block_number, level, data_version, primary_key_bytes_in_memory,
               primary_key_bytes_in_memory_allocated, is_frozen, database, table, engine, disk_name, path,
               hash_of_all_files, hash_of_uncompressed_files, uncompressed_hash_of_compressed_files,
               delete_ttl_info_min, delete_ttl_info_max, move_ttl_info.expression,
               move_ttl_info.min, move_ttl_info.max, default_compression_codec,
               recompression_ttl_info.expression, recompression_ttl_info.min,
               recompression_ttl_info.max, group_by_ttl_info.expression,
               group_by_ttl_info.min, group_by_ttl_info.max, rows_where_ttl_info.expression,
               rows_where_ttl_info.min, rows_where_ttl_info.max, projections
        FROM system.parts
        WHERE database = ? AND table = ? AND active = 1
        ORDER BY partition, name
        """;
    
    public static final String GET_PARTITION_SUMMARY = """
        SELECT partition, count() as parts_count, sum(rows) as total_rows,
               sum(bytes_on_disk) as total_bytes, min(modification_time) as min_time,
               max(modification_time) as max_time
        FROM system.parts
        WHERE database = ? AND table = ? AND active = 1
        GROUP BY partition
        ORDER BY partition
        """;
    
    public static final String GET_INDEXES = """
        SELECT name, type, type_full, expr, granularity, data_compressed_bytes,
               data_uncompressed_bytes, marks
        FROM system.data_skipping_indices
        WHERE database = ? AND table = ?
        ORDER BY name
        """;
    
    public static final String GET_FUNCTIONS = """
        SELECT name, is_aggregate, case_insensitive, alias_to, create_query,
               origin, description, syntax, arguments, returned_value, examples,
               categories
        FROM system.functions
        WHERE origin = 'SQLUserDefined'
        ORDER BY name
        """;
    
    public static final String GET_ALL_FUNCTIONS = """
        SELECT name, is_aggregate, case_insensitive, alias_to, create_query, origin
        FROM system.functions
        ORDER BY name
        """;
    
    public static final String GET_DICTIONARIES = """
        SELECT database, name, uuid, status, origin, type, key.names, key.types,
               attribute.names, attribute.types, bytes_allocated, query_count,
               hit_rate, found_rate, element_count, load_factor, source,
               lifetime_min, lifetime_max, loading_start_time, last_successful_update_time,
               loading_duration, last_exception, comment
        FROM system.dictionaries
        WHERE database = ?
        ORDER BY name
        """;
    
    public static final String GET_VIEWS = """
        SELECT name, uuid, engine, create_table_query, as_select, comment
        FROM system.tables
        WHERE database = ? AND engine IN ('View', 'MaterializedView', 'LiveView', 'WindowView')
        ORDER BY name
        """;
    
    public static final String GET_MATERIALIZED_VIEWS = """
        SELECT name, uuid, engine, create_table_query, as_select, comment,
               total_rows, total_bytes
        FROM system.tables
        WHERE database = ? AND engine = 'MaterializedView'
        ORDER BY name
        """;
    
    public static final String GET_TABLE_STATISTICS = """
        SELECT total_rows, total_bytes, total_bytes_uncompressed,
               parts, active_parts, total_marks, lifetime_rows, lifetime_bytes
        FROM system.tables
        WHERE database = ? AND name = ?
        """;
    
    public static final String GET_COLUMN_STATISTICS = """
        SELECT column, type, rows, data_compressed_bytes, data_uncompressed_bytes,
               marks_bytes, compression_ratio
        FROM system.parts_columns
        WHERE database = ? AND table = ? AND active = 1
        ORDER BY column
        """;
    
    public static final String GET_MERGES = """
        SELECT database, table, elapsed, progress, num_parts, source_part_names,
               result_part_name, source_part_paths, result_part_path, partition_id,
               total_size_bytes_compressed, total_size_bytes_uncompressed,
               total_size_marks, bytes_read_uncompressed, bytes_written_uncompressed,
               rows_read, rows_written, columns_written, memory_usage, thread_id,
               merge_type, merge_algorithm
        FROM system.merges
        WHERE database = ? AND table = ?
        """;
    
    public static final String GET_MUTATIONS = """
        SELECT database, table, mutation_id, command, create_time, block_numbers.partition_id,
               block_numbers.number, parts_to_do_names, parts_to_do, is_done,
               latest_failed_part, latest_fail_time, latest_fail_reason
        FROM system.mutations
        WHERE database = ? AND table = ?
        ORDER BY create_time DESC
        """;
    
    public static final String GET_REPLICAS = """
        SELECT database, table, engine, is_leader, can_become_leader, is_readonly,
               is_session_expired, future_parts, parts_to_check, zookeeper_path,
               replica_name, replica_path, columns_version, queue_size,
               inserts_in_queue, merges_in_queue, part_mutations_in_queue,
               queue_oldest_time, inserts_oldest_time, merges_oldest_time,
               part_mutations_oldest_time, oldest_part_to_get, oldest_part_to_merge_to,
               oldest_part_to_mutate, log_max_index, log_pointer, last_queue_update,
               absolute_delay, total_replicas, active_replicas, lost_part_count,
               last_part_to_mutate
        FROM system.replicas
        WHERE database = ? AND table = ?
        """;
    
    public static final String GET_CLUSTERS = """
        SELECT cluster, shard_num, shard_weight, replica_num, host_name, host_address,
               port, is_local, user, default_database, errors_count, slowdowns_count,
               estimated_recovery_time
        FROM system.clusters
        ORDER BY cluster, shard_num, replica_num
        """;
    
    public static final String GET_USERS = """
        SELECT name, id, storage, auth_type, auth_params, host_ip, host_names,
               host_names_regexp, host_names_like, default_roles_all, default_roles_list,
               default_roles_except, grantees_any, grantees_list, grantees_except,
               default_database
        FROM system.users
        ORDER BY name
        """;
    
    public static final String GET_ROLES = """
        SELECT name, id, storage
        FROM system.roles
        ORDER BY name
        """;
    
    public static final String GET_GRANTS = """
        SELECT user_name, role_name, access_type, database, table, column, is_partial_revoke,
               grant_option
        FROM system.grants
        WHERE database = ? OR database IS NULL
        ORDER BY user_name, role_name, access_type
        """;
    
    public static final String GET_QUOTAS = """
        SELECT name, id, storage, keys, durations, max_queries, max_query_selects,
               max_query_inserts, max_errors, max_result_rows, max_result_bytes,
               max_read_rows, max_read_bytes, max_execution_time
        FROM system.quotas
        ORDER BY name
        """;
    
    public static final String GET_SETTINGS = """
        SELECT name, value, changed, description, min, max, readonly, type, default,
               alias_for, is_obsolete
        FROM system.settings
        WHERE changed = 1
        ORDER BY name
        """;
    
    public static final String GET_VERSION = """
        SELECT version()
        """;
    
    public static final String GET_SERVER_INFO = """
        SELECT * FROM system.build_options LIMIT 1
        """;
    
    public static final String GET_DISKS = """
        SELECT name, path, free_space, total_space, unreserved_space, keep_free_space,
               type, object_storage_type, metadata_type, is_encrypted, is_read_only,
               is_write_once, is_remote, is_broken, cache_path
        FROM system.disks
        ORDER BY name
        """;
    
    public static final String GET_STORAGE_POLICIES = """
        SELECT policy_name, volume_name, volume_priority, disks, volume_type,
               max_data_part_size, move_factor, prefer_not_to_merge,
               perform_ttl_move_on_insert, load_balancing
        FROM system.storage_policies
        ORDER BY policy_name, volume_priority
        """;
    
    public static final String GET_QUERY_LOG = """
        SELECT event_time, query_duration_ms, read_rows, read_bytes, written_rows,
               written_bytes, result_rows, result_bytes, memory_usage, query,
               exception, stack_trace, is_initial_query, user, query_id,
               client_hostname, client_name, databases, tables, columns
        FROM system.query_log
        WHERE type = 'QueryFinish' AND event_date >= today() - 1
        ORDER BY event_time DESC
        LIMIT 100
        """;
    
    public static final String GET_PROCESSES = """
        SELECT user, query_id, address, port, initial_user, initial_query_id,
               initial_address, initial_port, interface, os_user, client_hostname,
               client_name, client_revision, client_version_major, client_version_minor,
               client_version_patch, http_method, http_user_agent, http_referer,
               forwarded_for, quota_key, distributed_depth, elapsed, is_cancelled,
               is_all_data_sent, read_rows, read_bytes, total_rows_approx,
               written_rows, written_bytes, memory_usage, peak_memory_usage, query,
               query_kind, ProfileEvents, Settings, current_database, thread_ids,
               ProfileEvents.Names, ProfileEvents.Values, Settings.Names, Settings.Values
        FROM system.processes
        ORDER BY elapsed DESC
        """;
}
