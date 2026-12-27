package org.dbear.cratedb;

import com.fasterxml.jackson.databind.JsonNode;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.*;
import java.util.regex.Pattern;

import static org.dbear.cratedb.CrateDbConnection.*;

final class CrateDbCatalog {
    private static final Pattern TABLE = Pattern.compile("[a-z][a-z0-9_]{0,62}");
    private static final String COLUMNS = """
        SELECT c.table_name, c.column_name, c.data_type, k.column_name AS key_column
        FROM information_schema.columns AS c
        LEFT JOIN information_schema.key_column_usage AS k
          ON c.table_schema = k.table_schema AND c.table_name = k.table_name AND c.column_name = k.column_name
        WHERE c.table_schema = ?
        """;
    private static final int MAX_COLUMNS = 10_000;

    private CrateDbCatalog() {}

    static void database(String name) throws NoSqlException {
        if (name != null && !name.isEmpty() && !"doc".equals(name)) throw invalid("Expected CrateDB schema doc");
    }

    static Set<String> tables(CrateDbConnection conn, String table) throws NoSqlException {
        String sql = COLUMNS + (table == null ? "" : " AND c.table_name = ?") + " LIMIT " + (MAX_COLUMNS + 1);
        var args = table == null ? List.of("doc") : List.of("doc", table);
        var rows = conn.rows(sql, args, "table_name", "column_name", "data_type", "key_column");
        if (rows.size() > MAX_COLUMNS) throw new NoSqlException("CATALOG_LIMIT", "CrateDB catalog is too large");
        Map<String, List<JsonNode>> grouped = new TreeMap<>();
        for (var row : rows) {
            if (!row.get(0).isTextual() || !row.get(1).isTextual() || !row.get(2).isTextual()) throw malformed();
            String name = row.get(0).textValue();
            if (table != null && !table.equals(name)) throw malformed();
            if (TABLE.matcher(name).matches()) grouped.computeIfAbsent(name, k -> new ArrayList<>()).add(row);
        }
        grouped.values().removeIf(columns -> !compatible(columns));
        return grouped.keySet();
    }

    private static boolean compatible(List<JsonNode> columns) {
        if (columns.size() != 2) return false;
        boolean key = false;
        boolean value = false;
        for (var row : columns) {
            if (!"text".equalsIgnoreCase(row.get(2).textValue())) return false;
            if ("id".equals(row.get(1).textValue()) && "id".equals(row.get(3).textValue())) key = true;
            if ("title".equals(row.get(1).textValue()) && row.get(3).isNull()) value = true;
        }
        return key && value;
    }

    static String target(CrateDbConnection conn, String table) throws NoSqlException {
        if (table == null || !TABLE.matcher(table).matches()) throw invalid("Expected a single CrateDB table name");
        if (!tables(conn, table).contains(table)) {
            throw new NoSqlException("UNSUPPORTED", "Expected an existing doc table (id TEXT PRIMARY KEY, title TEXT)");
        }
        // SQL parameters bind values, not identifiers. Only the validated table name is quoted here.
        return "\"doc\".\"" + table + "\"";
    }
}
