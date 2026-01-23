# NoSQL Specialized Features Analysis

This document analyzes native library APIs for each NoSQL database to identify specialized features that go beyond generic interfaces.

## Design Principle

Unlike JDBC which provides a common interface for all SQL databases, NoSQL databases each have optimized native libraries with unique capabilities. We need DB-specific extended interfaces rather than forcing everything into generic interfaces.

**Architecture**:
- Generic interfaces (DocumentProvider, KeyValueProvider, etc.) handle common CRUD operations
- Extended interfaces (MongoDbExtendedProvider, RedisExtendedProvider, etc.) expose native library capabilities
- Each database plugin can be cast to its extended interface for specialized features

---

## 1. MongoDB (mongodb-driver-sync 5.3.1)

### Current Generic Interface Coverage
✅ Already implemented via `DocumentProvider`:
- listDatabases, listCollections
- find, findById
- insertOne, insertMany
- updateOne, updateMany
- deleteOne, deleteMany
- aggregate (basic pipeline support)

### Specialized Features to Add

#### 1.1 Change Streams (Real-time Data Changes)
**Native API**: `MongoCollection.watch()`, `MongoDatabase.watch()`, `MongoClient.watch()`

```java
// Watch collection changes
ChangeStreamIterable<Document> changeStream = collection.watch();
changeStream.forEach(change -> {
    OperationType operationType = change.getOperationType();
    BsonDocument documentKey = change.getDocumentKey();
    Document fullDocument = change.getFullDocument();
});

// Watch with pipeline filter
List<Bson> pipeline = Arrays.asList(
    Aggregates.match(Filters.in("operationType", Arrays.asList("insert", "update")))
);
ChangeStreamIterable<Document> filtered = collection.watch(pipeline);
```

**Use Cases**:
- Real-time monitoring of data changes
- Event-driven architectures
- Audit logging
- Cache invalidation

**Thrift Types Needed**:
```thrift
struct MongoChangeStreamRequest {
    1: required string connectionId,
    2: optional string database,  // null = watch all databases
    3: optional string collection, // null = watch all collections in database
    4: optional list<JsonString> pipeline,
    5: optional i64 maxAwaitTimeMs,
    6: optional string resumeToken
}

struct MongoChangeEvent {
    1: required string operationType,  // insert, update, replace, delete, invalidate
    2: required JsonString documentKey,
    3: optional JsonString fullDocument,
    4: optional JsonString updateDescription,
    5: required string resumeToken,
    6: required i64 clusterTime
}

struct MongoChangeStreamResult {
    1: required list<MongoChangeEvent> events,
    2: required string resumeToken,
    3: required bool hasMore
}
```

#### 1.2 GridFS (Large File Storage)
**Native API**: `GridFSBucket`

```java
GridFSBucket gridFSBucket = GridFSBuckets.create(database);

// Upload file
ObjectId fileId = gridFSBucket.uploadFromStream("filename.txt", inputStream);

// Download file
gridFSBucket.downloadToStream(fileId, outputStream);

// List files
GridFSFindIterable files = gridFSBucket.find();

// Delete file
gridFSBucket.delete(fileId);
```

**Use Cases**:
- Store files larger than 16MB (BSON document limit)
- Binary data storage (images, videos, PDFs)
- File metadata management

**Thrift Types Needed**:
```thrift
struct MongoGridFsFileInfo {
    1: required string id,
    2: required string filename,
    3: required i64 length,
    4: required i64 chunkSize,
    5: required i64 uploadDate,
    6: optional JsonString metadata
}

struct MongoGridFsUploadRequest {
    1: required string connectionId,
    2: required string database,
    3: required string filename,
    4: required binary data,
    5: optional JsonString metadata
}

struct MongoGridFsDownloadRequest {
    1: required string connectionId,
    2: required string database,
    3: required string fileId
}

struct MongoGridFsListRequest {
    1: required string connectionId,
    2: required string database,
    3: optional JsonString filter,
    4: required i32 skip,
    5: required i32 limit
}
```

#### 1.3 Multi-document Transactions
**Native API**: `ClientSession`

```java
try (ClientSession session = client.startSession()) {
    session.startTransaction();
    try {
        collection1.insertOne(session, doc1);
        collection2.updateOne(session, filter, update);
        session.commitTransaction();
    } catch (Exception e) {
        session.abortTransaction();
        throw e;
    }
}
```

**Use Cases**:
- ACID guarantees across multiple documents/collections
- Financial transactions
- Complex multi-step operations

