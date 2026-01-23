package org.dbear.qdrant;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.Points;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

import static io.qdrant.client.PointIdFactory.id;
import static io.qdrant.client.VectorsFactory.vectors;
import static io.qdrant.client.WithPayloadSelectorFactory.enable;

@Extension
public class QdrantProvider implements VectorProvider {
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
                .map(r -> VectorSearchResult.VectorMatch.of(
                    r.getId().getUuid(),
                    r.getScore(),
                    Map.of()
                ))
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
}
