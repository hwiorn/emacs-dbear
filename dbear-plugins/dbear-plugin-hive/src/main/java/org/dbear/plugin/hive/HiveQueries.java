package org.dbear.plugin.hive;

public class HiveQueries {

    public static final String LIST_SCHEMAS = 
        "SHOW DATABASES";

    public static final String LIST_TABLES = 
        "SHOW TABLES IN `%s`";

    public static final String LIST_VIEWS = 
        "SHOW VIEWS IN `%s`";

    public static final String LIST_COLUMNS = 
        "DESCRIBE `%s`.`%s`";

    public static final String LIST_COLUMNS_FORMATTED = 
        "DESCRIBE FORMATTED `%s`.`%s`";

    public static final String LIST_INDEXES = 
        "SHOW INDEX ON `%s`.`%s`";

    public static final String GET_PRIMARY_KEY = 
        "SELECT '' AS column_name, " +
        "       '' AS constraint_name " +
        "WHERE 1 = 0";

    public static final String LIST_FOREIGN_KEYS = 
        "SELECT '' AS constraint_name, " +
        "       '' AS column_name, " +
        "       '' AS foreign_schema, " +
        "       '' AS foreign_table, " +
        "       '' AS foreign_column, " +
        "       '' AS on_update, " +
        "       '' AS on_delete " +
        "WHERE 1 = 0";

    public static final String LIST_PROCEDURES = 
        "SHOW FUNCTIONS";

    public static final String LIST_SEQUENCES = 
        "SELECT '' AS sequence_name, " +
        "       '' AS comment " +
        "WHERE 1 = 0";

    public static final String GET_TABLE_DDL = 
        "SHOW CREATE TABLE `%s`.`%s`";

    public static final String LIST_PARTITIONS = 
        "SHOW PARTITIONS `%s`.`%s`";

    public static final String GET_TABLE_PROPERTIES = 
        "SHOW TBLPROPERTIES `%s`.`%s`";

    public static final String DESCRIBE_DATABASE = 
        "DESCRIBE DATABASE `%s`";
}