**Thrift Types Needed**:
```thrift
struct MongoStartTransactionRequest {
    1: required string connectionId,
    2: optional string readConcern,     // local, majority, snapshot
    3: optional string writeConcern,    // w=1, w=majority
    4: optional i64 maxCommitTimeMs
}

struct MongoTransactionResponse {
    1: required string sessionId
}

struct MongoCommitTransactionRequest {
    1: required string connectionId,
    2: required string sessionId
}

struct MongoAbortTransactionRequest {
    1: required string connectionId,
    2: required string sessionId
}
```

#### 1.4 Text Search
**Native API**: `$text` operator

```java
// Create text index
collection.createIndex(Indexes.text("content"));

// Search
Bson filter = Filters.text("search query");
FindIterable<Document> results = collection.find(filter);

// Search with score
Bson projection = Projections.metaTextScore("score");
FindIterable<Document> scored = collection.find(filter)
    .projection(projection)
    .sort(Sorts.metaTextScore("score"));
```

**Use Cases**:
- Full-text search within documents
- Content search with relevance scoring
- Multi-language text search

**Thrift Types Needed**:
```thrift
struct MongoTextSearchRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string searchText,
    5: optional string language,
    6: optional bool caseSensitive,
    7: optional bool diacriticSensitive,
    8: required i32 skip,
    9: required i32 limit
}
```

#### 1.5 Geospatial Queries
**Native API**: `$geoNear`, `$geoWithin`, `$near`

```java
// Create 2dsphere index
collection.createIndex(Indexes.geo2dsphere("location"));

// Find nearby
Point refPoint = new Point(new Position(-73.9667, 40.78));
Bson filter = Filters.near("location", refPoint, 1000.0, 0.0);

// Find within polygon
Polygon polygon = new Polygon(Arrays.asList(
    new Position(-73.99, 40.73),
    new Position(-73.98, 40.73),
    new Position(-73.98, 40.74),
    new Position(-73.99, 40.74),
    new Position(-73.99, 40.73)
));
Bson geoFilter = Filters.geoWithin("location", polygon);
```

**Use Cases**:
- Location-based queries
- Proximity search
- Geofencing

**Thrift Types Needed**:
```thrift
struct MongoGeoPoint {
    1: required double longitude,
    2: required double latitude
}

struct MongoGeoNearRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string field,
    5: required MongoGeoPoint point,
    6: optional double maxDistanceMeters,
    7: optional double minDistanceMeters,
    8: required i32 limit
}

struct MongoGeoWithinRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string field,
    5: required list<MongoGeoPoint> polygon
}
```

#### 1.6 Index Management
**Native API**: `MongoCollection.createIndex()`, `listIndexes()`, `dropIndex()`

```java
// Create compound index
collection.createIndex(Indexes.ascending("field1", "field2"));

// Create text index
collection.createIndex(Indexes.text("content"));

// Create geo index
collection.createIndex(Indexes.geo2dsphere("location"));

// Create hashed index (for sharding)
collection.createIndex(Indexes.hashed("_id"));

// List indexes
ListIndexesIterable<Document> indexes = collection.listIndexes();

// Drop index
collection.dropIndex("index_name");
```

**Use Cases**:
- Performance optimization
- Query planning
- Sharding key setup

**Thrift Types Needed**:
```thrift
enum MongoIndexType {
    ASCENDING = 1,
    DESCENDING = 2,
    TEXT = 3,
    GEO_2D = 4,
    GEO_2DSPHERE = 5,
    HASHED = 6
}

struct MongoIndexInfo {
    1: required string name,
    2: required JsonString keys,
    3: required bool unique,
    4: required bool sparse,
    5: optional i64 expireAfterSeconds,
    6: optional JsonString partialFilterExpression
}

struct MongoCreateIndexRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString keys,  // {"field1": 1, "field2": -1}
    5: optional string name,
    6: optional bool unique,
    7: optional bool sparse,
    8: optional i64 expireAfterSeconds,
    9: optional JsonString partialFilterExpression
}

struct MongoListIndexesRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection
}

struct MongoDropIndexRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string indexName
}
```

#### 1.7 Capped Collections
**Native API**: `createCollection()` with options

```java
CreateCollectionOptions options = new CreateCollectionOptions()
    .capped(true)
    .sizeInBytes(1024 * 1024)  // 1MB
    .maxDocuments(1000);
database.createCollection("mycappedcollection", options);
```

**Use Cases**:
- Fixed-size circular buffers
- Log storage with automatic rotation
- High-throughput insert operations

**Thrift Types Needed**:
```thrift
struct MongoCreateCollectionRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: optional bool capped,
    5: optional i64 sizeInBytes,
    6: optional i64 maxDocuments
}
```

#### 1.8 Time Series Collections
**Native API**: `createCollection()` with timeseries options

