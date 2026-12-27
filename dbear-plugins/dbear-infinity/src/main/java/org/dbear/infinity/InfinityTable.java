package org.dbear.infinity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider.MetricType;
import org.dbear.plugin.api.nosql.model.VectorCollectionInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.dbear.infinity.InfinityConnection.*;

record InfinityTable(String name, int dimension, MetricType metric) {
    private static final Pattern EMBEDDING = Pattern.compile(
        "(?i)(?:embedding|vector)\\(\\s*float(?:32)?\\s*,\\s*(\\d+)\\s*\\)");

    static InfinityTable define(String name, int dimension, MetricType metric) throws NoSqlException {
        identifier(name);
        if (dimension < 1 || dimension > 16384) throw invalid("Expected 1 to 16384 dimensions");
        if (metric != MetricType.L2 && metric != MetricType.COSINE && metric != MetricType.INNER_PRODUCT) {
            throw new NoSqlException("UNSUPPORTED", "Infinity supports L2, COSINE and INNER_PRODUCT");
        }
        return new InfinityTable(name, dimension, metric);
    }

    String path() { return "/tables/" + name; }

    String metricName() {
        return switch (metric) {
            case COSINE -> "cosine";
            case L2 -> "l2";
            case INNER_PRODUCT -> "ip";
            default -> throw new IllegalStateException("Unsupported Infinity metric");
        };
    }

    // Infinity chooses the metric per query. Persist it in the column name across reconnects.
    String vectorField() { return "dbear_" + metricName(); }

    String scoreField() { return metric == MetricType.L2 ? "_distance" : "_similarity"; }

    ObjectNode definition() {
        ObjectNode body = JSON.createObjectNode().put("create_option", "error");
        var fields = body.putArray("fields");
        fields.addObject().put("name", "dbear_id").put("type", "varchar");
        fields.addObject().put("name", "dbear_meta").put("type", "varchar");
        fields.addObject().put("name", vectorField()).put("type", "vector," + dimension + ",float");
        return body;
    }

    static List<String> names(InfinityConnection conn) throws NoSqlException {
        var catalog = conn.request("GET", "/tables", null);
        var names = alias(catalog, "table_names", "tables");
        // The native HTTP handler omits the array when no tables exist.
        if (names == null) return List.of();
        if (!names.isArray()) throw malformed();
        var result = new ArrayList<String>();
        for (var name : names) {
            if (!name.isTextual()) throw malformed();
            result.add(name.textValue());
        }
        return result;
    }

    static InfinityTable resolve(InfinityConnection conn, String name) throws NoSqlException {
        var table = inspect(conn, name);
        if (table == null) throw new NoSqlException("UNSUPPORTED", "Not a DBear Infinity vector table");
        return table;
    }

    static InfinityTable inspect(InfinityConnection conn, String name) throws NoSqlException {
        var columns = conn.request("GET", "/tables/" + identifier(name) + "/columns", null).path("columns");
        if (!columns.isArray()) throw malformed();
        if (columns.size() != 3) return null;
        if (!column(columns.get(0), "dbear_id") || !column(columns.get(1), "dbear_meta")) return null;
        var vector = columns.get(2);
        var metric = switch (columnValue(vector, "name")) {
            case "dbear_cosine" -> MetricType.COSINE;
            case "dbear_l2" -> MetricType.L2;
            case "dbear_ip" -> MetricType.INNER_PRODUCT;
            default -> null;
        };
        var type = EMBEDDING.matcher(columnValue(vector, "type"));
        if (metric == null || !type.matches() || type.group(1).length() > 5) return null;
        return define(name, Integer.parseInt(type.group(1)), metric);
    }

    private static JsonNode alias(JsonNode object, String nativeKey, String documentedKey) throws NoSqlException {
        var value = object.get(nativeKey);
        var documented = object.get(documentedKey);
        if (value != null && documented != null && !value.equals(documented)) throw malformed();
        return value == null ? documented : value;
    }

    private static String columnValue(JsonNode column, String key) throws NoSqlException {
        // Reject partial or contradictory layouts before treating a table as DBear-managed.
        if (column.has("name") != column.has("type")
                || column.has("column_name") != column.has("column_type")) throw malformed();
        var value = alias(column, key, "column_" + key);
        return value != null && value.isTextual() ? value.textValue() : "";
    }

    private static boolean column(JsonNode column, String name) throws NoSqlException {
        return name.equals(columnValue(column, "name"))
            && "varchar".equalsIgnoreCase(columnValue(column, "type"));
    }

    VectorCollectionInfo info(InfinityConnection conn) throws NoSqlException {
        var info = conn.request("GET", path(), null);
        if (info.has("table_name") && !name.equals(info.get("table_name").textValue())) throw malformed();
        return VectorCollectionInfo.of(name, dimension, metric.name(), info.path("row_count").asLong(-1), null);
    }

    void check(float[] vector) throws NoSqlException {
        if (vector.length != dimension) throw invalid("Infinity vector dimension mismatch");
    }
}
