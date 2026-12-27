package org.dbear.falkordb;

import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.GraphResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

final class FalkorDBResult {
    private FalkorDBResult() {}

    static GraphResult decode(Object response) throws NoSqlException {
        List<?> parts = list(response);
        if (parts.size() == 1) {
            // Writes without RETURN contain only a statistics array.
            for (Object stat : list(parts.getFirst())) text(stat);
            return GraphResult.of(List.of(), List.of());
        }
        if (parts.size() != 3) throw malformed();
        list(parts.get(2));
        var names = new LinkedHashSet<String>();
        for (Object header : list(parts.getFirst())) {
            var pair = pair(header);
            if (!names.add(text(pair.get(1)))) {
                throw new NoSqlException("DUPLICATE_COLUMN", "Use distinct Cypher column aliases");
            }
        }
        var columns = List.copyOf(names);
        var records = new ArrayList<Map<String, Object>>();
        for (Object item : list(parts.get(1))) {
            var row = list(item);
            if (row.size() != columns.size()) throw malformed();
            var record = new LinkedHashMap<String, Object>();
            for (int i = 0; i < columns.size(); i++) {
                record.put(columns.get(i), scalar(row.get(i)));
            }
            records.add(record);
        }
        return GraphResult.of(records, columns);
    }

    // The compact protocol carries a numeric type tag, even for null values.
    private static Object scalar(Object cell) throws NoSqlException {
        var pair = pair(cell);
        if (!(pair.getFirst() instanceof Long type)) throw malformed();
        Object value = pair.get(1);
        try {
            return switch (Math.toIntExact(type)) {
                case 1 -> null;
                case 2 -> text(value);
                case 3 -> value instanceof Long n ? n : Long.parseLong(text(value));
                case 4 -> switch (text(value)) {
                    case "true" -> true;
                    case "false" -> false;
                    default -> throw malformed();
                };
                case 5 -> Double.parseDouble(text(value));
                default -> throw new NoSqlException("UNSUPPORTED_RESULT",
                    "Unsupported FalkorDB result type " + type + "; return scalar fields instead");
            };
        } catch (ArithmeticException | NumberFormatException e) {
            throw malformed();
        }
    }

    private static List<?> pair(Object value) throws NoSqlException {
        var pair = list(value);
        if (pair.size() != 2) throw malformed();
        return pair;
    }

    private static List<?> list(Object value) throws NoSqlException {
        if (value instanceof List<?> list) return list;
        throw malformed();
    }

    private static String text(Object value) throws NoSqlException {
        if (value instanceof byte[] bytes) return new String(bytes, StandardCharsets.UTF_8);
        if (value instanceof String text) return text;
        throw malformed();
    }

    private static NoSqlException malformed() {
        return new NoSqlException("INVALID_RESPONSE", "Malformed FalkorDB compact query result");
    }
}
