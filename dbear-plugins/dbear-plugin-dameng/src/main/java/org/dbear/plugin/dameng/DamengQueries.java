package org.dbear.plugin.dameng;

public class DamengQueries {
    
    public static final String GET_SCHEMAS = 
        "SELECT USERNAME, USER_ID, ACCOUNT_STATUS, DEFAULT_TABLESPACE, " +
        "       TEMPORARY_TABLESPACE, CREATED " +
        "FROM DBA_USERS " +
        "WHERE USERNAME NOT IN ('SYS', 'SYSDBA', 'SYSAUDITOR', 'SYSSSO', 'CTISYS') " +
        "ORDER BY USERNAME";
    
    public static final String GET_TABLES = 
        "SELECT TABLE_NAME, TABLESPACE_NAME, NUM_ROWS, BLOCKS, " +
        "       AVG_ROW_LEN, LAST_ANALYZED, PARTITIONED, TEMPORARY, " +
        "       COMMENTS " +
        "FROM ALL_TABLES t " +
        "LEFT JOIN ALL_TAB_COMMENTS c ON t.OWNER = c.OWNER AND t.TABLE_NAME = c.TABLE_NAME " +
        "WHERE t.OWNER = ? " +
        "ORDER BY TABLE_NAME";
    
    public static final String GET_COLUMNS = 
        "SELECT c.COLUMN_NAME, c.COLUMN_ID, c.DATA_TYPE, " +
        "       c.DATA_LENGTH, c.DATA_PRECISION, c.DATA_SCALE, " +
        "       c.NULLABLE, c.DATA_DEFAULT, cc.COMMENTS " +
        "FROM ALL_TAB_COLUMNS c " +
        "LEFT JOIN ALL_COL_COMMENTS cc ON c.OWNER = cc.OWNER " +
        "  AND c.TABLE_NAME = cc.TABLE_NAME AND c.COLUMN_NAME = cc.COLUMN_NAME " +
        "WHERE c.OWNER = ? AND c.TABLE_NAME = ? " +
        "ORDER BY c.COLUMN_ID";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT c.CONSTRAINT_NAME, cc.COLUMN_NAME, cc.POSITION " +
        "FROM ALL_CONSTRAINTS c " +
        "JOIN ALL_CONS_COLUMNS cc ON c.OWNER = cc.OWNER " +
        "  AND c.CONSTRAINT_NAME = cc.CONSTRAINT_NAME " +
        "WHERE c.OWNER = ? AND c.TABLE_NAME = ? " +
        "AND c.CONSTRAINT_TYPE = 'P' " +
        "ORDER BY cc.POSITION";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT c.CONSTRAINT_NAME, cc.COLUMN_NAME, cc.POSITION, " +
        "       r.TABLE_NAME as REF_TABLE, rc.COLUMN_NAME as REF_COLUMN, " +
        "       c.DELETE_RULE " +
        "FROM ALL_CONSTRAINTS c " +
        "JOIN ALL_CONS_COLUMNS cc ON c.OWNER = cc.OWNER " +
        "  AND c.CONSTRAINT_NAME = cc.CONSTRAINT_NAME " +
        "JOIN ALL_CONSTRAINTS r ON c.R_OWNER = r.OWNER " +
        "  AND c.R_CONSTRAINT_NAME = r.CONSTRAINT_NAME " +
        "JOIN ALL_CONS_COLUMNS rc ON r.OWNER = rc.OWNER " +
        "  AND r.CONSTRAINT_NAME = rc.CONSTRAINT_NAME AND cc.POSITION = rc.POSITION " +
        "WHERE c.OWNER = ? AND c.TABLE_NAME = ? " +
        "AND c.CONSTRAINT_TYPE = 'R' " +
        "ORDER BY c.CONSTRAINT_NAME, cc.POSITION";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT c.CONSTRAINT_NAME, cc.COLUMN_NAME, cc.POSITION " +
        "FROM ALL_CONSTRAINTS c " +
        "JOIN ALL_CONS_COLUMNS cc ON c.OWNER = cc.OWNER " +
        "  AND c.CONSTRAINT_NAME = cc.CONSTRAINT_NAME " +
        "WHERE c.OWNER = ? AND c.TABLE_NAME = ? " +
        "AND c.CONSTRAINT_TYPE = 'U' " +
        "ORDER BY c.CONSTRAINT_NAME, cc.POSITION";
    
    public static final String GET_CHECK_CONSTRAINTS = 
        "SELECT CONSTRAINT_NAME, SEARCH_CONDITION " +
        "FROM ALL_CONSTRAINTS " +
        "WHERE OWNER = ? AND TABLE_NAME = ? " +
        "AND CONSTRAINT_TYPE = 'C' " +
        "ORDER BY CONSTRAINT_NAME";
    