```java
TimeSeriesOptions tsOptions = new TimeSeriesOptions("timestamp")
    .metaField("metadata")
    .granularity(TimeSeriesGranularity.HOURS);
CreateCollectionOptions options = new CreateCollectionOptions()
    .timeSeriesOptions(tsOptions);
database.createCollection("weather", options);
```

**Use Cases**:
- IoT sensor data
- Metrics and monitoring
- Financial tick data

**Thrift Types Needed**:
```thrift
enum MongoTimeSeriesGranularity {
    SECONDS = 1,
    MINUTES = 2,
    HOURS = 3
}

struct MongoCreateTimeSeriesCollectionRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string timeField,
    5: optional string metaField,
    6: optional MongoTimeSeriesGranularity granularity
}
```

### Summary: MongoDB Extended Interface

```java
public interface MongoDbExtendedProvider extends DocumentProvider {
    
    // Change Streams
    MongoChangeStreamResult watchChanges(NoSqlConnection conn, MongoChangeStreamRequest request) 
        throws NoSqlException;
    
    // GridFS
    String gridFsUpload(NoSqlConnection conn, MongoGridFsUploadRequest request) 
        throws NoSqlException;
    byte[] gridFsDownload(NoSqlConnection conn, MongoGridFsDownloadRequest request) 
        throws NoSqlException;
    List<MongoGridFsFileInfo> gridFsList(NoSqlConnection conn, MongoGridFsListRequest request) 
        throws NoSqlException;
    void gridFsDelete(NoSqlConnection conn, String database, String fileId) 
        throws NoSqlException;
    
    // Transactions
    String startTransaction(NoSqlConnection conn, MongoStartTransactionRequest request) 
        throws NoSqlException;
    void commitTransaction(NoSqlConnection conn, String sessionId) 
        throws NoSqlException;
    void abortTransaction(NoSqlConnection conn, String sessionId) 
        throws NoSqlException;
    
    // Text Search
    DocumentResult textSearch(NoSqlConnection conn, MongoTextSearchRequest request) 
        throws NoSqlException;
    
    // Geospatial
    DocumentResult geoNear(NoSqlConnection conn, MongoGeoNearRequest request) 
        throws NoSqlException;
    DocumentResult geoWithin(NoSqlConnection conn, MongoGeoWithinRequest request) 
        throws NoSqlException;
    
    // Index Management
    void createIndex(NoSqlConnection conn, MongoCreateIndexRequest request) 
        throws NoSqlException;
    List<MongoIndexInfo> listIndexes(NoSqlConnection conn, String database, String collection) 
        throws NoSqlException;
    void dropIndex(NoSqlConnection conn, String database, String collection, String indexName) 
        throws NoSqlException;
    
    // Collection Management
    void createCollection(NoSqlConnection conn, MongoCreateCollectionRequest request) 
        throws NoSqlException;
    void createTimeSeriesCollection(NoSqlConnection conn, MongoCreateTimeSeriesCollectionRequest request) 
        throws NoSqlException;
}
```

---

## 2. Redis (jedis 5.2.0)

### Current Generic Interface Coverage
✅ Already implemented via `KeyValueProvider`:
- get, set, delete
- scan, ttl, expire, type

### Specialized Features to Add

#### 2.1 Pub/Sub (Publish/Subscribe)
**Native API**: `JedisPubSub`

```java
// Subscribe
jedis.subscribe(new JedisPubSub() {
    @Override
    public void onMessage(String channel, String message) {
        // Handle message
    }
}, "channel1", "channel2");

// Publish
jedis.publish("channel1", "message");

// Pattern subscribe
jedis.psubscribe(pubSub, "news.*");
```

**Use Cases**:
- Real-time messaging
- Event broadcasting
- Cache invalidation notifications

#### 2.2 Streams (XADD, XREAD, Consumer Groups)
**Native API**: `xadd()`, `xread()`, `xgroup()`

```java
// Add to stream
StreamEntryID id = jedis.xadd("mystream", StreamEntryID.NEW_ENTRY, 
    Map.of("field1", "value1"));

// Read from stream
List<StreamEntry> entries = jedis.xread(
    XReadParams.xReadParams().count(10),
    Map.of("mystream", StreamEntryID.LAST_ENTRY)
);

// Consumer groups
jedis.xgroupCreate("mystream", "mygroup", StreamEntryID.LAST_ENTRY, true);
List<StreamEntry> messages = jedis.xreadGroup("mygroup", "consumer1",
    XReadGroupParams.xReadGroupParams().count(10),
    Map.of("mystream", StreamEntryID.UNRECEIVED_ENTRY)
);
```

**Use Cases**:
- Message queues
- Event sourcing
- Activity feeds

#### 2.3 Lua Scripting
**Native API**: `eval()`, `evalsha()`

