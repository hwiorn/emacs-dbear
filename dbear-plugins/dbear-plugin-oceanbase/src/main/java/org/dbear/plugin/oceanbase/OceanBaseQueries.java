package org.dbear.plugin.oceanbase;

public class OceanBaseQueries {
    
    public static final String GET_DATABASES_MYSQL = 
        "SELECT SCHEMA_NAME, DEFAULT_CHARACTER_SET_NAME, DEFAULT_COLLATION_NAME " +
        "FROM information_schema.SCHEMATA " +
        "WHERE SCHEMA_NAME NOT IN ('oceanbase', '__recyclebin') " +
        "ORDER BY SCHEMA_NAME";
    
    public static final String GET_TABLES_MYSQL = 
        "SELECT TABLE_NAME, TABLE_TYPE, ENGINE, TABLE_ROWS, " +
        "       DATA_LENGTH, INDEX_LENGTH, AUTO_INCREMENT, " +
        "       CREATE_TIME, UPDATE_TIME, TABLE_COMMENT " +
        "FROM information_schema.TABLES " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";
    
    public static final String GET_COLUMNS_MYSQL = 
        "SELECT COLUMN_NAME, ORDINAL_POSITION, COLUMN_DEFAULT, IS_NULLABLE, " +
        "       DATA_TYPE, COLUMN_TYPE, CHARACTER_MAXIMUM_LENGTH, " +
        "       NUMERIC_PRECISION, NUMERIC_SCALE, EXTRA, COLUMN_COMMENT " +
        "FROM information_schema.COLUMNS " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "ORDER BY ORDINAL_POSITION";
    
    public static final String GET_PRIMARY_KEYS_MYSQL = 
        "SELECT CONSTRAINT_NAME, COLUMN_NAME, ORDINAL_POSITION " +
        "FROM information_schema.KEY_COLUMN_USAGE " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "AND CONSTRAINT_NAME = 'PRIMARY' " +
        "ORDER BY ORDINAL_POSITION";
    
    public static final String GET_FOREIGN_KEYS_MYSQL = 
        "SELECT kcu.CONSTRAINT_NAME, kcu.COLUMN_NAME, " +
        "       kcu.REFERENCED_TABLE_SCHEMA, kcu.REFERENCED_TABLE_NAME, " +
        "       kcu.REFERENCED_COLUMN_NAME, " +
        "       rc.UPDATE_RULE, rc.DELETE_RULE " +
        "FROM information_schema.KEY_COLUMN_USAGE kcu " +
        "JOIN information_schema.REFERENTIAL_CONSTRAINTS rc " +
        "  ON kcu.CONSTRAINT_NAME = rc.CONSTRAINT_NAME " +
        "  AND kcu.CONSTRAINT_SCHEMA = rc.CONSTRAINT_SCHEMA " +
        "WHERE kcu.TABLE_SCHEMA = ? AND kcu.TABLE_NAME = ? " +
        "AND kcu.REFERENCED_TABLE_NAME IS NOT NULL " +
        "ORDER BY kcu.CONSTRAINT_NAME, kcu.ORDINAL_POSITION";
    
    public static final String GET_INDEXES_MYSQL = 
        "SELECT INDEX_NAME, NON_UNIQUE, SEQ_IN_INDEX, COLUMN_NAME, " +
        "       COLLATION, CARDINALITY, INDEX_TYPE, COMMENT " +
        "FROM information_schema.STATISTICS " +
        "WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? " +
        "ORDER BY INDEX_NAME, SEQ_IN_INDEX";
    
    public static final String GET_VIEWS_MYSQL = 
        "SELECT TABLE_NAME, VIEW_DEFINITION, CHECK_OPTION, " +
        "       IS_UPDATABLE, DEFINER, SECURITY_TYPE " +
        "FROM information_schema.VIEWS " +
        "WHERE TABLE_SCHEMA = ? " +
        "ORDER BY TABLE_NAME";
    
