package org.dbear.nosql;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.thrift.TException;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.dbear.thrift.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class NoSqlRequestHandler implements NoSqlService.Iface {
    private static final Logger log = LoggerFactory.getLogger(NoSqlRequestHandler.class);
    private static final ObjectMapper objectMapper = new ObjectMapper();
    private static final ObjectMapper exactNumberMapper = new ObjectMapper()
        .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
    
    private final NoSqlProviderRegistry providerRegistry;
    private record NoSqlSession(NoSqlConnection connection, NoSqlDriverProvider provider) {}

    private interface ReadLockGuard extends AutoCloseable {
        @Override void close();
    }

    private final Map<String, NoSqlSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> mongoTxSessions = new ConcurrentHashMap<>();
    private final java.util.concurrent.locks.ReentrantReadWriteLock[] idLocks =
        new java.util.concurrent.locks.ReentrantReadWriteLock[64];
    
    public NoSqlRequestHandler(NoSqlProviderRegistry providerRegistry) {
        this.providerRegistry = providerRegistry;
        for (int i = 0; i < idLocks.length; i++) {
            idLocks[i] = new java.util.concurrent.locks.ReentrantReadWriteLock();
        }
    }

    private java.util.concurrent.locks.ReentrantReadWriteLock rwLockFor(String id) {
        int idx = id == null ? 0 : (id.hashCode() & 0x7fffffff) % idLocks.length;
        return idLocks[idx];
    }

    private ReadLockGuard acquireReadLock(String id) {
        var lock = rwLockFor(id).readLock();
        lock.lock();
        return lock::unlock;
    }

    private NoSqlSession getSession(String connectionId) throws DBearException {
        NoSqlSession session = sessions.get(connectionId);
        if (session == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId);
        }
        return session;
    }

    private NoSqlConnection lookupConn(String connectionId) {
        NoSqlSession s = sessions.get(connectionId);
        return s != null ? s.connection() : null;
    }

    private NoSqlDriverProvider lookupProvider(String connectionId) {
        NoSqlSession s = sessions.get(connectionId);
        return s != null ? s.provider() : null;
    }

    private void cleanupConnectionLocked(String connectionId) {
        NoSqlSession oldSession = sessions.remove(connectionId);
        NoSqlConnection oldConn = oldSession != null ? oldSession.connection() : null;
        NoSqlDriverProvider oldProvider = oldSession != null ? oldSession.provider() : null;
        Set<String> activeTxSessions = mongoTxSessions.remove(connectionId);
        if (activeTxSessions != null && oldConn != null
                && oldProvider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider) {
            for (String sessionId : activeTxSessions) {
                try {
                    mongoProvider.abortTransaction(oldConn, sessionId);
                } catch (Exception e) {
                    log.warn("Error cleaning up MongoDB transaction session {} on disconnect: {}",
                        sessionId, e.getMessage());
                }
            }
        }
        if (oldConn != null) {
            try {
                oldConn.close();
            } catch (Exception e) {
                log.warn("Error closing NoSQL connection: {}", connectionId, e);
            }
        }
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
        
        var writeLock = rwLockFor(connectionId).writeLock();
        writeLock.lock();
        try {
            if (sessions.containsKey(connectionId)) {
                cleanupConnectionLocked(connectionId);
            }
            try {
                NoSqlConnection connection = provider.connect(url, user, password, properties);
                sessions.put(connectionId, new NoSqlSession(connection, provider));
                
                String parsedHost = "localhost";
                int parsedPort = provider.getDefaultPort();
                try {
                    java.net.URI parsedUri = new java.net.URI(url);
                    if (parsedUri.getHost() != null && !parsedUri.getHost().isBlank()) {
                        parsedHost = parsedUri.getHost();
                    }
                    if (parsedUri.getPort() > 0) {
                        parsedPort = parsedUri.getPort();
                    }
                } catch (Exception ignored) {}
                NoSqlConnectionInfo info = new NoSqlConnectionInfo();
                info.setConnectionId(connectionId);
                info.setDriver(driverId);
                info.setCategory(convertCategory(provider.getCategory()));
                info.setHost(parsedHost);
                info.setPort(parsedPort);
                info.setState("CONNECTED");
                info.setConnectedAt(System.currentTimeMillis());
                info.setLastUsedAt(System.currentTimeMillis());
                
                log.info("Connected to NoSQL database: {} ({})", driverId, connectionId);
                return info;
                
            } catch (NoSqlException e) {
                throw createException(e.getErrorCode(), e.getMessage());
            }
        } finally {
            writeLock.unlock();
        }
    }
    
    @Override
    public void disconnect(DisconnectRequest request) throws DBearException, TException {
        String connectionId = request.getConnectionId();
        var writeLock = rwLockFor(connectionId).writeLock();
        writeLock.lock();
        try {
            cleanupConnectionLocked(connectionId);
            log.info("Disconnected from NoSQL database: {}", connectionId);
        } finally {
            writeLock.unlock();
        }
    }
    
    @Override
    public void ping(String connectionId) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        
        try {
            connection.ping();
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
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
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlSession session = getSession(connectionId);
        NoSqlConnection connection = session.connection();
        NoSqlDriverProvider rawProvider = session.provider();
        if (rawProvider == null) {
            throw createException("PROVIDER_NOT_FOUND", "No provider for driver: " + connection.getDriverId());
        }
        try {
            if (rawProvider instanceof DocumentProvider dp) {
                return dp.listDatabases(connection);
            }
            if (rawProvider instanceof WideColumnProvider wp) {
                return wp.listKeyspaces(connection);
            }
            if (rawProvider instanceof org.dbear.plugin.api.nosql.scylladb.ScyllaDbProvider) {
                return List.of("default");
            }
            if (rawProvider instanceof VectorProvider) {
                return List.of("default");
            }
            if (rawProvider instanceof org.dbear.plugin.api.nosql.turso.TursoProvider tp) {
                return tp.listDatabases(connection).stream()
                    .map(org.dbear.plugin.api.nosql.turso.TursoDatabaseInfo::name)
                    .collect(Collectors.toList());
            }
            if (rawProvider instanceof org.dbear.plugin.api.nosql.datastax.DataStaxProvider dsp) {
                return dsp.listNamespaces(connection);
            }
            throw createException("UNSUPPORTED_OPERATION",
                "Driver does not support listing databases: " + connection.getDriverId());
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public List<org.dbear.thrift.CollectionInfo> listCollections(String connectionId, String database) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlSession session = getSession(connectionId);
        NoSqlConnection connection = session.connection();
        NoSqlDriverProvider rawProvider = session.provider();
        if (rawProvider == null) {
            throw createException("PROVIDER_NOT_FOUND", "No provider for driver: " + connection.getDriverId());
        }
        try {
            if (rawProvider instanceof DocumentProvider dp) {
                List<org.dbear.plugin.api.nosql.model.CollectionInfo> collections =
                    dp.listCollections(connection, database);
                return collections.stream()
                    .map(this::convertCollectionInfo)
                    .collect(Collectors.toList());
            }
            if (rawProvider instanceof WideColumnProvider wp) {
                return wp.listTables(connection, database).stream()
                    .map(t -> {
                        org.dbear.thrift.CollectionInfo ci = new org.dbear.thrift.CollectionInfo();
                        ci.setName(t);
                        ci.setType("table");
                        return ci;
                    })
                    .collect(Collectors.toList());
            }
            if (rawProvider instanceof org.dbear.plugin.api.nosql.scylladb.ScyllaDbProvider sp) {
                return sp.listTables(connection).stream()
                    .map(t -> {
                        org.dbear.thrift.CollectionInfo ci = new org.dbear.thrift.CollectionInfo();
                        ci.setName(t);
                        ci.setType("table");
                        return ci;
                    })
                    .collect(Collectors.toList());
            }
            if (rawProvider instanceof VectorProvider vp) {
                return vp.listCollections(connection).stream()
                    .map(vc -> {
                        org.dbear.thrift.CollectionInfo ci = new org.dbear.thrift.CollectionInfo();
                        ci.setName(vc.name());
                        ci.setType("vector");
                        ci.setDocumentCount(vc.vectorCount());
                        return ci;
                    })
                    .collect(Collectors.toList());
            }
            if (rawProvider instanceof org.dbear.plugin.api.nosql.datastax.DataStaxProvider dsp) {
                return dsp.listCollections(connection, database).stream()
                    .map(dc -> {
                        org.dbear.thrift.CollectionInfo ci = new org.dbear.thrift.CollectionInfo();
                        ci.setName(dc.name());
                        ci.setType("collection");
                        return ci;
                    })
                    .collect(Collectors.toList());
            }
            throw createException("UNSUPPORTED_OPERATION",
                "Driver does not support listing collections: " + connection.getDriverId());
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.DocumentResult documentFind(DocumentFindRequest request) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlSession session = getSession(request.getConnectionId());
        NoSqlConnection connection = session.connection();
        NoSqlDriverProvider rawProvider = session.provider();
        if (rawProvider instanceof org.dbear.plugin.api.nosql.datastax.DataStaxProvider dsp) {
            try {
                String whereClause = request.isSetFilter() ? request.getFilter() : null;
                Map<String, Object> projectionSpec = null;
                if (request.isSetProjection() && request.getProjection() != null && !request.getProjection().isBlank()) {
                    projectionSpec = objectMapper.readValue(request.getProjection(),
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
                }
                int limit = request.isSetLimit() && request.getLimit() > 0 ? request.getLimit() : 100;
                int skip = request.isSetSkip() && request.getSkip() > 0 ? request.getSkip() : 0;
                int pageSize = Math.min(Math.max(limit, 20), 20);
                List<org.dbear.thrift.Document> docs = new ArrayList<>();
                String pageState = null;
                int skipped = 0;
                boolean hasMore = false;
                while (docs.size() < limit) {
                    var dsRes = dsp.searchDocuments(connection, request.getDatabase(), request.getCollection(),
                        whereClause, pageSize, pageState);
                    List<Map<String, Object>> pageDocs = (dsRes != null && dsRes.documents() != null)
                        ? dsRes.documents()
                        : List.of();
                    String nextPageState = (dsRes != null && dsRes.pageState() != null && !dsRes.pageState().isEmpty())
                        ? dsRes.pageState()
                        : null;
                    int idx = 0;
                    while (idx < pageDocs.size() && skipped < skip) {
                        skipped++;
                        idx++;
                    }
                    while (idx < pageDocs.size() && docs.size() < limit) {
                        Map<String, Object> docMap = pageDocs.get(idx++);
                        org.dbear.thrift.Document d = new org.dbear.thrift.Document();
                        Object idObj = docMap.get("_id");
                        d.setId(idObj != null ? idObj.toString() : "");
                        Object body = docMap.containsKey("_document") ? docMap.get("_document") : docMap;
                        if (projectionSpec != null && !projectionSpec.isEmpty()) {
                            Map<String, Object> bodyMap;
                            if (body instanceof Map<?, ?> m) {
                                bodyMap = new LinkedHashMap<>();
                                for (Map.Entry<?, ?> e : m.entrySet()) {
                                    bodyMap.put(String.valueOf(e.getKey()), e.getValue());
                                }
                            } else if (body instanceof String s) {
                                bodyMap = objectMapper.readValue(s,
                                    new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {});
                            } else {
                                bodyMap = null;
                            }
                            if (bodyMap != null) {
                                if (!bodyMap.containsKey("_id") && idObj != null) {
                                    bodyMap.put("_id", idObj);
                                }
                                boolean hasNonIdKeys = projectionSpec.keySet().stream()
                                    .anyMatch(k -> !"_id".equals(k));
                                boolean includeMode = hasNonIdKeys
                                    ? projectionSpec.entrySet().stream()
                                        .anyMatch(e -> !"_id".equals(e.getKey()) && isProjectionTruthy(e.getValue()))
                                    : isProjectionTruthy(projectionSpec.get("_id"));
                                Map<String, Object> projected = new LinkedHashMap<>();
                                if (includeMode) {
                                    if (!projectionSpec.containsKey("_id") || isProjectionTruthy(projectionSpec.get("_id"))) {
                                        if (bodyMap.containsKey("_id")) {
                                            projected.put("_id", bodyMap.get("_id"));
                                        }
                                    }
                                    for (Map.Entry<String, Object> pe : projectionSpec.entrySet()) {
                                        if (isProjectionTruthy(pe.getValue())) {
                                            applyNestedInclude(bodyMap, projected, pe.getKey().split("\\."), 0);
                                        }
                                    }
                                } else {
                                    projected.putAll(deepCopyMap(bodyMap));
                                    for (Map.Entry<String, Object> pe : projectionSpec.entrySet()) {
                                        if (!isProjectionTruthy(pe.getValue())) {
                                            applyNestedExclude(projected, pe.getKey().split("\\."), 0);
                                        }
                                    }
                                }
                                body = projected;
                            }
                        }
                        String json = (body instanceof String s) ? s : objectMapper.writeValueAsString(body);
                        d.setJson(json);
                        docs.add(d);
                    }
                    if (idx < pageDocs.size()) {
                        hasMore = true;
                        break;
                    }
                    if (nextPageState == null || nextPageState.isEmpty() || nextPageState.equals(pageState)) {
                        hasMore = false;
                        break;
                    }
                    pageState = nextPageState;
                    if (docs.size() >= limit) {
                        hasMore = true;
                        break;
                    }
                }
                org.dbear.thrift.DocumentResult out = new org.dbear.thrift.DocumentResult();
                out.setDocuments(docs);
                out.setTotalCount(hasMore ? -1 : (skipped + docs.size()));
                out.setHasMore(hasMore);
                return out;
            } catch (NoSqlException e) {
                throw createException(e.getErrorCode(), e.getMessage());
            } catch (Exception e) {
                throw createException("DATASTAX_ERROR", e.getMessage());
            }
        }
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
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("QUERY_ERROR", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.InsertResult documentInsert(DocumentInsertRequest request) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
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
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("INSERT_ERROR", e.getMessage());
        }
        }
    }
    
    @Override
    public NoSqlUpdateResult documentUpdate(DocumentUpdateRequest request) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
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
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPDATE_ERROR", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.DeleteResult documentDelete(DocumentDeleteRequest request) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlSession session = getSession(request.getConnectionId());
        NoSqlConnection connection = session.connection();
        NoSqlDriverProvider rawProvider = session.provider();
        if (rawProvider instanceof org.dbear.plugin.api.nosql.datastax.DataStaxProvider dsp) {
            if (request.isMulti()) {
                throw createException("UNSUPPORTED_OPERATION",
                    "DataStax Document API only supports single-document delete by _id");
            }
            try {
                String filterJson = request.getFilter();
                if (filterJson == null || filterJson.isBlank()) {
                    throw createException("INVALID_ARGUMENT", "DataStax delete requires a filter containing _id");
                }
                com.fasterxml.jackson.databind.JsonNode root = exactNumberMapper.readTree(filterJson);
                if (root == null || !root.isObject() || root.size() != 1 || !root.has("_id")) {
                    throw createException("INVALID_ARGUMENT",
                        "DataStax delete filter must specify a single non-null _id");
                }
                com.fasterxml.jackson.databind.JsonNode idNode = root.get("_id");
                if (idNode == null || idNode.isNull() || !idNode.isValueNode()) {
                    throw createException("INVALID_ARGUMENT",
                        "DataStax delete filter must specify a single non-null scalar _id");
                }
                String docId = idNode.isTextual()
                    ? idNode.textValue()
                    : (idNode.isBigDecimal() ? idNode.decimalValue().toPlainString() : idNode.asText());
                dsp.deleteDocument(connection, request.getDatabase(), request.getCollection(), docId);
                return new org.dbear.thrift.DeleteResult().setDeletedCount(1L);
            } catch (DBearException e) {
                throw e;
            } catch (NoSqlException e) {
                throw createException(e.getErrorCode(), e.getMessage());
            } catch (Exception e) {
                throw createException("DELETE_ERROR", e.getMessage());
            }
        }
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
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("DELETE_ERROR", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.KeyValue kvGet(KeyValueGetRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlSession session = getSession(request.getConnectionId());
        NoSqlConnection connection = session.connection();
        if (!(session.provider() instanceof KeyValueProvider provider)) {
            throw createException("INVALID_PROVIDER",
                "Provider does not support key-value operations: " + session.provider().getDriverId());
        }
        
        try {
            KeyValueProvider.KeyValueEntry entry = provider.getEntry(connection, request.getKey());
            if (entry == null || entry.value() == null) {
                throw createException("KEY_NOT_FOUND", "Key not found: " + request.getKey());
            }
            org.dbear.thrift.KeyValue kv = new org.dbear.thrift.KeyValue();
            kv.setKey(request.getKey());
            kv.setValue(entry.value());
            kv.setType(entry.type() != null && !entry.type().isEmpty() ? entry.type() : "string");
            kv.setTtl(entry.ttl());
            return kv;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    // Opcode 137 reuses the MGET envelope with [command, key, ...arguments].
    // Never pass a client-supplied command through to an untyped driver API.
    public org.dbear.thrift.KeyValue kvExecute(KeyValueDeleteRequest request) throws DBearException {
        if (request == null || request.getConnectionId() == null || request.getConnectionId().isBlank()) {
            throw createException("INVALID_ARGUMENT", "A connection ID is required");
        }
        List<String> args = request.getKeys();
        if (args == null || args.size() < 2 || args.stream().anyMatch(Objects::isNull)) {
            throw createException("INVALID_ARGUMENT", "Expected a command, key and non-null arguments");
        }
        String command = args.get(0);
        String key = args.get(1);
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
            NoSqlSession session = getSession(request.getConnectionId());
            if (!(session.provider() instanceof KeyValueProvider provider)) {
                throw createException("INVALID_PROVIDER",
                    "Provider does not support key-value operations: " + session.provider().getDriverId());
            }
            NoSqlConnection connection = session.connection();
            Object result = switch (command) {
                case "HSET" -> {
                    requireKvArity(args, 4);
                    provider.hset(connection, key, args.get(2), args.get(3));
                    yield "OK";
                }
                case "HGETALL" -> {
                    requireKvArity(args, 2);
                    yield provider.hgetall(connection, key).entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry -> List.of(entry.getKey(), entry.getValue()))
                        .toList();
                }
                case "LPUSH", "SADD" -> {
                    if (args.size() < 3) {
                        throw createException("INVALID_ARGUMENT", command + " requires at least one value");
                    }
                    String[] values = args.subList(2, args.size()).toArray(String[]::new);
                    yield command.equals("LPUSH") ? provider.lpush(connection, key, values)
                        : provider.sadd(connection, key, values);
                }
                case "LRANGE" -> {
                    requireKvArity(args, 4);
                    long start = parseListIndex(args.get(2));
                    long stop = parseListIndex(args.get(3));
                    yield List.copyOf(provider.lrange(connection, key, start, stop));
                }
                case "SMEMBERS" -> {
                    requireKvArity(args, 2);
                    yield List.copyOf(provider.smembers(connection, key));
                }
                default -> throw createException("UNSUPPORTED_COMMAND", "Unsupported key collection operation");
            };
            var reply = new org.dbear.thrift.KeyValue();
            reply.setKey(command);
            reply.setValue(objectMapper.writeValueAsString(result));
            reply.setType("json");
            reply.setTtl(-1L);
            return reply;
        } catch (DBearException e) {
            throw e;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("KV_EXECUTE_FAILED", e.getMessage());
        }
    }

    private void requireKvArity(List<String> args, int size) throws DBearException {
        if (args.size() != size) {
            throw createException("INVALID_ARGUMENT", "Wrong number of arguments for " + args.get(0));
        }
    }

    private long parseListIndex(String index) throws DBearException {
        try {
            if (index.matches("[+-]?[0-9]+")) {
                return Long.parseLong(index);
            }
        } catch (NumberFormatException e) {
            throw createException("INVALID_ARGUMENT", "LRANGE index is outside signed 64-bit range");
        }
        throw createException("INVALID_ARGUMENT", "LRANGE requires signed decimal integer indexes");
    }

    public org.dbear.thrift.KeyValue kvMget(KeyValueDeleteRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
            NoSqlSession session = getSession(request.getConnectionId());
            NoSqlConnection connection = session.connection();
            if (!(session.provider() instanceof KeyValueProvider provider)) {
                throw createException("INVALID_PROVIDER",
                    "Provider does not support key-value operations: " + session.provider().getDriverId());
            }
            try {
                List<String> keys = request.getKeys() != null ? request.getKeys() : List.of();
                Map<String, String> found = keys.isEmpty() ? Map.of() : provider.mget(connection, keys);
                List<String> ordered = new ArrayList<>(keys.size());
                for (String k : keys) {
                    ordered.add(found != null ? found.get(k) : null);
                }
                org.dbear.thrift.KeyValue kv = new org.dbear.thrift.KeyValue();
                kv.setKey("MGET");
                kv.setValue(objectMapper.writeValueAsString(ordered));
                kv.setType("json");
                kv.setTtl(-1L);
                return kv;
            } catch (NoSqlException e) {
                throw createException(e.getErrorCode(), e.getMessage());
            } catch (Exception e) {
                throw createException("MGET_FAILED", e.getMessage());
            }
        }
    }

    public long kvExists(KeyValueDeleteRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
            NoSqlSession session = getSession(request.getConnectionId());
            NoSqlConnection connection = session.connection();
            if (!(session.provider() instanceof KeyValueProvider provider)) {
                throw createException("INVALID_PROVIDER",
                    "Provider does not support key-value operations: " + session.provider().getDriverId());
            }
            try {
                List<String> keys = request.getKeys() != null ? request.getKeys() : List.of();
                return keys.isEmpty() ? 0L : provider.exists(connection, keys);
            } catch (NoSqlException e) {
                throw createException(e.getErrorCode(), e.getMessage());
            }
        }
    }

    public void kvRename(KeyValueDeleteRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
            NoSqlSession session = getSession(request.getConnectionId());
            NoSqlConnection connection = session.connection();
            if (!(session.provider() instanceof KeyValueProvider provider)) {
                throw createException("INVALID_PROVIDER",
                    "Provider does not support key-value operations: " + session.provider().getDriverId());
            }
            List<String> keys = request.getKeys();
            if (keys == null || keys.size() != 2) {
                throw createException("INVALID_ARGUMENT", "RENAME requires exactly 2 keys: oldKey and newKey");
            }
            try {
                provider.rename(connection, keys.get(0), keys.get(1));
            } catch (NoSqlException e) {
                throw createException(e.getErrorCode(), e.getMessage());
            }
        }
    }

    @Override
    public void kvSet(KeyValueSetRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        KeyValueProvider provider = getKeyValueProvider(request.getConnectionId());
        
        try {
            if (request.isSetTtlSeconds() && request.getTtlSeconds() == -2L) {
                provider.updateExistingKeepTtl(connection, request.getKey(), request.getValue());
            } else if (request.isSetTtlSeconds() && request.getTtlSeconds() == -3L) {
                provider.createIfAbsent(connection, request.getKey(), request.getValue());
            } else if (request.isSetTtlSeconds()) {
                provider.set(connection, request.getKey(), request.getValue(), request.getTtlSeconds());
            } else {
                provider.set(connection, request.getKey(), request.getValue());
            }
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long kvDelete(KeyValueDeleteRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        KeyValueProvider provider = getKeyValueProvider(request.getConnectionId());
        
        try {
            return provider.delete(connection, request.getKeys());
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.ScanResult kvScan(KeyValueScanRequest request) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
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
    }
    
    @Override
    public long kvTtl(String connectionId, String key) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        KeyValueProvider provider = getKeyValueProvider(connectionId);
        
        try {
            return provider.ttl(connection, key);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public boolean kvExpire(String connectionId, String key, long seconds) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        KeyValueProvider provider = getKeyValueProvider(connectionId);
        
        try {
            return provider.expire(connection, key, seconds);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String kvType(String connectionId, String key) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        KeyValueProvider provider = getKeyValueProvider(connectionId);
        
        try {
            return provider.type(connection, key);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public List<String> graphListLabels(String connectionId) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.listLabels(connection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public List<String> graphListRelationshipTypes(String connectionId) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.listRelationshipTypes(connection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.GraphResult graphQuery(GraphQueryRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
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
    }
    
    @Override
    public org.dbear.thrift.GraphNode graphCreateNode(String connectionId, List<String> labels, String properties) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public org.dbear.thrift.GraphRelationship graphCreateRelationship(String connectionId, String startNodeId, 
            String endNodeId, String type, String properties) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public void graphDeleteNode(String connectionId, String nodeId) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            provider.deleteNode(connection, nodeId);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void graphDeleteRelationship(String connectionId, String relationshipId) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            provider.deleteRelationship(connection, relationshipId);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public List<String> graphListPropertyKeys(String connectionId) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.listPropertyKeys(connection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.GraphNode graphGetNode(String connectionId, String nodeId) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            org.dbear.plugin.api.nosql.model.GraphNode node = provider.getNodeById(connection, nodeId);
            return node != null ? convertGraphNode(node) : null;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.GraphRelationship graphGetRelationship(String connectionId, String relationshipId) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public org.dbear.thrift.GraphNode graphUpdateNode(String connectionId, String nodeId, String properties) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public org.dbear.thrift.GraphRelationship graphUpdateRelationship(String connectionId, String relationshipId, 
            String properties) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public long graphCountNodes(String connectionId, String label) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.countNodes(connection, label);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long graphCountRelationships(String connectionId, String type) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        GraphProvider provider = getGraphProvider(connectionId);
        
        try {
            return provider.countRelationships(connection, type);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public List<org.dbear.thrift.VectorCollectionInfo> vectorListCollections(String connectionId) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public void vectorCreateCollection(String connectionId, String name, int dimension, String metricType) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public void vectorDropCollection(String connectionId, String name) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            provider.dropCollection(connection, name);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void vectorInsert(VectorInsertRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        VectorProvider provider = getVectorProvider(request.getConnectionId());
        
        try {
            List<String> ids = request.getIds();
            List<List<Double>> vectors = request.getVectors();
            List<String> metadataList = request.getMetadata();

            if (ids == null || vectors == null || ids.size() != vectors.size()) {
                throw new NoSqlException("INVALID_BATCH", "Vector ids and vectors must have matching lengths");
            }

            List<float[]> parsedVectors = new ArrayList<>(ids.size());
            List<Map<String, Object>> parsedMetas = new ArrayList<>(ids.size());
            for (int i = 0; i < ids.size(); i++) {
                List<Double> vectorList = vectors.get(i);
                if (vectorList == null || vectorList.isEmpty()) {
                    throw new NoSqlException("INVALID_BATCH", "Vector at index " + i + " is empty");
                }
                float[] vector = toValidatedFloatVector(vectorList, "Vector at index " + i);
                parsedVectors.add(vector);

                Map<String, Object> metadata = null;
                if (metadataList != null && i < metadataList.size() && metadataList.get(i) != null) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> parsed = objectMapper.readValue(metadataList.get(i), Map.class);
                    metadata = parsed;
                }
                parsedMetas.add(metadata);
            }

            provider.insertBatch(connection, request.getCollection(), ids, parsedVectors, parsedMetas);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("INSERT_ERROR", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.VectorSearchResult vectorSearch(VectorSearchRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        VectorProvider provider = getVectorProvider(request.getConnectionId());
        
        try {
            float[] queryVector = toValidatedFloatVector(request.getQueryVector(), "Query vector");
            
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
    }
    
    @Override
    public void vectorDelete(String connectionId, String collection, List<String> ids) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            provider.delete(connection, collection, ids);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.VectorCollectionInfo vectorGetCollectionInfo(String connectionId, String name) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public void vectorCreateIndex(String connectionId, String collection, String indexType, String params) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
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
    }
    
    @Override
    public void vectorDropIndex(String connectionId, String collection) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        NoSqlConnection connection = getConnection(connectionId);
        VectorProvider provider = getVectorProvider(connectionId);
        
        try {
            provider.dropIndex(connection, collection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void vectorUpsert(VectorInsertRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        VectorProvider provider = getVectorProvider(request.getConnectionId());
        
        try {
            List<String> ids = request.getIds();
            List<List<Double>> vectors = request.getVectors();
            List<String> metadataList = request.getMetadata();

            // Pre-validate and parse entire batch before writing any point
            List<float[]> parsedVectors = new ArrayList<>(ids.size());
            List<Map<String, Object>> parsedMetadatas = new ArrayList<>(ids.size());
            for (int i = 0; i < ids.size(); i++) {
                List<Double> vectorList = vectors.get(i);
                float[] vector = toValidatedFloatVector(vectorList, "Vector at index " + i);
                parsedVectors.add(vector);

                Map<String, Object> metadata = null;
                if (metadataList != null && i < metadataList.size() && metadataList.get(i) != null) {
                    Object parsed = objectMapper.readValue(metadataList.get(i), Object.class);
                    if (parsed != null && !(parsed instanceof Map)) {
                        throw createException("INVALID_METADATA",
                            "Vector entry " + i + " metadata must be a JSON object");
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> map = (Map<String, Object>) parsed;
                    metadata = map;
                }
                parsedMetadatas.add(metadata);
            }

            int succeeded = 0;
            try {
                for (int i = 0; i < ids.size(); i++) {
                    provider.upsert(connection, request.getCollection(), ids.get(i),
                        parsedVectors.get(i), parsedMetadatas.get(i));
                    succeeded++;
                }
            } catch (NoSqlException e) {
                if (succeeded > 0) {
                    throw createException("PARTIAL_UPSERT_ERROR",
                        "Partial failure after upserting " + succeeded + "/" + ids.size()
                            + " items: " + e.getMessage());
                }
                throw e;
            } catch (Exception e) {
                if (succeeded > 0) {
                    throw createException("PARTIAL_UPSERT_ERROR",
                        "Partial failure after upserting " + succeeded + "/" + ids.size()
                            + " items: " + e.getMessage());
                }
                throw e;
            }
        } catch (DBearException e) {
            throw e;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPSERT_ERROR", e.getMessage());
        }
        }
    }

    public org.dbear.thrift.GraphResult wideColumnQuery(GraphQueryRequest request)
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
            var session = getSession(request.getConnectionId());
            NoSqlConnection connection = session.connection();
            NoSqlDriverProvider rawProvider = session.provider();
            if (!(rawProvider instanceof WideColumnProvider wp)) {
                throw createException("UNSUPPORTED_OPERATION",
                    "Connection does not support Wide-Column CQL queries");
            }
            try {
                List<Map<String, Object>> rows = wp.executeQuery(connection, request.getQuery());
                org.dbear.thrift.GraphResult thrift = new org.dbear.thrift.GraphResult();
                List<String> records = new ArrayList<>();
                List<String> keys = new ArrayList<>();
                if (rows != null) {
                    if (!rows.isEmpty() && rows.get(0) != null) {
                        keys.addAll(rows.get(0).keySet());
                    }
                    for (Map<String, Object> row : rows) {
                        records.add(objectMapper.writeValueAsString(row));
                    }
                }
                thrift.setRecords(records);
                thrift.setKeys(keys);
                thrift.setTotalCount(records.size());
                return thrift;
            } catch (NoSqlException e) {
                throw createException(e.getErrorCode(), e.getMessage());
            } catch (Exception e) {
                throw createException("WIDE_COLUMN_QUERY_ERROR", e.getMessage());
            }
        }
    }
    
    @Override
    public org.dbear.thrift.VectorSearchResult vectorHybridSearch(VectorHybridSearchRequest request) 
            throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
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
    }
    
    @Override
    public String documentAggregate(DocumentAggregateRequest request) throws DBearException, TException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        NoSqlConnection connection = getConnection(request.getConnectionId());
        DocumentProvider provider = getDocumentProvider(request.getConnectionId());
        
        try {
            List<String> pipeline = request.getPipeline();
            String pipelineJson = "{\"pipeline\":[" + String.join(",", pipeline) + "]}";
            try {
                org.dbear.plugin.api.nosql.model.DocumentResult docRes = provider.aggregateJson(
                    connection, request.getDatabase(), request.getCollection(), pipelineJson);
                List<Object> parsedDocs = new ArrayList<>();
                for (org.dbear.plugin.api.nosql.model.Document d : docRes.documents()) {
                    parsedDocs.add(objectMapper.readValue(d.json(), Object.class));
                }
                return objectMapper.writeValueAsString(parsedDocs);
            } catch (NoSqlException nse) {
                if (!"UNSUPPORTED".equals(nse.getErrorCode())) {
                    throw nse;
                }
            }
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
    }
    
    private NoSqlConnection getConnection(String connectionId) throws DBearException {
        NoSqlConnection connection = lookupConn(connectionId);
        if (connection == null) {
            throw createException("CONNECTION_NOT_FOUND", "Connection not found: " + connectionId);
        }
        return connection;
    }
    
    private DocumentProvider getDocumentProvider(String connectionId) throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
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
        NoSqlDriverProvider provider = lookupProvider(connectionId);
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
        NoSqlDriverProvider provider = lookupProvider(connectionId);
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
        NoSqlDriverProvider provider = lookupProvider(connectionId);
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
            case DISTRIBUTED_SQL -> org.dbear.thrift.NoSqlCategory.DISTRIBUTED_SQL;
        };
    }
    
    private String documentToJson(org.dbear.thrift.Document doc) {
        return doc.getJson();
    }
    
    private org.dbear.thrift.Document jsonToDocument(String json) {
        return jsonToDocument("", json);
    }

    private org.dbear.thrift.Document jsonToDocument(String id, String json) {
        org.dbear.thrift.Document doc = new org.dbear.thrift.Document();
        doc.setId(id != null ? id : "");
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
            .map(doc -> jsonToDocument(doc.id(), doc.json()))
            .collect(Collectors.toList()));
        thrift.setTotalCount(result.totalCount());
        thrift.setHasMore(result.hasMore());
        if (result.cursorId() != null) {
            thrift.setCursorId(result.cursorId());
        }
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
            org.dbear.plugin.api.nosql.model.GraphResult result) throws DBearException {
        org.dbear.thrift.GraphResult thrift = new org.dbear.thrift.GraphResult();
        
        List<String> records = new ArrayList<>(result.records().size());
        for (Map<String, Object> record : result.records()) {
            try {
                records.add(objectMapper.writeValueAsString(record));
            } catch (Exception e) {
                log.error("Failed to serialize graph record", e);
                throw createException("SERIALIZATION_ERROR",
                    "Failed to serialize graph result record: " + e.getMessage());
            }
        }
        
        thrift.setRecords(records);
        thrift.setKeys(result.keys());
        thrift.setTotalCount(result.totalCount());
        
        return thrift;
    }
    
    private org.dbear.thrift.GraphNode convertGraphNode(
            org.dbear.plugin.api.nosql.model.GraphNode node) throws DBearException {
        org.dbear.thrift.GraphNode thrift = new org.dbear.thrift.GraphNode();
        thrift.setId(node.id());
        thrift.setLabels(node.labels());
        
        try {
            String propertiesJson = objectMapper.writeValueAsString(node.properties());
            thrift.setProperties(propertiesJson);
        } catch (Exception e) {
            log.error("Failed to serialize node properties", e);
            throw createException("SERIALIZATION_ERROR",
                "Failed to serialize node properties: " + e.getMessage());
        }
        
        return thrift;
    }
    
    private org.dbear.thrift.GraphRelationship convertGraphRelationship(
            org.dbear.plugin.api.nosql.model.GraphRelationship rel) throws DBearException {
        org.dbear.thrift.GraphRelationship thrift = new org.dbear.thrift.GraphRelationship();
        thrift.setId(rel.id());
        thrift.setStartNodeId(rel.startNodeId());
        thrift.setEndNodeId(rel.endNodeId());
        thrift.setType(rel.type());
        
        try {
            String propertiesJson = objectMapper.writeValueAsString(rel.properties());
            thrift.setProperties(propertiesJson);
        } catch (Exception e) {
            log.error("Failed to serialize relationship properties", e);
            throw createException("SERIALIZATION_ERROR",
                "Failed to serialize relationship properties: " + e.getMessage());
        }
        
        return thrift;
    }
    
    private static float[] toValidatedFloatVector(List<Double> vectorList, String context) throws NoSqlException {
        if (vectorList == null || vectorList.isEmpty()) {
            throw new NoSqlException("INVALID_VECTOR", context + " must not be empty");
        }
        float[] vector = new float[vectorList.size()];
        for (int j = 0; j < vectorList.size(); j++) {
            Double raw = vectorList.get(j);
            if (raw == null || !Double.isFinite(raw)) {
                throw new NoSqlException("INVALID_VECTOR",
                    context + " coordinate at index " + j + " is null or non-finite");
            }
            double d = raw;
            if (Math.abs(d) > Float.MAX_VALUE) {
                throw new NoSqlException("INVALID_VECTOR",
                    context + " coordinate " + d + " at index " + j + " overflows 32-bit float");
            }
            float f = (float) d;
            if (d != 0.0 && f == 0.0f) {
                throw new NoSqlException("INVALID_VECTOR",
                    context + " coordinate " + d + " at index " + j + " underflows 32-bit float to 0");
            }
            vector[j] = f;
        }
        return vector;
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
                
                if (match.vector() != null) {
                    List<Double> vector = new ArrayList<>(match.vector().length);
                    for (float v : match.vector()) {
                        vector.add((double) v);
                    }
                    thriftMatch.setVector(vector);
                }
                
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
        thrift.setTotalCount(result.totalCount());
        return thrift;
    }
    
    @Override
    public org.dbear.thrift.MongoChangeStreamResult mongoWatchChanges(org.dbear.thrift.MongoChangeStreamRequest request) 
            throws DBearException {
        throw createException("UNSUPPORTED", "Change streams not yet implemented");
    }
    
    @Override
    public String mongoGridFsUpload(org.dbear.thrift.MongoGridFsUploadRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "GridFS only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoGridFsUploadRequest uploadRequest = 
                new org.dbear.plugin.api.nosql.mongodb.model.MongoGridFsUploadRequest(
                    request.getDatabase(),
                    request.getFilename(),
                    request.getData(),
                    request.isSetMetadata() ? request.getMetadata() : null
                );
            
            return mongoProvider.gridFsUpload(conn, uploadRequest);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public ByteBuffer mongoGridFsDownload(org.dbear.thrift.MongoGridFsDownloadRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "GridFS only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoGridFsDownloadRequest downloadRequest = 
                org.dbear.plugin.api.nosql.mongodb.model.MongoGridFsDownloadRequest.of(
                    request.getDatabase(),
                    request.getFileId()
                );
            
            byte[] data = mongoProvider.gridFsDownload(conn, downloadRequest);
            return ByteBuffer.wrap(data);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public List<org.dbear.thrift.MongoGridFsFileInfo> mongoGridFsList(org.dbear.thrift.MongoGridFsListRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "GridFS only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoGridFsListRequest listRequest = 
                org.dbear.plugin.api.nosql.mongodb.model.MongoGridFsListRequest.of(
                    request.getDatabase(),
                    request.getSkip(),
                    request.getLimit()
                );
            
            List<org.dbear.plugin.api.nosql.mongodb.model.MongoGridFsFileInfo> files = 
                mongoProvider.gridFsList(conn, listRequest);
            
            return files.stream()
                .map(f -> {
                    org.dbear.thrift.MongoGridFsFileInfo thrift = new org.dbear.thrift.MongoGridFsFileInfo();
                    thrift.setId(f.id());
                    thrift.setFilename(f.filename());
                    thrift.setLength(f.length());
                    thrift.setChunkSize(f.chunkSize());
                    thrift.setUploadDate(f.uploadDate());
                    if (f.metadata() != null) {
                        thrift.setMetadata(f.metadata());
                    }
                    return thrift;
                })
                .collect(Collectors.toList());
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoGridFsDelete(String connectionId, String database, String fileId) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "GridFS only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            mongoProvider.gridFsDelete(conn, database, fileId);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String mongoStartTransaction(org.dbear.thrift.MongoStartTransactionRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Transactions only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoStartTransactionRequest txRequest = 
                new org.dbear.plugin.api.nosql.mongodb.model.MongoStartTransactionRequest(
                    request.isSetReadConcern() ? request.getReadConcern() : null,
                    request.isSetWriteConcern() ? request.getWriteConcern() : null,
                    request.isSetMaxCommitTimeMs() ? request.getMaxCommitTimeMs() : null);
            
            String sessionId = mongoProvider.startTransaction(conn, txRequest);
            mongoTxSessions.computeIfAbsent(request.getConnectionId(), k -> ConcurrentHashMap.newKeySet())
                .add(sessionId);
            return sessionId;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoCommitTransaction(String connectionId, String sessionId) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Transactions only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            try {
                mongoProvider.commitTransaction(conn, sessionId);
            } finally {
                Set<String> sids = mongoTxSessions.get(connectionId);
                if (sids != null) {
                    sids.remove(sessionId);
                }
            }
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoAbortTransaction(String connectionId, String sessionId) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Transactions only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            try {
                mongoProvider.abortTransaction(conn, sessionId);
            } finally {
                Set<String> sids = mongoTxSessions.get(connectionId);
                if (sids != null) {
                    sids.remove(sessionId);
                }
            }
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.DocumentResult mongoTextSearch(org.dbear.thrift.MongoTextSearchRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Text search only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoTextSearchRequest searchRequest = 
                new org.dbear.plugin.api.nosql.mongodb.model.MongoTextSearchRequest(
                    request.getDatabase(),
                    request.getCollection(),
                    request.getSearchText(),
                    request.isSetLanguage() ? request.getLanguage() : null,
                    request.isSetCaseSensitive() ? request.isCaseSensitive() : null,
                    request.isSetDiacriticSensitive() ? request.isDiacriticSensitive() : null,
                    request.getSkip(),
                    request.getLimit()
                );
            
            org.dbear.plugin.api.nosql.model.DocumentResult result = mongoProvider.textSearch(conn, searchRequest);
            return convertDocumentResult(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.DocumentResult mongoGeoNear(org.dbear.thrift.MongoGeoNearRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Geospatial queries only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoGeoPoint point = 
                org.dbear.plugin.api.nosql.mongodb.model.MongoGeoPoint.of(
                    request.getPoint().getLongitude(),
                    request.getPoint().getLatitude()
                );
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoGeoNearRequest geoRequest = 
                new org.dbear.plugin.api.nosql.mongodb.model.MongoGeoNearRequest(
                    request.getDatabase(),
                    request.getCollection(),
                    request.getField(),
                    point,
                    request.isSetMaxDistanceMeters() ? request.getMaxDistanceMeters() : null,
                    request.isSetMinDistanceMeters() ? request.getMinDistanceMeters() : null,
                    request.getLimit()
                );
            
            org.dbear.plugin.api.nosql.model.DocumentResult result = mongoProvider.geoNear(conn, geoRequest);
            return convertDocumentResult(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.DocumentResult mongoGeoWithin(org.dbear.thrift.MongoGeoWithinRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Geospatial queries only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            List<org.dbear.plugin.api.nosql.mongodb.model.MongoGeoPoint> polygon = 
                request.getPolygon().stream()
                    .map(p -> org.dbear.plugin.api.nosql.mongodb.model.MongoGeoPoint.of(
                        p.getLongitude(), p.getLatitude()))
                    .collect(Collectors.toList());
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoGeoWithinRequest geoRequest = 
                org.dbear.plugin.api.nosql.mongodb.model.MongoGeoWithinRequest.of(
                    request.getDatabase(),
                    request.getCollection(),
                    request.getField(),
                    polygon
                );
            
            org.dbear.plugin.api.nosql.model.DocumentResult result = mongoProvider.geoWithin(conn, geoRequest);
            return convertDocumentResult(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoCreateIndex(org.dbear.thrift.MongoCreateIndexRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Index management only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoCreateIndexRequest indexRequest = 
                new org.dbear.plugin.api.nosql.mongodb.model.MongoCreateIndexRequest(
                    request.getDatabase(),
                    request.getCollection(),
                    request.getKeys(),
                    request.isSetName() ? request.getName() : null,
                    request.isSetUnique() ? request.isUnique() : null,
                    request.isSetSparse() ? request.isSparse() : null,
                    request.isSetExpireAfterSeconds() ? request.getExpireAfterSeconds() : null,
                    request.isSetPartialFilterExpression() ? request.getPartialFilterExpression() : null
                );
            
            mongoProvider.createIndex(conn, indexRequest);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public List<org.dbear.thrift.MongoIndexInfo> mongoListIndexes(String connectionId, String database, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Index management only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            List<org.dbear.plugin.api.nosql.mongodb.model.MongoIndexInfo> indexes = 
                mongoProvider.listIndexes(conn, database, collection);
            
            return indexes.stream()
                .map(idx -> {
                    org.dbear.thrift.MongoIndexInfo thrift = new org.dbear.thrift.MongoIndexInfo();
                    thrift.setName(idx.name());
                    thrift.setKeys(idx.keys());
                    thrift.setUnique(idx.unique());
                    thrift.setSparse(idx.sparse());
                    if (idx.expireAfterSeconds() != null) {
                        thrift.setExpireAfterSeconds(idx.expireAfterSeconds());
                    }
                    if (idx.partialFilterExpression() != null) {
                        thrift.setPartialFilterExpression(idx.partialFilterExpression());
                    }
                    return thrift;
                })
                .collect(Collectors.toList());
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoDropIndex(String connectionId, String database, String collection, String indexName) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Index management only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            mongoProvider.dropIndex(conn, database, collection, indexName);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoCreateCollection(org.dbear.thrift.MongoCreateCollectionRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Collection management only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoCreateCollectionRequest collRequest = 
                new org.dbear.plugin.api.nosql.mongodb.model.MongoCreateCollectionRequest(
                    request.getDatabase(),
                    request.getCollection(),
                    request.isSetCapped() ? request.isCapped() : null,
                    request.isSetSizeInBytes() ? request.getSizeInBytes() : null,
                    request.isSetMaxDocuments() ? request.getMaxDocuments() : null
                );
            
            mongoProvider.createCollection(conn, collRequest);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoCreateTimeSeriesCollection(org.dbear.thrift.MongoCreateTimeSeriesCollectionRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.getConnectionId());
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(request.getConnectionId());
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Time series collections only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            org.dbear.plugin.api.nosql.mongodb.model.MongoTimeSeriesGranularity granularity = null;
            if (request.isSetGranularity() && request.getGranularity() != null) {
                granularity = org.dbear.plugin.api.nosql.mongodb.model.MongoTimeSeriesGranularity
                    .valueOf(request.getGranularity().name());
            }
            org.dbear.plugin.api.nosql.mongodb.model.MongoCreateTimeSeriesCollectionRequest tsRequest = 
                new org.dbear.plugin.api.nosql.mongodb.model.MongoCreateTimeSeriesCollectionRequest(
                    request.getDatabase(),
                    request.getCollection(),
                    request.getTimeField(),
                    request.isSetMetaField() ? request.getMetaField() : null,
                    granularity
                );
            
            mongoProvider.createTimeSeriesCollection(conn, tsRequest);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void mongoDropCollection(String connectionId, String database, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Collection management only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            mongoProvider.dropCollection(conn, database, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String mongoGetCollectionStats(String connectionId, String database, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Collection stats only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            Map<String, Object> stats = mongoProvider.getCollectionStats(conn, database, collection);
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(stats);
            
        } catch (Exception e) {
            throw createException("GET_STATS_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public String mongoGetDatabaseStats(String connectionId, String database) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Database stats only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            Map<String, Object> stats = mongoProvider.getDatabaseStats(conn, database);
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(stats);
            
        } catch (Exception e) {
            throw createException("GET_STATS_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.MongoSchemaInfo mongoInferDetailedSchema(String connectionId, String database, 
            String collection, int sampleSize) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            NoSqlDriverProvider provider = lookupProvider(connectionId);
            if (!(provider instanceof org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider)) {
                throw createException("UNSUPPORTED", "Schema inference only supported for MongoDB");
            }
            
            org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider mongoProvider = 
                (org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider) provider;
            
            var schemaInfo = mongoProvider.inferDetailedSchema(conn, database, collection, sampleSize);
            
            org.dbear.thrift.MongoSchemaInfo result = new org.dbear.thrift.MongoSchemaInfo();
            result.setFields(convertFieldInfoList(schemaInfo.fields()));
            result.setDocumentCount(schemaInfo.documentCount());
            result.setSampleSize(schemaInfo.sampleSize());
            
            return result;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    private java.util.List<org.dbear.thrift.MongoFieldInfo> convertFieldInfoList(
            java.util.List<org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider.MongoFieldInfo> fields) {
        if (fields == null) return null;
        
        java.util.List<org.dbear.thrift.MongoFieldInfo> result = new java.util.ArrayList<>();
        for (var field : fields) {
            org.dbear.thrift.MongoFieldInfo thriftField = new org.dbear.thrift.MongoFieldInfo();
            thriftField.setPath(field.path());
            thriftField.setType(field.type());
            thriftField.setFrequency(field.frequency());
            if (field.nestedFields() != null) {
                thriftField.setNestedFields(convertFieldInfoList(field.nestedFields()));
            }
            result.add(thriftField);
        }
        return result;
    }
    
    private static boolean isProjectionTruthy(Object val) {
        if (val instanceof Boolean b) return b;
        if (val instanceof Number n) return n.doubleValue() != 0.0;
        return val != null && !"0".equals(val.toString()) && !"false".equalsIgnoreCase(val.toString());
    }

    private static List<Object> deepCopyList(List<?> src) {
        List<Object> listCopy = new ArrayList<>(src.size());
        for (Object item : src) {
            if (item instanceof Map<?, ?> m) {
                listCopy.add(deepCopyMap(m));
            } else if (item instanceof List<?> subList) {
                listCopy.add(deepCopyList(subList));
            } else {
                listCopy.add(item);
            }
        }
        return listCopy;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopyMap(Map<?, ?> src) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : src.entrySet()) {
            String k = String.valueOf(e.getKey());
            Object v = e.getValue();
            if (v instanceof Map<?, ?> sub) {
                copy.put(k, deepCopyMap(sub));
            } else if (v instanceof List<?> list) {
                copy.put(k, deepCopyList(list));
            } else {
                copy.put(k, v);
            }
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static boolean applyNestedIncludeList(List<?> srcList, List<Object> projList, String[] parts, int idx) {
        while (projList.size() < srcList.size()) {
            projList.add(null);
        }
        boolean anyMatch = false;
        for (int i = 0; i < srcList.size(); i++) {
            Object item = srcList.get(i);
            Object curElem = projList.get(i);
            if (item instanceof Map<?, ?> itemMap) {
                Map<String, Object> itemDst = (curElem instanceof Map<?, ?>)
                    ? (Map<String, Object>) curElem
                    : new LinkedHashMap<>();
                applyNestedInclude(itemMap, itemDst, parts, idx);
                projList.set(i, itemDst);
                if (!itemDst.isEmpty()) {
                    anyMatch = true;
                }
            } else if (item instanceof List<?> nestedList) {
                List<Object> nestedDst = (curElem instanceof List<?>)
                    ? (List<Object>) curElem
                    : new ArrayList<>(nestedList.size());
                if (applyNestedIncludeList(nestedList, nestedDst, parts, idx)) {
                    projList.set(i, nestedDst);
                    anyMatch = true;
                } else if (curElem == null) {
                    projList.set(i, nestedDst);
                }
            }
        }
        return anyMatch;
    }

    @SuppressWarnings("unchecked")
    private static void applyNestedInclude(Map<?, ?> src, Map<String, Object> dst, String[] parts, int idx) {
        if (src == null || idx >= parts.length) {
            return;
        }
        String key = parts[idx];
        if (!src.containsKey(key)) {
            return;
        }
        Object val = src.get(key);
        if (idx == parts.length - 1) {
            dst.put(key, val);
            return;
        }
        if (val instanceof Map<?, ?> childSrc) {
            Object existing = dst.get(key);
            Map<String, Object> childDst = (existing instanceof Map<?, ?>)
                ? (Map<String, Object>) existing
                : new LinkedHashMap<>();
            applyNestedInclude(childSrc, childDst, parts, idx + 1);
            if (!childDst.isEmpty()) {
                dst.put(key, childDst);
            }
        } else if (val instanceof List<?> srcList) {
            Object existing = dst.get(key);
            List<Object> projList = (existing instanceof List<?>)
                ? (List<Object>) existing
                : new ArrayList<>(srcList.size());
            if (applyNestedIncludeList(srcList, projList, parts, idx + 1) || existing instanceof List<?>) {
                dst.put(key, projList);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void applyNestedExcludeList(List<?> list, String[] parts, int idx) {
        for (Object item : list) {
            if (item instanceof Map<?, ?> itemMap) {
                applyNestedExclude((Map<String, Object>) itemMap, parts, idx);
            } else if (item instanceof List<?> nestedList) {
                applyNestedExcludeList(nestedList, parts, idx);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void applyNestedExclude(Map<String, Object> target, String[] parts, int idx) {
        if (target == null || idx >= parts.length) {
            return;
        }
        String key = parts[idx];
        if (!target.containsKey(key)) {
            return;
        }
        if (idx == parts.length - 1) {
            target.remove(key);
            return;
        }
        Object val = target.get(key);
        if (val instanceof Map<?, ?> childMap) {
            applyNestedExclude((Map<String, Object>) childMap, parts, idx + 1);
        } else if (val instanceof List<?> list) {
            applyNestedExcludeList(list, parts, idx + 1);
        }
    }

    private DBearException createException(String code, String message) {
        DBearException ex = new DBearException();
        DBearError error = new DBearError();
        error.setCode(code);
        error.setMessage(message);
        ex.setError(error);
        return ex;
    }
    
    // ==================== Redis Extended Operations ====================
    
    private org.dbear.plugin.api.nosql.redis.RedisExtendedProvider getRedisProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (!(provider instanceof org.dbear.plugin.api.nosql.redis.RedisExtendedProvider)) {
            throw createException("UNSUPPORTED", "Feature only supported for Redis");
        }
        return (org.dbear.plugin.api.nosql.redis.RedisExtendedProvider) provider;
    }
    
    @Override
    public long redisPublish(String connectionId, String channel, String message) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.publishCount(conn, channel, message);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String redisXadd(String connectionId, String stream, java.util.Map<String, String> fields) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.xadd(conn, stream, fields);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<RedisStreamEntry> redisXrange(String connectionId, String stream, 
            String start, String end, int count) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisStreamEntry> entries = 
                redisProvider.xrange(conn, stream, start, end, count);
            
            return convertStreamEntries(entries);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<RedisStreamEntry> redisXread(RedisStreamReadRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(request.connectionId);
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisStreamEntry> entries = 
                redisProvider.xread(conn, request.count, request.blockMs, request.streams);
            
            return convertStreamEntries(entries);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void redisXgroupCreate(String connectionId, String stream, String group, 
            String id, boolean mkstream) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            redisProvider.xgroupCreate(conn, stream, group, id, mkstream);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<RedisStreamEntry> redisXreadGroup(RedisStreamGroupReadRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(request.connectionId);
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisStreamEntry> entries = 
                redisProvider.xreadGroup(conn, request.group, request.consumer, 
                    request.count, request.blockMs, request.streams);
            
            return convertStreamEntries(entries);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long redisXack(String connectionId, String stream, String group, 
            java.util.List<String> ids) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.xack(conn, stream, group, ids.toArray(new String[0]));
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long redisXlen(String connectionId, String stream) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.xlen(conn, stream);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String redisEval(RedisEvalRequest request) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(request.connectionId);
            Object result = redisProvider.eval(conn, request.script, request.keys, request.arguments);
            return result != null ? result.toString() : null;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String redisScriptLoad(String connectionId, String script) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.scriptLoad(conn, script);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String redisEvalsha(String connectionId, String sha, java.util.List<String> keys, 
            java.util.List<String> arguments) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            Object result = redisProvider.evalsha(conn, sha, keys, arguments);
            return result != null ? result.toString() : null;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<RedisScoredValue> redisZrangeWithScores(String connectionId, String key, 
            long start, long stop) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisScoredValue> values = 
                redisProvider.zrangeWithScores(conn, key, start, stop);
            
            return convertScoredValues(values);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<RedisScoredValue> redisZrangeByScore(String connectionId, String key, 
            double min, double max, int offset, int count) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisScoredValue> values = 
                redisProvider.zrangeByScore(conn, key, min, max, offset, count);
            
            return convertScoredValues(values);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long redisPfadd(String connectionId, String key, java.util.List<String> elements) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.pfadd(conn, key, elements.toArray(new String[0]));
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long redisPfcount(String connectionId, java.util.List<String> keys) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.pfcount(conn, keys.toArray(new String[0]));
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long redisGeoadd(String connectionId, String key, double longitude, 
            double latitude, String member) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.geoadd(conn, key, longitude, latitude, member);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<RedisGeoResult> redisGeosearch(RedisGeoSearchRequest request) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(request.getConnectionId())) {
        try {
            NoSqlConnection conn = lookupConn(request.connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(request.connectionId);
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisGeoResult> results = 
                redisProvider.geosearch(conn, request.key, request.longitude, request.latitude, 
                    request.radius, request.unit, request.count);
            
            return convertGeoResults(results);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String redisInfo(String connectionId, String section) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            java.util.Map<String, String> info;
            if (section != null && !section.isEmpty()) {
                info = redisProvider.info(conn, section);
            } else {
                info = redisProvider.info(conn);
            }
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(info);
            
        } catch (Exception e) {
            throw createException("INFO_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public long redisDbsize(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.redis.RedisExtendedProvider redisProvider = getRedisProvider(connectionId);
            return redisProvider.dbsize(conn);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    // ==================== Redis Type Conversion Helpers ====================
    
    private java.util.List<RedisStreamEntry> convertStreamEntries(
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisStreamEntry> entries) {
        if (entries == null) {
            return new java.util.ArrayList<>();
        }
        java.util.List<RedisStreamEntry> result = new java.util.ArrayList<>();
        for (org.dbear.plugin.api.nosql.redis.model.RedisStreamEntry entry : entries) {
            RedisStreamEntry thriftEntry = new RedisStreamEntry();
            thriftEntry.setStream(entry.stream());
            thriftEntry.setId(entry.id());
            thriftEntry.setFields(entry.fields());
            result.add(thriftEntry);
        }
        return result;
    }
    
    private java.util.List<RedisScoredValue> convertScoredValues(
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisScoredValue> values) {
        if (values == null) {
            return new java.util.ArrayList<>();
        }
        java.util.List<RedisScoredValue> result = new java.util.ArrayList<>();
        for (org.dbear.plugin.api.nosql.redis.model.RedisScoredValue value : values) {
            RedisScoredValue thriftValue = new RedisScoredValue();
            thriftValue.setMember(value.member());
            thriftValue.setScore(value.score());
            result.add(thriftValue);
        }
        return result;
    }
    
    private java.util.List<RedisGeoResult> convertGeoResults(
            java.util.List<org.dbear.plugin.api.nosql.redis.model.RedisGeoResult> results) {
        if (results == null) {
            return new java.util.ArrayList<>();
        }
        java.util.List<RedisGeoResult> thriftResults = new java.util.ArrayList<>();
        for (org.dbear.plugin.api.nosql.redis.model.RedisGeoResult geoResult : results) {
            RedisGeoResult thriftResult = new RedisGeoResult();
            thriftResult.setMember(geoResult.member());
            thriftResult.setDistance(geoResult.distance());
            if (geoResult.longitude() != null) {
                thriftResult.setLongitude(geoResult.longitude());
            }
            if (geoResult.latitude() != null) {
                thriftResult.setLatitude(geoResult.latitude());
            }
            thriftResult.setGeohash(geoResult.geohash());
            thriftResults.add(thriftResult);
        }
        return thriftResults;
    }
    
    // ==================== Neo4j Extended Operations ====================
    
    private org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider getNeo4jProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (!(provider instanceof org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider)) {
            throw createException("UNSUPPORTED", "Feature only supported for Neo4j");
        }
        return (org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider) provider;
    }
    
    @Override
    public String neo4jBeginTransaction(String connectionId, String database, String accessMode) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            return neo4jProvider.beginTransaction(conn, database, accessMode);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.GraphResult neo4jExecuteInTransaction(String connectionId, String txId, String query, 
            String parameters) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            java.util.Map<String, Object> params = null;
            if (parameters != null && !parameters.isEmpty()) {
                params = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(parameters, new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
            }
            
            org.dbear.plugin.api.nosql.model.GraphResult result = neo4jProvider.executeInTransaction(conn, txId, query, params);
            return convertGraphResult(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("TX_QUERY_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jCommitTransaction(String connectionId, String txId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.commitTransaction(conn, txId);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jRollbackTransaction(String connectionId, String txId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.rollbackTransaction(conn, txId);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public Neo4jBatchResult neo4jExecuteBatch(String connectionId, java.util.List<Neo4jBatchQuery> queries) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            
            java.util.List<String> queryStrings = new java.util.ArrayList<>();
            java.util.List<java.util.Map<String, Object>> paramsList = new java.util.ArrayList<>();
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            
            for (Neo4jBatchQuery bq : queries) {
                queryStrings.add(bq.getQuery());
                if (bq.getParameters() != null && !bq.getParameters().isEmpty()) {
                    paramsList.add(mapper.readValue(bq.getParameters(), 
                        new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {}));
                } else {
                    paramsList.add(java.util.Map.of());
                }
            }
            
            java.util.List<org.dbear.plugin.api.nosql.model.GraphResult> results = 
                neo4jProvider.executeBatch(conn, queryStrings, paramsList);
            
            Neo4jBatchResult batchResult = new Neo4jBatchResult();
            java.util.List<String> jsonResults = new java.util.ArrayList<>();
            for (org.dbear.plugin.api.nosql.model.GraphResult r : results) {
                jsonResults.add(mapper.writeValueAsString(r.records()));
            }
            batchResult.setResults(jsonResults);
            batchResult.setSuccessCount(results.size());
            batchResult.setFailureCount(0);
            
            return batchResult;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("BATCH_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<String> neo4jListDatabases(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            return neo4jProvider.listDatabases(conn);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jCreateDatabase(String connectionId, String database) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.createDatabase(conn, database);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jDropDatabase(String connectionId, String database) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.dropDatabase(conn, database);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<Neo4jIndexInfo> neo4jListIndexes(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            java.util.List<java.util.Map<String, Object>> indexes = neo4jProvider.listIndexes(conn);
            
            java.util.List<Neo4jIndexInfo> result = new java.util.ArrayList<>();
            for (java.util.Map<String, Object> idx : indexes) {
                Neo4jIndexInfo info = new Neo4jIndexInfo();
                info.setName(String.valueOf(idx.getOrDefault("name", "")));
                info.setState(String.valueOf(idx.getOrDefault("state", "")));
                info.setType(String.valueOf(idx.getOrDefault("type", "")));
                info.setEntityType(String.valueOf(idx.getOrDefault("entityType", "")));
                info.setLabelsOrTypes(toStringList(idx.get("labelsOrTypes")));
                info.setProperties(toStringList(idx.get("properties")));
                if (idx.containsKey("indexProvider")) {
                    info.setIndexProvider(String.valueOf(idx.get("indexProvider")));
                }
                result.add(info);
            }
            return result;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jCreateIndex(String connectionId, String name, String label, 
            java.util.List<String> properties, String indexType) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.createIndex(conn, name, label, properties, indexType);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jDropIndex(String connectionId, String name) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.dropIndex(conn, name);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<Neo4jConstraintInfo> neo4jListConstraints(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            java.util.List<java.util.Map<String, Object>> constraints = neo4jProvider.listConstraints(conn);
            
            java.util.List<Neo4jConstraintInfo> result = new java.util.ArrayList<>();
            for (java.util.Map<String, Object> c : constraints) {
                Neo4jConstraintInfo info = new Neo4jConstraintInfo();
                info.setName(String.valueOf(c.getOrDefault("name", "")));
                info.setType(String.valueOf(c.getOrDefault("type", "")));
                info.setEntityType(String.valueOf(c.getOrDefault("entityType", "")));
                info.setLabelsOrTypes(toStringList(c.get("labelsOrTypes")));
                info.setProperties(toStringList(c.get("properties")));
                result.add(info);
            }
            return result;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jCreateConstraint(String connectionId, String name, String label, 
            java.util.List<String> properties, String constraintType) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.createConstraint(conn, name, label, properties, constraintType);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void neo4jDropConstraint(String connectionId, String name) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            neo4jProvider.dropConstraint(conn, name);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public Neo4jServerInfo neo4jGetServerInfo(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            java.util.Map<String, Object> info = neo4jProvider.getServerInfo(conn);
            
            Neo4jServerInfo serverInfo = new Neo4jServerInfo();
            serverInfo.setName(String.valueOf(info.getOrDefault("name", "Neo4j")));
            serverInfo.setVersions(toStringList(info.get("versions")));
            serverInfo.setEdition(String.valueOf(info.getOrDefault("edition", "")));
            if (info.containsKey("config")) {
                serverInfo.setConfig(new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(info.get("config")));
            }
            
            return serverInfo;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("SERVER_INFO_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public Neo4jQueryPlan neo4jExplainQuery(String connectionId, String query, String parameters) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            java.util.Map<String, Object> params = null;
            if (parameters != null && !parameters.isEmpty()) {
                params = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(parameters, new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
            }
            
            org.dbear.plugin.api.nosql.model.GraphResult result = neo4jProvider.explainQuery(conn, query, params);
            return convertToQueryPlan(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("EXPLAIN_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public Neo4jQueryPlan neo4jProfileQuery(String connectionId, String query, String parameters) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider neo4jProvider = getNeo4jProvider(connectionId);
            java.util.Map<String, Object> params = null;
            if (parameters != null && !parameters.isEmpty()) {
                params = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(parameters, new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
            }
            
            org.dbear.plugin.api.nosql.model.GraphResult result = neo4jProvider.profileQuery(conn, query, params);
            return convertToQueryPlan(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("PROFILE_FAILED", e.getMessage());
        }
        }
    }
    
    // ==================== Neo4j Type Conversion Helpers ====================
    
    @SuppressWarnings("unchecked")
    private java.util.List<String> toStringList(Object obj) {
        if (obj == null) {
            return new java.util.ArrayList<>();
        }
        if (obj instanceof java.util.List) {
            java.util.List<String> result = new java.util.ArrayList<>();
            for (Object item : (java.util.List<?>) obj) {
                result.add(String.valueOf(item));
            }
            return result;
        }
        return java.util.List.of(String.valueOf(obj));
    }
    
    private Neo4jQueryPlan convertToQueryPlan(org.dbear.plugin.api.nosql.model.GraphResult result) 
            throws Exception {
        if (result.records().isEmpty()) {
            Neo4jQueryPlan plan = new Neo4jQueryPlan();
            plan.setOperatorType("Unknown");
            plan.setArguments("{}");
            plan.setIdentifiers(new java.util.ArrayList<>());
            return plan;
        }
        
        java.util.Map<String, Object> planData = result.records().get(result.records().size() - 1);
        return convertPlanMap(planData);
    }
    
    @SuppressWarnings("unchecked")
    private Neo4jQueryPlan convertPlanMap(java.util.Map<String, Object> planData) throws Exception {
        Neo4jQueryPlan plan = new Neo4jQueryPlan();
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        
        Object planObj = planData.get("plan");
        if (planObj == null) {
            planObj = planData.get("profile");
        }
        
        if (planObj instanceof java.util.Map) {
            java.util.Map<String, Object> p = (java.util.Map<String, Object>) planObj;
            plan.setOperatorType(String.valueOf(p.getOrDefault("operatorType", "")));
            plan.setArguments(mapper.writeValueAsString(p.getOrDefault("arguments", java.util.Map.of())));
            plan.setIdentifiers(toStringList(p.get("identifiers")));
            
            if (p.containsKey("children")) {
                java.util.List<Neo4jQueryPlan> children = new java.util.ArrayList<>();
                for (Object child : (java.util.List<?>) p.get("children")) {
                    if (child instanceof java.util.Map) {
                        java.util.Map<String, Object> childMap = new java.util.HashMap<>();
                        childMap.put("plan", child);
                        children.add(convertPlanMap(childMap));
                    }
                }
                plan.setChildren(children);
            }
        } else {
            plan.setOperatorType("Unknown");
            plan.setArguments(mapper.writeValueAsString(planData));
            plan.setIdentifiers(new java.util.ArrayList<>());
        }
        
        if (planData.containsKey("dbHits")) {
            plan.setDbHits(((Number) planData.get("dbHits")).longValue());
        }
        if (planData.containsKey("rows")) {
            plan.setRows(((Number) planData.get("rows")).longValue());
        }
        
        return plan;
    }
    
    // ==================== Milvus Extended Operations ====================
    
    private org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider getMilvusProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (!(provider instanceof org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider)) {
            throw createException("UNSUPPORTED", "Feature only supported for Milvus");
        }
        return (org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider) provider;
    }
    
    @Override
    public java.util.List<String> milvusListPartitions(String connectionId, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            return milvusProvider.listPartitions(conn, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusCreatePartition(String connectionId, String collection, String partition) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.createPartition(conn, collection, partition);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusDropPartition(String connectionId, String collection, String partition) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.dropPartition(conn, collection, partition);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusLoadPartitions(String connectionId, String collection, java.util.List<String> partitions) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.loadPartitions(conn, collection, partitions);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusReleasePartitions(String connectionId, String collection, java.util.List<String> partitions) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.releasePartitions(conn, collection, partitions);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusLoadCollection(String connectionId, String collection) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.loadCollection(conn, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusReleaseCollection(String connectionId, String collection) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.releaseCollection(conn, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public boolean milvusIsCollectionLoaded(String connectionId, String collection) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            return milvusProvider.isCollectionLoaded(conn, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusFlush(String connectionId, java.util.List<String> collections) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.flush(conn, collections);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String milvusQuery(String connectionId, String collection, String expr, 
            java.util.List<String> outputFields, int limit) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            java.util.List<java.util.Map<String, Object>> results = 
                milvusProvider.query(conn, collection, expr, outputFields, limit);
            
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(results);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("QUERY_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public String milvusGetByIds(String connectionId, String collection, java.util.List<String> ids, 
            java.util.List<String> outputFields) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            java.util.List<java.util.Map<String, Object>> results = 
                milvusProvider.getByIds(conn, collection, ids, outputFields);
            
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(results);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("GET_BY_IDS_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public long milvusGetRowCount(String connectionId, String collection) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            return milvusProvider.getCollectionRowCount(conn, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public MilvusCollectionStats milvusGetCollectionStats(String connectionId, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            java.util.Map<String, Object> stats = milvusProvider.getCollectionStats(conn, collection);
            
            MilvusCollectionStats result = new MilvusCollectionStats();
            result.setNumOfEntities(((Number) stats.getOrDefault("numOfEntities", 0L)).longValue());
            
            java.util.Map<String, Object> additional = new java.util.HashMap<>(stats);
            additional.remove("numOfEntities");
            if (!additional.isEmpty()) {
                result.setAdditionalStats(new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(additional));
            }
            
            return result;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("GET_STATS_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<String> milvusListAliases(String connectionId, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            return milvusProvider.listAliases(conn, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusCreateAlias(String connectionId, String collection, String alias) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.createAlias(conn, collection, alias);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void milvusDropAlias(String connectionId, String alias) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.milvus.MilvusExtendedProvider milvusProvider = getMilvusProvider(connectionId);
            milvusProvider.dropAlias(conn, alias);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    // ==================== Qdrant Extended Operations ====================
    
    private org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider getQdrantProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (!(provider instanceof org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider)) {
            throw createException("UNSUPPORTED", "Feature only supported for Qdrant");
        }
        return (org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider) provider;
    }
    
    @Override
    public void qdrantCreatePayloadIndex(String connectionId, String collection, String field, 
            String fieldType) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            qdrantProvider.createPayloadIndex(conn, collection, field, fieldType);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void qdrantDeletePayloadIndex(String connectionId, String collection, String field) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            qdrantProvider.deletePayloadIndex(conn, collection, field);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public QdrantScrollResult qdrantScroll(String connectionId, String collection, String cursor, 
            int limit, boolean withPayload, boolean withVectors) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider.ScrollResult result = 
                qdrantProvider.scroll(conn, collection, cursor, limit, withPayload, withVectors);
            
            QdrantScrollResult thriftResult = new QdrantScrollResult();
            thriftResult.setPoints(new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(result.points()));
            thriftResult.setNextCursor(result.nextCursor());
            
            return thriftResult;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("SCROLL_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.VectorSearchResult qdrantRecommend(String connectionId, String collection, 
            java.util.List<String> positiveIds, java.util.List<String> negativeIds, int limit) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            org.dbear.plugin.api.nosql.model.VectorSearchResult result = 
                qdrantProvider.recommend(conn, collection, positiveIds, negativeIds, limit);
            
            return convertVectorSearchResult(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String qdrantCreateSnapshot(String connectionId, String collection) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            return qdrantProvider.createSnapshot(conn, collection);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<QdrantSnapshotInfo> qdrantListSnapshots(String connectionId, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            java.util.List<org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider.SnapshotInfo> snapshots = 
                qdrantProvider.listSnapshots(conn, collection);
            
            java.util.List<QdrantSnapshotInfo> result = new java.util.ArrayList<>();
            for (var s : snapshots) {
                QdrantSnapshotInfo info = new QdrantSnapshotInfo();
                info.setName(s.name());
                info.setCreatedAt(s.createdAt());
                info.setSize(s.size());
                result.add(info);
            }
            return result;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void qdrantDeleteSnapshot(String connectionId, String collection, String snapshotName) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            qdrantProvider.deleteSnapshot(conn, collection, snapshotName);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public long qdrantCountPoints(String connectionId, String collection, String filter) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            return qdrantProvider.countPoints(conn, collection, filter);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String qdrantGetPoints(String connectionId, String collection, java.util.List<String> ids, 
            boolean withPayload, boolean withVectors) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.qdrant.QdrantExtendedProvider qdrantProvider = getQdrantProvider(connectionId);
            java.util.List<java.util.Map<String, Object>> points = 
                qdrantProvider.getPoints(conn, collection, ids, withPayload, withVectors);
            
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(points);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("GET_POINTS_FAILED", e.getMessage());
        }
        }
    }
    
    private org.dbear.plugin.api.nosql.cassandra.CassandraExtendedProvider getCassandraProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (!(provider instanceof org.dbear.plugin.api.nosql.cassandra.CassandraExtendedProvider)) {
            throw createException("UNSUPPORTED", "Feature only supported for Cassandra");
        }
        return (org.dbear.plugin.api.nosql.cassandra.CassandraExtendedProvider) provider;
    }
    
    @Override
    public void cassandraExecuteBatch(String connectionId, java.util.List<String> statements, String batchType) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            getCassandraProvider(connectionId).executeBatch(conn, statements, batchType);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void cassandraInsertWithTtl(String connectionId, String keyspace, String table, 
            String values, int ttlSeconds) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.Map<String, Object> valuesMap = objectMapper.readValue(values, 
                new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
            getCassandraProvider(connectionId).insertWithTtl(conn, keyspace, table, valuesMap, ttlSeconds);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("INSERT_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public void cassandraUpdateWithTtl(String connectionId, String keyspace, String table, 
            String values, String whereClause, int ttlSeconds) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.Map<String, Object> valuesMap = objectMapper.readValue(values, 
                new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
            getCassandraProvider(connectionId).updateWithTtl(conn, keyspace, table, valuesMap, whereClause, ttlSeconds);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPDATE_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public boolean cassandraInsertIfNotExists(String connectionId, String keyspace, String table, 
            String values) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.Map<String, Object> valuesMap = objectMapper.readValue(values, 
                new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
            return getCassandraProvider(connectionId).insertIfNotExists(conn, keyspace, table, valuesMap);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("INSERT_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public boolean cassandraUpdateIf(String connectionId, String keyspace, String table, 
            String values, String whereClause, String condition) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.Map<String, Object> valuesMap = objectMapper.readValue(values, 
                new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
            return getCassandraProvider(connectionId).updateIf(conn, keyspace, table, valuesMap, whereClause, condition);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPDATE_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public boolean cassandraDeleteIf(String connectionId, String keyspace, String table, 
            String whereClause, String condition) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            return getCassandraProvider(connectionId).deleteIf(conn, keyspace, table, whereClause, condition);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String cassandraPrepareStatement(String connectionId, String cql) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            return getCassandraProvider(connectionId).prepareStatement(conn, cql);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String cassandraExecutePrepared(String connectionId, String preparedId, String values) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<Object> valuesList = objectMapper.readValue(values, 
                new com.fasterxml.jackson.core.type.TypeReference<java.util.List<Object>>() {});
            java.util.List<java.util.Map<String, Object>> result = 
                getCassandraProvider(connectionId).executePrepared(conn, preparedId, valuesList);
            
            return objectMapper.writeValueAsString(result);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("EXECUTE_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.CassandraPagedResult cassandraExecuteQueryPaged(String connectionId, 
            String cql, int pageSize, String pagingState) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            var result = getCassandraProvider(connectionId).executeQueryPaged(conn, cql, pageSize, pagingState);
            
            org.dbear.thrift.CassandraPagedResult thriftResult = new org.dbear.thrift.CassandraPagedResult();
            thriftResult.setRows(objectMapper.writeValueAsString(result.rows()));
            thriftResult.setNextPagingState(result.nextPagingState());
            thriftResult.setHasMore(result.hasMore());
            
            return thriftResult;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("QUERY_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.CassandraTraceResult cassandraExecuteWithTracing(String connectionId, String cql) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<java.util.Map<String, Object>> result = 
                getCassandraProvider(connectionId).executeWithTracing(conn, cql);
            
            org.dbear.thrift.CassandraTraceResult thriftResult = new org.dbear.thrift.CassandraTraceResult();
            
            if (!result.isEmpty()) {
                java.util.Map<String, Object> combined = result.get(0);
                thriftResult.setResults(objectMapper.writeValueAsString(combined.get("results")));
                thriftResult.setTraceEvents(objectMapper.writeValueAsString(combined.get("trace")));
                if (combined.get("duration") != null) {
                    thriftResult.setDurationMicros(((Number) combined.get("duration")).longValue());
                }
                if (combined.get("coordinator") != null) {
                    thriftResult.setCoordinator((String) combined.get("coordinator"));
                }
            } else {
                thriftResult.setResults("[]");
                thriftResult.setTraceEvents("[]");
            }
            
            return thriftResult;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("QUERY_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public String cassandraGetClusterInfo(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.Map<String, Object> info = getCassandraProvider(connectionId).getClusterInfo(conn);
            return objectMapper.writeValueAsString(info);
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("QUERY_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<org.dbear.thrift.CassandraNodeInfo> cassandraListNodes(String connectionId) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<java.util.Map<String, Object>> nodes = 
                getCassandraProvider(connectionId).listNodes(conn);
            
            java.util.List<org.dbear.thrift.CassandraNodeInfo> result = new java.util.ArrayList<>();
            for (java.util.Map<String, Object> node : nodes) {
                org.dbear.thrift.CassandraNodeInfo nodeInfo = new org.dbear.thrift.CassandraNodeInfo();
                nodeInfo.setHostId((String) node.get("hostId"));
                nodeInfo.setAddress((String) node.get("address"));
                nodeInfo.setDatacenter((String) node.get("datacenter"));
                nodeInfo.setRack((String) node.get("rack"));
                nodeInfo.setState((String) node.get("state"));
                if (node.get("cassandraVersion") != null) {
                    nodeInfo.setCassandraVersion((String) node.get("cassandraVersion"));
                }
                result.add(nodeInfo);
            }
            
            return result;
            
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    // ========================================================================
    // Turso/LibSQL-specific operations
    // ========================================================================
    
    private org.dbear.plugin.api.nosql.turso.TursoProvider getTursoProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (provider == null) {
            throw createException("INVALID_CONNECTION", "Connection not found");
        }
        if (!(provider instanceof org.dbear.plugin.api.nosql.turso.TursoProvider)) {
            throw createException("INVALID_PROVIDER", "Connection is not a Turso connection");
        }
        return (org.dbear.plugin.api.nosql.turso.TursoProvider) provider;
    }
    
    @Override
    public java.util.List<org.dbear.thrift.TursoDatabaseInfo> tursoListDatabases(String connectionId) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<org.dbear.plugin.api.nosql.turso.TursoDatabaseInfo> databases = 
                getTursoProvider(connectionId).listDatabases(conn);
            
            return databases.stream()
                .map(this::convertTursoDatabaseInfo)
                .collect(java.util.stream.Collectors.toList());
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoDatabaseInfo tursoGetDatabaseInfo(String connectionId, String database) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoDatabaseInfo dbInfo = 
                getTursoProvider(connectionId).getDatabaseInfo(conn, database);
            
            return convertTursoDatabaseInfo(dbInfo);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoDatabaseInfo tursoCreateDatabase(String connectionId, String name, 
            String group, String region) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoDatabaseInfo dbInfo = 
                getTursoProvider(connectionId).createDatabase(conn, name, group, region);
            
            return convertTursoDatabaseInfo(dbInfo);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void tursoDeleteDatabase(String connectionId, String database) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            getTursoProvider(connectionId).deleteDatabase(conn, database);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<org.dbear.thrift.TursoGroupInfo> tursoListGroups(String connectionId) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<org.dbear.plugin.api.nosql.turso.TursoGroupInfo> groups = 
                getTursoProvider(connectionId).listGroups(conn);
            
            return groups.stream()
                .map(this::convertTursoGroupInfo)
                .collect(java.util.stream.Collectors.toList());
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoGroupInfo tursoCreateGroup(String connectionId, String name, 
            String primaryRegion, java.util.List<String> replicaRegions) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoGroupInfo groupInfo = 
                getTursoProvider(connectionId).createGroup(conn, name, primaryRegion, replicaRegions);
            
            return convertTursoGroupInfo(groupInfo);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void tursoDeleteGroup(String connectionId, String group) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            getTursoProvider(connectionId).deleteGroup(conn, group);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<org.dbear.thrift.TursoLocationInfo> tursoListLocations(String connectionId) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<org.dbear.plugin.api.nosql.turso.TursoLocationInfo> locations = 
                getTursoProvider(connectionId).listLocations(conn);
            
            return locations.stream()
                .map(loc -> {
                    org.dbear.thrift.TursoLocationInfo info = new org.dbear.thrift.TursoLocationInfo();
                    info.setCode(loc.code());
                    info.setDescription(loc.description());
                    return info;
                })
                .collect(java.util.stream.Collectors.toList());
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<org.dbear.thrift.TursoReplicaInfo> tursoListReplicas(String connectionId, 
            String database) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<org.dbear.plugin.api.nosql.turso.TursoReplicaInfo> replicas = 
                getTursoProvider(connectionId).listReplicas(conn, database);
            
            return replicas.stream()
                .map(this::convertTursoReplicaInfo)
                .collect(java.util.stream.Collectors.toList());
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoReplicaInfo tursoAddReplica(String connectionId, String database, 
            String region) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoReplicaInfo replicaInfo = 
                getTursoProvider(connectionId).addReplica(conn, database, region);
            
            return convertTursoReplicaInfo(replicaInfo);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void tursoRemoveReplica(String connectionId, String database, String region) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            getTursoProvider(connectionId).removeReplica(conn, database, region);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoBranchInfo tursoCreateBranch(String connectionId, String database, 
            String branchName) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoBranchInfo branchInfo = 
                getTursoProvider(connectionId).createBranch(conn, database, branchName);
            
            return convertTursoBranchInfo(branchInfo);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<org.dbear.thrift.TursoBranchInfo> tursoListBranches(String connectionId, 
            String database) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<org.dbear.plugin.api.nosql.turso.TursoBranchInfo> branches = 
                getTursoProvider(connectionId).listBranches(conn, database);
            
            return branches.stream()
                .map(this::convertTursoBranchInfo)
                .collect(java.util.stream.Collectors.toList());
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void tursoDeleteBranch(String connectionId, String database, String branchName) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            getTursoProvider(connectionId).deleteBranch(conn, database, branchName);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoTokenInfo tursoCreateToken(String connectionId, String database, 
            String expiration, String authorization) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoTokenInfo tokenInfo = 
                getTursoProvider(connectionId).createToken(conn, database, expiration, authorization);
            
            org.dbear.thrift.TursoTokenInfo result = new org.dbear.thrift.TursoTokenInfo();
            result.setJwt(tokenInfo.jwt());
            if (tokenInfo.expiresAt() != null) {
                result.setExpiresAt(tokenInfo.expiresAt());
            }
            return result;
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void tursoRevokeTokens(String connectionId, String database) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            getTursoProvider(connectionId).revokeTokens(conn, database);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoUsageInfo tursoGetUsage(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoUsageInfo usageInfo = 
                getTursoProvider(connectionId).getUsage(conn);
            
            return convertTursoUsageInfo(usageInfo);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.TursoUsageInfo tursoGetDatabaseUsage(String connectionId, String database) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.turso.TursoUsageInfo usageInfo = 
                getTursoProvider(connectionId).getDatabaseUsage(conn, database);
            
            return convertTursoUsageInfo(usageInfo);
                
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    private org.dbear.thrift.TursoDatabaseInfo convertTursoDatabaseInfo(
            org.dbear.plugin.api.nosql.turso.TursoDatabaseInfo db) {
        org.dbear.thrift.TursoDatabaseInfo info = new org.dbear.thrift.TursoDatabaseInfo();
        info.setName(db.name());
        info.setDbId(db.dbId());
        info.setHostname(db.hostname());
        if (db.group() != null) info.setGroup(db.group());
        if (db.primaryRegion() != null) info.setPrimaryRegion(db.primaryRegion());
        if (db.regions() != null) info.setRegions(db.regions());
        if (db.type() != null) info.setDbType(db.type());
        if (db.version() != null) info.setVersion(db.version());
        info.setSleeping(db.sleeping());
        info.setBlocked(db.blocked());
        info.setSizeBytes(db.sizeBytes());
        return info;
    }
    
    private org.dbear.thrift.TursoGroupInfo convertTursoGroupInfo(
            org.dbear.plugin.api.nosql.turso.TursoGroupInfo group) {
        org.dbear.thrift.TursoGroupInfo info = new org.dbear.thrift.TursoGroupInfo();
        info.setName(group.name());
        info.setUuid(group.uuid());
        info.setPrimaryRegion(group.primaryRegion());
        if (group.locations() != null) info.setLocations(group.locations());
        info.setArchived(group.archived());
        if (group.version() != null) info.setVersion(group.version());
        return info;
    }
    
    private org.dbear.thrift.TursoReplicaInfo convertTursoReplicaInfo(
            org.dbear.plugin.api.nosql.turso.TursoReplicaInfo replica) {
        org.dbear.thrift.TursoReplicaInfo info = new org.dbear.thrift.TursoReplicaInfo();
        info.setRegion(replica.region());
        info.setHostname(replica.hostname());
        info.setStatus(replica.status());
        info.setLagBytes(replica.lagBytes());
        info.setLagMs(replica.lagMs());
        return info;
    }
    
    private org.dbear.thrift.TursoBranchInfo convertTursoBranchInfo(
            org.dbear.plugin.api.nosql.turso.TursoBranchInfo branch) {
        org.dbear.thrift.TursoBranchInfo info = new org.dbear.thrift.TursoBranchInfo();
        info.setName(branch.name());
        info.setParentDatabase(branch.parentDatabase());
        if (branch.createdAt() != null) info.setCreatedAt(branch.createdAt());
        return info;
    }
    
    private org.dbear.thrift.TursoUsageInfo convertTursoUsageInfo(
            org.dbear.plugin.api.nosql.turso.TursoUsageInfo usage) {
        org.dbear.thrift.TursoUsageInfo info = new org.dbear.thrift.TursoUsageInfo();
        if (usage.organization() != null) info.setOrganization(usage.organization());
        if (usage.database() != null) info.setDatabase(usage.database());
        info.setRowsRead(usage.rowsRead());
        info.setRowsWritten(usage.rowsWritten());
        info.setStorageBytes(usage.storageBytes());
        info.setBytesSynced(usage.bytesSynced());
        if (usage.periodStart() != null) info.setPeriodStart(usage.periodStart());
        if (usage.periodEnd() != null) info.setPeriodEnd(usage.periodEnd());
        return info;
    }
    
    private org.dbear.plugin.api.nosql.scylladb.ScyllaDbProvider getScyllaDbProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (provider == null) {
            throw createException("INVALID_CONNECTION", "Connection not found");
        }
        if (!(provider instanceof org.dbear.plugin.api.nosql.scylladb.ScyllaDbProvider)) {
            throw createException("INVALID_PROVIDER", "Connection is not a ScyllaDB connection");
        }
        return (org.dbear.plugin.api.nosql.scylladb.ScyllaDbProvider) provider;
    }
    
    @Override
    public java.util.List<String> scyllaListTables(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            return getScyllaDbProvider(connectionId).listTables(conn);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.ScyllaTableInfo scyllaDescribeTable(String connectionId, String tableName) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.scylladb.ScyllaTableInfo tableInfo = 
                getScyllaDbProvider(connectionId).describeTable(conn, tableName);
            
            return convertScyllaTableInfo(tableInfo);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void scyllaCreateTable(String connectionId, String tableName,
            java.util.List<org.dbear.thrift.ScyllaAttributeDefinition> attributes,
            java.util.List<org.dbear.thrift.ScyllaKeySchemaElement> keySchema,
            String options) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<org.dbear.plugin.api.nosql.scylladb.ScyllaAttributeDefinition> attrs = 
                attributes.stream()
                    .map(a -> new org.dbear.plugin.api.nosql.scylladb.ScyllaAttributeDefinition(
                        a.getAttributeName(), a.getAttributeType()))
                    .collect(java.util.stream.Collectors.toList());
            
            java.util.List<org.dbear.plugin.api.nosql.scylladb.ScyllaKeySchemaElement> keys = 
                keySchema.stream()
                    .map(k -> new org.dbear.plugin.api.nosql.scylladb.ScyllaKeySchemaElement(
                        k.getAttributeName(), k.getKeyType()))
                    .collect(java.util.stream.Collectors.toList());
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> optionsMap = options != null && !options.isEmpty() 
                ? objectMapper.readValue(options, java.util.Map.class) 
                : new java.util.HashMap<>();
            
            getScyllaDbProvider(connectionId).createTable(conn, tableName, attrs, keys, optionsMap);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("CREATE_TABLE_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public void scyllaDeleteTable(String connectionId, String tableName) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getScyllaDbProvider(connectionId).deleteTable(conn, tableName);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String scyllaGetItem(String connectionId, String tableName, String key) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> keyMap = objectMapper.readValue(key, java.util.Map.class);
            
            java.util.Map<String, Object> item = getScyllaDbProvider(connectionId).getItem(conn, tableName, keyMap);
            return objectMapper.writeValueAsString(item);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("GET_ITEM_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public void scyllaPutItem(String connectionId, String tableName, String item) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> itemMap = objectMapper.readValue(item, java.util.Map.class);
            
            getScyllaDbProvider(connectionId).putItem(conn, tableName, itemMap);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("PUT_ITEM_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public void scyllaUpdateItem(String connectionId, String tableName, String key, String updates) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> keyMap = objectMapper.readValue(key, java.util.Map.class);
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> updatesMap = objectMapper.readValue(updates, java.util.Map.class);
            
            getScyllaDbProvider(connectionId).updateItem(conn, tableName, keyMap, updatesMap);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("UPDATE_ITEM_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public void scyllaDeleteItem(String connectionId, String tableName, String key) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> keyMap = objectMapper.readValue(key, java.util.Map.class);
            
            getScyllaDbProvider(connectionId).deleteItem(conn, tableName, keyMap);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("DELETE_ITEM_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.ScyllaScanResult scyllaScan(String connectionId, String tableName,
            String filterExpression, String expressionValues, int limit, String startKey) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> exprValues = expressionValues != null && !expressionValues.isEmpty()
                ? objectMapper.readValue(expressionValues, java.util.Map.class)
                : null;
            
            org.dbear.plugin.api.nosql.scylladb.ScyllaScanResult result = 
                getScyllaDbProvider(connectionId).scan(conn, tableName, filterExpression, exprValues, limit, startKey);
            
            org.dbear.thrift.ScyllaScanResult thriftResult = new org.dbear.thrift.ScyllaScanResult();
            thriftResult.setItems(objectMapper.writeValueAsString(result.items()));
            thriftResult.setCount(result.count());
            thriftResult.setScannedCount(result.scannedCount());
            if (result.lastEvaluatedKey() != null) {
                thriftResult.setLastEvaluatedKey(result.lastEvaluatedKey());
            }
            return thriftResult;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("SCAN_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.ScyllaQueryResult scyllaQuery(String connectionId, String tableName,
            String keyConditionExpression, String filterExpression, String expressionValues, 
            int limit, String startKey) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> exprValues = expressionValues != null && !expressionValues.isEmpty()
                ? objectMapper.readValue(expressionValues, java.util.Map.class)
                : null;
            
            org.dbear.plugin.api.nosql.scylladb.ScyllaQueryResult result = 
                getScyllaDbProvider(connectionId).query(conn, tableName, keyConditionExpression, 
                    filterExpression, exprValues, limit, startKey);
            
            org.dbear.thrift.ScyllaQueryResult thriftResult = new org.dbear.thrift.ScyllaQueryResult();
            thriftResult.setItems(objectMapper.writeValueAsString(result.items()));
            thriftResult.setCount(result.count());
            thriftResult.setScannedCount(result.scannedCount());
            if (result.lastEvaluatedKey() != null) {
                thriftResult.setLastEvaluatedKey(result.lastEvaluatedKey());
            }
            return thriftResult;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("QUERY_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public void scyllaBatchWriteItems(String connectionId, String requestItems) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, java.util.List<java.util.Map<String, Object>>> rawItems = 
                objectMapper.readValue(requestItems, java.util.Map.class);
            
            java.util.Map<String, java.util.List<org.dbear.plugin.api.nosql.scylladb.ScyllaBatchWriteRequest>> items = 
                new java.util.HashMap<>();
            
            for (java.util.Map.Entry<String, java.util.List<java.util.Map<String, Object>>> entry : rawItems.entrySet()) {
                java.util.List<org.dbear.plugin.api.nosql.scylladb.ScyllaBatchWriteRequest> requests = 
                    entry.getValue().stream()
                        .map(m -> {
                            String op = (String) m.get("operation");
                            @SuppressWarnings("unchecked")
                            java.util.Map<String, Object> item = (java.util.Map<String, Object>) m.get("item");
                            @SuppressWarnings("unchecked")
                            java.util.Map<String, Object> key = (java.util.Map<String, Object>) m.get("key");
                            return new org.dbear.plugin.api.nosql.scylladb.ScyllaBatchWriteRequest(op, item, key);
                        })
                        .collect(java.util.stream.Collectors.toList());
                items.put(entry.getKey(), requests);
            }
            
            getScyllaDbProvider(connectionId).batchWriteItems(conn, items);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("BATCH_WRITE_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public String scyllaBatchGetItems(String connectionId, String requestItems) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            @SuppressWarnings("unchecked")
            java.util.Map<String, java.util.Map<String, Object>> rawItems = 
                objectMapper.readValue(requestItems, java.util.Map.class);
            
            java.util.Map<String, org.dbear.plugin.api.nosql.scylladb.ScyllaBatchGetRequest> items = 
                new java.util.HashMap<>();
            
            for (java.util.Map.Entry<String, java.util.Map<String, Object>> entry : rawItems.entrySet()) {
                @SuppressWarnings("unchecked")
                java.util.List<java.util.Map<String, Object>> keys = 
                    (java.util.List<java.util.Map<String, Object>>) entry.getValue().get("keys");
                @SuppressWarnings("unchecked")
                java.util.List<String> projection = 
                    (java.util.List<String>) entry.getValue().get("projectionExpression");
                items.put(entry.getKey(), 
                    new org.dbear.plugin.api.nosql.scylladb.ScyllaBatchGetRequest(keys, projection));
            }
            
            java.util.Map<String, java.util.List<java.util.Map<String, Object>>> result = 
                getScyllaDbProvider(connectionId).batchGetItems(conn, items);
            
            return objectMapper.writeValueAsString(result);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("BATCH_GET_FAILED", e.getMessage());
        }
        }
    }
    
    private org.dbear.thrift.ScyllaTableInfo convertScyllaTableInfo(
            org.dbear.plugin.api.nosql.scylladb.ScyllaTableInfo table) {
        org.dbear.thrift.ScyllaTableInfo info = new org.dbear.thrift.ScyllaTableInfo();
        info.setTableName(table.tableName());
        info.setTableStatus(table.tableStatus());
        
        java.util.List<org.dbear.thrift.ScyllaAttributeDefinition> attrs = 
            table.attributeDefinitions().stream()
                .map(a -> {
                    org.dbear.thrift.ScyllaAttributeDefinition attr = new org.dbear.thrift.ScyllaAttributeDefinition();
                    attr.setAttributeName(a.attributeName());
                    attr.setAttributeType(a.attributeType());
                    return attr;
                })
                .collect(java.util.stream.Collectors.toList());
        info.setAttributeDefinitions(attrs);
        
        java.util.List<org.dbear.thrift.ScyllaKeySchemaElement> keys = 
            table.keySchema().stream()
                .map(k -> {
                    org.dbear.thrift.ScyllaKeySchemaElement key = new org.dbear.thrift.ScyllaKeySchemaElement();
                    key.setAttributeName(k.attributeName());
                    key.setKeyType(k.keyType());
                    return key;
                })
                .collect(java.util.stream.Collectors.toList());
        info.setKeySchema(keys);
        
        info.setItemCount(table.itemCount());
        info.setTableSizeBytes(table.tableSizeBytes());
        if (table.creationDateTime() != null) {
            info.setCreationDateTime(table.creationDateTime());
        }
        
        return info;
    }
    
    private org.dbear.plugin.api.nosql.datastax.DataStaxProvider getDataStaxProvider(String connectionId) 
            throws DBearException {
        NoSqlDriverProvider provider = lookupProvider(connectionId);
        if (provider == null) {
            throw createException("INVALID_CONNECTION", "Connection not found");
        }
        if (!(provider instanceof org.dbear.plugin.api.nosql.datastax.DataStaxProvider)) {
            throw createException("INVALID_PROVIDER", "Connection is not a DataStax connection");
        }
        return (org.dbear.plugin.api.nosql.datastax.DataStaxProvider) provider;
    }
    
    @Override
    public java.util.List<String> datastaxListNamespaces(String connectionId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            return getDataStaxProvider(connectionId).listNamespaces(conn);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxCreateNamespace(String connectionId, String namespace) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).createNamespace(conn, namespace);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxDeleteNamespace(String connectionId, String namespace) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).deleteNamespace(conn, namespace);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public java.util.List<org.dbear.thrift.DataStaxCollectionInfo> datastaxListCollections(
            String connectionId, String namespace) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            java.util.List<org.dbear.plugin.api.nosql.datastax.DataStaxCollectionInfo> collections = 
                getDataStaxProvider(connectionId).listCollections(conn, namespace);
            
            return collections.stream()
                .map(c -> {
                    org.dbear.thrift.DataStaxCollectionInfo info = new org.dbear.thrift.DataStaxCollectionInfo();
                    info.setName(c.name());
                    info.setUpgradeAvailable(c.upgradeAvailable());
                    if (c.upgradeType() != null) {
                        info.setUpgradeType(c.upgradeType());
                    }
                    return info;
                })
                .collect(java.util.stream.Collectors.toList());
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxCreateCollection(String connectionId, String namespace, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).createCollection(conn, namespace, collection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxDeleteCollection(String connectionId, String namespace, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).deleteCollection(conn, namespace, collection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public org.dbear.thrift.DataStaxDocumentResult datastaxSearchDocuments(String connectionId, 
            String namespace, String collection, String whereClause, int pageSize, String pageState) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            
            org.dbear.plugin.api.nosql.datastax.DataStaxDocumentResult result = 
                getDataStaxProvider(connectionId).searchDocuments(conn, namespace, collection, 
                    whereClause, pageSize, pageState);
            
            org.dbear.thrift.DataStaxDocumentResult thriftResult = new org.dbear.thrift.DataStaxDocumentResult();
            thriftResult.setDocuments(objectMapper.writeValueAsString(result.documents()));
            if (result.pageState() != null) {
                thriftResult.setPageState(result.pageState());
            }
            return thriftResult;
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        } catch (Exception e) {
            throw createException("SEARCH_FAILED", e.getMessage());
        }
        }
    }
    
    @Override
    public String datastaxCreateDocument(String connectionId, String namespace, String collection, 
            String documentJson) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            return getDataStaxProvider(connectionId).createDocument(conn, namespace, collection, documentJson);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String datastaxGetDocument(String connectionId, String namespace, String collection, 
            String documentId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            return getDataStaxProvider(connectionId).getDocument(conn, namespace, collection, documentId);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxUpdateDocument(String connectionId, String namespace, String collection, 
            String documentId, String documentJson) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).updateDocument(conn, namespace, collection, documentId, documentJson);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxPatchDocument(String connectionId, String namespace, String collection, 
            String documentId, String patchJson) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).patchDocument(conn, namespace, collection, documentId, patchJson);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxDeleteDocument(String connectionId, String namespace, String collection, 
            String documentId) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).deleteDocument(conn, namespace, collection, documentId);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String datastaxGetDocumentPath(String connectionId, String namespace, String collection, 
            String documentId, String path) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            return getDataStaxProvider(connectionId).getDocumentPath(conn, namespace, collection, documentId, path);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxUpdateDocumentPath(String connectionId, String namespace, String collection, 
            String documentId, String path, String valueJson) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).updateDocumentPath(conn, namespace, collection, documentId, path, valueJson);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxDeleteDocumentPath(String connectionId, String namespace, String collection, 
            String documentId, String path) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).deleteDocumentPath(conn, namespace, collection, documentId, path);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public String datastaxGetJsonSchema(String connectionId, String namespace, String collection) 
            throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            return getDataStaxProvider(connectionId).getJsonSchema(conn, namespace, collection);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
    
    @Override
    public void datastaxSetJsonSchema(String connectionId, String namespace, String collection, 
            String schemaJson) throws DBearException {
        try (ReadLockGuard _rl = acquireReadLock(connectionId)) {
        try {
            NoSqlConnection conn = lookupConn(connectionId);
            if (conn == null) {
                throw createException("INVALID_CONNECTION", "Connection not found");
            }
            getDataStaxProvider(connectionId).setJsonSchema(conn, namespace, collection, schemaJson);
        } catch (NoSqlException e) {
            throw createException(e.getErrorCode(), e.getMessage());
        }
        }
    }
}
