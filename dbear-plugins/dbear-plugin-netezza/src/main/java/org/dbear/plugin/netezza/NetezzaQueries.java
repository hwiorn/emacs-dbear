package org.dbear.plugin.netezza;

public class NetezzaQueries {
    public static final String LIST_SCHEMAS = "SELECT SCHEMA AS schema_name, OWNER AS comment FROM _V_SCHEMA WHERE OBJTYPE = 'SCHEMA' ORDER BY SCHEMA";
    public static final String LIST_TABLES = "SELECT TABLENAME AS table_name, DESCRIPTION AS comment, OWNER AS owner, RELTUPLES AS size FROM _V_TABLE WHERE SCHEMA = ? ORDER BY TABLENAME";
    public static final String LIST_VIEWS = "SELECT VIEWNAME AS view_name, DESCRIPTION AS comment, OWNER AS owner, DEFINITION AS definition FROM _V_VIEW WHERE SCHEMA = ? ORDER BY VIEWNAME";
    public static final String LIST_COLUMNS = "SELECT ATTNAME AS column_name, FORMAT_TYPE AS data_type, CASE WHEN ATTNOTNULL THEN 'NO' ELSE 'YES' END AS is_nullable, DEFVAL AS default_value, DESCRIPTION AS comment, ATTNUM AS ordinal_position FROM _V_RELATION_COLUMN WHERE SCHEMA = ? AND NAME = ? ORDER BY ATTNUM";
    public static final String LIST_INDEXES = "SELECT IDXNAME AS index_name, CASE WHEN IDXTYPE = 'UNIQUE' THEN 1 ELSE 0 END AS is_unique, 0 AS is_primary, NULL AS definition, NULL AS comment FROM _V_TABLE_INDEX WHERE SCHEMA = ? AND TABLENAME = ? ORDER BY IDXNAME";
    public static final String GET_PRIMARY_KEY = "SELECT ATTNAME AS column_name, CONNAME AS constraint_name FROM _V_RELATION_KEYDATA WHERE SCHEMA = ? AND RELATION = ? AND CONTYPE = 'p' ORDER BY CONSEQ";
    public static final String LIST_FOREIGN_KEYS = "SELECT CONNAME AS constraint_name, ATTNAME AS column_name, REFSCHEMA AS foreign_schema, REFTABLE AS foreign_table, REFATTNAME AS foreign_column, 'NO ACTION' AS on_update, 'NO ACTION' AS on_delete FROM _V_RELATION_KEYDATA WHERE SCHEMA = ? AND RELATION = ? AND CONTYPE = 'f' ORDER BY CONNAME, CONSEQ";
    public static final String LIST_PROCEDURES = "SELECT PRONAME AS procedure_name, RESULT AS return_type, ARGUMENTS AS arguments, DESCRIPTION AS comment, CASE WHEN RESULT IS NOT NULL THEN 'FUNCTION' ELSE 'PROCEDURE' END AS procedure_type FROM _V_PROCEDURE WHERE SCHEMA = ? ORDER BY PRONAME";
    public static final String LIST_SEQUENCES = "SELECT SEQNAME AS sequence_name, DESCRIPTION AS comment FROM _V_SEQUENCE WHERE SCHEMA = ? ORDER BY SEQNAME";
    public static final String GET_TABLE_DDL = "SELECT DEFINITION FROM _V_TABLE_DIST_MAP WHERE SCHEMA = ? AND TABLENAME = ?";
}