    public static final String GET_INDEXES = 
        "SELECT i.INDEX_NAME, i.INDEX_TYPE, i.UNIQUENESS, " +
        "       i.TABLESPACE_NAME, i.STATUS, " +
        "       ic.COLUMN_NAME, ic.COLUMN_POSITION, ic.DESCEND " +
        "FROM ALL_INDEXES i " +
        "JOIN ALL_IND_COLUMNS ic ON i.OWNER = ic.INDEX_OWNER " +
        "  AND i.INDEX_NAME = ic.INDEX_NAME " +
        "WHERE i.TABLE_OWNER = ? AND i.TABLE_NAME = ? " +
        "ORDER BY i.INDEX_NAME, ic.COLUMN_POSITION";
    
    public static final String GET_VIEWS = 
        "SELECT v.VIEW_NAME, v.TEXT, c.COMMENTS " +
        "FROM ALL_VIEWS v " +
        "LEFT JOIN ALL_TAB_COMMENTS c ON v.OWNER = c.OWNER AND v.VIEW_NAME = c.TABLE_NAME " +
        "WHERE v.OWNER = ? " +
        "ORDER BY v.VIEW_NAME";
    
    public static final String GET_MATERIALIZED_VIEWS = 
        "SELECT MVIEW_NAME, QUERY, REFRESH_MODE, REFRESH_METHOD, " +
        "       BUILD_MODE, FAST_REFRESHABLE, LAST_REFRESH_DATE " +
        "FROM ALL_MVIEWS " +
        "WHERE OWNER = ? " +
        "ORDER BY MVIEW_NAME";
    
    public static final String GET_PROCEDURES = 
        "SELECT OBJECT_NAME, OBJECT_TYPE, STATUS, CREATED, LAST_DDL_TIME " +
        "FROM ALL_OBJECTS " +
        "WHERE OWNER = ? AND OBJECT_TYPE IN ('PROCEDURE', 'FUNCTION', 'PACKAGE') " +
        "ORDER BY OBJECT_TYPE, OBJECT_NAME";
    
    public static final String GET_PROCEDURE_SOURCE = 
        "SELECT TEXT FROM ALL_SOURCE " +
        "WHERE OWNER = ? AND NAME = ? AND TYPE = ? " +
        "ORDER BY LINE";
    
    public static final String GET_TRIGGERS = 
        "SELECT TRIGGER_NAME, TRIGGER_TYPE, TRIGGERING_EVENT, " +
        "       TABLE_NAME, STATUS, TRIGGER_BODY " +
        "FROM ALL_TRIGGERS " +
        "WHERE OWNER = ? AND TABLE_NAME = ? " +
        "ORDER BY TRIGGER_NAME";
    
    public static final String GET_SEQUENCES = 
        "SELECT SEQUENCE_NAME, MIN_VALUE, MAX_VALUE, INCREMENT_BY, " +
        "       CYCLE_FLAG, ORDER_FLAG, CACHE_SIZE, LAST_NUMBER " +
        "FROM ALL_SEQUENCES " +
        "WHERE SEQUENCE_OWNER = ? " +
        "ORDER BY SEQUENCE_NAME";
    
    public static final String GET_SYNONYMS = 
        "SELECT SYNONYM_NAME, TABLE_OWNER, TABLE_NAME, DB_LINK " +
        "FROM ALL_SYNONYMS " +
        "WHERE OWNER = ? " +
        "ORDER BY SYNONYM_NAME";
    
    public static final String GET_DB_LINKS = 
        "SELECT DB_LINK, USERNAME, HOST, CREATED " +
        "FROM ALL_DB_LINKS " +
        "WHERE OWNER = ? " +
        "ORDER BY DB_LINK";
    
    public static final String GET_TABLESPACES = 
        "SELECT TABLESPACE_NAME, BLOCK_SIZE, STATUS, CONTENTS, " +
        "       LOGGING, EXTENT_MANAGEMENT, SEGMENT_SPACE_MANAGEMENT " +
        "FROM DBA_TABLESPACES " +
        "ORDER BY TABLESPACE_NAME";
    
    public static final String GET_TABLE_DDL = 
        "SELECT DBMS_METADATA.GET_DDL('TABLE', '%s', '%s') FROM DUAL";
    
    public static final String GET_VIEW_DDL = 
        "SELECT TEXT FROM ALL_VIEWS WHERE OWNER = '%s' AND VIEW_NAME = '%s'";
    
    public static final String GET_VERSION = 
        "SELECT BANNER FROM V$VERSION WHERE ROWNUM = 1";
    
    public static final String CHECK_DAMENG = 
        "SELECT BANNER FROM V$VERSION WHERE BANNER LIKE '%DM%'";
}
