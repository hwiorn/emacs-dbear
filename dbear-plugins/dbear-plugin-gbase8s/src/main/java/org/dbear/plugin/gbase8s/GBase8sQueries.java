package org.dbear.plugin.gbase8s;

public class GBase8sQueries {

    public static final String LIST_SCHEMAS = 
        "SELECT TRIM(name) AS schema_name, " +
        "       NULL AS comment " +
        "FROM sysmaster:sysdatabases " +
        "WHERE name NOT IN ('sysmaster', 'sysutils', 'sysuser', 'sysadmin') " +
        "ORDER BY name";

    public static final String LIST_TABLES = 
        "SELECT TRIM(tabname) AS table_name, " +
        "       NULL AS comment, " +
        "       TRIM(owner) AS owner, " +
        "       NULL AS size " +
        "FROM systables " +
        "WHERE tabtype = 'T' " +
        "  AND tabid >= 100 " +
        "ORDER BY tabname";

    public static final String LIST_VIEWS = 
        "SELECT TRIM(tabname) AS view_name, " +
        "       NULL AS comment, " +
        "       TRIM(owner) AS owner, " +
        "       viewtext AS definition " +
        "FROM systables t " +
        "JOIN sysviews v ON t.tabid = v.tabid " +
        "WHERE t.tabtype = 'V' " +
        "ORDER BY tabname";

    public static final String LIST_COLUMNS = 
        "SELECT TRIM(c.colname) AS column_name, " +
        "       CASE c.coltype " +
        "           WHEN 0 THEN 'CHAR' " +
        "           WHEN 1 THEN 'SMALLINT' " +
        "           WHEN 2 THEN 'INTEGER' " +
        "           WHEN 3 THEN 'FLOAT' " +
        "           WHEN 4 THEN 'SMALLFLOAT' " +
        "           WHEN 5 THEN 'DECIMAL' " +
        "           WHEN 6 THEN 'SERIAL' " +
        "           WHEN 7 THEN 'DATE' " +
        "           WHEN 8 THEN 'MONEY' " +
        "           WHEN 10 THEN 'DATETIME' " +
        "           WHEN 11 THEN 'BYTE' " +
        "           WHEN 12 THEN 'TEXT' " +
        "           WHEN 13 THEN 'VARCHAR' " +
        "           WHEN 14 THEN 'INTERVAL' " +
        "           WHEN 15 THEN 'NCHAR' " +
        "           WHEN 16 THEN 'NVARCHAR' " +
        "           WHEN 17 THEN 'INT8' " +
        "           WHEN 18 THEN 'SERIAL8' " +
        "           WHEN 40 THEN 'LVARCHAR' " +
        "           WHEN 41 THEN 'BOOLEAN' " +
        "           WHEN 52 THEN 'BIGINT' " +
        "           WHEN 53 THEN 'BIGSERIAL' " +
        "           ELSE 'UNKNOWN' " +
        "       END AS data_type, " +
        "       CASE WHEN MOD(c.coltype, 256) > 0 THEN 'YES' ELSE 'NO' END AS is_nullable, " +
        "       d.default AS default_value, " +
        "       NULL AS comment, " +
        "       c.colno AS ordinal_position " +
        "FROM syscolumns c " +
        "JOIN systables t ON c.tabid = t.tabid " +
        "LEFT JOIN sysdefaults d ON c.tabid = d.tabid AND c.colno = d.colno " +
        "WHERE TRIM(t.tabname) = ? " +
        "ORDER BY c.colno";

    public static final String LIST_INDEXES = 
        "SELECT TRIM(i.idxname) AS index_name, " +
        "       CASE WHEN i.idxtype = 'U' THEN 1 ELSE 0 END AS is_unique, " +
        "       CASE WHEN c.constrtype = 'P' THEN 1 ELSE 0 END AS is_primary, " +
        "       NULL AS definition, " +
        "       NULL AS comment " +
        "FROM sysindexes i " +
        "JOIN systables t ON i.tabid = t.tabid " +
        "LEFT JOIN sysconstraints c ON i.idxname = c.idxname " +
        "WHERE TRIM(t.tabname) = ? " +
        "ORDER BY i.idxname";

    public static final String GET_PRIMARY_KEY = 
        "SELECT TRIM(col.colname) AS column_name, " +
        "       TRIM(c.constrname) AS constraint_name " +
        "FROM sysconstraints c " +
        "JOIN systables t ON c.tabid = t.tabid " +
        "JOIN sysindexes i ON c.idxname = i.idxname " +
        "JOIN syscolumns col ON t.tabid = col.tabid " +
        "WHERE c.constrtype = 'P' " +
        "  AND TRIM(t.tabname) = ? " +
        "  AND col.colno IN (i.part1, i.part2, i.part3, i.part4, i.part5, i.part6, i.part7, i.part8) " +
        "ORDER BY col.colno";

    public static final String LIST_FOREIGN_KEYS = 
        "SELECT TRIM(r.constrname) AS constraint_name, " +
        "       TRIM(c1.colname) AS column_name, " +
        "       NULL AS foreign_schema, " +
        "       TRIM(t2.tabname) AS foreign_table, " +
        "       TRIM(c2.colname) AS foreign_column, " +
        "       'NO ACTION' AS on_update, " +
        "       'NO ACTION' AS on_delete " +
        "FROM sysreferences ref " +
        "JOIN sysconstraints r ON ref.constrid = r.constrid " +
        "JOIN sysconstraints p ON ref.primary = p.constrid " +
        "JOIN systables t1 ON r.tabid = t1.tabid " +
        "JOIN systables t2 ON p.tabid = t2.tabid " +
        "JOIN sysindexes i1 ON r.idxname = i1.idxname " +
        "JOIN sysindexes i2 ON p.idxname = i2.idxname " +
        "JOIN syscolumns c1 ON t1.tabid = c1.tabid AND c1.colno = i1.part1 " +
        "JOIN syscolumns c2 ON t2.tabid = c2.tabid AND c2.colno = i2.part1 " +
        "WHERE TRIM(t1.tabname) = ? " +
        "ORDER BY r.constrname";

    public static final String LIST_PROCEDURES = 
        "SELECT TRIM(procname) AS procedure_name, " +
        "       NULL AS return_type, " +
        "       NULL AS arguments, " +
        "       NULL AS comment, " +
        "       CASE isproc WHEN 't' THEN 'PROCEDURE' ELSE 'FUNCTION' END AS procedure_type " +
        "FROM sysprocedures " +
        "WHERE mode = 'O' " +
        "ORDER BY procname";

    public static final String LIST_SEQUENCES = 
        "SELECT TRIM(tabname) AS sequence_name, " +
        "       NULL AS comment " +
        "FROM systables " +
        "WHERE tabtype = 'Q' " +
        "ORDER BY tabname";

    public static final String GET_TABLE_DDL = 
        "SELECT 'CREATE TABLE ' || TRIM(tabname) || ' (' || " +
        "       '-- Use dbschema utility for full DDL' || ')' AS ddl " +
        "FROM systables " +
        "WHERE TRIM(tabname) = ?";
}
