package org.dbear.mongodb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.*;
import com.mongodb.client.gridfs.GridFSBucket;
import com.mongodb.client.gridfs.GridFSBuckets;
import com.mongodb.client.gridfs.GridFSFindIterable;
import com.mongodb.client.gridfs.model.GridFSFile;
import com.mongodb.client.model.*;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.dbear.plugin.api.nosql.mongodb.MongoDbExtendedProvider;
import org.dbear.plugin.api.nosql.mongodb.model.*;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Extension
public class MongoDbProvider implements MongoDbExtendedProvider {
    private final Map<String, ClientSession> sessions = new ConcurrentHashMap<>();
    private final Map<NoSqlConnection, ClientSession> activeSessions = new ConcurrentHashMap<>();
    private static final Logger log = LoggerFactory.getLogger(MongoDbProvider.class);
    
    @Override
    public String getDriverId() {
        return "mongodb";
    }
    
    @Override
    public String getDriverName() {
        return "MongoDB";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("org.mongodb", "mongodb-driver-sync", "5.3.1")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 27017;
    }
    
    @Override
    public String getUrlTemplate() {
        return "mongodb://{host}:{port}/{database}";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) 
            throws NoSqlException {
        MongoClient client = null;
        try {
            ConnectionString connString = new ConnectionString(url);
            MongoClientSettings.Builder settingsBuilder = MongoClientSettings.builder()
                .applyConnectionString(connString);
            if (connString.getCredential() == null && user != null && !user.isEmpty()) {
                String authSource = (properties != null && properties.get("auth-source") != null && !properties.get("auth-source").isEmpty())
                    ? properties.get("auth-source")
                    : (properties != null && properties.get("authSource") != null && !properties.get("authSource").isEmpty()
                        ? properties.get("authSource")
                        : "admin");
                char[] pwd = password != null ? password.toCharArray() : new char[0];
                settingsBuilder.credential(
                    com.mongodb.MongoCredential.createCredential(user, authSource, pwd));
            }
            
            client = MongoClients.create(settingsBuilder.build());
            
            client.listDatabaseNames().first();
            
            String connectionId = UUID.randomUUID().toString();
            return new MongoDbConnection(connectionId, getDriverId(), client);
            
        } catch (Exception e) {
            if (client != null) {
                try { client.close(); } catch (Exception ignored) {}
            }
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to MongoDB: " + e.getMessage());
        }
    }
    
    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            return StreamSupport.stream(client.listDatabaseNames().spliterator(), false)
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw new NoSqlException("LIST_DATABASES_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<org.dbear.plugin.api.nosql.model.CollectionInfo> listCollections(NoSqlConnection conn, String database) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoDatabase db = client.getDatabase(database);
            
            List<org.dbear.plugin.api.nosql.model.CollectionInfo> collections = new ArrayList<>();
            for (String name : db.listCollectionNames()) {
                MongoCollection<Document> coll = db.getCollection(name);
                long count = coll.countDocuments();
                
                collections.add(org.dbear.plugin.api.nosql.model.CollectionInfo.of(
                    name, "collection", count, -1L
                ));
            }
            
            return collections;
        } catch (Exception e) {
            throw new NoSqlException("LIST_COLLECTIONS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection,
                              String filterJson, String projectionJson,
                              int skip, int limit) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            Document filter = filterJson != null && !filterJson.isEmpty() && !filterJson.equals("{}")
                ? Document.parse(filterJson)
                : new Document();
            
            ClientSession activeSession = activeSessions.get(conn);
            FindIterable<Document> iterable = (activeSession != null
                ? coll.find(activeSession, filter)
                : coll.find(filter)).skip(skip).limit(limit);
            
            if (projectionJson != null && !projectionJson.isEmpty()) {
                iterable = iterable.projection(Document.parse(projectionJson));
            }
            
            List<org.dbear.plugin.api.nosql.model.Document> documents = new ArrayList<>();
            for (Document doc : iterable) {
                Object idObj = doc.get("_id");
                String id = idObj != null ? idObj.toString() : "";
                documents.add(org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson()));
            }
            
            long totalCount = activeSession != null
                ? coll.countDocuments(activeSession, filter)
                : coll.countDocuments(filter);
            boolean hasMore = limit > 0 && ((long) skip + limit) < totalCount;
            