```java
// Execute Lua script
String script = "return redis.call('get', KEYS[1])";
Object result = jedis.eval(script, 1, "mykey");

// Load and execute by SHA
String sha = jedis.scriptLoad(script);
Object result2 = jedis.evalsha(sha, 1, "mykey");
```

**Use Cases**:
- Atomic complex operations
- Custom commands
- Performance optimization (reduce round trips)

#### 2.4 Transactions (MULTI/EXEC/WATCH)
**Native API**: `multi()`, `exec()`, `watch()`

```java
// Optimistic locking with WATCH
jedis.watch("key");
Transaction tx = jedis.multi();
tx.set("key", "value");
tx.incr("counter");
List<Object> results = tx.exec();  // null if watched key changed
```

**Use Cases**:
- Atomic batch operations
- Optimistic locking
- Complex state updates

#### 2.5 Sorted Sets
**Native API**: `zadd()`, `zrange()`, `zrangeByScore()`

```java
// Add to sorted set
jedis.zadd("leaderboard", 100, "player1");
jedis.zadd("leaderboard", 200, "player2");

// Get range
List<String> top10 = jedis.zrevrange("leaderboard", 0, 9);

// Get by score
List<String> highScorers = jedis.zrangeByScore("leaderboard", 150, 300);

// Get rank
Long rank = jedis.zrank("leaderboard", "player1");
```

**Use Cases**:
- Leaderboards
- Priority queues
- Time-series data

#### 2.6 HyperLogLog
**Native API**: `pfadd()`, `pfcount()`, `pfmerge()`

```java
// Add elements
jedis.pfadd("unique_visitors", "user1", "user2", "user3");

// Count unique elements
long count = jedis.pfcount("unique_visitors");

// Merge HyperLogLogs
jedis.pfmerge("merged", "hll1", "hll2");
```

**Use Cases**:
- Unique visitor counting
- Cardinality estimation
- Memory-efficient set operations

#### 2.7 Geospatial
**Native API**: `geoadd()`, `geosearch()`

```java
// Add locations
jedis.geoadd("locations", -73.9667, 40.78, "New York");

// Search nearby
List<GeoRadiusResponse> nearby = jedis.geosearch("locations",
    new GeoSearchParam()
        .fromLonLat(-73.9667, 40.78)
        .byRadius(10, GeoUnit.KM)
        .withDist()
);
```

**Use Cases**:
- Location-based services
- Proximity search
- Geofencing

### Summary: Redis Extended Interface

```java
public interface RedisExtendedProvider extends KeyValueProvider {
    
    // Pub/Sub
    void subscribe(NoSqlConnection conn, List<String> channels, MessageHandler handler) 
        throws NoSqlException;
    void publish(NoSqlConnection conn, String channel, String message) 
        throws NoSqlException;
    
    // Streams
    String streamAdd(NoSqlConnection conn, String stream, Map<String, String> fields) 
        throws NoSqlException;
    List<StreamEntry> streamRead(NoSqlConnection conn, String stream, String startId, int count) 
        throws NoSqlException;
    void streamCreateGroup(NoSqlConnection conn, String stream, String group, String startId) 
        throws NoSqlException;
    
    // Lua Scripting
    Object evalScript(NoSqlConnection conn, String script, List<String> keys, List<String> args) 
        throws NoSqlException;
    String loadScript(NoSqlConnection conn, String script) 
        throws NoSqlException;
    
    // Transactions
    String startTransaction(NoSqlConnection conn) 
        throws NoSqlException;
    List<Object> execTransaction(NoSqlConnection conn, String txId) 
        throws NoSqlException;
    
    // Sorted Sets
    void zAdd(NoSqlConnection conn, String key, double score, String member) 
        throws NoSqlException;
    List<String> zRange(NoSqlConnection conn, String key, long start, long stop) 
        throws NoSqlException;
    Long zRank(NoSqlConnection conn, String key, String member) 
        throws NoSqlException;
    
    // HyperLogLog
    void pfAdd(NoSqlConnection conn, String key, List<String> elements) 
        throws NoSqlException;
    long pfCount(NoSqlConnection conn, String key) 
        throws NoSqlException;
    
    // Geospatial
    void geoAdd(NoSqlConnection conn, String key, double lon, double lat, String member) 
        throws NoSqlException;
    List<GeoResult> geoSearch(NoSqlConnection conn, String key, double lon, double lat, 
        double radius, String unit) throws NoSqlException;
}
```

---

## 3. Neo4j (neo4j-java-driver 5.27.0)

### Current Generic Interface Coverage
✅ Already implemented via `GraphProvider`:
- listLabels, listRelationshipTypes, listPropertyKeys
- query (Cypher execution)
- createNode, createRelationship
- getNode, getRelationship
- updateNode, updateRelationship
- deleteNode, deleteRelationship
- countNodes, countRelationships

