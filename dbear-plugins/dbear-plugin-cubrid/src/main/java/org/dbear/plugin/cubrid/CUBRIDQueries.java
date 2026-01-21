package org.dbear.plugin.cubrid;

public class CUBRIDQueries {
    
    public static final String GET_USERS = 
        "SELECT name, id, password, groups, direct_groups, " +
        "       authorization, triggers " +
        "FROM db_user " +
        "ORDER BY name";
    
    public static final String GET_TABLES = 
        "SELECT class_name, class_type, is_system_class, " +
        "       owner_name, partitioned, comment " +
        "FROM db_class " +
        "WHERE owner_name = ? " +
        "AND is_system_class = 'NO' " +
        "AND class_type = 'CLASS' " +
        "ORDER BY class_name";
    
    public static final String GET_COLUMNS = 
        "SELECT attr_name, attr_type, data_type, " +
        "       prec, scale, is_nullable, " +
        "       default_value, def_order, comment " +
        "FROM db_attribute " +
        "WHERE class_name = ? " +
        "AND attr_type = 'INSTANCE' " +
        "ORDER BY def_order";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT index_name, key_attr_name, key_order " +
        "FROM db_index_key " +
        "WHERE class_name = ? " +
        "AND index_name IN (" +
        "  SELECT index_name FROM db_index " +
        "  WHERE class_name = ? AND is_primary_key = 'YES'" +
        ") " +
        "ORDER BY key_order";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT index_name, key_attr_name, key_order, " +
        "       ref_class_name, ref_attr_name, " +
        "       on_update, on_delete " +
        "FROM db_index_key " +
        "WHERE class_name = ? " +
        "AND index_name IN (" +
        "  SELECT index_name FROM db_index " +
        "  WHERE class_name = ? AND is_foreign_key = 'YES'" +
        ") " +
        "ORDER BY index_name, key_order";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT index_name, key_attr_name, key_order " +
        "FROM db_index_key " +
        "WHERE class_name = ? " +
        "AND index_name IN (" +
        "  SELECT index_name FROM db_index " +
        "  WHERE class_name = ? AND is_unique = 'YES' AND is_primary_key = 'NO'" +
        ") " +
        "ORDER BY index_name, key_order";
    
    public static final String GET_INDEXES = 
        "SELECT i.index_name, i.is_unique, i.is_reverse, " +
        "       i.is_primary_key, i.is_foreign_key, " +
        "       i.key_count, i.status, i.comment, " +
        "       ik.key_attr_name, ik.key_order, ik.asc_desc " +
        "FROM db_index i " +
        "JOIN db_index_key ik ON i.index_name = ik.index_name AND i.class_name = ik.class_name " +
        "WHERE i.class_name = ? " +
        "ORDER BY i.index_name, ik.key_order";
    
    public static final String GET_VIEWS = 
        "SELECT class_name, owner_name, comment, vclass_def " +
        "FROM db_class c " +
        "LEFT JOIN db_vclass v ON c.class_name = v.vclass_name " +
        "WHERE owner_name = ? " +
        "AND class_type = 'VCLASS' " +
        "ORDER BY class_name";
    
    public static final String GET_PROCEDURES = 
        "SELECT sp_name, sp_type, return_type, " +
        "       arg_count, lang, target, owner, comment " +
        "FROM db_stored_procedure " +
        "WHERE owner = ? " +
        "ORDER BY sp_name";
    
    public static final String GET_PROCEDURE_ARGS = 
        "SELECT sp_name, index_of, arg_name, data_type, mode, comment " +
        "FROM db_stored_procedure_args " +
        "WHERE sp_name = ? " +
        "ORDER BY index_of";
    
    public static final String GET_TRIGGERS = 
        "SELECT name, status, priority, event, " +
        "       target_class, target_attr, " +
        "       condition_type, condition, " +
        "       action_type, action_definition, " +
        "       action_time, comment " +
        "FROM db_trigger " +
        "WHERE target_class = ? " +
        "ORDER BY name";
    
    public static final String GET_SERIALS = 
        "SELECT name, owner, current_val, increment_val, " +
        "       max_val, min_val, cyclic, started, " +
        "       class_name, att_name, cached_num, comment " +
        "FROM db_serial " +
        "WHERE owner = ? " +
        "ORDER BY name";
    
    public static final String GET_PARTITIONS = 
        "SELECT class_name, partition_name, partition_class_name, " +
        "       partition_type, partition_expr, partition_values, comment " +
        "FROM db_partition " +
        "WHERE class_name = ? " +
        "ORDER BY partition_name";
    
    public static final String GET_SYNONYMS = 
        "SELECT synonym_name, synonym_owner_name, is_public_synonym, " +
        "       target_name, target_owner_name, comment " +
        "FROM db_synonym " +
        "WHERE synonym_owner_name = ? " +
        "ORDER BY synonym_name";
    
    public static final String GET_COLLATIONS = 
        "SELECT coll_id, coll_name, charset_name, " +
        "       is_builtin, has_expansions, contractions, uca_strength " +
        "FROM db_collation " +
        "ORDER BY coll_name";
    
    public static final String GET_TABLE_DDL = 
        "SHOW CREATE TABLE [%s]";
    
    public static final String GET_VIEW_DDL = 
        "SELECT vclass_def FROM db_vclass WHERE vclass_name = '%s'";
    
    public static final String GET_VERSION = 
        "SELECT VERSION()";
    
    public static final String CHECK_CUBRID = 
        "SELECT VERSION()";
}