            return DocumentResult.of(documents, totalCount, hasMore, null);
            
        } catch (Exception e) {
            throw new NoSqlException("FIND_FAILED", e.getMessage());
        }
    }
    
    @Override
    public org.dbear.plugin.api.nosql.model.Document findById(NoSqlConnection conn, String database, 
                                                               String collection, String id) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            Object queryId = ObjectId.isValid(id) ? new ObjectId(id) : id;
            ClientSession activeSession = activeSessions.get(conn);
            Document idFilter = new Document("_id", queryId);
            Document doc = (activeSession != null
                ? coll.find(activeSession, idFilter)
                : coll.find(idFilter)).first();
            if (doc == null && queryId instanceof ObjectId) {
                Document stringIdFilter = new Document("_id", id);
                doc = (activeSession != null
                    ? coll.find(activeSession, stringIdFilter)
                    : coll.find(stringIdFilter)).first();
            }
            if (doc == null) {
                return null;
            }
            
            return org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson());
            
        } catch (Exception e) {
            throw new NoSqlException("FIND_BY_ID_FAILED", e.getMessage());
        }
    }
    
    @Override
    public InsertResult insertOne(NoSqlConnection conn, String database, String collection,
                                 String documentJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            Document doc = Document.parse(documentJson);
            ClientSession activeSession = activeSessions.get(conn);
            if (activeSession != null) {
                coll.insertOne(activeSession, doc);
            } else {
                coll.insertOne(doc);
            }
            
            Object idObj = doc.get("_id");
            String id = idObj != null ? idObj.toString() : "";
            return InsertResult.of(1, List.of(id));
            
        } catch (Exception e) {
            throw new NoSqlException("INSERT_FAILED", e.getMessage());
        }
    }
    
    @Override
    public InsertResult insertMany(NoSqlConnection conn, String database, String collection,
                                   List<String> documentsJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            List<Document> docs = documentsJson.stream()
                .map(Document::parse)
                .collect(Collectors.toList());
            
            ClientSession activeSession = activeSessions.get(conn);
            if (activeSession != null) {
                coll.insertMany(activeSession, docs);
            } else {
                coll.insertMany(docs);
            }
            
            List<String> ids = docs.stream()
                .map(doc -> {
                    Object idObj = doc.get("_id");
                    return idObj != null ? idObj.toString() : "";
                })
                .collect(Collectors.toList());
            
            return InsertResult.of(docs.size(), ids);
            
        } catch (Exception e) {
            throw new NoSqlException("INSERT_MANY_FAILED", e.getMessage());
        }
    }
    
    @Override
    public UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                                 String filterJson, String updateJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            Document filter = Document.parse(filterJson);
            Document update = Document.parse(updateJson);
            
            ClientSession activeSession = activeSessions.get(conn);
            com.mongodb.client.result.UpdateResult result = activeSession != null
                ? coll.updateOne(activeSession, filter, update)
                : coll.updateOne(filter, update);
            
            return UpdateResult.of(result.getMatchedCount(), result.getModifiedCount());
            
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                                  String filterJson, String updateJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            Document filter = Document.parse(filterJson);
            Document update = Document.parse(updateJson);
            
            ClientSession activeSession = activeSessions.get(conn);
            com.mongodb.client.result.UpdateResult result = activeSession != null
                ? coll.updateMany(activeSession, filter, update)
                : coll.updateMany(filter, update);
            
            return UpdateResult.of(result.getMatchedCount(), result.getModifiedCount());
            
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_MANY_FAILED", e.getMessage());
        }
    }
    
    @Override
    public DeleteResult deleteOne(NoSqlConnection conn, String database, String collection,
                                 String filterJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            Document filter = Document.parse(filterJson);
            ClientSession activeSession = activeSessions.get(conn);
            com.mongodb.client.result.DeleteResult result = activeSession != null
                ? coll.deleteOne(activeSession, filter)
                : coll.deleteOne(filter);
            
            return DeleteResult.of(result.getDeletedCount());
            
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public DeleteResult deleteMany(NoSqlConnection conn, String database, String collection,
                                  String filterJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            Document filter = Document.parse(filterJson);
            ClientSession activeSession = activeSessions.get(conn);
            com.mongodb.client.result.DeleteResult result = activeSession != null
                ? coll.deleteMany(activeSession, filter)
                : coll.deleteMany(filter);
            
            return DeleteResult.of(result.getDeletedCount());
            
        } catch (Exception e) {
            throw new NoSqlException("DELETE_MANY_FAILED", e.getMessage());
        }
    }
    
    @Override
    public DocumentResult aggregateJson(NoSqlConnection conn, String database, String collection,
                                       String pipelineJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            String trimmed = pipelineJson != null ? pipelineJson.trim() : "[]";
            String wrapped = trimmed.startsWith("[") ? "{\"pipeline\":" + trimmed + "}" : trimmed;
            List<Document> pipeline = Document.parse(wrapped).getList("pipeline", Document.class);
            
            ClientSession activeSession = activeSessions.get(conn);
            Iterable<Document> aggResult = activeSession != null
                ? coll.aggregate(activeSession, pipeline)
                : coll.aggregate(pipeline);
            List<org.dbear.plugin.api.nosql.model.Document> documents = new ArrayList<>();
            for (Document doc : aggResult) {
                Object idObj = doc.get("_id");
                String id = idObj != null ? idObj.toString() : "";
                documents.add(org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson()));
            }
            
            return DocumentResult.of(documents);
            
        } catch (Exception e) {
            throw new NoSqlException("AGGREGATE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String gridFsUpload(NoSqlConnection conn, MongoGridFsUploadRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            GridFSBucket gridFSBucket = GridFSBuckets.create(client.getDatabase(request.database()));
            
            ByteArrayInputStream inputStream = new ByteArrayInputStream(request.data());
            ObjectId fileId = gridFSBucket.uploadFromStream(request.filename(), inputStream);
            
            return fileId.toString();
            
        } catch (Exception e) {
            throw new NoSqlException("GRIDFS_UPLOAD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public byte[] gridFsDownload(NoSqlConnection conn, MongoGridFsDownloadRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            GridFSBucket gridFSBucket = GridFSBuckets.create(client.getDatabase(request.database()));
            
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            gridFSBucket.downloadToStream(new ObjectId(request.fileId()), outputStream);
            
            return outputStream.toByteArray();
            
        } catch (Exception e) {
            throw new NoSqlException("GRIDFS_DOWNLOAD_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<MongoGridFsFileInfo> gridFsList(NoSqlConnection conn, MongoGridFsListRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            GridFSBucket gridFSBucket = GridFSBuckets.create(client.getDatabase(request.database()));
            
            GridFSFindIterable files = request.filter() != null && !request.filter().isEmpty()
                ? gridFSBucket.find(BsonDocument.parse(request.filter()))
                : gridFSBucket.find();
            
            files = files.skip(request.skip()).limit(request.limit());
            
            List<MongoGridFsFileInfo> result = new ArrayList<>();
            for (GridFSFile file : files) {
                result.add(MongoGridFsFileInfo.of(
                    file.getObjectId().toString(),
                    file.getFilename(),
                    file.getLength(),
                    file.getChunkSize(),
                    file.getUploadDate().getTime()
                ));
            }
            
            return result;
            
        } catch (Exception e) {
            throw new NoSqlException("GRIDFS_LIST_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void gridFsDelete(NoSqlConnection conn, String database, String fileId) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            GridFSBucket gridFSBucket = GridFSBuckets.create(client.getDatabase(database));
            
            gridFSBucket.delete(new ObjectId(fileId));
            
        } catch (Exception e) {
            throw new NoSqlException("GRIDFS_DELETE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String startTransaction(NoSqlConnection conn, MongoStartTransactionRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            ClientSession session = client.startSession();
            if (activeSessions.putIfAbsent(conn, session) != null) {
                session.close();
                throw new NoSqlException("TRANSACTION_ALREADY_ACTIVE",
                    "A transaction is already active on this connection");
            }
            try {
                com.mongodb.TransactionOptions.Builder txOpts = com.mongodb.TransactionOptions.builder();
                if (request != null) {
                    if (request.readConcern() != null && !request.readConcern().isBlank()) {
                        txOpts.readConcern(parseReadConcern(request.readConcern()));
                    }
                    if (request.writeConcern() != null && !request.writeConcern().isBlank()) {
                        txOpts.writeConcern(parseWriteConcern(request.writeConcern()));
                    }
                    if (request.maxCommitTimeMs() != null && request.maxCommitTimeMs() > 0) {
                        txOpts.maxCommitTime(request.maxCommitTimeMs(), java.util.concurrent.TimeUnit.MILLISECONDS);
                    }
                }
                session.startTransaction(txOpts.build());
                String sessionId = UUID.randomUUID().toString();
                sessions.put(sessionId, session);
                return sessionId;
            } catch (Exception e) {
                activeSessions.remove(conn, session);
                session.close();
                throw e;
            }
            
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("TRANSACTION_START_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void commitTransaction(NoSqlConnection conn, String sessionId) 
            throws NoSqlException {
        ClientSession session = sessions.get(sessionId);
        if (session == null || activeSessions.get(conn) != session) {
            throw new NoSqlException("INVALID_SESSION", "Session not found for this connection: " + sessionId);
        }
        try {
            session.commitTransaction();
        } catch (Exception e) {
            throw new NoSqlException("TRANSACTION_COMMIT_FAILED", e.getMessage());
        } finally {
            sessions.remove(sessionId, session);
            activeSessions.remove(conn, session);
            try { session.close(); } catch (Exception ignored) {}
        }
    }
    
    @Override
    public void abortTransaction(NoSqlConnection conn, String sessionId) 
            throws NoSqlException {
        ClientSession session = sessions.get(sessionId);
        if (session == null || activeSessions.get(conn) != session) {
            throw new NoSqlException("INVALID_SESSION", "Session not found for this connection: " + sessionId);
        }
        try {
            session.abortTransaction();
        } catch (Exception e) {
            throw new NoSqlException("TRANSACTION_ABORT_FAILED", e.getMessage());
        } finally {
            sessions.remove(sessionId, session);
            activeSessions.remove(conn, session);
            try { session.close(); } catch (Exception ignored) {}
        }
    }
    
    private static com.mongodb.ReadConcern parseReadConcern(String level) {
        return switch (level.trim().toLowerCase()) {
            case "local" -> com.mongodb.ReadConcern.LOCAL;
            case "majority" -> com.mongodb.ReadConcern.MAJORITY;
            case "linearizable" -> com.mongodb.ReadConcern.LINEARIZABLE;
            case "snapshot" -> com.mongodb.ReadConcern.SNAPSHOT;
            case "available" -> com.mongodb.ReadConcern.AVAILABLE;
            default -> com.mongodb.ReadConcern.DEFAULT;
        };
    }

    private static com.mongodb.WriteConcern parseWriteConcern(String concern) {
        return switch (concern.trim().toLowerCase()) {
            case "majority" -> com.mongodb.WriteConcern.MAJORITY;
            case "w1", "1" -> com.mongodb.WriteConcern.W1;
            case "w2", "2" -> com.mongodb.WriteConcern.W2;
            case "w3", "3" -> com.mongodb.WriteConcern.W3;
            case "unacknowledged", "0" -> com.mongodb.WriteConcern.UNACKNOWLEDGED;
            case "acknowledged" -> com.mongodb.WriteConcern.ACKNOWLEDGED;
            case "journaled" -> com.mongodb.WriteConcern.JOURNALED;
            default -> com.mongodb.WriteConcern.valueOf(concern.trim());
        };
    }

    @Override
    public DocumentResult textSearch(NoSqlConnection conn, MongoTextSearchRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(request.database())
                .getCollection(request.collection());
            ClientSession session = activeSessions.get(conn);
            
            com.mongodb.client.model.TextSearchOptions textOpts = new com.mongodb.client.model.TextSearchOptions();
            if (request.language() != null && !request.language().isBlank()) {
                textOpts.language(request.language());
            }
            if (request.caseSensitive() != null) {
                textOpts.caseSensitive(request.caseSensitive());
            }
            if (request.diacriticSensitive() != null) {
                textOpts.diacriticSensitive(request.diacriticSensitive());
            }
            Bson filter = Filters.text(request.searchText(), textOpts);
            Bson projection = Projections.metaTextScore("score");
            Bson sort = Sorts.metaTextScore("score");
            
            FindIterable<Document> iterable = (session != null ? coll.find(session, filter) : coll.find(filter))
                .projection(projection)
                .sort(sort)
                .skip(request.skip())
                .limit(request.limit());
            
            List<org.dbear.plugin.api.nosql.model.Document> documents = new ArrayList<>();
            for (Document doc : iterable) {
                Object idObj = doc.get("_id");
                String id = idObj != null ? idObj.toString() : "";
                documents.add(org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson()));
            }
            
            long totalCount = (session != null ? coll.countDocuments(session, filter) : coll.countDocuments(filter));
            boolean hasMore = request.skip() + request.limit() < totalCount;
            
            return DocumentResult.of(documents, totalCount, hasMore, null);
            
        } catch (Exception e) {
            throw new NoSqlException("TEXT_SEARCH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public DocumentResult geoNear(NoSqlConnection conn, MongoGeoNearRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(request.database())
                .getCollection(request.collection());
            ClientSession session = activeSessions.get(conn);
            
            Bson filter = Filters.near(
                request.field(),
                new com.mongodb.client.model.geojson.Point(
                    new com.mongodb.client.model.geojson.Position(
                        request.point().longitude(),
                        request.point().latitude()
                    )
                ),
                request.maxDistanceMeters(),
                request.minDistanceMeters()
            );
            
            FindIterable<Document> iterable = (session != null ? coll.find(session, filter) : coll.find(filter))
                .limit(request.limit());
            
            List<org.dbear.plugin.api.nosql.model.Document> documents = new ArrayList<>();
            for (Document doc : iterable) {
                Object idObj = doc.get("_id");
                String id = idObj != null ? idObj.toString() : "";
                documents.add(org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson()));
            }
            
            return DocumentResult.of(documents);
            
        } catch (Exception e) {
            throw new NoSqlException("GEO_NEAR_FAILED", e.getMessage());
        }
    }
    
    @Override
    public DocumentResult geoWithin(NoSqlConnection conn, MongoGeoWithinRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(request.database())
                .getCollection(request.collection());
            
            List<com.mongodb.client.model.geojson.Position> positions = request.polygon().stream()
                .map(p -> new com.mongodb.client.model.geojson.Position(p.longitude(), p.latitude()))
                .collect(Collectors.toList());
            
            Bson filter = Filters.geoWithin(
                request.field(),
                new com.mongodb.client.model.geojson.Polygon(positions)
            );
            
            ClientSession session = activeSessions.get(conn);
            FindIterable<Document> iterable = session != null ? coll.find(session, filter) : coll.find(filter);
            
            List<org.dbear.plugin.api.nosql.model.Document> documents = new ArrayList<>();
            for (Document doc : iterable) {
                Object idObj = doc.get("_id");
                String id = idObj != null ? idObj.toString() : "";
                documents.add(org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson()));
            }
            
            return DocumentResult.of(documents);
            
        } catch (Exception e) {
            throw new NoSqlException("GEO_WITHIN_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createIndex(NoSqlConnection conn, MongoCreateIndexRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(request.database())
                .getCollection(request.collection());
            
            Bson keys = BsonDocument.parse(request.keys());
            IndexOptions options = new IndexOptions();
            
            if (request.name() != null) {
                options.name(request.name());
            }
            if (request.unique() != null) {
                options.unique(request.unique());
            }
            if (request.sparse() != null) {
                options.sparse(request.sparse());
            }
            if (request.expireAfterSeconds() != null) {
                options.expireAfter(request.expireAfterSeconds(), java.util.concurrent.TimeUnit.SECONDS);
            }
            if (request.partialFilterExpression() != null) {
                options.partialFilterExpression(BsonDocument.parse(request.partialFilterExpression()));
            }
            
            coll.createIndex(keys, options);
            
        } catch (Exception e) {
            throw new NoSqlException("CREATE_INDEX_FAILED", e.getMessage());
        }
    }
    
    @Override
    public List<MongoIndexInfo> listIndexes(NoSqlConnection conn, String database, String collection) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            List<MongoIndexInfo> indexes = new ArrayList<>();
            for (Document index : coll.listIndexes()) {
                String name = index.getString("name");
                Document keys = (Document) index.get("key");
                boolean unique = index.getBoolean("unique", false);
                boolean sparse = index.getBoolean("sparse", false);
                
                Number expireNum = index.get("expireAfterSeconds", Number.class);
                Long expireAfterSeconds = expireNum != null ? expireNum.longValue() : null;
                Document partialFilterDoc = index.get("partialFilterExpression", Document.class);
                String partialFilterExpression = partialFilterDoc != null ? partialFilterDoc.toJson() : null;
                indexes.add(new MongoIndexInfo(name, keys.toJson(), unique, sparse,
                    expireAfterSeconds, partialFilterExpression));
            }
            
            return indexes;
            
        } catch (Exception e) {
            throw new NoSqlException("LIST_INDEXES_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void dropIndex(NoSqlConnection conn, String database, String collection, String indexName) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            coll.dropIndex(indexName);
            
        } catch (Exception e) {
            throw new NoSqlException("DROP_INDEX_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createCollection(NoSqlConnection conn, MongoCreateCollectionRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoDatabase db = client.getDatabase(request.database());
            
            if (request.capped() != null && request.capped()) {
                com.mongodb.client.model.CreateCollectionOptions options = 
                    new com.mongodb.client.model.CreateCollectionOptions()
                        .capped(true);
                
                if (request.sizeInBytes() != null) {
                    options.sizeInBytes(request.sizeInBytes());
                }
                if (request.maxDocuments() != null) {
                    options.maxDocuments(request.maxDocuments());
                }
                
                db.createCollection(request.collection(), options);
            } else {
                db.createCollection(request.collection());
            }
            
        } catch (Exception e) {
            throw new NoSqlException("CREATE_COLLECTION_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void createTimeSeriesCollection(NoSqlConnection conn, MongoCreateTimeSeriesCollectionRequest request) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoDatabase db = client.getDatabase(request.database());
            
            com.mongodb.client.model.TimeSeriesOptions tsOptions = 
                new com.mongodb.client.model.TimeSeriesOptions(request.timeField());
            
            if (request.metaField() != null) {
                tsOptions.metaField(request.metaField());
            }
            if (request.granularity() != null) {
                com.mongodb.client.model.TimeSeriesGranularity granularity = switch (request.granularity()) {
                    case SECONDS -> com.mongodb.client.model.TimeSeriesGranularity.SECONDS;
                    case MINUTES -> com.mongodb.client.model.TimeSeriesGranularity.MINUTES;
                    case HOURS -> com.mongodb.client.model.TimeSeriesGranularity.HOURS;
                };
                tsOptions.granularity(granularity);
            }
            
            com.mongodb.client.model.CreateCollectionOptions options = 
                new com.mongodb.client.model.CreateCollectionOptions()
                    .timeSeriesOptions(tsOptions);
            
            db.createCollection(request.collection(), options);
            
        } catch (Exception e) {
            throw new NoSqlException("CREATE_TIME_SERIES_COLLECTION_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void dropCollection(NoSqlConnection conn, String database, String collection) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoDatabase db = client.getDatabase(database);
            
            db.getCollection(collection).drop();
            
        } catch (Exception e) {
            throw new NoSqlException("DROP_COLLECTION_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, Object> getCollectionStats(NoSqlConnection conn, String database, String collection) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoDatabase db = client.getDatabase(database);
            
            Document stats = db.runCommand(new Document("collStats", collection));
            
            Map<String, Object> result = new HashMap<>();
            result.put("count", stats.getLong("count"));
            result.put("size", stats.getLong("size"));
            result.put("storageSize", stats.getLong("storageSize"));
            result.put("totalIndexSize", stats.getLong("totalIndexSize"));
            result.put("nindexes", stats.getInteger("nindexes"));
            
            return result;
            
        } catch (Exception e) {
            throw new NoSqlException("GET_COLLECTION_STATS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public Map<String, Object> getDatabaseStats(NoSqlConnection conn, String database) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoDatabase db = client.getDatabase(database);
            
            Document stats = db.runCommand(new Document("dbStats", 1));
            
            Map<String, Object> result = new HashMap<>();
            result.put("collections", stats.getInteger("collections"));
            result.put("dataSize", stats.getLong("dataSize"));
            result.put("storageSize", stats.getLong("storageSize"));
            result.put("indexes", stats.getInteger("indexes"));
            result.put("indexSize", stats.getLong("indexSize"));
            
            return result;
            
        } catch (Exception e) {
            throw new NoSqlException("GET_DATABASE_STATS_FAILED", e.getMessage());
        }
    }
    
    @Override
    public MongoSchemaInfo inferDetailedSchema(NoSqlConnection conn, String database, String collection, int sampleSize) 
            throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            long totalCount = coll.countDocuments();
            int actualSampleSize = Math.min(sampleSize, (int) totalCount);
            
            Map<String, FieldStats> fieldStatsMap = new LinkedHashMap<>();
            
            FindIterable<Document> docs = coll.find().limit(actualSampleSize);
            int docCount = 0;
            for (Document doc : docs) {
                docCount++;
                analyzeDocument(doc, "", fieldStatsMap);
            }
            
            List<MongoFieldInfo> fields = buildFieldInfoList(fieldStatsMap, docCount);
            
            return new MongoSchemaInfo(fields, totalCount, docCount);
            
        } catch (Exception e) {
            throw new NoSqlException("SCHEMA_INFERENCE_FAILED", e.getMessage());
        }
    }
    
    private void analyzeDocument(Document doc, String prefix, Map<String, FieldStats> fieldStatsMap) {
        for (String key : doc.keySet()) {
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            Object value = doc.get(key);
            String type = inferBsonType(value);
            
            fieldStatsMap.computeIfAbsent(path, k -> new FieldStats()).addOccurrence(type);
            
            if (value instanceof Document nestedDoc) {
                analyzeDocument(nestedDoc, path, fieldStatsMap);
            } else if (value instanceof List<?> list && !list.isEmpty()) {
                Object firstElement = list.get(0);
                if (firstElement instanceof Document nestedDoc) {
                    analyzeDocument(nestedDoc, path + "[]", fieldStatsMap);
                }
            }
        }
    }
    
    private String inferBsonType(Object value) {
        if (value == null) return "null";
        if (value instanceof String) return "string";
        if (value instanceof Integer) return "int";
        if (value instanceof Long) return "long";
        if (value instanceof Double) return "double";
        if (value instanceof Boolean) return "bool";
        if (value instanceof Date) return "date";
        if (value instanceof ObjectId) return "objectId";
        if (value instanceof Document) return "object";
        if (value instanceof List) return "array";
        if (value instanceof byte[]) return "binData";
        return value.getClass().getSimpleName().toLowerCase();
    }
    
    private List<MongoFieldInfo> buildFieldInfoList(Map<String, FieldStats> fieldStatsMap, int docCount) {
        List<MongoFieldInfo> fields = new ArrayList<>();
        
        for (Map.Entry<String, FieldStats> entry : fieldStatsMap.entrySet()) {
            String path = entry.getKey();
            FieldStats stats = entry.getValue();
            
            String primaryType = stats.getPrimaryType();
            double frequency = (double) stats.getTotalCount() / docCount;
            
            List<MongoFieldInfo> nestedFields = null;
            if (primaryType.equals("object") || primaryType.equals("array")) {
                String nestedPrefix = path + (primaryType.equals("array") ? "[]." : ".");
                nestedFields = fieldStatsMap.entrySet().stream()
                    .filter(e -> e.getKey().startsWith(nestedPrefix) && 
                                 !e.getKey().substring(nestedPrefix.length()).contains("."))
                    .map(e -> new MongoFieldInfo(
                        e.getKey().substring(nestedPrefix.length()),
                        e.getValue().getPrimaryType(),
                        (double) e.getValue().getTotalCount() / docCount,
                        null
                    ))
                    .collect(Collectors.toList());
            }
            
            if (!path.contains(".") && !path.contains("[]")) {
                fields.add(new MongoFieldInfo(path, primaryType, frequency, nestedFields));
            }
        }
        
        return fields;
    }
    
    private static class FieldStats {
        private final Map<String, Integer> typeCounts = new HashMap<>();
        private int totalCount = 0;
        
        void addOccurrence(String type) {
            typeCounts.merge(type, 1, Integer::sum);
            totalCount++;
        }
        
        String getPrimaryType() {
            return typeCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse("unknown");
        }
        
        int getTotalCount() {
            return totalCount;
        }
    }
}
