package org.dbear.plugin.informix;

public class InformixQueries {
    public static final String LIST_SCHEMAS = "SELECT TRIM(name) AS schema_name, NULL AS comment FROM sysmaster:sysdatabases WHERE name NOT IN ('sysmaster', 'sysutils', 'sysuser', 'sysadmin') ORDER BY name";
    public static final String LIST_TABLES = "SELECT TRIM(tabname) AS table_name, NULL AS comment, TRIM(owner) AS owner, NULL AS size FROM systables WHERE tabtype = 'T' AND tabid >= 100 ORDER BY tabname";
    public static final String LIST_VIEWS = "SELECT TRIM(tabname) AS view_name, NULL AS comment, TRIM(owner) AS owner, viewtext AS definition FROM systables t JOIN sysviews v ON t.tabid = v.tabid WHERE t.tabtype = 'V' ORDER BY tabname";
    public static final String LIST_COLUMNS = "SELECT TRIM(c.colname) AS column_name, CASE c.coltype WHEN 0 THEN 'CHAR' WHEN 1 THEN 'SMALLINT' WHEN 2 THEN 'INTEGER' WHEN 3 THEN 'FLOAT' WHEN 5 THEN 'DECIMAL' WHEN 7 THEN 'DATE' WHEN 10 THEN 'DATETIME' WHEN 13 THEN 'VARCHAR' ELSE 'UNKNOWN' END AS data_type, 'YES' AS is_nullable, NULL AS default_value, NULL AS comment, c.colno AS ordinal_position FROM syscolumns c JOIN systables t ON c.tabid = t.tabid WHERE TRIM(t.tabname) = ? ORDER BY c.colno";
    public static final String LIST_INDEXES = "SELECT TRIM(i.idxname) AS index_name, CASE WHEN i.idxtype = 'U' THEN 1 ELSE 0 END AS is_unique, 0 AS is_primary, NULL AS definition, NULL AS comment FROM sysindexes i JOIN systables t ON i.tabid = t.tabid WHERE TRIM(t.tabname) = ? ORDER BY i.idxname";
    public static final String GET_PRIMARY_KEY = "SELECT TRIM(col.colname) AS column_name, TRIM(c.constrname) AS constraint_name FROM sysconstraints c JOIN systables t ON c.tabid = t.tabid JOIN sysindexes i ON c.idxname = i.idxname JOIN syscolumns col ON t.tabid = col.tabid WHERE c.constrtype = 'P' AND TRIM(t.tabname) = ? ORDER BY col.colno";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT TRIM(procname) AS procedure_name, NULL AS return_type, NULL AS arguments, NULL AS comment, CASE isproc WHEN 't' THEN 'PROCEDURE' ELSE 'FUNCTION' END AS procedure_type FROM sysprocedures WHERE mode = 'O' ORDER BY procname";
    public static final String LIST_SEQUENCES = "SELECT TRIM(tabname) AS sequence_name, NULL AS comment FROM systables WHERE tabtype = 'Q' ORDER BY tabname";
    public static final String GET_TABLE_DDL = "SELECT 'CREATE TABLE ' || TRIM(tabname) AS ddl FROM systables WHERE TRIM(tabname) = ?";
}
