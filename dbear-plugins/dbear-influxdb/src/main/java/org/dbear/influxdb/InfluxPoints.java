package org.dbear.influxdb;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.Document;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.*;

final class InfluxPoints {
    static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .build();

    private InfluxPoints() {}

    static NoSqlException invalid(String message) {
        return new NoSqlException("INVALID_ARGUMENT", message);
    }

    static NoSqlException malformed() {
        return new NoSqlException("PROTOCOL_ERROR", "Unexpected or ambiguous InfluxDB response");
    }

    // Whitelist the intersection of safe Flux, line protocol, CSV and delete predicate names.
    static String identifier(String name) throws NoSqlException {
        if (name == null || !name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}")) {
            throw invalid("Expected a simple InfluxDB bucket, measurement or point id");
        }
        return name;
    }

    static JsonNode object(String json) throws NoSqlException {
        if (json == null || json.length() > 4096) throw invalid("Expected a small JSON object");
        try {
            var node = JSON.readTree(json);
            if (!node.isObject()) throw invalid("Expected a JSON object");
            return node;
        } catch (JsonProcessingException e) {
            throw invalid("Invalid JSON object");
        }
    }

    static boolean empty(String json) throws NoSqlException {
        return json == null || json.isBlank() || object(json).isEmpty();
    }

    private static Instant timestamp(String text) throws NoSqlException {
        try {
            if (text != null && text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\\.[0-9]{1,9})?Z")) {
                Instant instant = Instant.parse(text);
                if (!instant.isBefore(Instant.EPOCH) && instant.isBefore(Instant.ofEpochSecond(0, Long.MAX_VALUE - 1))) {
                    return instant;
                }
            }
        } catch (DateTimeException e) {
            throw invalid("Invalid InfluxDB timestamp");
        }
        throw invalid("Expected a UTC timestamp within the InfluxDB nanosecond range since 1970");
    }

    record Key(String id, Instant time) {
        String documentId() { return id + "@" + time; }

        String range() {
            return time == null ? "range(start: 0)" : "range(start: " + time + ", stop: " + time.plusNanos(1) + ")";
        }

        String deletePayload(String measurement) {
            // InfluxDB OSS 2.7 deletes both endpoints; only Flux range() has an exclusive stop.
            return JSON.createObjectNode().put("start", time.toString()).put("stop", time.toString())
                .put("predicate", "_measurement=\"" + measurement + "\" AND dbear=\"point\" AND dbear_id=\"" + id + "\"")
                .toString();
        }
    }

    record Point(Key key, double value) {
        Document document() {
            var json = JSON.createObjectNode().put("id", key.id).put("timestamp", key.time.toString()).put("value", value);
            return Document.of(key.documentId(), json.toString());
        }

        String line(String measurement) {
            long nanos = key.time.getEpochSecond() * 1_000_000_000L + key.time.getNano();
            return measurement + ",dbear=point,dbear_id=" + key.id + " value=" + value + " " + nanos;
        }
    }

    static Key filter(String json, boolean exact) throws NoSqlException {
        if (!exact && empty(json)) return new Key(null, null);
        var fields = object(json);
        String id = identifier(fields.path("id").textValue());
        if (!exact && fields.size() == 1) return new Key(id, null);
        if (fields.size() != 2) throw invalid("Expected id and timestamp");
        return new Key(id, timestamp(fields.path("timestamp").textValue()));
    }

    static Key documentId(String value) throws NoSqlException {
        int index = value == null ? -1 : value.indexOf('@');
        if (index < 1) throw invalid("Expected an id@timestamp document key");
        return new Key(identifier(value.substring(0, index)), timestamp(value.substring(index + 1)));
    }

    static Point point(String json) throws NoSqlException {
        var fields = object(json);
        if (fields.size() != 3) throw invalid("Expected only id, timestamp and value");
        return new Point(new Key(identifier(fields.path("id").textValue()),
            timestamp(fields.path("timestamp").textValue())), number(fields.path("value")));
    }

    static double patch(String json) throws NoSqlException {
        var fields = object(json);
        if (fields.size() == 1 && fields.has("$set")) fields = fields.path("$set");
        if (fields.size() != 1) throw invalid("Only value updates are supported");
        return number(fields.path("value"));
    }

    private static double number(JsonNode value) throws NoSqlException {
        double number = value.doubleValue();
        if (!value.isNumber() || !Double.isFinite(number)
                || value.decimalValue().compareTo(BigDecimal.valueOf(number)) != 0) {
            throw invalid("Expected a finite numeric value representable as an InfluxDB float");
        }
        return number;
    }

    // Only our restricted unquoted identifiers, UTC timestamps and floats cross this CSV boundary.
    static List<Map<String, String>> rows(String csv, Set<String> columns, int maxRows) throws NoSqlException {
        List<Map<String, String>> rows = new ArrayList<>();
        String[] header = null;
        String[] types = null;
        for (String line : csv.split("\\r?\\n")) {
            if (line.isEmpty() || line.startsWith("#group,") || line.startsWith("#default,")) continue;
            if (line.startsWith("#datatype,")) {
                if (types != null || header != null) throw malformed();
                types = line.split(",", -1);
                continue;
            }
            String[] cells = line.split(",", -1);
            if (cells.length != columns.size() + 3 || !cells[0].isEmpty()) throw malformed();
            if (header == null) {
                if (!cells[1].equals("result") || !cells[2].equals("table")
                        || !new HashSet<>(Arrays.asList(cells).subList(3, cells.length)).equals(columns)) {
                    throw malformed();
                }
                if (types != null) {
                    if (types.length != cells.length) throw malformed();
                    for (int i = 3; i < cells.length; i++) {
                        String expected = switch (cells[i]) {
                            case "value" -> "double";
                            case "_time" -> "dateTime:RFC3339";
                            default -> "string";
                        };
                        if (!expected.equals(types[i])) throw malformed();
                    }
                }
                header = cells;
                continue;
            }
            if (rows.size() >= maxRows || !cells[2].matches("[0-9]+")) throw malformed();
            Map<String, String> fields = new HashMap<>();
            for (int i = 3; i < cells.length; i++) fields.put(header[i], cells[i]);
            rows.add(fields);
        }
        if (header == null && !csv.isBlank()) throw malformed();
        return rows;
    }

    static List<Point> points(String csv, Key filter, int maxRows) throws NoSqlException {
        var points = new ArrayList<Point>();
        for (var row : rows(csv, Set.of("dbear_id", "_time", "value"), maxRows)) {
            try {
                var key = new Key(identifier(row.get("dbear_id")), timestamp(row.get("_time")));
                String text = row.get("value");
                if (!text.matches("-?[0-9]+(\\.[0-9]+)?([Ee][+-]?[0-9]+)?")) throw malformed();
                double value = Double.parseDouble(text);
                if (!Double.isFinite(value) || (filter.id != null && !filter.id.equals(key.id))
                        || (filter.time != null && !filter.time.equals(key.time))) throw malformed();
                points.add(new Point(key, value));
            } catch (NumberFormatException | NoSqlException e) {
                throw malformed();
            }
        }
        return points;
    }
}
