package org.dbear.plugin.influxdb;

public class InfluxDBQueries {
    public static final String LIST_SCHEMAS = "SHOW DATABASES";
    public static final String LIST_TABLES = "SHOW MEASUREMENTS";
    public static final String LIST_VIEWS = "SELECT '' AS view_name, '' AS comment, '' AS owner, '' AS definition WHERE 1=0";
    public static final String LIST_COLUMNS = "SHOW FIELD KEYS FROM ?";
    public static final String LIST_INDEXES = "SELECT '' AS index_name, 0 AS is_unique, 0 AS is_primary, '' AS definition, '' AS comment WHERE 1=0";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SELECT '' AS procedure_name, '' AS return_type, '' AS arguments, '' AS comment, '' AS procedure_type WHERE 1=0";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
