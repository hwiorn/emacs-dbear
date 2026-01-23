package org.dbear.mongodb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.*;
import org.bson.Document;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Extension
public class MongoDbProvider implements DocumentProvider {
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
        try {
            ConnectionString connString = new ConnectionString(url);
            MongoClientSettings settings = MongoClientSettings.builder()
                .applyConnectionString(connString)
                .build();
            
            MongoClient client = MongoClients.create(settings);
            
            client.listDatabaseNames().first();
            
            String connectionId = UUID.randomUUID().toString();
            return new MongoDbConnection(connectionId, getDriverId(), client);
            
        } catch (Exception e) {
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
            
            FindIterable<Document> iterable = coll.find(filter).skip(skip).limit(limit);
            
            if (projectionJson != null && !projectionJson.isEmpty()) {
                iterable = iterable.projection(Document.parse(projectionJson));
            }
            
            List<org.dbear.plugin.api.nosql.model.Document> documents = new ArrayList<>();
            for (Document doc : iterable) {
                String id = doc.getObjectId("_id") != null ? doc.getObjectId("_id").toString() : "";
                documents.add(org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson()));
            }
            
            long totalCount = coll.countDocuments(filter);
            boolean hasMore = skip + limit < totalCount;
            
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
            
            Document doc = coll.find(new Document("_id", id)).first();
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
            coll.insertOne(doc);
            
            String id = doc.getObjectId("_id") != null ? doc.getObjectId("_id").toString() : "";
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
            
            coll.insertMany(docs);
            
            List<String> ids = docs.stream()
                .map(doc -> doc.getObjectId("_id") != null ? doc.getObjectId("_id").toString() : "")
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
            
            com.mongodb.client.result.UpdateResult result = coll.updateOne(filter, update);
            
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
            
            com.mongodb.client.result.UpdateResult result = coll.updateMany(filter, update);
            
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
            com.mongodb.client.result.DeleteResult result = coll.deleteOne(filter);
            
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
            com.mongodb.client.result.DeleteResult result = coll.deleteMany(filter);
            
            return DeleteResult.of(result.getDeletedCount());
            
        } catch (Exception e) {
            throw new NoSqlException("DELETE_MANY_FAILED", e.getMessage());
        }
    }
    
    @Override
    public DocumentResult aggregate(NoSqlConnection conn, String database, String collection,
                                   String pipelineJson) throws NoSqlException {
        try {
            MongoClient client = ((MongoDbConnection) conn).getClient();
            MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
            
            List<Document> pipeline = Document.parse(pipelineJson).getList("pipeline", Document.class);
            
            List<org.dbear.plugin.api.nosql.model.Document> documents = new ArrayList<>();
            for (Document doc : coll.aggregate(pipeline)) {
                String id = doc.getObjectId("_id") != null ? doc.getObjectId("_id").toString() : "";
                documents.add(org.dbear.plugin.api.nosql.model.Document.of(id, doc.toJson()));
            }
            
            return DocumentResult.of(documents);
            
        } catch (Exception e) {
            throw new NoSqlException("AGGREGATE_FAILED", e.getMessage());
        }
    }
}