### Specialized Features to Add

#### 3.1 Explicit Transactions
**Native API**: `Session.beginTransaction()`

```java
try (Session session = driver.session()) {
    try (Transaction tx = session.beginTransaction()) {
        tx.run("CREATE (n:Person {name: $name})", parameters("name", "Alice"));
        tx.run("CREATE (n:Person {name: $name})", parameters("name", "Bob"));
        tx.commit();
    }
}
```

**Use Cases**:
- Multi-query ACID transactions
- Complex graph mutations
- Rollback on error

#### 3.2 Bookmarks (Causal Consistency)
**Native API**: `SessionConfig.withBookmarks()`

```java
// Write in session 1
try (Session session1 = driver.session()) {
    session1.writeTransaction(tx -> {
        tx.run("CREATE (n:Person {name: 'Alice'})");
        return null;
    });
    Bookmark bookmark = session1.lastBookmark();
    
    // Read in session 2 with causal consistency
    try (Session session2 = driver.session(
        SessionConfig.builder().withBookmarks(bookmark).build())) {
        session2.readTransaction(tx -> {
            // Guaranteed to see Alice
            return tx.run("MATCH (n:Person) RETURN n").list();
        });
    }
}
```

**Use Cases**:
- Causal consistency across sessions
- Read-your-writes guarantees
- Distributed transaction coordination

#### 3.3 Routing (Cluster Support)
**Native API**: `SessionConfig.withDatabase()`, access modes

```java
// Read from follower
try (Session session = driver.session(
    SessionConfig.builder()
        .withDefaultAccessMode(AccessMode.READ)
        .build())) {
    session.readTransaction(tx -> {
        return tx.run("MATCH (n) RETURN count(n)").single().get(0).asLong();
    });
}

// Write to leader
try (Session session = driver.session(
    SessionConfig.builder()
        .withDefaultAccessMode(AccessMode.WRITE)
        .build())) {
    session.writeTransaction(tx -> {
        tx.run("CREATE (n:Person {name: 'Alice'})");
        return null;
    });
}
```

**Use Cases**:
- Load balancing
- Read scaling
- High availability

#### 3.4 Batch Operations
**Native API**: Multiple statements in one transaction

```java
try (Session session = driver.session()) {
    session.writeTransaction(tx -> {
        for (int i = 0; i < 1000; i++) {
            tx.run("CREATE (n:Person {id: $id})", parameters("id", i));
        }
        return null;
    });
}
```

**Use Cases**:
- Bulk data import
- Performance optimization
- Reduced network overhead

### Summary: Neo4j Extended Interface

```java
public interface Neo4jExtendedProvider extends GraphProvider {
    
    // Transactions
    String beginTransaction(NoSqlConnection conn, String database, String accessMode) 
        throws NoSqlException;
    void commitTransaction(NoSqlConnection conn, String txId) 
        throws NoSqlException;
    void rollbackTransaction(NoSqlConnection conn, String txId) 
        throws NoSqlException;
    
    // Bookmarks
    String getLastBookmark(NoSqlConnection conn) 
        throws NoSqlException;
    void setBookmarks(NoSqlConnection conn, List<String> bookmarks) 
        throws NoSqlException;
    
    // Batch operations
    void executeBatch(NoSqlConnection conn, List<String> queries, List<Map<String, Object>> params) 
        throws NoSqlException;
}
```

---

## 4. Milvus (milvus-sdk-java 2.4.8)

### Current Generic Interface Coverage
✅ Already implemented via `VectorProvider`:
- listCollections, getCollectionInfo
- createCollection, dropCollection
- createIndex, dropIndex
- insert, upsert
- search, hybridSearch
- delete

### Specialized Features to Add

#### 4.1 Partitions
**Native API**: `createPartition()`, `loadPartition()`, `releasePartition()`

```java
// Create partition
milvusClient.createPartition(CreatePartitionParam.newBuilder()
    .withCollectionName("collection1")
    .withPartitionName("partition1")
    .build());

// Load partition into memory
milvusClient.loadPartitions(LoadPartitionsParam.newBuilder()
    .withCollectionName("collection1")
    .withPartitionNames(Arrays.asList("partition1"))
    .build());

// Release partition from memory
milvusClient.releasePartitions(ReleasePartitionsParam.newBuilder()
    .withCollectionName("collection1")
    .withPartitionNames(Arrays.asList("partition1"))
    .build());
```

**Use Cases**:
- Data organization by time/category
- Selective loading for memory optimization
- Partition pruning for faster queries

#### 4.2 Flush & Compaction
**Native API**: `flush()`, `compact()`