    public static final String GET_PROCEDURES_MYSQL = 
        "SELECT ROUTINE_NAME, ROUTINE_TYPE, DTD_IDENTIFIER AS RETURN_TYPE, " +
        "       ROUTINE_DEFINITION, DEFINER, CREATED, LAST_ALTERED, " +
        "       ROUTINE_COMMENT " +
        "FROM information_schema.ROUTINES " +
        "WHERE ROUTINE_SCHEMA = ? " +
        "ORDER BY ROUTINE_NAME";
    
    public static final String GET_TRIGGERS_MYSQL = 
        "SELECT TRIGGER_NAME, EVENT_MANIPULATION, EVENT_OBJECT_TABLE, " +
        "       ACTION_TIMING, ACTION_STATEMENT, DEFINER, CREATED " +
        "FROM information_schema.TRIGGERS " +
        "WHERE TRIGGER_SCHEMA = ? AND EVENT_OBJECT_TABLE = ? " +
        "ORDER BY TRIGGER_NAME";
    
    public static final String GET_TENANTS = 
        "SELECT TENANT_ID, TENANT_NAME, ZONE_LIST, PRIMARY_ZONE, " +
        "       LOCKED, STATUS, DEFAULT_TABLEGROUP_ID, COMPATIBILITY_MODE " +
        "FROM oceanbase.DBA_OB_TENANTS " +
        "ORDER BY TENANT_NAME";
    
    public static final String GET_ZONES = 
        "SELECT ZONE, STATUS, REGION, IDC " +
        "FROM oceanbase.DBA_OB_ZONES " +
        "ORDER BY ZONE";
    
    public static final String GET_SERVERS = 
        "SELECT SVR_IP, SVR_PORT, ZONE, SQL_PORT, " +
        "       WITH_ROOTSERVER, STATUS, START_SERVICE_TIME, STOP_TIME " +
        "FROM oceanbase.DBA_OB_SERVERS " +
        "ORDER BY ZONE, SVR_IP";
    
    public static final String GET_UNITS = 
        "SELECT UNIT_ID, TENANT_ID, UNIT_CONFIG_ID, ZONE, SVR_IP, SVR_PORT, " +
        "       MIGRATE_FROM_SVR_IP, MIGRATE_FROM_SVR_PORT, STATUS " +
        "FROM oceanbase.DBA_OB_UNITS " +
        "ORDER BY TENANT_ID, ZONE";
    
    public static final String GET_RESOURCE_POOLS = 
        "SELECT RESOURCE_POOL_ID, NAME, UNIT_COUNT, UNIT_CONFIG_ID, " +
        "       ZONE_LIST, TENANT_ID, REPLICA_TYPE " +
        "FROM oceanbase.DBA_OB_RESOURCE_POOLS " +
        "ORDER BY NAME";
    
    public static final String GET_TABLEGROUPS = 
        "SELECT TABLEGROUP_ID, TABLEGROUP_NAME, SHARDING " +
        "FROM oceanbase.DBA_OB_TABLEGROUPS " +
        "ORDER BY TABLEGROUP_NAME";
    
    public static final String GET_TABLE_DDL_MYSQL = 
        "SHOW CREATE TABLE %s.%s";
    
    public static final String GET_VIEW_DDL_MYSQL = 
        "SHOW CREATE VIEW %s.%s";
    
    public static final String GET_PROCEDURE_DDL_MYSQL = 
        "SHOW CREATE PROCEDURE %s.%s";
    
    public static final String GET_VERSION = 
        "SELECT VERSION()";
    
    public static final String CHECK_OCEANBASE = 
        "SELECT * FROM oceanbase.DBA_OB_TENANTS LIMIT 1";
    
    public static final String GET_COMPATIBILITY_MODE = 
        "SHOW VARIABLES LIKE 'ob_compatibility_mode'";
}
