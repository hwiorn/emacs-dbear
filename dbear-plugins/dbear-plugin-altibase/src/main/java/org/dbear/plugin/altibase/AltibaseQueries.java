package org.dbear.plugin.altibase;

public class AltibaseQueries {
    
    public static final String GET_USERS = 
        "SELECT USER_NAME, USER_ID, DEFAULT_TBS_ID, TEMP_TBS_ID, " +
        "       ACCOUNT_LOCK, PASSWORD_LIMIT_FLAG " +
        "FROM SYSTEM_.SYS_USERS_ " +
        "WHERE USER_TYPE = 'U' " +
        "ORDER BY USER_NAME";
    
    public static final String GET_TABLES = 
        "SELECT t.TABLE_NAME, t.TABLE_ID, t.TABLE_TYPE, " +
        "       t.REPLICATION_COUNT, t.MAXROW, " +
        "       ts.TBS_NAME as TABLESPACE_NAME, " +
        "       DECODE(t.TABLE_TYPE, 'T', 'TABLE', 'V', 'VIEW', " +
        "              'Q', 'QUEUE', 'M', 'MATERIALIZED VIEW', t.TABLE_TYPE) as TYPE_DESC " +
        "FROM SYSTEM_.SYS_TABLES_ t " +
        "LEFT JOIN SYSTEM_.SYS_TBS_USERS_ tu ON t.TBS_ID = tu.TBS_ID " +
        "LEFT JOIN V$TABLESPACES ts ON t.TBS_ID = ts.ID " +
        "WHERE t.USER_ID = (SELECT USER_ID FROM SYSTEM_.SYS_USERS_ WHERE USER_NAME = ?) " +
        "AND t.TABLE_TYPE IN ('T', 'V', 'Q', 'M') " +
        "ORDER BY t.TABLE_NAME";
    
    public static final String GET_COLUMNS = 
        "SELECT c.COLUMN_NAME, c.COLUMN_ORDER, c.DATA_TYPE, " +
        "       c.PRECISION, c.SCALE, c.IS_NULLABLE, " +
        "       c.DEFAULT_VAL, c.STORE_TYPE, c.IS_HIDDEN " +
        "FROM SYSTEM_.SYS_COLUMNS_ c " +
        "JOIN SYSTEM_.SYS_TABLES_ t ON c.TABLE_ID = t.TABLE_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? AND t.TABLE_NAME = ? " +
        "ORDER BY c.COLUMN_ORDER";
    
    public static final String GET_PRIMARY_KEYS = 
        "SELECT c.CONSTRAINT_NAME, ic.COLUMN_NAME, ic.INDEX_COL_ORDER " +
        "FROM SYSTEM_.SYS_CONSTRAINTS_ c " +
        "JOIN SYSTEM_.SYS_INDEX_COLUMNS_ ic ON c.INDEX_ID = ic.INDEX_ID " +
        "JOIN SYSTEM_.SYS_TABLES_ t ON c.TABLE_ID = t.TABLE_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? AND t.TABLE_NAME = ? " +
        "AND c.CONSTRAINT_TYPE = 3 " +
        "ORDER BY ic.INDEX_COL_ORDER";
    
    public static final String GET_FOREIGN_KEYS = 
        "SELECT c.CONSTRAINT_NAME, col.COLUMN_NAME, " +
        "       ru.USER_NAME as REF_USER, rt.TABLE_NAME as REF_TABLE, " +
        "       rcol.COLUMN_NAME as REF_COLUMN, " +
        "       c.DELETE_RULE " +
        "FROM SYSTEM_.SYS_CONSTRAINTS_ c " +
        "JOIN SYSTEM_.SYS_CONSTRAINT_COLUMNS_ cc ON c.CONSTRAINT_ID = cc.CONSTRAINT_ID " +
        "JOIN SYSTEM_.SYS_COLUMNS_ col ON cc.COLUMN_ID = col.COLUMN_ID " +
        "JOIN SYSTEM_.SYS_TABLES_ t ON c.TABLE_ID = t.TABLE_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "LEFT JOIN SYSTEM_.SYS_CONSTRAINTS_ rc ON c.REFERENCED_INDEX_ID = rc.INDEX_ID " +
        "LEFT JOIN SYSTEM_.SYS_TABLES_ rt ON rc.TABLE_ID = rt.TABLE_ID " +
        "LEFT JOIN SYSTEM_.SYS_USERS_ ru ON rt.USER_ID = ru.USER_ID " +
        "LEFT JOIN SYSTEM_.SYS_INDEX_COLUMNS_ ric ON rc.INDEX_ID = ric.INDEX_ID " +
        "LEFT JOIN SYSTEM_.SYS_COLUMNS_ rcol ON ric.COLUMN_ID = rcol.COLUMN_ID " +
        "WHERE u.USER_NAME = ? AND t.TABLE_NAME = ? " +
        "AND c.CONSTRAINT_TYPE = 0 " +
        "ORDER BY c.CONSTRAINT_NAME, cc.CONSTRAINT_COL_ORDER";
    
