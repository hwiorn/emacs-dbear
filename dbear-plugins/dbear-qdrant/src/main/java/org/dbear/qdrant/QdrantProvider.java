package org.dbear.qdrant;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.Points;
import io.qdrant.client.grpc.SnapshotsService;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider;
import org.pf4j.Extension;

import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

import static io.qdrant.client.PointIdFactory.id;
import static io.qdrant.client.VectorsFactory.vectors;
import static io.qdrant.client.WithPayloadSelectorFactory.enable;

@Extension
public class QdrantProvider implements QdrantExtendedProvider {
    @Override public String getDriverId() { return "qdrant"; }
    @Override public String getDriverName() { return "Qdrant"; }
    @Override public int getDefaultPort() { return 6334; }
    @Override public String getUrlTemplate() { return "qdrant://{host}:{port}"; }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(new MavenArtifact("io.qdrant", "client", "1.12.0"));
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        Map<String, String> options = properties == null ? Map.of() : properties;
        URI endpoint;
        try {
            endpoint = URI.create(url == null ? "" : url);
            if (!"qdrant".equalsIgnoreCase(endpoint.getScheme()) || endpoint.getHost() == null
                    || endpoint.getRawUserInfo() != null || endpoint.getRawQuery() != null
                    || endpoint.getRawFragment() != null || !endpoint.getRawPath().matches("/?")
                    || endpoint.getRawAuthority().endsWith(":") || endpoint.getPort() == 0 || endpoint.getPort() > 65535) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new NoSqlException("INVALID_URL", "Qdrant requires qdrant://host:port without credentials or path");
        }

        boolean ssl = option(options, "ssl");
        boolean allowInsecure = option(options, "allowInsecureAuth");
        int timeoutMs;
        try {
            timeoutMs = Integer.parseInt(options.getOrDefault("timeoutMs", "10000"));
            if (timeoutMs <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new NoSqlException("INVALID_CONFIG", "Qdrant timeoutMs must be a positive integer");
        }

        String apiKey = options.get("apiKey");
        if (apiKey == null || apiKey.isBlank()) apiKey = options.get("api-key");
        if (apiKey == null || apiKey.isBlank()) apiKey = password;
        boolean authenticated = apiKey != null && !apiKey.isBlank();
        if (authenticated && !ssl) {
            if (!allowInsecure || !"false".equalsIgnoreCase(options.get("ssl"))) {
                throw new NoSqlException("TLS_REQUIRED", "Qdrant API keys require TLS unless explicitly overridden");
            }
            System.getLogger(QdrantProvider.class.getName()).log(System.Logger.Level.WARNING,
                    "Qdrant plaintext authentication explicitly enabled; use only on isolated networks");
        }

        int port = endpoint.getPort() < 0 ? getDefaultPort() : endpoint.getPort();
        try {
            var builder = QdrantGrpcClient.newBuilder(endpoint.getHost(), port, ssl)
                    .withTimeout(Duration.ofMillis(timeoutMs));
            if (authenticated) builder.withApiKey(apiKey.trim());
            var client = new QdrantClient(builder.build());
            return new QdrantConnection(UUID.randomUUID().toString(), getDriverId(), client);
        } catch (RuntimeException e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to initialize Qdrant gRPC transport");
        }
    }

    private static boolean option(Map<String, String> options, String key) throws NoSqlException {
        String value = options.getOrDefault(key, "false");
        if ("true".equalsIgnoreCase(value)) return true;
        if ("false".equalsIgnoreCase(value)) return false;
        throw new NoSqlException("INVALID_CONFIG", "Qdrant " + key + " must be true or false");
    }

