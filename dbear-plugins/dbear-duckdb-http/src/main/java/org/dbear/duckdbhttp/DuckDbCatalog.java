package org.dbear.duckdbhttp;

import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static org.dbear.duckdbhttp.DuckDbHttpConnection.*;

final class DuckDbCatalog {
    private static final Pattern TABLE = Pattern.compile("[a-z][a-z0-9_]{0,62}");
    private static final Pattern DATABASE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,254}");
    private static final String TABLES = """
        SELECT t.database_name, t.table_name
        FROM duckdb_tables() AS t
        JOIN duckdb_constraints() AS k ON t.database_oid = k.database_oid AND t.table_oid = k.table_oid
        JOIN duckdb_columns() AS c ON t.database_oid = c.database_oid AND t.table_oid = c.table_oid
        WHERE t.database_name = current_database() AND t.schema_name = 'main'
          AND NOT t.temporary AND NOT t.internal AND t.column_count = 2
          AND k.constraint_type = 'PRIMARY KEY' AND k.constraint_column_names = ['id']
          AND c.column_name IN ('id', 'title') AND c.data_type = 'VARCHAR'
        """;

    private DuckDbCatalog() {}

    static void database(String name) throws NoSqlException {
        if (name != null && !name.isEmpty() && !"main".equals(name)) throw invalid("Expected DuckDB schema main");
    }

    static Map<String, String> tables(DuckDbHttpConnection conn, String table) throws NoSqlException {
        if (table != null && !TABLE.matcher(table).matches()) throw invalid("Expected a single DuckDB table name");
        String sql = TABLES + (table == null ? "" : " AND t.table_name = '" + table + "'")
            + " GROUP BY t.database_name, t.table_name HAVING count(*) = 2 LIMIT 10001";
        var rows = conn.rows(sql, "database_name", "table_name");
        if (rows.size() > 10_000) throw new NoSqlException("CATALOG_LIMIT", "DuckDB catalog is too large");
        Map<String, String> result = new TreeMap<>();
        for (var row : rows) {
            String db = row.get(0).textValue();
            String name = row.get(1).textValue();
            if (db == null || !DATABASE.matcher(db).matches() || name == null
                    || table != null && !table.equals(name)) throw malformed();
            if (TABLE.matcher(name).matches() && result.put(name, db) != null) throw malformed();
        }
        return result;
    }

    static String target(DuckDbHttpConnection conn, String table) throws NoSqlException {
        if (table == null) throw invalid("A DuckDB table is required");
        String db = tables(conn, table).get(table);
        if (db == null) {
            throw new NoSqlException("UNSUPPORTED",
                "Expected a regular main table (id VARCHAR PRIMARY KEY, title VARCHAR)");
        }
        // Fully qualify the verified catalog so a temporary table cannot shadow it.
        return "\"" + db + "\".\"main\".\"" + table + "\"";
    }
}