```java
// Flush data to disk
milvusClient.flush(FlushParam.newBuilder()
    .withCollectionNames(Arrays.asList("collection1"))
    .build());

// Compact collection
milvusClient.compact(CompactParam.newBuilder()
    .withCollectionName("collection1")
    .build());
```

**Use Cases**:
- Ensure data persistence
- Optimize storage
- Improve query performance

#### 4.3 Query (Filter without Vector)
**Native API**: `query()`

```java
// Query by scalar field
QueryResults results = milvusClient.query(QueryParam.newBuilder()
    .withCollectionName("collection1")
    .withExpr("age > 18 and city == 'NYC'")
    .withOutFields(Arrays.asList("id", "name", "age"))
    .build());
```

**Use Cases**:
- Metadata filtering
- Scalar field queries
- Hybrid search preparation

#### 4.4 Get by IDs
**Native API**: `get()`

```java
// Get specific vectors by ID
GetResults results = milvusClient.get(GetParam.newBuilder()
    .withCollectionName("collection1")
    .withIds(Arrays.asList(1L, 2L, 3L))
    .build());
```

**Use Cases**:
- Retrieve specific vectors
- Verification
- Data export

#### 4.5 Bulk Insert
**Native API**: `bulkInsert()`

```java
// Bulk insert from file
milvusClient.bulkInsert(BulkInsertParam.newBuilder()
    .withCollectionName("collection1")
    .withFiles(Arrays.asList("data.json"))
    .build());
```

**Use Cases**:
- Large-scale data import
- Performance optimization
- Initial data loading

### Summary: Milvus Extended Interface

```java
public interface MilvusExtendedProvider extends VectorProvider {
    
    // Partitions
    void createPartition(NoSqlConnection conn, String collection, String partition) 
        throws NoSqlException;
    void dropPartition(NoSqlConnection conn, String collection, String partition) 
        throws NoSqlException;
    void loadPartition(NoSqlConnection conn, String collection, List<String> partitions) 
        throws NoSqlException;
    void releasePartition(NoSqlConnection conn, String collection, List<String> partitions) 
        throws NoSqlException;
    
    // Maintenance
    void flush(NoSqlConnection conn, List<String> collections) 
        throws NoSqlException;
    void compact(NoSqlConnection conn, String collection) 
        throws NoSqlException;
    
    // Query
    List<Map<String, Object>> query(NoSqlConnection conn, String collection, String expr, 
        List<String> outFields) throws NoSqlException;
    
    // Get by IDs
    List<Map<String, Object>> getByIds(NoSqlConnection conn, String collection, List<Long> ids) 
        throws NoSqlException;
    
    // Bulk operations
    void bulkInsert(NoSqlConnection conn, String collection, String filePath) 
        throws NoSqlException;
}
```

---

## 5. Qdrant (qdrant-client 1.12.0)

### Current Generic Interface Coverage
✅ Already implemented via `VectorProvider`:
- listCollections, getCollectionInfo
- createCollection, dropCollection
- insert, upsert
- search
- delete

### Specialized Features to Add

#### 5.1 Named Vectors (Multiple Vector Fields)
**Native API**: Multiple vector fields in one collection

```java
// Create collection with named vectors
client.createCollection(CreateCollection.newBuilder()
    .setCollectionName("multi_vector")
    .setVectorsConfig(VectorsConfig.newBuilder()
        .putParams("image", VectorParams.newBuilder()
            .setSize(512)
            .setDistance(Distance.Cosine)
            .build())
        .putParams("text", VectorParams.newBuilder()
            .setSize(768)
            .setDistance(Distance.Cosine)
            .build())
        .build())
    .build());

// Search with specific vector
SearchPoints search = SearchPoints.newBuilder()
    .setCollectionName("multi_vector")
    .setVectorName("image")
    .addAllVector(imageVector)
    .setLimit(10)
    .build();
```

**Use Cases**:
- Multi-modal search (image + text)
- Different embedding models
- Hybrid retrieval

#### 5.2 Payload Indexes
**Native API**: `createPayloadIndex()`

```java
// Create payload index for faster filtering
client.createPayloadIndex(CreateFieldIndexCollection.newBuilder()
    .setCollectionName("collection1")
    .setFieldName("category")
    .setFieldType(PayloadSchemaType.Keyword)
    .build());
```

**Use Cases**:
- Fast metadata filtering
- Query optimization
- Faceted search

#### 5.3 Scroll (Iterate All Points)
**Native API**: `scroll()`

```java
// Scroll through all points
ScrollPoints scroll = ScrollPoints.newBuilder()
    .setCollectionName("collection1")
    .setLimit(100)
    .build();
ScrollResponse response = client.scroll(scroll);
```

**Use Cases**:
- Data export
- Full collection scan
- Batch processing