    public static final String GET_UNIQUE_KEYS = 
        "SELECT c.CONSTRAINT_NAME, ic.COLUMN_NAME, ic.INDEX_COL_ORDER " +
        "FROM SYSTEM_.SYS_CONSTRAINTS_ c " +
        "JOIN SYSTEM_.SYS_INDEX_COLUMNS_ ic ON c.INDEX_ID = ic.INDEX_ID " +
        "JOIN SYSTEM_.SYS_TABLES_ t ON c.TABLE_ID = t.TABLE_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? AND t.TABLE_NAME = ? " +
        "AND c.CONSTRAINT_TYPE = 2 " +
        "ORDER BY c.CONSTRAINT_NAME, ic.INDEX_COL_ORDER";
    
    public static final String GET_INDEXES = 
        "SELECT i.INDEX_NAME, i.INDEX_ID, i.IS_UNIQUE, i.INDEX_TYPE, " +
        "       ic.COLUMN_NAME, ic.INDEX_COL_ORDER, ic.SORT_ORDER " +
        "FROM SYSTEM_.SYS_INDICES_ i " +
        "JOIN SYSTEM_.SYS_INDEX_COLUMNS_ ic ON i.INDEX_ID = ic.INDEX_ID " +
        "JOIN SYSTEM_.SYS_TABLES_ t ON i.TABLE_ID = t.TABLE_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? AND t.TABLE_NAME = ? " +
        "ORDER BY i.INDEX_NAME, ic.INDEX_COL_ORDER";
    
    public static final String GET_VIEWS = 
        "SELECT t.TABLE_NAME, v.VIEW_TEXT " +
        "FROM SYSTEM_.SYS_TABLES_ t " +
        "JOIN SYSTEM_.SYS_VIEWS_ v ON t.TABLE_ID = v.VIEW_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? " +
        "ORDER BY t.TABLE_NAME";
    
    public static final String GET_PROCEDURES = 
        "SELECT p.PROC_NAME, p.PROC_OID, p.OBJECT_TYPE, " +
        "       DECODE(p.OBJECT_TYPE, 0, 'PROCEDURE', 1, 'FUNCTION', " +
        "              2, 'TYPESET', p.OBJECT_TYPE) as TYPE_DESC, " +
        "       p.STATUS, p.PARSE " +
        "FROM SYSTEM_.SYS_PROCEDURES_ p " +
        "JOIN SYSTEM_.SYS_USERS_ u ON p.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? " +
        "ORDER BY p.PROC_NAME";
    
    public static final String GET_TRIGGERS = 
        "SELECT tr.TRIGGER_NAME, tr.TRIGGER_OID, " +
        "       tr.EVENT_TYPE, tr.EVENT_TIME, " +
        "       tr.GRANULARITY, tr.IS_ENABLE, " +
        "       t.TABLE_NAME " +
        "FROM SYSTEM_.SYS_TRIGGERS_ tr " +
        "JOIN SYSTEM_.SYS_TABLES_ t ON tr.TABLE_ID = t.TABLE_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? AND t.TABLE_NAME = ? " +
        "ORDER BY tr.TRIGGER_NAME";
    
    public static final String GET_SEQUENCES = 
        "SELECT s.SEQ_NAME, s.SEQ_OID, s.CURRENT_SEQ, " +
        "       s.START_SEQ, s.INCREMENT_SEQ, " +
        "       s.MIN_SEQ, s.MAX_SEQ, s.IS_CYCLE, s.CACHE_SIZE " +
        "FROM SYSTEM_.SYS_TABLES_ t " +
        "JOIN V$SEQ s ON t.TABLE_OID = s.SEQ_OID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = ? AND t.TABLE_TYPE = 'S' " +
        "ORDER BY s.SEQ_NAME";
    
    public static final String GET_TABLESPACES = 
        "SELECT ID, NAME, TYPE, STATE, TOTAL_PAGE_COUNT, " +
        "       ALLOCATED_PAGE_COUNT, EXTENT_PAGE_COUNT " +
        "FROM V$TABLESPACES " +
        "ORDER BY NAME";
    
    public static final String GET_REPLICATION = 
        "SELECT REPLICATION_NAME, HOST_IP, PORT_NO, " +
        "       IS_STARTED, REMOTE_FAULT_DETECT_TIME, " +
        "       GIVE_UP_TIME, PARALLEL_APPLIER_COUNT " +
        "FROM SYSTEM_.SYS_REPLICATIONS_ " +
        "ORDER BY REPLICATION_NAME";
    
    public static final String GET_SESSIONS = 
        "SELECT ID, TRANS_ID, TASK_STATE, COMM_NAME, " +
        "       CLIENT_PID, CLIENT_TYPE, CLIENT_APP_INFO, " +
        "       DB_USERNAME, QUERY " +
        "FROM V$SESSION " +
        "ORDER BY ID";
    
    public static final String GET_TABLE_DDL = 
        "SELECT DBMS_METADATA.GET_DDL('TABLE', '%s', '%s') FROM DUAL";
    
    public static final String GET_VIEW_DDL = 
        "SELECT VIEW_TEXT FROM SYSTEM_.SYS_VIEWS_ v " +
        "JOIN SYSTEM_.SYS_TABLES_ t ON v.VIEW_ID = t.TABLE_ID " +
        "JOIN SYSTEM_.SYS_USERS_ u ON t.USER_ID = u.USER_ID " +
        "WHERE u.USER_NAME = '%s' AND t.TABLE_NAME = '%s'";
    
    public static final String GET_VERSION = 
        "SELECT PRODUCT_VERSION FROM V$VERSION";
    
    public static final String CHECK_ALTIBASE = 
        "SELECT PRODUCT_VERSION FROM V$VERSION";
}
