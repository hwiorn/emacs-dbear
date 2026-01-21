package org.dbear.plugin.splicemachine;

public class SpliceMachineQueries {
    public static final String LIST_SCHEMAS = "SELECT SCHEMANAME AS schema_name, NULL AS comment FROM SYS.SYSSCHEMAS WHERE SCHEMANAME NOT LIKE 'SYS%' ORDER BY SCHEMANAME";
    public static final String LIST_TABLES = "SELECT TABLENAME AS table_name, NULL AS comment, NULL AS owner, NULL AS size FROM SYS.SYSTABLES t JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID WHERE s.SCHEMANAME = ? AND t.TABLETYPE = 'T' ORDER BY TABLENAME";
    public static final String LIST_VIEWS = "SELECT TABLENAME AS view_name, NULL AS comment, NULL AS owner, NULL AS definition FROM SYS.SYSTABLES t JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID WHERE s.SCHEMANAME = ? AND t.TABLETYPE = 'V' ORDER BY TABLENAME";
    public static final String LIST_COLUMNS = "SELECT COLUMNNAME AS column_name, COLUMNDATATYPE AS data_type, CASE WHEN AUTOINCREMENTINC IS NULL THEN 'YES' ELSE 'NO' END AS is_nullable, COLUMNDEFAULT AS default_value, NULL AS comment, COLUMNNUMBER AS ordinal_position FROM SYS.SYSCOLUMNS c JOIN SYS.SYSTABLES t ON c.REFERENCEID = t.TABLEID JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID WHERE s.SCHEMANAME = ? AND t.TABLENAME = ? ORDER BY COLUMNNUMBER";
    public static final String LIST_INDEXES = "SELECT CONGLOMERATENAME AS index_name, CASE WHEN ISINDEX THEN 0 ELSE 1 END AS is_unique, 0 AS is_primary, NULL AS definition, NULL AS comment FROM SYS.SYSCONGLOMERATES c JOIN SYS.SYSTABLES t ON c.TABLEID = t.TABLEID JOIN SYS.SYSSCHEMAS s ON t.SCHEMAID = s.SCHEMAID WHERE s.SCHEMANAME = ? AND t.TABLENAME = ? AND c.ISINDEX = true ORDER BY CONGLOMERATENAME";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT ALIAS AS procedure_name, NULL AS return_type, NULL AS arguments, NULL AS comment, ALIASTYPE AS procedure_type FROM SYS.SYSALIASES a JOIN SYS.SYSSCHEMAS s ON a.SCHEMAID = s.SCHEMAID WHERE s.SCHEMANAME = ? AND a.ALIASTYPE IN ('P', 'F') ORDER BY ALIAS";
    public static final String LIST_SEQUENCES = "SELECT SEQUENCENAME AS sequence_name, NULL AS comment FROM SYS.SYSSEQUENCES sq JOIN SYS.SYSSCHEMAS s ON sq.SCHEMAID = s.SCHEMAID WHERE s.SCHEMANAME = ? ORDER BY SEQUENCENAME";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
