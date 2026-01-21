package org.dbear.plugin.teradata;

public class TeradataQueries {
    public static final String LIST_SCHEMAS = "SELECT TRIM(DatabaseName) AS schema_name, CommentString AS comment FROM DBC.DatabasesV WHERE DBKind = 'D' ORDER BY DatabaseName";
    public static final String LIST_TABLES = "SELECT TRIM(TableName) AS table_name, CommentString AS comment, TRIM(CreatorName) AS owner, NULL AS size FROM DBC.TablesV WHERE DatabaseName = ? AND TableKind = 'T' ORDER BY TableName";
    public static final String LIST_VIEWS = "SELECT TRIM(TableName) AS view_name, CommentString AS comment, TRIM(CreatorName) AS owner, RequestText AS definition FROM DBC.TablesV WHERE DatabaseName = ? AND TableKind = 'V' ORDER BY TableName";
    public static final String LIST_COLUMNS = "SELECT TRIM(ColumnName) AS column_name, TRIM(ColumnType) AS data_type, CASE WHEN Nullable = 'Y' THEN 'YES' ELSE 'NO' END AS is_nullable, DefaultValue AS default_value, CommentString AS comment, ColumnId AS ordinal_position FROM DBC.ColumnsV WHERE DatabaseName = ? AND TableName = ? ORDER BY ColumnId";
    public static final String LIST_INDEXES = "SELECT TRIM(IndexName) AS index_name, CASE WHEN UniqueFlag = 'Y' THEN 1 ELSE 0 END AS is_unique, 0 AS is_primary, NULL AS definition, NULL AS comment FROM DBC.IndicesV WHERE DatabaseName = ? AND TableName = ? GROUP BY IndexName, UniqueFlag ORDER BY IndexName";
    public static final String GET_PRIMARY_KEY = "SELECT TRIM(ColumnName) AS column_name, TRIM(IndexName) AS constraint_name FROM DBC.IndicesV WHERE DatabaseName = ? AND TableName = ? AND IndexType = 'P' ORDER BY ColumnPosition";
    public static final String LIST_FOREIGN_KEYS = "SELECT TRIM(IndexName) AS constraint_name, TRIM(ChildKeyColumn) AS column_name, TRIM(ParentDB) AS foreign_schema, TRIM(ParentTable) AS foreign_table, TRIM(ParentKeyColumn) AS foreign_column, 'NO ACTION' AS on_update, 'NO ACTION' AS on_delete FROM DBC.All_RI_ChildrenV WHERE ChildDB = ? AND ChildTable = ? ORDER BY IndexName";
    public static final String LIST_PROCEDURES = "SELECT TRIM(ProcedureName) AS procedure_name, NULL AS return_type, NULL AS arguments, CommentString AS comment, 'PROCEDURE' AS procedure_type FROM DBC.TablesV WHERE DatabaseName = ? AND TableKind = 'P' ORDER BY ProcedureName";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SHOW TABLE " + "?.?";
}
