package org.dbear.nosql;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.thrift.TException;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.dbear.thrift.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class NoSqlRequestHandler implements NoSqlService.Iface {
    private static final Logger log = LoggerFactory.getLogger(NoSqlRequestHandler.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();
    
    private final NoSqlProviderRegistry providerRegistry;
    private final Map<String, NoSqlConnection> connections = new ConcurrentHashMap<>();
    private final Map<String, NoSqlDriverProvider> connectionProviders = new ConcurrentHashMap<>();
    
    public NoSqlRequestHandler(NoSqlProviderRegistry providerRegistry) {
        this.providerRegistry = providerRegistry;
    }
    
    @Override
    public NoSqlConnectionInfo connect(NoSqlConnectRequest request) throws DBearException, TException {
        String connectionId = request.getConnectionId();
        String driverId = request.getDriver();
        String url = request.getUrl();
        String user = request.getUser();
        String password = request.getPassword();
        Map<String, String> properties = request.getProperties() != null 
            ? request.getProperties() 
            : new HashMap<>();
        
        NoSqlDriverProvider provider = providerRegistry.get(driverId);
        if (provider == null) {
            throw createException("UNKNOWN_DRIVER", "Unknown NoSQL driver: " + driverId);
        }
        
        try {
            NoSqlConnection connection = provider.connect(url, user, password, properties);
            connections.put(connectionId, connection);
            connectionProviders.put(connectionId, provider);
            
            NoSqlConnectionInfo info = new NoSqlConnectionInfo();
            info.setConnectionId(connectionId);
            info.setDriver(driverId);
            info.setCategory(convertCategory(provider.getCategory()));
            info.setHost("localhost");
            info.setPort(provider.getDefaultPort());
            info.setState("CONNECTED");
            info.setConnectedAt(System.currentTimeMillis());
            info.setLastUsedAt(System.currentTimeMillis());
            
            log.info("Connected to NoSQL database: {} ({})", driverId, connectionId);
            return info;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void disconnect(DisconnectRequest request) throws DBearException, TException {
        String connectionId = request.getConnectionId();
        NoSqlConnection connection = connections.remove(connectionId);
        connectionProviders.remove(connectionId);
        
        if (connection != null) {
            try {
                connection.close();
                log.info("Disconnected from NoSQL database: {}", connectionId);
            } catch (Exception e) {
                log.warn("Error closing NoSQL connection: {}", connectionId, e);
            }
        }
    }
    
    @Override
    public void ping(String connectionId) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        
        try {
            connection.ping();
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public List<NoSqlDriverInfo> listDrivers() throws DBearException, TException {
        List<NoSqlDriverInfo> drivers = new ArrayList<>();
        
        for (NoSqlDriverProvider provider : providerRegistry.list()) {
            NoSqlDriverInfo info = new NoSqlDriverInfo();
            info.setId(provider.getDriverId());
            info.setName(provider.getDriverName());
            info.setCategory(convertCategory(provider.getCategory()));
            info.setAvailable(true);
            info.setDefaultPort(provider.getDefaultPort());
            info.setUrlTemplate(provider.getUrlTemplate());
            drivers.add(info);
        }
        
        return drivers;
    }
    
    @Override
    public NoSqlDriverInfo checkDriver(CheckDriverRequest request) throws DBearException, TException {
        String driverId = request.getDriverId();
        NoSqlDriverProvider provider = providerRegistry.get(driverId);
        
        if (provider == null) {
            throw createException("DRIVER_NOT_FOUND", "Driver not found: " + driverId);
        }
        
        NoSqlDriverInfo info = new NoSqlDriverInfo();
        info.setId(provider.getDriverId());
        info.setName(provider.getDriverName());
        info.setCategory(convertCategory(provider.getCategory()));
        info.setAvailable(true);
        info.setDefaultPort(provider.getDefaultPort());
        info.setUrlTemplate(provider.getUrlTemplate());
        
        return info;
    }
    
    @Override
    public NoSqlDriverInfo downloadDriver(DownloadDriverRequest request) throws DBearException, TException {
        throw createException("NOT_IMPLEMENTED", "Use startDownload for NoSQL drivers");
    }
    
    @Override
    public DownloadDependenciesResponse startDownload(DownloadDependenciesRequest request) throws DBearException, TException {
        throw createException("NOT_IMPLEMENTED", "NoSQL driver download should be handled by the main bridge");
    }
    
    @Override
    public DownloadProgress getDownloadProgress(String downloadId) throws DBearException, TException {
        throw createException("NOT_IMPLEMENTED", "NoSQL driver download should be handled by the main bridge");
    }
    
    @Override
    public void cancelDownload(String downloadId) throws DBearException, TException {
        throw createException("NOT_IMPLEMENTED", "NoSQL driver download should be handled by the main bridge");
    }
    
    @Override
    public List<String> listDatabases(String connectionId) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        DocumentProvider provider = getDocumentProvider(connectionId);
        
        try {
            return provider.listDatabases(connection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public List<org.dbear.thrift.CollectionInfo> listCollections(String connectionId, String database) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        DocumentProvider provider = getDocumentProvider(connectionId);
        
        try {
            List<org.dbear.plugin.api.nosql.model.CollectionInfo> collections = 
                provider.listCollections(connection, database);
            
            return collections.stream()
                .map(this::convertCollectionInfo)
                .collect(Collectors.toList());
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.DocumentResult documentFind(DocumentFindRequest request) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        DocumentProvider provider = getDocumentProvider(request.getConnectionId());
        
        try {
            String filterJson = request.getFilter() != null ? request.getFilter() : "{}";
            String projectionJson = request.getProjection();
            
            org.dbear.plugin.api.nosql.model.DocumentResult result = provider.find(
                connection,
                request.getDatabase(),
                request.getCollection(),
                filterJson,
                projectionJson,
                request.getSkip(),
                request.getLimit()
            );
            
            return convertDocumentResult(result);
            
        } catch (Exception e) {
            throw createException("QUERY_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.InsertResult documentInsert(DocumentInsertRequest request) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        DocumentProvider provider = getDocumentProvider(request.getConnectionId());
        
        try {
            if (request.getDocuments().size() == 1) {
                String documentJson = request.getDocuments().get(0);
                org.dbear.plugin.api.nosql.model.InsertResult result = 
                    provider.insertOne(connection, request.getDatabase(), request.getCollection(), documentJson);
                return convertInsertResult(result);
            } else {
                org.dbear.plugin.api.nosql.model.InsertResult result = 
                    provider.insertMany(connection, request.getDatabase(), request.getCollection(), request.getDocuments());
                return convertInsertResult(result);
            }
            
        } catch (Exception e) {
            throw createException("INSERT_ERROR", e.getMessage());
        }
    }
    
    @Override
    public NoSqlUpdateResult documentUpdate(DocumentUpdateRequest request) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        DocumentProvider provider = getDocumentProvider(request.getConnectionId());
        
        try {
            String filterJson = request.getFilter();
            String updateJson = request.getUpdate();
            
            org.dbear.plugin.api.nosql.model.UpdateResult result;
            if (request.isMulti()) {
                result = provider.updateMany(connection, request.getDatabase(), 
                    request.getCollection(), filterJson, updateJson);
            } else {
                result = provider.updateOne(connection, request.getDatabase(), 
                    request.getCollection(), filterJson, updateJson);
            }
            
            NoSqlUpdateResult thriftResult = new NoSqlUpdateResult();
            thriftResult.setMatchedCount(result.matchedCount());
            thriftResult.setModifiedCount(result.modifiedCount());
            return thriftResult;
            
        } catch (Exception e) {
            throw createException("UPDATE_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.DeleteResult documentDelete(DocumentDeleteRequest request) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        DocumentProvider provider = getDocumentProvider(request.getConnectionId());
        
        try {
            String filterJson = request.getFilter();
            
            org.dbear.plugin.api.nosql.model.DeleteResult result;
            if (request.isMulti()) {
                result = provider.deleteMany(connection, request.getDatabase(), 
                    request.getCollection(), filterJson);
            } else {
                result = provider.deleteOne(connection, request.getDatabase(), 
                    request.getCollection(), filterJson);
            }
            
            return convertDeleteResult(result);
            
        } catch (Exception e) {
            throw createException("DELETE_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.KeyValue kvGet(KeyValueGetRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        KeyValueProvider provider = getKeyValueProvider(request.getConnectionId());
        
        try {
            String value = provider.get(connection, request.getKey());
            org.dbear.thrift.KeyValue kv = new org.dbear.thrift.KeyValue();
            kv.setKey(request.getKey());
            kv.setValue(value);
            return kv;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void kvSet(KeyValueSetRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        KeyValueProvider provider = getKeyValueProvider(request.getConnectionId());
        
        try {
            if (request.isSetTtlSeconds()) {
                provider.set(connection, request.getKey(), request.getValue(), request.getTtlSeconds());
            } else {
                provider.set(connection, request.getKey(), request.getValue());
            }
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public long kvDelete(KeyValueDeleteRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        KeyValueProvider provider = getKeyValueProvider(request.getConnectionId());
        
        try {
            return provider.delete(connection, request.getKeys());
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.ScanResult kvScan(KeyValueScanRequest request) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        KeyValueProvider provider = getKeyValueProvider(request.getConnectionId());
        
        try {
            String cursor = request.getCursor() != null ? request.getCursor() : "0";
            org.dbear.plugin.api.nosql.model.ScanResult result = provider.scan(
                connection,
                cursor,
                request.getPattern(),
                request.getCount()
            );
            
            return convertScanResult(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public long kvTtl(String connectionId, String key) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        KeyValueProvider provider = getKeyValueProvider(connectionId);
        
        try {
            return provider.ttl(connection, key);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public boolean kvExpire(String connectionId, String key, long seconds) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        KeyValueProvider provider = getKeyValueProvider(connectionId);
        
        try {
            return provider.expire(connection, key, seconds);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public String kvType(String connectionId, String key) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        KeyValueProvider provider = getKeyValueProvider(connectionId);
        
        try {
            return provider.type(connection, key);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public List<String> graphListLabels(String connectionId) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.listLabels(connection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public List<String> graphListRelationshipTypes(String connectionId) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.listRelationshipTypes(connection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.GraphResult graphQuery(GraphQueryRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        GraphProvider provider = getGraphProvider(request.getConnectionId());
        
        try {
            Map<String, Object> params = request.getParameters() != null 
                ? objectMapper.readValue(request.getParameters(), Map.class) 
                : Map.of();
            
            org.dbear.plugin.api.nosql.model.GraphResult result = 
                provider.executeQuery(connection, request.getQuery(), params);
            
            return convertGraphResult(result);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("QUERY_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.GraphNode graphCreateNode(String connectionId, List<String> labels, String properties) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            Map<String, Object> props = properties != null 
                ? objectMapper.readValue(properties, Map.class) 
                : Map.of();
            
            org.dbear.plugin.api.nosql.model.GraphNode node = 
                provider.createNode(connection, labels, props);
            
            return convertGraphNode(node);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("CREATE_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.GraphRelationship graphCreateRelationship(String connectionId, String startNodeId, 
            String endNodeId, String type, String properties) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            Map<String, Object> props = properties != null 
                ? objectMapper.readValue(properties, Map.class) 
                : Map.of();
            
            org.dbear.plugin.api.nosql.model.GraphRelationship rel = 
                provider.createRelationship(connection, startNodeId, endNodeId, type, props);
            
            return convertGraphRelationship(rel);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("CREATE_ERROR", e.getMessage());
        }
    }
    
    @Override
    public void graphDeleteNode(String connectionId, String nodeId) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            provider.deleteNode(connection, nodeId);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void graphDeleteRelationship(String connectionId, String relationshipId) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            provider.deleteRelationship(connection, relationshipId);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public List<String> graphListPropertyKeys(String connectionId) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.listPropertyKeys(connection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.GraphNode graphGetNode(String connectionId, String nodeId) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            org.dbear.plugin.api.nosql.model.GraphNode node = provider.getNodeById(connection, nodeId);
            return node != null ? convertGraphNode(node) : null;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.GraphRelationship graphGetRelationship(String connectionId, String relationshipId) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            org.dbear.plugin.api.nosql.model.GraphRelationship rel = 
                provider.getRelationshipById(connection, relationshipId);
            return rel != null ? convertGraphRelationship(rel) : null;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.GraphNode graphUpdateNode(String connectionId, String nodeId, String properties) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            Map<String, Object> props = properties != null 
                ? objectMapper.readValue(properties, Map.class) 
                : Map.of();
            
            org.dbear.plugin.api.nosql.model.GraphNode node = 
                provider.updateNode(connection, nodeId, props);
            
            return convertGraphNode(node);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPDATE_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.GraphRelationship graphUpdateRelationship(String connectionId, String relationshipId, 
            String properties) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            Map<String, Object> props = properties != null 
                ? objectMapper.readValue(properties, Map.class) 
                : Map.of();
            
            org.dbear.plugin.api.nosql.model.GraphRelationship rel = 
                provider.updateRelationship(connection, relationshipId, props);
            
            return convertGraphRelationship(rel);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPDATE_ERROR", e.getMessage());
        }
    }
    
    @Override
    public long graphCountNodes(String connectionId, String label) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.countNodes(connection, label);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public long graphCountRelationships(String connectionId, String type) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.countRelationships(connection, type);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public List<org.dbear.thrift.VectorCollectionInfo> vectorListCollections(String connectionId) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            List<org.dbear.plugin.api.nosql.model.VectorCollectionInfo> collections = 
                provider.listCollections(connection);
            
            return collections.stream()
                .map(this::convertVectorCollectionInfo)
                .collect(Collectors.toList());
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void vectorCreateCollection(String connectionId, String name, int dimension, String metricType) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            VectorProvider.MetricType metric = VectorProvider.MetricType.valueOf(metricType.toUpperCase());
            provider.createCollection(connection, name, dimension, metric);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            throw createException("INVALID_METRIC", "Invalid metric type: " + metricType);
        }
    }
    
    @Override
    public void vectorDropCollection(String connectionId, String name) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            provider.dropCollection(connection, name);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void vectorInsert(VectorInsertRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        VectorProvider provider = getVectorProvider(request.getConnectionId());
        
        try {
            List<String> ids = request.getIds();
            List<List<Double>> vectors = request.getVectors();
            List<String> metadataList = request.getMetadata();
            
            for (int i = 0; i < ids.size(); i++) {
                String id = ids.get(i);
                List<Double> vectorList = vectors.get(i);
                
                float[] vector = new float[vectorList.size()];
                for (int j = 0; j < vectorList.size(); j++) {
                    vector[j] = vectorList.get(j).floatValue();
                }
                
                Map<String, Object> metadata = null;
                if (metadataList != null && i < metadataList.size() && metadataList.get(i) != null) {
                    metadata = objectMapper.readValue(metadataList.get(i), Map.class);
                }
                
                provider.insert(connection, request.getCollection(), id, vector, metadata);
            }
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("INSERT_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.VectorSearchResult vectorSearch(VectorSearchRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        VectorProvider provider = getVectorProvider(request.getConnectionId());
        
        try {
            List<Double> vectorList = request.getQueryVector();
            float[] queryVector = new float[vectorList.size()];
            for (int i = 0; i < vectorList.size(); i++) {
                queryVector[i] = vectorList.get(i).floatValue();
            }
            
            org.dbear.plugin.api.nosql.model.VectorSearchResult result;
            if (request.getFilter() != null && !request.getFilter().isEmpty()) {
                result = provider.search(connection, request.getCollection(), queryVector, 
                    request.getTopK(), request.getFilter());
            } else {
                result = provider.search(connection, request.getCollection(), queryVector, request.getTopK());
            }
            
            return convertVectorSearchResult(result);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void vectorDelete(String connectionId, String collection, List<String> ids) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            provider.delete(connection, collection, ids);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.VectorCollectionInfo vectorGetCollectionInfo(String connectionId, String name) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            org.dbear.plugin.api.nosql.model.VectorCollectionInfo info = 
                provider.getCollectionInfo(connection, name);
            return convertVectorCollectionInfo(info);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void vectorCreateIndex(String connectionId, String collection, String indexType, String params) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            VectorProvider.IndexType type = VectorProvider.IndexType.valueOf(indexType.toUpperCase());
            Map<String, Object> indexParams = params != null 
                ? objectMapper.readValue(params, Map.class) 
                : Map.of();
            provider.createIndex(connection, collection, type, indexParams);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (IllegalArgumentException e) {
            throw createException("INVALID_INDEX_TYPE", "Invalid index type: " + indexType);
        } catch (Exception e) {
            throw createException("INDEX_ERROR", e.getMessage());
        }
    }
    
    @Override
    public void vectorDropIndex(String connectionId, String collection) throws DBearException, TException {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            provider.dropIndex(connection, collection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public void vectorUpsert(VectorInsertRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        VectorProvider provider = getVectorProvider(request.getConnectionId());
        
        try {
            List<String> ids = request.getIds();
            List<List<Double>> vectors = request.getVectors();
            List<String> metadataList = request.getMetadata();
            
            for (int i = 0; i < ids.size(); i++) {
                String id = ids.get(i);
                List<Double> vectorList = vectors.get(i);
                
                float[] vector = new float[vectorList.size()];
                for (int j = 0; j < vectorList.size(); j++) {
                    vector[j] = vectorList.get(j).floatValue();
                }
                
                Map<String, Object> metadata = null;
                if (metadataList != null && i < metadataList.size() && metadataList.get(i) != null) {
                    metadata = objectMapper.readValue(metadataList.get(i), Map.class);
                }
                
                provider.upsert(connection, request.getCollection(), id, vector, metadata);
            }
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPSERT_ERROR", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.thrift.VectorSearchResult vectorHybridSearch(VectorHybridSearchRequest request) 
            throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        VectorProvider provider = getVectorProvider(request.getConnectionId());
        
        try {
            List<Double> denseList = request.getDenseVector();
            float[] denseVector = new float[denseList.size()];
            for (int i = 0; i < denseList.size(); i++) {
                denseVector[i] = denseList.get(i).floatValue();
            }
            
            org.dbear.plugin.api.nosql.model.VectorSearchResult result = 
                provider.hybridSearch(connection, request.getCollection(), denseVector, 
                    request.getTextQuery(), request.getTopK());
            
            return convertVectorSearchResult(result);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
    }
    
    @Override
    public String documentAggregate(DocumentAggregateRequest request) throws DBearException, TException {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        DocumentProvider provider = getDocumentProvider(request.getConnectionId());
        
        try {
            List<String> pipeline = request.getPipeline();
            List<Map<String, Object>> pipelineStages = new ArrayList<>();
            for (String stage : pipeline) {
                pipelineStages.add(objectMapper.readValue(stage, Map.class));
            }
            
            List<Map<String, Object>> results = provider.aggregate(connection, 
                request.getDatabase(), request.getCollection(), pipelineStages);
            
            return objectMapper.writeValueAsString(results);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("AGGREGATE_ERROR", e.getMessage());
        }
    }
    
    private NoSqlConnection getConnection(String connectionId) throws DBearException {
        NoSqlConnection connection = connections.get(connectionId);
        if (connection == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId);
        }
        return connection;
    }
    
    private DocumentProvider getDocumentProvider(String connectionId) throws DBearException {
        NoSqlDriverProvider provider = connectionProviders.get(connectionId);
        if (provider == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId);
        }
        
        if (!(provider instanceof DocumentProvider)) {
            throw createException("INVALID_PROVIDER", 
                "Provider does not support document operations: " + provider.getDriverId());
        }
        
        return (DocumentProvider) provider;
    }
    
    private KeyValueProvider getKeyValueProvider(String connectionId) throws DBearException {
        NoSqlDriverProvider provider = connectionProviders.get(connectionId);
        if (provider == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId);
        }
        
        if (!(provider instanceof KeyValueProvider)) {
            throw createException("INVALID_PROVIDER", 
                "Provider does not support key-value operations: " + provider.getDriverId());
        }
        
        return (KeyValueProvider) provider;
    }
    
    private GraphProvider getGraphProvider(String connectionId) throws DBearException {
        NoSqlDriverProvider provider = connectionProviders.get(connectionId);
        if (provider == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId);
        }
        
        if (!(provider instanceof GraphProvider)) {
            throw createException("INVALID_PROVIDER", 
                "Provider does not support graph operations: " + provider.getDriverId());
        }
        
        return (GraphProvider) provider;
    }
    
    private VectorProvider getVectorProvider(String connectionId) throws DBearException {
        NoSqlDriverProvider provider = connectionProviders.get(connectionId);
        if (provider == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId);
        }
        
        if (!(provider instanceof VectorProvider)) {
            throw createException("INVALID_PROVIDER", 
                "Provider does not support vector operations: " + provider.getDriverId());
        }
        
        return (VectorProvider) provider;
    }
    
    private org.dbear.thrift.NoSqlCategory convertCategory(org.dbear.plugin.api.nosql.NoSqlCategory category) {
        return switch (category) {
            case DOCUMENT -> org.dbear.thrift.NoSqlCategory.DOCUMENT;
            case KEY_VALUE -> org.dbear.thrift.NoSqlCategory.KEY_VALUE;
            case WIDE_COLUMN -> org.dbear.thrift.NoSqlCategory.WIDE_COLUMN;
            case GRAPH -> org.dbear.thrift.NoSqlCategory.GRAPH;
            case VECTOR -> org.dbear.thrift.NoSqlCategory.VECTOR;
            case TIME_SERIES -> org.dbear.thrift.NoSqlCategory.TIME_SERIES;
            case SEARCH -> org.dbear.thrift.NoSqlCategory.SEARCH;
        };
    }
    
    private String documentToJson(org.dbear.thrift.Document doc) {
        return doc.getJson();
    }
    
    private org.dbear.thrift.Document jsonToDocument(String json) {
        org.dbear.thrift.Document doc = new org.dbear.thrift.Document();
        doc.setId("");
        doc.setJson(json);
        return doc;
    }
    
    private org.dbear.thrift.CollectionInfo convertCollectionInfo(
            org.dbear.plugin.api.nosql.model.CollectionInfo info) {
        org.dbear.thrift.CollectionInfo thrift = new org.dbear.thrift.CollectionInfo();
        thrift.setName(info.name());
        thrift.setType(info.type());
        thrift.setDocumentCount(info.documentCount());
        thrift.setSizeBytes(info.sizeBytes());
        return thrift;
    }
    
    private org.dbear.thrift.DocumentResult convertDocumentResult(
            org.dbear.plugin.api.nosql.model.DocumentResult result) {
        org.dbear.thrift.DocumentResult thrift = new org.dbear.thrift.DocumentResult();
        thrift.setDocuments(result.documents().stream()
            .map(doc -> jsonToDocument(doc.json()))
            .collect(Collectors.toList()));
        thrift.setTotalCount(result.totalCount());
        return thrift;
    }
    
    private org.dbear.thrift.InsertResult convertInsertResult(
            org.dbear.plugin.api.nosql.model.InsertResult result) {
        org.dbear.thrift.InsertResult thrift = new org.dbear.thrift.InsertResult();
        thrift.setInsertedCount(result.insertedCount());
        thrift.setInsertedIds(result.insertedIds());
        return thrift;
    }
    
    private org.dbear.thrift.DeleteResult convertDeleteResult(
            org.dbear.plugin.api.nosql.model.DeleteResult result) {
        org.dbear.thrift.DeleteResult thrift = new org.dbear.thrift.DeleteResult();
        thrift.setDeletedCount(result.deletedCount());
        return thrift;
    }
    
    private org.dbear.thrift.ScanResult convertScanResult(
            org.dbear.plugin.api.nosql.model.ScanResult result) {
        org.dbear.thrift.ScanResult thrift = new org.dbear.thrift.ScanResult();
        thrift.setKeys(result.keys());
        thrift.setCursor(result.cursor());
        thrift.setHasMore(result.hasMore());
        return thrift;
    }
    
    private org.dbear.thrift.GraphResult convertGraphResult(
            org.dbear.plugin.api.nosql.model.GraphResult result) {
        org.dbear.thrift.GraphResult thrift = new org.dbear.thrift.GraphResult();
        
        List<String> records = result.records().stream()
            .map(record -> {
                try {
                    return objectMapper.writeValueAsString(record);
                } catch (Exception e) {
                    log.warn("Failed to serialize graph record", e);
                    return "{}";
                }
            })
            .collect(Collectors.toList());
        
        thrift.setRecords(records);
        thrift.setKeys(result.keys());
        thrift.setTotalCount(result.totalCount());
        
        return thrift;
    }
    
    private org.dbear.thrift.GraphNode convertGraphNode(
            org.dbear.plugin.api.nosql.model.GraphNode node) {
        org.dbear.thrift.GraphNode thrift = new org.dbear.thrift.GraphNode();
        thrift.setId(node.id());
        thrift.setLabels(node.labels());
        
        try {
            String propertiesJson = objectMapper.writeValueAsString(node.properties());
            thrift.setProperties(propertiesJson);
        } catch (Exception e) {
            log.warn("Failed to serialize node properties", e);
            thrift.setProperties("{}");
        }
        
        return thrift;
    }
    
    private org.dbear.thrift.GraphRelationship convertGraphRelationship(
            org.dbear.plugin.api.nosql.model.GraphRelationship rel) {
        org.dbear.thrift.GraphRelationship thrift = new org.dbear.thrift.GraphRelationship();
        thrift.setId(rel.id());
        thrift.setStartNodeId(rel.startNodeId());
        thrift.setEndNodeId(rel.endNodeId());
        thrift.setType(rel.type());
        
        try {
            String propertiesJson = objectMapper.writeValueAsString(rel.properties());
            thrift.setProperties(propertiesJson);
        } catch (Exception e) {
            log.warn("Failed to serialize relationship properties", e);
            thrift.setProperties("{}");
        }
        
        return thrift;
    }
    
    private org.dbear.thrift.VectorCollectionInfo convertVectorCollectionInfo(
            org.dbear.plugin.api.nosql.model.VectorCollectionInfo info) {
        org.dbear.thrift.VectorCollectionInfo thrift = new org.dbear.thrift.VectorCollectionInfo();
        thrift.setName(info.name());
        thrift.setDimension(info.dimension());
        thrift.setMetricType(info.metricType());
        thrift.setVectorCount(info.vectorCount());
        if (info.indexType() != null) {
            thrift.setIndexType(info.indexType());
        }
        thrift.setHasSparseIndex(info.hasSparseIndex());
        if (info.indexParams() != null) {
            try {
                thrift.setIndexParams(objectMapper.writeValueAsString(info.indexParams()));
            } catch (Exception e) {
                log.warn("Failed to serialize index params", e);
            }
        }
        return thrift;
    }
    
    private org.dbear.thrift.VectorSearchResult convertVectorSearchResult(
            org.dbear.plugin.api.nosql.model.VectorSearchResult result) {
        org.dbear.thrift.VectorSearchResult thrift = new org.dbear.thrift.VectorSearchResult();
        
        List<org.dbear.thrift.VectorMatch> matches = result.matches().stream()
            .map(match -> {
                org.dbear.thrift.VectorMatch thriftMatch = new org.dbear.thrift.VectorMatch();
                thriftMatch.setId(match.id());
                thriftMatch.setScore(match.score());
                
                List<Double> vector = new ArrayList<>();
                for (float v : match.vector()) {
                    vector.add((double) v);
                }
                thriftMatch.setVector(vector);
                
                if (match.metadata() != null) {
                    try {
                        String metadataJson = objectMapper.writeValueAsString(match.metadata());
                        thriftMatch.setMetadata(metadataJson);
                    } catch (Exception e) {
                        log.warn("Failed to serialize vector metadata", e);
                        thriftMatch.setMetadata("{}");
                    }
                }
                
                return thriftMatch;
            })
            .collect(Collectors.toList());
        
        thrift.setMatches(matches);
        return thrift;
    }
    
    private DBearException createException(String code, String message) {
        DBearException ex = new DBearException();
        DBearError error = new DBearError();
        error.setCode(code);
        error.setMessage(message);
        ex.setError(error);
        return ex;
    }
}
