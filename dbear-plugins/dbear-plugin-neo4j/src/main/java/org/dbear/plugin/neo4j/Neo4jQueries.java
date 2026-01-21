package org.dbear.plugin.neo4j;

public class Neo4jQueries {
    public static final String LIST_SCHEMAS = "CALL db.labels() YIELD label RETURN DISTINCT 'default' AS schema_name, NULL AS comment";
    public static final String LIST_TABLES = "CALL db.labels() YIELD label RETURN label AS table_name, NULL AS comment, NULL AS owner, NULL AS size ORDER BY label";
    public static final String LIST_VIEWS = "SELECT '' AS view_name, '' AS comment, '' AS owner, '' AS definition WHERE 1=0";
    public static final String LIST_COLUMNS = "CALL db.schema.nodeTypeProperties() YIELD nodeLabels, propertyName, propertyTypes WHERE ? IN nodeLabels RETURN propertyName AS column_name, propertyTypes[0] AS data_type, 'YES' AS is_nullable, NULL AS default_value, NULL AS comment, 0 AS ordinal_position ORDER BY propertyName";
    public static final String LIST_INDEXES = "SHOW INDEXES YIELD name, labelsOrTypes, properties, type, uniqueness WHERE ? IN labelsOrTypes RETURN name AS index_name, CASE WHEN uniqueness = 'UNIQUE' THEN 1 ELSE 0 END AS is_unique, 0 AS is_primary, properties AS definition, NULL AS comment ORDER BY name";
    public static final String GET_PRIMARY_KEY = "SELECT '' AS column_name, '' AS constraint_name WHERE 1=0";
    public static final String LIST_FOREIGN_KEYS = "SELECT '' AS constraint_name, '' AS column_name, '' AS foreign_schema, '' AS foreign_table, '' AS foreign_column, '' AS on_update, '' AS on_delete WHERE 1=0";
    public static final String LIST_PROCEDURES = "SHOW PROCEDURES YIELD name, signature, description RETURN name AS procedure_name, NULL AS return_type, signature AS arguments, description AS comment, 'PROCEDURE' AS procedure_type ORDER BY name";
    public static final String LIST_SEQUENCES = "SELECT '' AS sequence_name, '' AS comment WHERE 1=0";
    public static final String GET_TABLE_DDL = "SELECT '' AS ddl WHERE 1=0";
}
