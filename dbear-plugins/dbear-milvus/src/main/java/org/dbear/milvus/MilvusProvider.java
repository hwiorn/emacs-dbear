package org.dbear.milvus;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.ToNumberPolicy;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.*;
import io.milvus.v2.service.collection.response.*;
import io.milvus.v2.service.index.request.CreateIndexReq;
import io.milvus.v2.service.index.request.DescribeIndexReq;
import io.milvus.v2.service.index.request.DropIndexReq;
import io.milvus.v2.service.index.response.DescribeIndexResp;
import io.milvus.v2.service.partition.request.*;
import io.milvus.v2.service.utility.request.*;
import io.milvus.v2.service.utility.response.*;
import io.milvus.v2.service.vector.request.*;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.response.*;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.*;
import java.util.stream.Collectors;

@Extension
public class MilvusProvider implements MilvusExtendedProvider {
    private static final Gson METADATA_JSON = new GsonBuilder()
        .setObjectToNumberStrategy(ToNumberPolicy.BIG_DECIMAL).create();

    @Override public String getDriverId() { return "milvus"; }
    @Override public String getDriverName() { return "Milvus"; }
    @Override public int getDefaultPort() { return 19530; }
    @Override public String getUrlTemplate() { return "milvus://{host}:{port}"; }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(new MavenArtifact("io.milvus", "milvus-sdk-java", "2.4.8"));
    }
    
    static ConnectConfig connectionConfig(String url, String user, String password, Map<String, String> properties) {
        String uri = url.replace("milvus://", "http://");
        var builder = ConnectConfig.builder().uri(uri).connectTimeoutMs(10_000).rpcDeadlineMs(30_000);
        String tokenProp = properties != null ? properties.get("token") : null;
        if (tokenProp != null && !tokenProp.isBlank()) {
            builder.token(tokenProp.trim());
        } else if ((user != null && !user.isBlank()) || (password != null && !password.isBlank())) {
            builder.token((user != null ? user : "") + ":" + (password != null ? password : ""));
        }
        return builder.build();
    }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) throws NoSqlException {
        try {
            MilvusClientV2 client = new MilvusClientV2(connectionConfig(url, user, password, properties));
            return new MilvusConnection(UUID.randomUUID().toString(), getDriverId(), client);
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Milvus: " + e.getMessage());
        }
    }
    
    private MilvusClientV2 getClient(NoSqlConnection conn) {
        return ((MilvusConnection) conn).getClient();
    }
    
    @Override
    public List<VectorCollectionInfo> listCollections(NoSqlConnection conn) throws NoSqlException {
        try {
            ListCollectionsResp resp = getClient(conn).listCollections();
            return resp.getCollectionNames().stream()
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
            CreateCollectionReq.CollectionSchema schema = CreateCollectionReq.CollectionSchema.builder()
                .enableDynamicField(true)
                .build();
            schema.addField(AddFieldReq.builder()
                .fieldName("id")
                .dataType(DataType.VarChar)
                .maxLength(256)
                .isPrimaryKey(true)
                .build());
            schema.addField(AddFieldReq.builder()
                .fieldName("vector")
                .dataType(DataType.FloatVector)
                .dimension(dimension)
                .build());
            
            IndexParam indexParam = IndexParam.builder()
                .fieldName("vector")
                .indexType(IndexParam.IndexType.AUTOINDEX)
                .metricType(toMilvusMetricType(metricType))
                .build();
            
            CreateCollectionReq req = CreateCollectionReq.builder()
                .collectionName(name)
                .collectionSchema(schema)
                .indexParams(List.of(indexParam))
                .build();
            
            getClient(conn).createCollection(req);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", e.getMessage());
        }
    }
    
    private IndexParam.MetricType toMilvusMetricType(MetricType type) throws NoSqlException {
        if (type == null) {
            throw new NoSqlException("UNSUPPORTED_METRIC", "Metric type must not be null");
        }
        return switch (type) {
            case L2 -> IndexParam.MetricType.L2;
            case COSINE -> IndexParam.MetricType.COSINE;
            case INNER_PRODUCT -> IndexParam.MetricType.IP;
            default -> throw new NoSqlException(
                "UNSUPPORTED_METRIC",
                "Milvus float vector collections do not support metric type: " + type + " (supported: L2, COSINE, INNER_PRODUCT)"
            );
        };
    }
    
    @Override
    public void dropCollection(NoSqlConnection conn, String name) throws NoSqlException {
        try {
            getClient(conn).dropCollection(DropCollectionReq.builder().collectionName(name).build());
        } catch (Exception e) {
            throw new NoSqlException("DROP_FAILED", e.getMessage());
        }
    }
    
    @Override
    public VectorCollectionInfo getCollectionInfo(NoSqlConnection conn, String name) throws NoSqlException {
        try {
            DescribeCollectionResp resp = getClient(conn).describeCollection(
                DescribeCollectionReq.builder().collectionName(name).build());
            
            int dimension = 0;
            String vectorFieldName = "vector";
            for (var field : resp.getCollectionSchema().getFieldSchemaList()) {
                if (field.getDataType() == DataType.FloatVector) {
                    dimension = field.getDimension();
                    if (field.getName() != null && !field.getName().isEmpty()) {
                        vectorFieldName = field.getName();
                    }
                    break;
                }
            }

            String metricType = "";
            String indexType = null;
            try {
                DescribeIndexResp indexResp = getClient(conn).describeIndex(
                    DescribeIndexReq.builder()
                        .collectionName(name)
                        .fieldName(vectorFieldName)
                        .build());
                DescribeIndexResp.IndexDesc indexDesc = indexResp != null
                    ? indexResp.getIndexDescByFieldName(vectorFieldName)
                    : null;
                if (indexDesc == null && indexResp != null && indexResp.getIndexDescriptions() != null
                        && !indexResp.getIndexDescriptions().isEmpty()) {
                    indexDesc = indexResp.getIndexDescriptions().get(0);
                }
                if (indexDesc != null) {
                    if (indexDesc.getMetricType() != null) {
                        IndexParam.MetricType mt = indexDesc.getMetricType();
                        metricType = (mt == IndexParam.MetricType.IP) ? "INNER_PRODUCT" : mt.name();
                    }
                    if (indexDesc.getIndexType() != null) {
                        indexType = indexDesc.getIndexType().name();
                    }
                }
            } catch (Exception ignored) {
                // Collection may not have an index yet; do not fabricate a fake metric/index type.
            }
            
            return VectorCollectionInfo.of(name, dimension, metricType, -1, indexType);
        } catch (Exception e) {
            throw new NoSqlException("DESCRIBE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void insert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException {
        insertBatch(conn, collection, List.of(id), List.of(vector), metadata != null ? List.of(metadata) : null);
    }
    
    private record CollectionFields(String pkField, DataType pkType, String vectorField) {}

    private CollectionFields resolveCollectionFields(NoSqlConnection conn, String collection) throws NoSqlException {
        String pkField = null;
        DataType pkType = null;
        String vectorField = null;
        try {
            DescribeCollectionResp resp = getClient(conn).describeCollection(
                DescribeCollectionReq.builder().collectionName(collection).build());
            if (resp == null || resp.getCollectionSchema() == null
                    || resp.getCollectionSchema().getFieldSchemaList() == null) {
                throw new NoSqlException("DESCRIBE_FAILED",
                    "Milvus describeCollection returned empty schema for collection '" + collection + "'");
            }
            for (var field : resp.getCollectionSchema().getFieldSchemaList()) {
                String fname = field.getName();
                if (fname == null || fname.isEmpty()) {
                    continue;
                }
                if (pkField == null && Boolean.TRUE.equals(field.getIsPrimaryKey())) {
                    pkField = fname;
                    pkType = field.getDataType();
                }
                DataType dt = field.getDataType();
                if (vectorField == null
                        && (dt == DataType.FloatVector || dt == DataType.Float16Vector
                            || dt == DataType.BFloat16Vector || dt == DataType.BinaryVector)) {
                    vectorField = fname;
                }
            }
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("DESCRIBE_FAILED",
                "Failed to describe Milvus collection '" + collection + "': " + e.getMessage());
        }
        if (pkField == null || vectorField == null) {
            throw new NoSqlException("INVALID_SCHEMA",
                "Milvus collection '" + collection + "' schema missing primary key or vector field");
        }
        return new CollectionFields(pkField, pkType != null ? pkType : DataType.VarChar, vectorField);
    }

    private String resolveVectorFieldName(NoSqlConnection conn, String collection) throws NoSqlException {
        return resolveCollectionFields(conn, collection).vectorField();
    }

    private static void putPrimaryKeyProperty(com.google.gson.JsonObject row, CollectionFields fields, String rawId)
            throws NoSqlException {
        if (fields.pkType() == DataType.Int64) {
            try {
                row.addProperty(fields.pkField(), Long.parseLong(rawId));
            } catch (NumberFormatException e) {
                throw new NoSqlException("INVALID_ID",
                    "Milvus Int64 primary key '" + fields.pkField() + "' requires a 64-bit integer ID, got: '" + rawId + "'");
            }
        } else {
            row.addProperty(fields.pkField(), rawId);
        }
    }

    @Override
    public void insertBatch(NoSqlConnection conn, String collection, List<String> ids, List<float[]> vectors, List<Map<String, Object>> metadata) throws NoSqlException {
        try {
            CollectionFields fields = resolveCollectionFields(conn, collection);
            String pkField = fields.pkField();
            String vectorField = fields.vectorField();
            List<com.google.gson.JsonObject> data = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                com.google.gson.JsonObject row = new com.google.gson.JsonObject();
                putPrimaryKeyProperty(row, fields, ids.get(i));
                com.google.gson.JsonArray vecArray = new com.google.gson.JsonArray();
                for (float v : vectors.get(i)) vecArray.add(v);
                row.add(vectorField, vecArray);
                if (metadata != null && i < metadata.size() && metadata.get(i) != null) {
                    com.google.gson.Gson gson = new com.google.gson.Gson();
                    for (Map.Entry<String, Object> entry : metadata.get(i).entrySet()) {
                        String key = entry.getKey();
                        if (key == null) continue;
                        if (pkField.equals(key) || vectorField.equals(key)) {
                            throw new NoSqlException("INVALID_METADATA",
                                "Milvus metadata cannot contain reserved field '" + key + "'");
                        }
                        Object val = entry.getValue();
                        row.add(key, val == null ? com.google.gson.JsonNull.INSTANCE : gson.toJsonTree(val));
                    }
                }
                data.add(row);
            }
            
            getClient(conn).insert(InsertReq.builder()
                .collectionName(collection)
                .data(data)
                .build());
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("INSERT_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void upsert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException {
        try {
            CollectionFields fields = resolveCollectionFields(conn, collection);
            String pkField = fields.pkField();
            String vectorField = fields.vectorField();
            com.google.gson.JsonObject row = new com.google.gson.JsonObject();
            putPrimaryKeyProperty(row, fields, id);
            com.google.gson.JsonArray vecArray = new com.google.gson.JsonArray();
            for (float v : vector) vecArray.add(v);
            row.add(vectorField, vecArray);
            if (metadata != null) {
                com.google.gson.Gson gson = new com.google.gson.Gson();
                for (Map.Entry<String, Object> entry : metadata.entrySet()) {
                    String key = entry.getKey();
                    if (key == null) continue;
                    if (pkField.equals(key) || vectorField.equals(key)) {
                        throw new NoSqlException("INVALID_METADATA",
                            "Milvus metadata cannot contain reserved field '" + key + "'");
                    }
                    Object val = entry.getValue();
                    row.add(key, val == null ? com.google.gson.JsonNull.INSTANCE : gson.toJsonTree(val));
                }
            }
            
            getClient(conn).upsert(UpsertReq.builder()
                .collectionName(collection)
                .data(List.of(row))
                .build());
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("UPSERT_FAILED", e.getMessage());
        }
    }
    
    private static Object metadataValue(Object value) {
        return value instanceof JsonElement json ? METADATA_JSON.fromJson(json, Object.class) : value;
    }

    private static Map<String, Object> searchMetadata(Map<String, Object> entity, String vectorField)
            throws NoSqlException {
        var metadata = new LinkedHashMap<String, Object>();
        if (entity == null) return metadata;
        // The SDK returns Gson trees. The bridge's Jackson serializer needs plain Java values.
        Object dynamic = metadataValue(entity.get("$meta"));
        if (dynamic != null) {
            if (!(dynamic instanceof Map<?, ?> fields)) {
                throw new NoSqlException("INVALID_METADATA", "Milvus dynamic metadata is not an object");
            }
            for (var entry : fields.entrySet()) {
                if (!(entry.getKey() instanceof String name)) {
                    throw new NoSqlException("INVALID_METADATA", "Invalid Milvus dynamic field name");
                }
                metadata.put(name, metadataValue(entry.getValue()));
            }
        }
        // Declared fields take precedence, including explicit nulls.
        entity.forEach((name, value) -> {
            if (!"$meta".equals(name)) metadata.put(name, metadataValue(value));
        });
        metadata.remove("$meta");
        metadata.remove(vectorField);
        return metadata;
    }

    @Override
    public VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK) throws NoSqlException {
        return search(conn, collection, queryVector, topK, null);
    }
    
    @Override
    public VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK, String filterJson) throws NoSqlException {
        try {
            List<Float> vecList = new ArrayList<>();
            for (float v : queryVector) vecList.add(v);
            
            FloatVec floatVec = new FloatVec(vecList);
            
            String vectorField = resolveVectorFieldName(conn, collection);
            SearchReq.SearchReqBuilder builder = SearchReq.builder()
                .collectionName(collection)
                .data(List.of(floatVec))
                .annsField(vectorField)
                .topK(topK)
                .outputFields(List.of("*"));
            
            if (filterJson != null && !filterJson.isEmpty()) {
                builder.filter(filterJson);
            }
            
            SearchResp resp = getClient(conn).search(builder.build());
            
            List<VectorSearchResult.VectorMatch> matches = new ArrayList<>();
            for (List<SearchResp.SearchResult> results : resp.getSearchResults()) {
                for (SearchResp.SearchResult result : results) {
                    Map<String, Object> meta = searchMetadata(result.getEntity(), vectorField);
                    matches.add(VectorSearchResult.VectorMatch.of(
                        result.getId().toString(),
                        result.getScore(),
                        meta
                    ));
                }
            }
            
            return VectorSearchResult.of(matches);
        } catch (NoSqlException e) {
            throw e;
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
            List<Object> idObjects = new ArrayList<>(ids);
            getClient(conn).delete(DeleteReq.builder()
                .collectionName(collection)
                .ids(idObjects)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createIndex(NoSqlConnection conn, String collection, IndexType indexType, Map<String, Object> params) throws NoSqlException {
        try {
            IndexParam.IndexType milvusType = switch (indexType) {
                case FLAT -> IndexParam.IndexType.FLAT;
                case IVF_FLAT -> IndexParam.IndexType.IVF_FLAT;
                case IVF_SQ8 -> IndexParam.IndexType.IVF_SQ8;
                case IVF_PQ -> IndexParam.IndexType.IVF_PQ;
                case HNSW -> IndexParam.IndexType.HNSW;
                case DISKANN -> IndexParam.IndexType.DISKANN;
                default -> IndexParam.IndexType.AUTOINDEX;
            };
            
            String vectorField = resolveVectorFieldName(conn, collection);
            IndexParam indexParam = IndexParam.builder()
                .fieldName(vectorField)
                .indexType(milvusType)
                .metricType(IndexParam.MetricType.L2)
                .build();
            
            getClient(conn).createIndex(CreateIndexReq.builder()
                .collectionName(collection)
                .indexParams(List.of(indexParam))
                .build());
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CREATE_INDEX_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void dropIndex(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            String vectorField = resolveVectorFieldName(conn, collection);
            getClient(conn).dropIndex(DropIndexReq.builder()
                .collectionName(collection)
                .fieldName(vectorField)
                .build());
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("DROP_INDEX_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<String> listPartitions(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            return getClient(conn).listPartitions(ListPartitionsReq.builder()
                .collectionName(collection)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("LIST_PARTITIONS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createPartition(NoSqlConnection conn, String collection, String partition) throws NoSqlException {
        try {
            getClient(conn).createPartition(CreatePartitionReq.builder()
                .collectionName(collection)
                .partitionName(partition)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("CREATE_PARTITION_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void dropPartition(NoSqlConnection conn, String collection, String partition) throws NoSqlException {
        try {
            getClient(conn).dropPartition(DropPartitionReq.builder()
                .collectionName(collection)
                .partitionName(partition)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("DROP_PARTITION_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void loadPartitions(NoSqlConnection conn, String collection, List<String> partitions) throws NoSqlException {
        try {
            getClient(conn).loadPartitions(LoadPartitionsReq.builder()
                .collectionName(collection)
                .partitionNames(partitions)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("LOAD_PARTITIONS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void releasePartitions(NoSqlConnection conn, String collection, List<String> partitions) throws NoSqlException {
        try {
            getClient(conn).releasePartitions(ReleasePartitionsReq.builder()
                .collectionName(collection)
                .partitionNames(partitions)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("RELEASE_PARTITIONS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void loadCollection(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            getClient(conn).loadCollection(LoadCollectionReq.builder()
                .collectionName(collection)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("LOAD_COLLECTION_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void releaseCollection(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            getClient(conn).releaseCollection(ReleaseCollectionReq.builder()
                .collectionName(collection)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("RELEASE_COLLECTION_FAILED", e.getMessage());
        }
    }
    
    @Override
    public boolean isCollectionLoaded(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            GetLoadStateReq req = GetLoadStateReq.builder()
                .collectionName(collection)
                .build();
            return getClient(conn).getLoadState(req);
        } catch (Exception e) {
            throw new NoSqlException("GET_LOAD_STATE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void flush(NoSqlConnection conn, List<String> collections) throws NoSqlException {
        try {
            for (String collection : collections) {
                getClient(conn).flush(FlushReq.builder()
                    .collectionNames(List.of(collection))
                    .build());
            }
        } catch (Exception e) {
            throw new NoSqlException("FLUSH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> query(NoSqlConnection conn, String collection, String expr, 
            List<String> outputFields, int limit) throws NoSqlException {
        try {
            QueryReq.QueryReqBuilder builder = QueryReq.builder()
                .collectionName(collection)
                .filter(expr)
                .limit(limit);
            
            if (outputFields != null && !outputFields.isEmpty()) {
                builder.outputFields(outputFields);
            }
            
            QueryResp resp = getClient(conn).query(builder.build());
            
            List<Map<String, Object>> results = new ArrayList<>();
            for (QueryResp.QueryResult result : resp.getQueryResults()) {
                results.add(result.getEntity());
            }
            return results;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> getByIds(NoSqlConnection conn, String collection, List<String> ids, 
            List<String> outputFields) throws NoSqlException {
        try {
            List<Object> idObjects = new ArrayList<>(ids);
            GetReq.GetReqBuilder builder = GetReq.builder()
                .collectionName(collection)
                .ids(idObjects);
            
            if (outputFields != null && !outputFields.isEmpty()) {
                builder.outputFields(outputFields);
            }
            
            GetResp resp = getClient(conn).get(builder.build());
            
            List<Map<String, Object>> results = new ArrayList<>();
            for (QueryResp.QueryResult result : resp.getGetResults()) {
                results.add(result.getEntity());
            }
            return results;
        } catch (Exception e) {
            throw new NoSqlException("GET_BY_IDS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public long getCollectionRowCount(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            GetCollectionStatsResp resp = getClient(conn).getCollectionStats(
                GetCollectionStatsReq.builder()
                    .collectionName(collection)
                    .build());
            return resp.getNumOfEntities();
        } catch (Exception e) {
            throw new NoSqlException("GET_ROW_COUNT_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, Object> getCollectionStats(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            GetCollectionStatsResp resp = getClient(conn).getCollectionStats(
                GetCollectionStatsReq.builder()
                    .collectionName(collection)
                    .build());
            
            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("numOfEntities", resp.getNumOfEntities());
            return stats;
        } catch (Exception e) {
            throw new NoSqlException("GET_STATS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<String> listAliases(NoSqlConnection conn, String collection) throws NoSqlException {
        try {
            ListAliasResp resp = getClient(conn).listAliases(ListAliasesReq.builder()
                .collectionName(collection)
                .build());
            return resp.getAlias();
        } catch (Exception e) {
            throw new NoSqlException("LIST_ALIASES_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createAlias(NoSqlConnection conn, String collection, String alias) throws NoSqlException {
        try {
            getClient(conn).createAlias(CreateAliasReq.builder()
                .collectionName(collection)
                .alias(alias)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("CREATE_ALIAS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void dropAlias(NoSqlConnection conn, String alias) throws NoSqlException {
        try {
            getClient(conn).dropAlias(DropAliasReq.builder()
                .alias(alias)
                .build());
        } catch (Exception e) {
            throw new NoSqlException("DROP_ALIAS_FAILED", e.getMessage());
        }
    }
}
