package org.dbear.plugin.db2zos;

public class DB2zosQueries {

    public static final String LIST_SCHEMAS = 
        "SELECT DISTINCT CREATOR AS schema_name, " +
        "       NULL AS comment " +
        "FROM SYSIBM.SYSTABLES " +
        "WHERE CREATOR NOT LIKE 'SYS%' " +
        "  AND CREATOR NOT IN ('SQLJ') " +
        "ORDER BY CREATOR";

    public static final String LIST_TABLES = 
        "SELECT NAME AS table_name, " +
        "       REMARKS AS comment, " +
        "       CREATOR AS owner, " +
        "       CARDF AS size " +
        "FROM SYSIBM.SYSTABLES " +
        "WHERE CREATOR = ? " +
        "  AND TYPE = 'T' " +
        "ORDER BY NAME";

    public static final String LIST_VIEWS = 
        "SELECT t.NAME AS view_name, " +
        "       t.REMARKS AS comment, " +
        "       t.CREATOR AS owner, " +
        "       v.TEXT AS definition " +
        "FROM SYSIBM.SYSTABLES t " +
        "LEFT JOIN SYSIBM.SYSVIEWS v ON t.CREATOR = v.CREATOR AND t.NAME = v.NAME " +
        "WHERE t.CREATOR = ? " +
        "  AND t.TYPE = 'V' " +
        "ORDER BY t.NAME";

    public static final String LIST_COLUMNS = 
        "SELECT NAME AS column_name, " +
        "       COLTYPE AS data_type, " +
        "       CASE WHEN NULLS = 'Y' THEN 'YES' ELSE 'NO' END AS is_nullable, " +
        "       DEFAULT AS default_value, " +
        "       REMARKS AS comment, " +
        "       COLNO AS ordinal_position " +
        "FROM SYSIBM.SYSCOLUMNS " +
        "WHERE TBCREATOR = ? " +
        "  AND TBNAME = ? " +
        "ORDER BY COLNO";

    public static final String LIST_INDEXES = 
        "SELECT NAME AS index_name, " +
        "       CASE WHEN UNIQUERULE = 'U' OR UNIQUERULE = 'P' THEN 1 ELSE 0 END AS is_unique, " +
        "       CASE WHEN UNIQUERULE = 'P' THEN 1 ELSE 0 END AS is_primary, " +
        "       NULL AS definition, " +
        "       REMARKS AS comment " +
        "FROM SYSIBM.SYSINDEXES " +
        "WHERE TBCREATOR = ? " +
        "  AND TBNAME = ? " +
        "ORDER BY NAME";

    public static final String GET_PRIMARY_KEY = 
        "SELECT k.COLNAME AS column_name, " +
        "       r.RELNAME AS constraint_name " +
        "FROM SYSIBM.SYSRELS r " +
        "JOIN SYSIBM.SYSFOREIGNKEYS k ON r.CREATOR = k.CREATOR AND r.RELNAME = k.RELNAME " +
        "WHERE r.CREATOR = ? " +
        "  AND r.TBNAME = ? " +
        "  AND r.RELTYPE = 'P' " +
        "ORDER BY k.COLSEQ";

    public static final String LIST_FOREIGN_KEYS = 
        "SELECT r.RELNAME AS constraint_name, " +
        "       k.COLNAME AS column_name, " +
        "       r.REFTBCREATOR AS foreign_schema, " +
        "       r.REFTBNAME AS foreign_table, " +
        "       NULL AS foreign_column, " +
        "       r.DELETERULE AS on_delete, " +
        "       'NO ACTION' AS on_update " +
        "FROM SYSIBM.SYSRELS r " +
        "JOIN SYSIBM.SYSFOREIGNKEYS k ON r.CREATOR = k.CREATOR AND r.RELNAME = k.RELNAME " +
        "WHERE r.CREATOR = ? " +
        "  AND r.TBNAME = ? " +
        "  AND r.RELTYPE = 'F' " +
        "ORDER BY r.RELNAME, k.COLSEQ";

    public static final String LIST_PROCEDURES = 
        "SELECT NAME AS procedure_name, " +
        "       RESULT_SETS AS return_type, " +
        "       PARM_COUNT AS arguments, " +
        "       REMARKS AS comment, " +
        "       ROUTINETYPE AS procedure_type " +
        "FROM SYSIBM.SYSROUTINES " +
        "WHERE SCHEMA = ? " +
        "ORDER BY NAME";

    public static final String LIST_SEQUENCES = 
        "SELECT NAME AS sequence_name, " +
        "       REMARKS AS comment " +
        "FROM SYSIBM.SYSSEQUENCES " +
        "WHERE SCHEMA = ? " +
        "ORDER BY NAME";

    public static final String GET_TABLE_DDL = 
        "SELECT 'CREATE TABLE ' || CREATOR || '.' || NAME AS ddl " +
        "FROM SYSIBM.SYSTABLES " +
        "WHERE CREATOR = ? " +
        "  AND NAME = ?";

    public static final String LIST_TABLESPACES = 
        "SELECT NAME AS tablespace_name, " +
        "       DBNAME AS database_name, " +
        "       PARTITIONS, " +
        "       PGSIZE " +
        "FROM SYSIBM.SYSTABLESPACE " +
        "WHERE DBNAME = ? " +
        "ORDER BY NAME";

    public static final String LIST_STOGROUPS = 
        "SELECT NAME AS stogroup_name, " +
        "       VCATNAME " +
        "FROM SYSIBM.SYSSTOGROUP " +
        "ORDER BY NAME";
}