#### 5.4 Recommend (Find Similar to Existing Points)
**Native API**: `recommend()`

```java
// Find similar to existing points
RecommendPoints recommend = RecommendPoints.newBuilder()
    .setCollectionName("collection1")
    .addPositive(PointId.newBuilder().setNum(123).build())
    .addNegative(PointId.newBuilder().setNum(456).build())
    .setLimit(10)
    .build();
```

**Use Cases**:
- Recommendation systems
- Similar item discovery
- Content-based filtering

#### 5.5 Snapshots
**Native API**: `createSnapshot()`, `listSnapshots()`, `deleteSnapshot()`

```java
// Create snapshot
CreateSnapshotResponse snapshot = client.createSnapshot(
    CreateSnapshotRequest.newBuilder()
        .setCollectionName("collection1")
        .build());

// List snapshots
ListSnapshotsResponse snapshots = client.listSnapshots(
    ListSnapshotsRequest.newBuilder()
        .setCollectionName("collection1")
        .build());
```

**Use Cases**:
- Backup and restore
- Version control
- Disaster recovery

### Summary: Qdrant Extended Interface

```java
public interface QdrantExtendedProvider extends VectorProvider {
    
    // Named vectors
    void createCollectionWithNamedVectors(NoSqlConnection conn, String collection, 
        Map<String, VectorConfig> vectors) throws NoSqlException;
    VectorSearchResult searchNamedVector(NoSqlConnection conn, String collection, 
        String vectorName, List<Double> vector, int topK) throws NoSqlException;
    
    // Payload indexes
    void createPayloadIndex(NoSqlConnection conn, String collection, String field, 
        String fieldType) throws NoSqlException;
    
    // Scroll
    ScrollResult scroll(NoSqlConnection conn, String collection, String cursor, int limit) 
        throws NoSqlException;
    
    // Recommend
    List<VectorMatch> recommend(NoSqlConnection conn, String collection, 
        List<String> positiveIds, List<String> negativeIds, int limit) throws NoSqlException;
    
    // Snapshots
    String createSnapshot(NoSqlConnection conn, String collection) 
        throws NoSqlException;
    List<String> listSnapshots(NoSqlConnection conn, String collection) 
        throws NoSqlException;
    void deleteSnapshot(NoSqlConnection conn, String collection, String snapshotName) 
        throws NoSqlException;
}
```

---

## 6. Cassandra (java-driver-core 4.18.1)

### Current Generic Interface Coverage
✅ Already implemented via `WideColumnProvider`:
- Basic CQL query execution
- Insert, update, delete operations

### Specialized Features to Add

#### 6.1 Batch Statements
**Native API**: `BatchStatement`

```java
// Logged batch (atomic)
BatchStatement batch = BatchStatement.builder(DefaultBatchType.LOGGED)
    .addStatement(insertStmt1)
    .addStatement(insertStmt2)
    .build();
session.execute(batch);

// Unlogged batch (performance)
BatchStatement unloggedBatch = BatchStatement.builder(DefaultBatchType.UNLOGGED)
    .addStatement(insertStmt1)
    .addStatement(insertStmt2)
    .build();

// Counter batch
BatchStatement counterBatch = BatchStatement.builder(DefaultBatchType.COUNTER)
    .addStatement(updateCounter1)
    .addStatement(updateCounter2)
    .build();
```

**Use Cases**:
- Atomic multi-row operations
- Bulk inserts
- Counter updates

#### 6.2 TTL (Time To Live)
**Native API**: `USING TTL` clause

```java
// Insert with TTL
session.execute(
    "INSERT INTO users (id, name) VALUES (?, ?) USING TTL ?",
    userId, userName, 3600  // 1 hour
);

// Update TTL
session.execute(
    "UPDATE users USING TTL ? SET name = ? WHERE id = ?",
    7200, newName, userId
);
```

**Use Cases**:
- Session data
- Cache expiration
- Temporary data storage

#### 6.3 Lightweight Transactions (LWT)
**Native API**: `IF NOT EXISTS`, `IF` conditions

```java
// Insert if not exists
ResultSet rs = session.execute(
    "INSERT INTO users (id, name) VALUES (?, ?) IF NOT EXISTS",
    userId, userName
);
boolean applied = rs.wasApplied();

// Update with condition
ResultSet rs2 = session.execute(
    "UPDATE users SET balance = ? WHERE id = ? IF balance = ?",
    newBalance, userId, expectedBalance
);
```

**Use Cases**:
- Optimistic locking
- Conditional updates
- Preventing race conditions

#### 6.4 Consistency Levels
**Native API**: `Statement.setConsistencyLevel()`