    private QdrantClient getClient(NoSqlConnection conn) {
        return ((QdrantConnection) conn).getClient();
    }
    
    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection conn) throws NoSqlException {
        try {
            var collections = getClient(conn).listCollectionsAsync().get();
            return collections.stream()
                .map(name -> {
                    try {
                        return getCollectionInfo(conn, name);
                    } catch (Exception e) {
                        return VectorCollectionInfo.of(name, 0, "unknown");
                    }
                })
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw QdrantConnection.rpcError("LIST_FAILED", e);
        }
    }
    
    @Override
    public void createCollection(NoSqlConnection conn, String name, int dimension, MetricType metricType) throws NoSqlException {
        if (metricType == null) {
            throw new NoSqlException("UNSUPPORTED_METRIC", "Metric type must not be null");
        }
        Collections.Distance distance = switch (metricType) {
            case L2 -> Collections.Distance.Euclid;
            case COSINE -> Collections.Distance.Cosine;
            case INNER_PRODUCT -> Collections.Distance.Dot;
            default -> throw new NoSqlException(
                "UNSUPPORTED_METRIC",
                "Qdrant does not support metric type: " + metricType + " (supported: L2, COSINE, INNER_PRODUCT)"
            );
        };
        try {
            getClient(conn).createCollectionAsync(name,
                Collections.VectorParams.newBuilder()
                    .setSize(dimension)
                    .setDistance(distance)
                    .build()
            ).get();
        } catch (Exception e) {
            throw QdrantConnection.rpcError("CREATE_FAILED", e);
        }
    }
    
    @Override
    public void dropCollection(NoSqlConnection conn, String name) throws NoSqlException {
        try {
            getClient(conn).deleteCollectionAsync(name).get();
        } catch (Exception e) {
            throw QdrantConnection.rpcError("DROP_FAILED", e);
        }
    }
    
    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection conn, String name) throws NoSqlException {
        try {
            var info = getClient(conn).getCollectionInfoAsync(name).get();
            int dimension = (int) info.getConfig().getParams().getVectorsConfig().getParams().getSize();
            String metric = info.getConfig().getParams().getVectorsConfig().getParams().getDistance().name();
            long count = info.getPointsCount();
            return VectorCollectionInfo.of(name, dimension, metric, count, "HNSW");
        } catch (Exception e) {
            throw QdrantConnection.rpcError("DESCRIBE_FAILED", e);
        }
    }
    
    @Override
    public void insert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED_OPERATION",
            "Qdrant does not support atomic insert-only without overwrite; use upsert instead");
    }
    
    @Override
    public void insertBatch(NoSqlConnection conn, String collection, List<String> ids, List<float[]> vectors, List<Map<String, Object>> metadata) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED_OPERATION",
            "Qdrant does not support atomic insert-only without overwrite; use upsert instead");
    }

    private void upsertPoints(NoSqlConnection conn, String collection, List<String> ids, List<float[]> vectors,
                              List<Map<String, Object>> metadata) throws NoSqlException {
        try {
            List<Points.PointStruct> points = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                List<Float> vec = new ArrayList<>();
                for (float v : vectors.get(i)) vec.add(v);
                
                Points.PointStruct.Builder pointBuilder = Points.PointStruct.newBuilder()
                    .setId(toPointId(ids.get(i)))
                    .setVectors(vectors(vec));
                if (metadata != null && i < metadata.size() && metadata.get(i) != null) {
                    for (Map.Entry<String, Object> entry : metadata.get(i).entrySet()) {
                        if (entry.getKey() != null) {
                            pointBuilder.putPayload(entry.getKey(), toQdrantValue(entry.getValue()));
                        }
                    }
                }
                
                points.add(pointBuilder.build());
            }
            
            getClient(conn).upsertAsync(collection, points).get();
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw QdrantConnection.rpcError("UPSERT_FAILED", e);
        }
    }
    
    private Points.PointId toPointId(String rawId) throws NoSqlException {
        if (rawId == null || rawId.isEmpty()) {
            throw new NoSqlException("INVALID_ID", "Qdrant point ID must be an unsigned 64-bit integer or canonical UUID");
        }
        boolean isCanonicalUnsignedInt = "0".equals(rawId)
            || (rawId.charAt(0) >= '1' && rawId.charAt(0) <= '9'
                && rawId.chars().allMatch(c -> c >= '0' && c <= '9'));
        if (isCanonicalUnsignedInt) {
            try {
                return Points.PointId.newBuilder()
                    .setNum(Long.parseUnsignedLong(rawId))
                    .build();
            } catch (NumberFormatException e) {
                throw new NoSqlException("INVALID_ID",
                    "Qdrant unsigned integer point ID out of 64-bit range: '" + rawId + "'");
            }
        }
        if (rawId.length() == 36) {
            try {
                UUID parsed = UUID.fromString(rawId);
                if (parsed.toString().equalsIgnoreCase(rawId)) {
                    return id(parsed);
                }
            } catch (IllegalArgumentException ignored) {
                // Fall through to INVALID_ID error
            }
        }
        throw new NoSqlException("INVALID_ID",
            "Qdrant point ID must be an unsigned 64-bit integer or canonical UUID: '" + rawId + "'");
    }

    private String pointIdToString(Points.PointId pointId) {
        if (pointId == null) {
            return null;
        }
        return pointId.hasNum()
            ? Long.toUnsignedString(pointId.getNum())
            : pointId.getUuid();
    }
    
    @Override
    public void upsert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException {
        upsertPoints(conn, collection, List.of(id), List.of(vector), metadata != null ? List.of(metadata) : null);
    }
    
    @Override
    public VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK) throws NoSqlException {
        return search(conn, collection, queryVector, topK, null);
    }
    
    @Override
    public VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK, String filterJson) throws NoSqlException {
        try {
            List<Float> vec = new ArrayList<>();
            for (float v : queryVector) vec.add(v);
            
            Points.Filter qdrantFilter = parseFilter(filterJson);
            Points.SearchPoints.Builder searchBuilder = Points.SearchPoints.newBuilder()
                .setCollectionName(collection)
                .addAllVector(vec)
                .setLimit(topK)
                .setWithPayload(enable(true));
            if (qdrantFilter != null) {
                searchBuilder.setFilter(qdrantFilter);
            }
            
            var results = getClient(conn).searchAsync(searchBuilder.build()).get();
            
            List<VectorSearchResult.VectorMatch> matches = results.stream()
                .map(r -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    r.getPayloadMap().forEach((k, v) -> payload.put(k, convertValue(v)));
                    return VectorSearchResult.VectorMatch.of(
                        pointIdToString(r.getId()),
                        r.getScore(),
                        payload
                    );
                })
                .collect(Collectors.toList());
            
            return VectorSearchResult.of(matches);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw QdrantConnection.rpcError("SEARCH_FAILED", e);
        }
    }
    
    @Override
    public void delete(NoSqlConnection conn, String collection, String id) throws NoSqlException {
        delete(conn, collection, List.of(id));
    }
    
    @Override
    public void delete(NoSqlConnection conn, String collection, List<String> ids) throws NoSqlException {
        try {
            List<Points.PointId> pointIds = new ArrayList<>(ids.size());
            for (String rawId : ids) {
                pointIds.add(toPointId(rawId));
            }
            
            getClient(conn).deleteAsync(collection, pointIds).get();
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw QdrantConnection.rpcError("DELETE_FAILED", e);
        }
    }
    
    @Override
    public void createIndex(NoSqlConnection conn, String collection, IndexType indexType, Map<String, Object> params) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Qdrant automatically manages indexes");
    }
    
    @Override
    public void dropIndex(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Qdrant automatically manages indexes");
    }
    
    @Override
    public void createPayloadIndex(NoSqlConnection conn, String collection, String field, 
            String fieldType) throws NoSqlException {
        try {
            Collections.PayloadSchemaType schemaType = switch (fieldType.toLowerCase()) {
                case "keyword", "string" -> Collections.PayloadSchemaType.Keyword;
                case "integer", "int" -> Collections.PayloadSchemaType.Integer;
                case "float", "double" -> Collections.PayloadSchemaType.Float;
                case "bool", "boolean" -> Collections.PayloadSchemaType.Bool;
                case "geo" -> Collections.PayloadSchemaType.Geo;
                case "text" -> Collections.PayloadSchemaType.Text;
                default -> Collections.PayloadSchemaType.Keyword;
            };
            
            getClient(conn).createPayloadIndexAsync(collection, field, schemaType, null, null, null, null).get();
        } catch (Exception e) {
            throw QdrantConnection.rpcError("CREATE_INDEX_FAILED", e);
        }
    }
    
    @Override
    public void deletePayloadIndex(NoSqlConnection conn, String collection, String field) 
            throws NoSqlException {
        try {
            getClient(conn).deletePayloadIndexAsync(collection, field, null, null, null).get();
        } catch (Exception e) {
            throw QdrantConnection.rpcError("DELETE_INDEX_FAILED", e);
        }
    }
    
    @Override
    public ScrollResult scroll(NoSqlConnection conn, String collection, String cursor, int limit, 
            boolean withPayload, boolean withVectors) throws NoSqlException {
        try {
            Points.ScrollPoints.Builder builder = Points.ScrollPoints.newBuilder()
                .setCollectionName(collection)
                .setLimit(limit)
                .setWithPayload(enable(withPayload))
                .setWithVectors(Points.WithVectorsSelector.newBuilder().setEnable(withVectors).build());
            
            if (cursor != null && !cursor.isEmpty()) {
                builder.setOffset(toPointId(cursor));
            }
            
            var response = getClient(conn).scrollAsync(builder.build()).get();
            
            List<Map<String, Object>> points = new ArrayList<>();
            for (var point : response.getResultList()) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("id", pointIdToString(point.getId()));
                if (withPayload) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    point.getPayloadMap().forEach((k, v) -> payload.put(k, convertValue(v)));
                    p.put("payload", payload);
                }
                if (withVectors && point.hasVectors()) {
                    p.put("vectors", point.getVectors().getVector().getDataList());
                }
                points.add(p);
            }
            
            String nextCursor = response.hasNextPageOffset() 
                ? pointIdToString(response.getNextPageOffset()) 
                : null;
            
            return new ScrollResult(points, nextCursor);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw QdrantConnection.rpcError("SCROLL_FAILED", e);
        }
    }
    
    private Object convertValue(io.qdrant.client.grpc.JsonWithInt.Value value) {
        return switch (value.getKindCase()) {
            case STRING_VALUE -> value.getStringValue();
            case INTEGER_VALUE -> value.getIntegerValue();
            case DOUBLE_VALUE -> value.getDoubleValue();
            case BOOL_VALUE -> value.getBoolValue();
            case LIST_VALUE -> value.getListValue().getValuesList().stream()
                .map(this::convertValue)
                .collect(Collectors.toList());
            case STRUCT_VALUE -> {
                Map<String, Object> map = new LinkedHashMap<>();
                value.getStructValue().getFieldsMap().forEach((k, v) -> map.put(k, convertValue(v)));
                yield map;
            }
            default -> null;
        };
    }
    
    @Override
    public VectorSearchResult recommend(NoSqlConnection conn, String collection, 
            List<String> positiveIds, List<String> negativeIds, int limit) throws NoSqlException {
        try {
            Points.RecommendPoints.Builder builder = Points.RecommendPoints.newBuilder()
                .setCollectionName(collection)
                .setLimit(limit)
                .setWithPayload(enable(true));
            
            for (String pid : positiveIds) {
                builder.addPositive(toPointId(pid));
            }
            
            if (negativeIds != null) {
                for (String nid : negativeIds) {
                    builder.addNegative(toPointId(nid));
                }
            }
            
            var results = getClient(conn).recommendAsync(builder.build()).get();
            
            List<VectorSearchResult.VectorMatch> matches = results.stream()
                .map(r -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    r.getPayloadMap().forEach((k, v) -> payload.put(k, convertValue(v)));
                    return VectorSearchResult.VectorMatch.of(
                        pointIdToString(r.getId()),
                        r.getScore(),
                        payload
                    );
                })
                .collect(Collectors.toList());
            
            return VectorSearchResult.of(matches);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw QdrantConnection.rpcError("RECOMMEND_FAILED", e);
        }
    }
    
    @Override
    public String createSnapshot(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            var response = getClient(conn).createSnapshotAsync(collection).get();
            return response.getName();
        } catch (Exception e) {
            throw QdrantConnection.rpcError("CREATE_SNAPSHOT_FAILED", e);
        }
    }
    
    @Override
    public List<SnapshotInfo> listSnapshots(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            var snapshots = getClient(conn).listSnapshotAsync(collection).get();
            return snapshots.stream()
                .map(s -> new SnapshotInfo(s.getName(), s.getCreationTime().getSeconds(), s.getSize()))
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw QdrantConnection.rpcError("LIST_SNAPSHOTS_FAILED", e);
        }
    }
    
    @Override
    public void deleteSnapshot(NoSqlConnection conn, String collection, String snapshotName) 
            throws NoSqlException {
        try {
            getClient(conn).deleteSnapshotAsync(collection, snapshotName).get();
        } catch (Exception e) {
            throw QdrantConnection.rpcError("DELETE_SNAPSHOT_FAILED", e);
        }
    }
    
    @Override
    public long countPoints(NoSqlConnection conn, String collection, String filter) throws NoSqlException {
        try {
            Points.Filter qdrantFilter = parseFilter(filter);
            var response = getClient(conn).countAsync(collection, qdrantFilter, true, null).get();
            return response;
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw QdrantConnection.rpcError("COUNT_FAILED", e);
        }
    }

    private io.qdrant.client.grpc.JsonWithInt.Value toQdrantValue(Object value) {
        io.qdrant.client.grpc.JsonWithInt.Value.Builder builder =
            io.qdrant.client.grpc.JsonWithInt.Value.newBuilder();
        if (value == null) {
            return builder.setNullValue(io.qdrant.client.grpc.JsonWithInt.NullValue.NULL_VALUE).build();
        }
        if (value instanceof Boolean b) {
            return builder.setBoolValue(b).build();
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return builder.setIntegerValue(((Number) value).longValue()).build();
        }
        if (value instanceof java.math.BigInteger bi) {
            if (bi.compareTo(java.math.BigInteger.valueOf(Long.MIN_VALUE)) < 0
                    || bi.compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
                throw new IllegalArgumentException(
                    "Metadata integer " + bi + " exceeds signed 64-bit range; pass large IDs as strings");
            }
            return builder.setIntegerValue(bi.longValueExact()).build();
        }
        if (value instanceof java.math.BigDecimal bd) {
            try {
                return builder.setIntegerValue(bd.longValueExact()).build();
            } catch (ArithmeticException ignored) {
                if (bd.stripTrailingZeros().scale() <= 0) {
                    throw new IllegalArgumentException(
                        "Metadata integer " + bd.toPlainString() + " exceeds signed 64-bit range; pass large IDs as strings");
                }
                double d = bd.doubleValue();
                if (!Double.isFinite(d)) {
                    throw new IllegalArgumentException("Metadata decimal is not finite: " + bd);
                }
                return builder.setDoubleValue(d).build();
            }
        }
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException("Metadata number is not finite: " + n);
            }
            return builder.setDoubleValue(d).build();
        }
        if (value instanceof String s) {
            return builder.setStringValue(s).build();
        }
        if (value instanceof Collection<?> col) {
            io.qdrant.client.grpc.JsonWithInt.ListValue.Builder listBuilder =
                io.qdrant.client.grpc.JsonWithInt.ListValue.newBuilder();
            for (Object item : col) {
                listBuilder.addValues(toQdrantValue(item));
            }
            return builder.setListValue(listBuilder.build()).build();
        }
        if (value instanceof Map<?, ?> map) {
            io.qdrant.client.grpc.JsonWithInt.Struct.Builder structBuilder =
                io.qdrant.client.grpc.JsonWithInt.Struct.newBuilder();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null) {
                    structBuilder.putFields(entry.getKey().toString(), toQdrantValue(entry.getValue()));
                }
            }
            return builder.setStructValue(structBuilder.build()).build();
        }
        return builder.setStringValue(value.toString()).build();
    }

    @SuppressWarnings("unchecked")
    private Points.Filter parseFilter(String filterJson) throws NoSqlException {
        if (filterJson == null) {
            return null;
        }
        String trimmed = filterJson.trim();
        if (trimmed.isEmpty() || "{}".equals(trimmed)) {
            return null;
        }
        Object parsed;
        try {
            parsed = new SimpleJsonParser(trimmed).parseValue();
        } catch (IllegalArgumentException e) {
            throw new NoSqlException("INVALID_FILTER", "Invalid Qdrant filter JSON: " + e.getMessage());
        }
        if (!(parsed instanceof Map<?, ?> rawMap)) {
            throw new NoSqlException("INVALID_FILTER", "Qdrant filter must be a JSON object");
        }
        Map<String, Object> map = (Map<String, Object>) rawMap;
        if (map.isEmpty()) {
            return null;
        }
        Points.Filter.Builder filterBuilder = Points.Filter.newBuilder();
        boolean hasClauses = map.containsKey("must") || map.containsKey("should") || map.containsKey("must_not");
        if (hasClauses) {
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                String clause = entry.getKey();
                if (!("must".equals(clause) || "should".equals(clause) || "must_not".equals(clause))) {
                    throw new NoSqlException("INVALID_FILTER", "Unsupported filter clause: " + clause);
                }
                if (!(entry.getValue() instanceof List<?> condList)) {
                    throw new NoSqlException("INVALID_FILTER", "Filter clause '" + clause + "' must be a JSON array");
                }
                for (Object item : condList) {
                    if (!(item instanceof Map<?, ?> condMap)) {
                        throw new NoSqlException("INVALID_FILTER", "Filter condition must be a JSON object");
                    }
                    Points.Condition condition = buildCondition((Map<String, Object>) condMap);
                    switch (clause) {
                        case "must" -> filterBuilder.addMust(condition);
                        case "should" -> filterBuilder.addShould(condition);
                        case "must_not" -> filterBuilder.addMustNot(condition);
                    }
                }
            }
        } else {
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                filterBuilder.addMust(buildFieldCondition(entry.getKey(), entry.getValue()));
            }
        }
        return filterBuilder.build();
    }

    @SuppressWarnings("unchecked")
    private Points.Condition buildCondition(Map<String, Object> condMap) throws NoSqlException {
        if (condMap.containsKey("is_null")) {
            if (condMap.size() != 1) {
                throw new NoSqlException("INVALID_FILTER",
                    "Condition with 'is_null' cannot contain additional keys: " + condMap.keySet());
            }
            Object isNullObj = condMap.get("is_null");
            if (isNullObj instanceof Map<?, ?> isNullMap
                    && isNullMap.size() == 1
                    && isNullMap.get("key") instanceof String key
                    && !key.isEmpty()) {
                return Points.Condition.newBuilder()
                    .setIsNull(Points.IsNullCondition.newBuilder().setKey(key).build())
                    .build();
            }
            throw new NoSqlException("INVALID_FILTER", "is_null condition requires {\"key\": \"...\"}");
        }
        if (condMap.containsKey("key")) {
            Object keyObj = condMap.get("key");
            if (!(keyObj instanceof String field) || field.isEmpty()) {
                throw new NoSqlException("INVALID_FILTER", "Condition 'key' must be a non-empty string");
            }
            boolean hasMatch = condMap.containsKey("match");
            boolean hasRange = condMap.containsKey("range");
            if (hasMatch && hasRange) {
                throw new NoSqlException("INVALID_FILTER",
                    "Condition for key '" + field
                    + "' cannot combine both 'match' and 'range'; split into separate must conditions");
            }
            for (String k : condMap.keySet()) {
                if (!"key".equals(k) && !"match".equals(k) && !"range".equals(k)) {
                    throw new NoSqlException("INVALID_FILTER",
                        "Unsupported key '" + k + "' in condition for field '" + field + "'");
                }
            }
            if (hasMatch) {
                Object matchObj = condMap.get("match");
                Object matchVal;
                if (matchObj instanceof Map<?, ?> m) {
                    if (m.size() != 1 || !m.containsKey("value")) {
                        throw new NoSqlException("INVALID_FILTER",
                            "Condition 'match' object for field '" + field + "' must contain only 'value'");
                    }
                    matchVal = m.get("value");
                } else {
                    matchVal = matchObj;
                }
                return buildMatchCondition(field, matchVal);
            }
            if (hasRange) {
                Object rangeObj = condMap.get("range");
                if (!(rangeObj instanceof Map<?, ?> rangeMap)) {
                    throw new NoSqlException("INVALID_FILTER", "Condition 'range' must be a JSON object");
                }
                return buildRangeCondition(field, (Map<String, Object>) rangeMap);
            }
            throw new NoSqlException("INVALID_FILTER", "Condition for key '" + field + "' must specify 'match' or 'range'");
        }
        if (condMap.size() == 1) {
            Map.Entry<String, Object> entry = condMap.entrySet().iterator().next();
            return buildFieldCondition(entry.getKey(), entry.getValue());
        }
        throw new NoSqlException("INVALID_FILTER", "Unsupported filter condition: " + condMap.keySet());
    }

    @SuppressWarnings("unchecked")
    private Points.Condition buildFieldCondition(String field, Object value) throws NoSqlException {
        if (value == null) {
            return Points.Condition.newBuilder()
                .setIsNull(Points.IsNullCondition.newBuilder().setKey(field).build())
                .build();
        }
        if (value instanceof Map<?, ?> rangeMap) {
            return buildRangeCondition(field, (Map<String, Object>) rangeMap);
        }
        return buildMatchCondition(field, value);
    }

    private Points.Condition buildMatchCondition(String field, Object value) throws NoSqlException {
        if (value == null) {
            return Points.Condition.newBuilder()
                .setIsNull(Points.IsNullCondition.newBuilder().setKey(field).build())
                .build();
        }
        Points.Match.Builder matchBuilder = Points.Match.newBuilder();
        if (value instanceof String s) {
            matchBuilder.setKeyword(s);
        } else if (value instanceof Boolean b) {
            matchBuilder.setBoolean(b);
        } else if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            matchBuilder.setInteger(((Number) value).longValue());
        } else {
            throw new NoSqlException("INVALID_FILTER",
                "Unsupported match value type for field '" + field + "': " + value.getClass().getSimpleName());
        }
        return Points.Condition.newBuilder()
            .setField(Points.FieldCondition.newBuilder()
                .setKey(field)
                .setMatch(matchBuilder.build())
                .build())
            .build();
    }

    private Points.Condition buildRangeCondition(String field, Map<String, Object> rangeMap) throws NoSqlException {
        if (rangeMap.isEmpty()) {
            throw new NoSqlException("INVALID_FILTER", "Empty range condition for field '" + field + "'");
        }
        Points.Range.Builder rangeBuilder = Points.Range.newBuilder();
        Set<String> seenOps = new HashSet<>();
        for (Map.Entry<String, Object> entry : rangeMap.entrySet()) {
            if (!(entry.getValue() instanceof Number num)) {
                throw new NoSqlException("INVALID_FILTER",
                    "Range operator '" + entry.getKey() + "' for field '" + field + "' requires a numeric value");
            }
            if (num instanceof Long l) {
                if (l > 9007199254740992L || l < -9007199254740992L) {
                    throw new NoSqlException("INVALID_FILTER",
                        "Range bound " + l + " for field '" + field
                        + "' exceeds 53-bit double precision and cannot be represented exactly in Qdrant range filter");
                }
            }
            double val = num.doubleValue();
            if (!Double.isFinite(val)) {
                throw new NoSqlException("INVALID_FILTER",
                    "Range bound for field '" + field + "' must be a finite number");
            }
            String canonicalOp = switch (entry.getKey()) {
                case "gt", "$gt" -> "gt";
                case "gte", "$gte" -> "gte";
                case "lt", "$lt" -> "lt";
                case "lte", "$lte" -> "lte";
                default -> throw new NoSqlException("INVALID_FILTER",
                    "Unsupported range operator '" + entry.getKey() + "' for field '" + field + "'");
            };
            if (!seenOps.add(canonicalOp)) {
                throw new NoSqlException("INVALID_FILTER",
                    "Duplicate range operator '" + canonicalOp + "' for field '" + field + "'");
            }
            switch (canonicalOp) {
                case "gt" -> rangeBuilder.setGt(val);
                case "gte" -> rangeBuilder.setGte(val);
                case "lt" -> rangeBuilder.setLt(val);
                case "lte" -> rangeBuilder.setLte(val);
            }
        }
        return Points.Condition.newBuilder()
            .setField(Points.FieldCondition.newBuilder()
                .setKey(field)
                .setRange(rangeBuilder.build())
                .build())
            .build();
    }

    private static final class SimpleJsonParser {
        private final String input;
        private int pos;

        SimpleJsonParser(String input) {
            this.input = input;
            this.pos = 0;
        }

        Object parseValue() {
            skipWhitespace();
            Object val = parseAny();
            skipWhitespace();
            if (pos != input.length()) {
                throw new IllegalArgumentException("Unexpected trailing character at index " + pos);
            }
            return val;
        }

        private Object parseAny() {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new IllegalArgumentException("Unexpected end of JSON");
            }
            char c = input.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't', 'f' -> parseBoolean();
                case 'n' -> parseNull();
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield parseNumber();
                    }
                    throw new IllegalArgumentException("Unexpected character '" + c + "' at index " + pos);
                }
            };
        }

        private Map<String, Object> parseObject() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                Object val = parseAny();
                if (map.containsKey(key)) {
                    throw new IllegalArgumentException("Duplicate JSON key '" + key + "'");
                }
                map.put(key, val);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    return map;
                } else {
                    throw new IllegalArgumentException("Expected ',' or '}' at index " + pos);
                }
            }
        }

        private List<Object> parseArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseAny());
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    return list;
                } else {
                    throw new IllegalArgumentException("Expected ',' or ']' at index " + pos);
                }
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (pos >= input.length()) {
                        throw new IllegalArgumentException("Unterminated escape sequence");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > input.length()) {
                                throw new IllegalArgumentException("Invalid unicode escape");
                            }
                            String hex = input.substring(pos, pos + 4);
                            sb.append((char) Integer.parseInt(hex, 16));
                            pos += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid escape '\\" + esc + "'");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string literal");
        }

        private Boolean parseBoolean() {
            if (input.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (input.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            throw new IllegalArgumentException("Invalid boolean at index " + pos);
        }

        private Object parseNull() {
            if (input.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            throw new IllegalArgumentException("Invalid literal at index " + pos);
        }

        private Number parseNumber() {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                pos++;
            }
            boolean isFloat = false;
            if (peek('.')) {
                isFloat = true;
                pos++;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            if (peek('e') || peek('E')) {
                isFloat = true;
                pos++;
                if (peek('+') || peek('-')) {
                    pos++;
                }
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            String numStr = input.substring(start, pos);
            try {
                if (isFloat) {
                    double d = Double.parseDouble(numStr);
                    if (!Double.isFinite(d)) {
                        throw new IllegalArgumentException("Number '" + numStr + "' overflows 64-bit float");
                    }
                    java.math.BigDecimal exact = new java.math.BigDecimal(numStr);
                    if (exact.signum() != 0 && d == 0.0) {
                        throw new IllegalArgumentException("Number '" + numStr + "' underflows 64-bit float to 0");
                    }
                    if (new java.math.BigDecimal(Double.toString(d)).compareTo(exact) != 0) {
                        throw new IllegalArgumentException("Number '" + numStr + "' loses precision in 64-bit float");
                    }
                    return Double.valueOf(d);
                }
                return Long.valueOf(Long.parseLong(numStr));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid number '" + numStr + "'");
            }
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        private boolean peek(char c) {
            return pos < input.length() && input.charAt(pos) == c;
        }

        private void expect(char c) {
            if (!peek(c)) {
                throw new IllegalArgumentException("Expected '" + c + "' at index " + pos);
            }
            pos++;
        }
    }
    
    @Override
    public List<Map<String, Object>> getPoints(NoSqlConnection conn, String collection, List<String> ids, 
            boolean withPayload, boolean withVectors) throws NoSqlException {
        try {
            List<Points.PointId> pointIds = new ArrayList<>(ids.size());
            for (String rawId : ids) {
                pointIds.add(toPointId(rawId));
            }
            
            var response = getClient(conn).retrieveAsync(collection, pointIds, 
                enable(withPayload),
                Points.WithVectorsSelector.newBuilder().setEnable(withVectors).build(),
                null).get();
            
            List<Map<String, Object>> points = new ArrayList<>();
            for (var point : response) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("id", pointIdToString(point.getId()));
                if (withPayload) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    point.getPayloadMap().forEach((k, v) -> payload.put(k, convertValue(v)));
                    p.put("payload", payload);
                }
                if (withVectors && point.hasVectors()) {
                    p.put("vectors", point.getVectors().getVector().getDataList());
                }
                points.add(p);
            }
            
            return points;
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw QdrantConnection.rpcError("GET_POINTS_FAILED", e);
        }
    }
}
