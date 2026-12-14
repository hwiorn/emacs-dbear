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

import java.util.*;
import java.util.concurrent.ExecutionException;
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
        try {
            String cleanUrl = url.replace("qdrant://", "");
            String[] parts = cleanUrl.split(":");
            String host = parts[0];
            int port = parts.length > 1 ? Integer.parseInt(parts[1]) : 6334;
            
            QdrantGrpcClient.Builder builder = QdrantGrpcClient.newBuilder(host, port, false);
            if (password != null && !password.isEmpty()) {
                builder.withApiKey(password);
            }
            
            QdrantClient client = new QdrantClient(builder.build());
            return new QdrantConnection(UUID.randomUUID().toString(), getDriverId(), client);
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Qdrant: " + e.getMessage());
        }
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
            throw new NoSqlException("LIST_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createCollection(NoSqlConnection conn, String name, int dimension, MetricType metricType) throws NoSqlException {
        try {
            Collections.Distance distance = switch (metricType) {
                case L2 -> Collections.Distance.Euclid;
                case COSINE -> Collections.Distance.Cosine;
                case INNER_PRODUCT -> Collections.Distance.Dot;
                default -> Collections.Distance.Cosine;
            };
            
            getClient(conn).createCollectionAsync(name,
                Collections.VectorParams.newBuilder()
                    .setSize(dimension)
                    .setDistance(distance)
                    .build()
            ).get();
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void dropCollection(NoSqlConnection conn, String name) throws NoSqlException {
        try {
            getClient(conn).deleteCollectionAsync(name).get();
        } catch (Exception e) {
            throw new NoSqlException("DROP_FAILED", e.getMessage());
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
            throw new NoSqlException("DESCRIBE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void insert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException {
        insertBatch(conn, collection, List.of(id), List.of(vector), metadata != null ? List.of(metadata) : null);
    }
    
    @Override
    public void insertBatch(NoSqlConnection conn, String collection, List<String> ids, List<float[]> vectors, List<Map<String, Object>> metadata) throws NoSqlException {
        try {
            List<Points.PointStruct> points = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                List<Float> vec = new ArrayList<>();
                for (float v : vectors.get(i)) vec.add(v);
                
                Points.PointStruct.Builder pointBuilder = Points.PointStruct.newBuilder()
                    .setId(id(UUID.fromString(padUuid(ids.get(i)))))
                    .setVectors(vectors(vec));
                if (metadata != null && i < metadata.size() && metadata.get(i) != null) {
                    for (Map.Entry<String, Object> entry : metadata.get(i).entrySet()) {
                        if (entry.getValue() != null) {
                            pointBuilder.putPayload(entry.getKey(),
                                io.qdrant.client.ValueFactory.value(entry.getValue().toString()));
                        }
                    }
                }
                
                points.add(pointBuilder.build());
            }
            
            getClient(conn).upsertAsync(collection, points).get();
        } catch (Exception e) {
            throw new NoSqlException("INSERT_FAILED", e.getMessage());
        }
    }
    
    private String padUuid(String id) {
        try {
            UUID.fromString(id);
            return id;
        } catch (Exception e) {
            return UUID.nameUUIDFromBytes(id.getBytes()).toString();
        }
    }
    
    @Override
    public void upsert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException {
        insert(conn, collection, id, vector, metadata);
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
            
            var results = getClient(conn).searchAsync(
                Points.SearchPoints.newBuilder()
                    .setCollectionName(collection)
                    .addAllVector(vec)
                    .setLimit(topK)
                    .setWithPayload(enable(true))
                    .build()
            ).get();
            
            List<VectorSearchResult.VectorMatch> matches = results.stream()
                .map(r -> {
                    Map<String, Object> payload = new HashMap<>();
                    r.getPayloadMap().forEach((k, v) -> {
                        switch (v.getKindCase()) {
                            case STRING_VALUE -> payload.put(k, v.getStringValue());
                            case INTEGER_VALUE -> payload.put(k, v.getIntegerValue());
                            case DOUBLE_VALUE -> payload.put(k, v.getDoubleValue());
                            case BOOL_VALUE -> payload.put(k, v.getBoolValue());
                            default -> payload.put(k, v.toString());
                        }
                    });
                    return VectorSearchResult.VectorMatch.of(
                        r.getId().getUuid(),
                        r.getScore(),
                        payload
                    );
                })
                .collect(Collectors.toList());
            
            return VectorSearchResult.of(matches);
        } catch (Exception e) {
            throw new NoSqlException("SEARCH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void delete(NoSqlConnection conn, String collection, String id) throws NoSqlException {
        delete(conn, collection, List.of(id));
    }
    
    @Override
    public void delete(NoSqlConnection conn, String collection, List<String> ids) throws NoSqlException {
        try {
            List<Points.PointId> pointIds = ids.stream()
                .map(id -> id(UUID.fromString(padUuid(id))))
                .collect(Collectors.toList());
            
            getClient(conn).deleteAsync(collection, pointIds).get();
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", e.getMessage());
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
            throw new NoSqlException("CREATE_INDEX_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void deletePayloadIndex(NoSqlConnection conn, String collection, String field) 
            throws NoSqlException {
        try {
            getClient(conn).deletePayloadIndexAsync(collection, field, null, null, null).get();
        } catch (Exception e) {
            throw new NoSqlException("DELETE_INDEX_FAILED", e.getMessage());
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
                builder.setOffset(id(UUID.fromString(cursor)));
            }
            
            var response = getClient(conn).scrollAsync(builder.build()).get();
            
            List<Map<String, Object>> points = new ArrayList<>();
            for (var point : response.getResultList()) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("id", point.getId().getUuid());
                if (withPayload) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    point.getPayloadMap().forEach((k, v) -> payload.put(k, convertValue(v)));
                    p.put("payload", payload);
                }
                points.add(p);
            }
            
            String nextCursor = response.hasNextPageOffset() 
                ? response.getNextPageOffset().getUuid() 
                : null;
            
            return new ScrollResult(points, nextCursor);
        } catch (Exception e) {
            throw new NoSqlException("SCROLL_FAILED", e.getMessage());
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
                builder.addPositive(id(UUID.fromString(padUuid(pid))));
            }
            
            if (negativeIds != null) {
                for (String nid : negativeIds) {
                    builder.addNegative(id(UUID.fromString(padUuid(nid))));
                }
            }
            
            var results = getClient(conn).recommendAsync(builder.build()).get();
            
            List<VectorSearchResult.VectorMatch> matches = results.stream()
                .map(r -> {
                    Map<String, Object> payload = new HashMap<>();
                    r.getPayloadMap().forEach((k, v) -> {
                        switch (v.getKindCase()) {
                            case STRING_VALUE -> payload.put(k, v.getStringValue());
                            case INTEGER_VALUE -> payload.put(k, v.getIntegerValue());
                            case DOUBLE_VALUE -> payload.put(k, v.getDoubleValue());
                            case BOOL_VALUE -> payload.put(k, v.getBoolValue());
                            default -> payload.put(k, v.toString());
                        }
                    });
                    return VectorSearchResult.VectorMatch.of(
                        r.getId().getUuid(),
                        r.getScore(),
                        payload
                    );
                })
                .collect(Collectors.toList());
            
            return VectorSearchResult.of(matches);
        } catch (Exception e) {
            throw new NoSqlException("RECOMMEND_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String createSnapshot(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            var response = getClient(conn).createSnapshotAsync(collection).get();
            return response.getName();
        } catch (Exception e) {
            throw new NoSqlException("CREATE_SNAPSHOT_FAILED", e.getMessage());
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
            throw new NoSqlException("LIST_SNAPSHOTS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void deleteSnapshot(NoSqlConnection conn, String collection, String snapshotName) 
            throws NoSqlException {
        try {
            getClient(conn).deleteSnapshotAsync(collection, snapshotName).get();
        } catch (Exception e) {
            throw new NoSqlException("DELETE_SNAPSHOT_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long countPoints(NoSqlConnection conn, String collection, String filter) throws NoSqlException {
        try {
            var response = getClient(conn).countAsync(collection, null, true, null).get();
            return response;
        } catch (Exception e) {
            throw new NoSqlException("COUNT_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> getPoints(NoSqlConnection conn, String collection, List<String> ids, 
            boolean withPayload, boolean withVectors) throws NoSqlException {
        try {
            List<Points.PointId> pointIds = ids.stream()
                .map(pid -> id(UUID.fromString(padUuid(pid))))
                .collect(Collectors.toList());
            
            var response = getClient(conn).retrieveAsync(collection, pointIds, 
                enable(withPayload),
                Points.WithVectorsSelector.newBuilder().setEnable(withVectors).build(),
                null).get();
            
            List<Map<String, Object>> points = new ArrayList<>();
            for (var point : response) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("id", point.getId().getUuid());
                if (withPayload) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    point.getPayloadMap().forEach((k, v) -> payload.put(k, convertValue(v)));
                    p.put("payload", payload);
                }
                points.add(p);
            }
            
            return points;
        } catch (Exception e) {
            throw new NoSqlException("GET_POINTS_FAILED", e.getMessage());
        }
    }
}