```java
// Strong consistency
SimpleStatement stmt = SimpleStatement.builder("SELECT * FROM users WHERE id = ?")
    .addPositionalValue(userId)
    .setConsistencyLevel(ConsistencyLevel.QUORUM)
    .build();

// Eventual consistency
SimpleStatement stmt2 = SimpleStatement.builder("SELECT * FROM users WHERE id = ?")
    .addPositionalValue(userId)
    .setConsistencyLevel(ConsistencyLevel.ONE)
    .build();
```

**Use Cases**:
- Tunable consistency
- Performance vs. consistency tradeoffs
- Multi-datacenter operations

#### 6.5 Prepared Statements
**Native API**: `session.prepare()`

```java
// Prepare once
PreparedStatement prepared = session.prepare(
    "INSERT INTO users (id, name, email) VALUES (?, ?, ?)"
);

// Execute many times
BoundStatement bound = prepared.bind(userId, userName, userEmail);
session.execute(bound);
```

**Use Cases**:
- Performance optimization
- Query plan caching
- Parameterized queries

### Summary: Cassandra Extended Interface

```java
public interface CassandraExtendedProvider extends WideColumnProvider {
    
    // Batch operations
    void executeBatch(NoSqlConnection conn, List<String> statements, String batchType) 
        throws NoSqlException;
    
    // TTL
    void insertWithTtl(NoSqlConnection conn, String cql, List<Object> values, int ttlSeconds) 
        throws NoSqlException;
    
    // Lightweight Transactions
    boolean executeIfNotExists(NoSqlConnection conn, String cql, List<Object> values) 
        throws NoSqlException;
    boolean executeIf(NoSqlConnection conn, String cql, List<Object> values, String condition) 
        throws NoSqlException;
    
    // Consistency levels
    void setConsistencyLevel(NoSqlConnection conn, String level) 
        throws NoSqlException;
    
    // Prepared statements
    String prepareStatement(NoSqlConnection conn, String cql) 
        throws NoSqlException;
    void executePrepared(NoSqlConnection conn, String preparedId, List<Object> values) 
        throws NoSqlException;
}
```

---

## Implementation Plan

### Phase 1: MongoDB (Most Feature-Rich)
1. Create `MongoDbExtendedProvider` interface
2. Add Thrift types for MongoDB-specific operations
3. Implement in `MongoDbProvider.java`
4. Add handlers in `NoSqlRequestHandler`
5. Test with real MongoDB instance

### Phase 2: Redis (Different Paradigm)
1. Create `RedisExtendedProvider` interface
2. Add Thrift types for Redis-specific operations
3. Implement in `RedisProvider.java`
4. Add handlers in `NoSqlRequestHandler`
5. Test with real Redis instance

### Phase 3: Vector Databases (Milvus, Qdrant)
1. Create extended interfaces
2. Add Thrift types
3. Implement in provider classes
4. Test with real instances

### Phase 4: Graph & Wide-Column (Neo4j, Cassandra)
1. Create extended interfaces
2. Add Thrift types
3. Implement in provider classes
4. Test with real instances

### Phase 5: Emacs UI Integration
1. Add DB-specific commands to `dbear-nosql.el`
2. Create DB-specific UI files (e.g., `dbear-nosql-mongodb.el`)
3. Add transient menus for specialized features
4. Document usage in README

---

## Implementation Status

### MongoDB (Complete)
- ✅ Analysis document
- ✅ `MongoDbExtendedProvider.java` interface (17 model classes)
- ✅ MongoDB-specific Thrift types (15 structs, 19 service methods)
- ✅ `MongoDbProvider.java` implementation
- ✅ `NoSqlRequestHandler.java` handlers
- ✅ Thrift code regenerated
- ⏳ E2E testing (requires MongoDB instance)

### Next Steps
1. Implement `RedisExtendedProvider` for Redis-specific features
2. Implement `Neo4jExtendedProvider` for Neo4j-specific features
3. Implement `MilvusExtendedProvider` for Milvus-specific features
4. Implement `QdrantExtendedProvider` for Qdrant-specific features
5. Implement `CassandraExtendedProvider` for Cassandra-specific features
6. Add Emacs UI support for specialized features

---

## Testing

### MongoDB Testing
To test MongoDB extended features, start a MongoDB instance:

```bash
# Using Docker
docker run -d --name mongodb -p 27017:27017 mongo:7

# Or using local MongoDB
mongod --dbpath /path/to/data
```

### Features to Test
- **GridFS**: Upload/download/list/delete files
- **Transactions**: Start/commit/abort multi-document transactions
- **Text Search**: Full-text search with scoring
- **Geospatial**: Near/within queries
- **Index Management**: Create/list/drop indexes
- **Collection Management**: Create/drop collections, time series collections
- **Statistics**: Collection and database stats
