# NoSQL Java Bridge Plugin Design

## 배경

### Rust Native vs Java Bridge 비교

| 측면 | Rust Native | Java Bridge Plugin |
|------|-------------|-------------------|
| **아키텍처** | Rust 바이너리에 직접 포함 | 별도 플러그인 JAR |
| **바이너리 크기** | 증가 (각 드라이버 포함) | 변화 없음 |
| **오류 격리** | Rust 프로세스 영향 | Bridge만 영향, Rust 안전 |
| **드라이버 관리** | Cargo 의존성 | Maven 동적 다운로드 |
| **공식 드라이버** | Rust 커뮤니티 드라이버 | 공식 Java 드라이버 |
| **성숙도** | 드라이버별 상이 | 대부분 성숙 |
| **메모리** | Rust 프로세스 내 | JVM 힙 (별도) |
| **재시작** | 전체 재시작 필요 | Bridge만 재시작 |

### Java Bridge Plugin 방식의 장점

1. **오류 격리**: Bridge 크래시가 Rust 백엔드에 영향 없음
2. **동적 로딩**: plugin.xml로 필요한 드라이버만 다운로드
3. **공식 드라이버**: MongoDB, Redis, Neo4j 공식 Java 드라이버 사용
4. **기존 인프라 활용**: PF4J 플러그인 시스템, Maven 다운로더 재사용
5. **일관된 아키텍처**: JDBC와 동일한 패턴

---

## 설계: NoSQL Plugin API 확장

### 1. 새로운 인터페이스 계층

```
dbear-plugin-api/
├── DriverProvider.java          # 기존 JDBC
├── MetadataProvider.java        # 기존 JDBC
├── nosql/
│   ├── NoSqlDriverProvider.java # 새로운 NoSQL 기본 인터페이스
│   ├── DocumentProvider.java    # MongoDB, CouchDB
│   ├── KeyValueProvider.java    # Redis
│   ├── GraphProvider.java       # Neo4j
│   └── model/
│       ├── Document.java
│       ├── KeyValue.java
│       ├── GraphNode.java
│       └── GraphRelationship.java
```

### 2. NoSqlDriverProvider 인터페이스

```java
package org.dbear.plugin.api.nosql;

import org.pf4j.ExtensionPoint;
import java.util.Map;

/**
 * Base interface for all NoSQL drivers.
 * Unlike JDBC drivers, NoSQL drivers have category-specific operations.
 */
public interface NoSqlDriverProvider extends ExtensionPoint {
    
    /** Unique driver identifier (e.g., "mongodb", "redis", "neo4j") */
    String getDriverId();
    
    /** Driver display name */
    String getDriverName();
    
    /** NoSQL category */
    NoSqlCategory getCategory();
    
    /** Maven artifacts for this driver */
    List<MavenArtifact> getMavenArtifacts();
    
    /** Default connection port */
    int getDefaultPort();
    
    /** Connection URL template */
    String getUrlTemplate();
    
    /** Create a connection */
    NoSqlConnection connect(String url, String user, String password, 
                            Map<String, String> properties) throws NoSqlException;
    
    /** Test connection */
    boolean testConnection(String url, String user, String password,
                          Map<String, String> properties);
}

public enum NoSqlCategory {
    DOCUMENT,      // MongoDB, CouchDB
    KEY_VALUE,     // Redis, Memcached
    WIDE_COLUMN,   // Cassandra (but also has JDBC)
    GRAPH,         // Neo4j
    TIME_SERIES,   // InfluxDB
    SEARCH         // Elasticsearch (but also has JDBC)
}
```

### 3. DocumentProvider (MongoDB, CouchDB)

```java
package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;
import java.util.List;
import java.util.Map;

/**
 * Provider for document-oriented databases (MongoDB, CouchDB).
 */
public interface DocumentProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.DOCUMENT;
    }
    
    // === Database Operations ===
    
    /** List all databases */
    List<String> listDatabases(NoSqlConnection conn) throws NoSqlException;
    
    /** List collections in a database */
    List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException;
    
    /** Get collection statistics */
    CollectionStats getCollectionStats(NoSqlConnection conn, String database, String collection) throws NoSqlException;
    
    // === Document CRUD ===
    
    /** Find documents matching a filter */
    DocumentResult find(NoSqlConnection conn, String database, String collection,
                       String filterJson, String projectionJson, 
                       int skip, int limit) throws NoSqlException;
    
    /** Find a single document by ID */
    Document findById(NoSqlConnection conn, String database, String collection,
                     String id) throws NoSqlException;
    
    /** Insert a document */
    InsertResult insertOne(NoSqlConnection conn, String database, String collection,
                          String documentJson) throws NoSqlException;
    
    /** Insert multiple documents */
    InsertResult insertMany(NoSqlConnection conn, String database, String collection,
                           List<String> documentsJson) throws NoSqlException;
    
    /** Update documents matching a filter */
    UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                          String filterJson, String updateJson) throws NoSqlException;
    
    /** Delete documents matching a filter */
    DeleteResult deleteOne(NoSqlConnection conn, String database, String collection,
                          String filterJson) throws NoSqlException;
    
    // === Aggregation ===
    
    /** Execute an aggregation pipeline */
    DocumentResult aggregate(NoSqlConnection conn, String database, String collection,
                            String pipelineJson) throws NoSqlException;
    
    // === Schema Inference ===
    
    /** Infer schema from sample documents */
    SchemaInfo inferSchema(NoSqlConnection conn, String database, String collection,
                          int sampleSize) throws NoSqlException;
    
    // === Index Operations ===
    
    /** List indexes on a collection */
    List<IndexInfo> listIndexes(NoSqlConnection conn, String database, String collection) throws NoSqlException;
}
```

### 4. KeyValueProvider (Redis)

```java
package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Provider for key-value databases (Redis, Memcached).
 */
public interface KeyValueProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.KEY_VALUE;
    }
    
    // === Key Operations ===
    
    /** Scan keys matching a pattern */
    ScanResult scanKeys(NoSqlConnection conn, String cursor, String pattern, int count) throws NoSqlException;
    
    /** Get key type */
    KeyType getKeyType(NoSqlConnection conn, String key) throws NoSqlException;
    
    /** Get TTL for a key */
    long getTtl(NoSqlConnection conn, String key) throws NoSqlException;
    
    /** Delete keys */
    long delete(NoSqlConnection conn, String... keys) throws NoSqlException;
    
    /** Check if key exists */
    boolean exists(NoSqlConnection conn, String key) throws NoSqlException;
    
    // === String Operations ===
    
    String get(NoSqlConnection conn, String key) throws NoSqlException;
    void set(NoSqlConnection conn, String key, String value, Long ttlSeconds) throws NoSqlException;
    
    // === Hash Operations ===
    
    Map<String, String> hgetall(NoSqlConnection conn, String key) throws NoSqlException;
    String hget(NoSqlConnection conn, String key, String field) throws NoSqlException;
    void hset(NoSqlConnection conn, String key, String field, String value) throws NoSqlException;
    
    // === List Operations ===
    
    List<String> lrange(NoSqlConnection conn, String key, long start, long stop) throws NoSqlException;
    long llen(NoSqlConnection conn, String key) throws NoSqlException;
    
    // === Set Operations ===
    
    Set<String> smembers(NoSqlConnection conn, String key) throws NoSqlException;
    long scard(NoSqlConnection conn, String key) throws NoSqlException;
    
    // === Sorted Set Operations ===
    
    List<ScoredValue> zrangeWithScores(NoSqlConnection conn, String key, long start, long stop) throws NoSqlException;
    long zcard(NoSqlConnection conn, String key) throws NoSqlException;
    
    // === Raw Command Execution ===
    
    /** Execute a raw Redis command */
    Object executeCommand(NoSqlConnection conn, String command, String... args) throws NoSqlException;
    
    // === Server Info ===
    
    Map<String, String> info(NoSqlConnection conn) throws NoSqlException;
    long dbSize(NoSqlConnection conn) throws NoSqlException;
}

public enum KeyType {
    STRING, LIST, SET, ZSET, HASH, STREAM, NONE
}
```

### 5. GraphProvider (Neo4j)

```java
package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;
import java.util.List;
import java.util.Map;

/**
 * Provider for graph databases (Neo4j, JanusGraph).
 */
public interface GraphProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.GRAPH;
    }
    
    // === Schema Discovery ===
    
    /** List all node labels */
    List<String> listLabels(NoSqlConnection conn) throws NoSqlException;
    
    /** List all relationship types */
    List<String> listRelationshipTypes(NoSqlConnection conn) throws NoSqlException;
    
    /** List all property keys */
    List<String> listPropertyKeys(NoSqlConnection conn) throws NoSqlException;
    
    /** Get constraints */
    List<ConstraintInfo> listConstraints(NoSqlConnection conn) throws NoSqlException;
    
    /** Get indexes */
    List<IndexInfo> listIndexes(NoSqlConnection conn) throws NoSqlException;
    
    // === Cypher Execution ===
    
    /** Execute a Cypher query */
    GraphResult executeCypher(NoSqlConnection conn, String cypher, 
                              Map<String, Object> parameters) throws NoSqlException;
    
    // === Transaction Support ===
    
    /** Begin a transaction */
    String beginTransaction(NoSqlConnection conn) throws NoSqlException;
    
    /** Commit a transaction */
    void commit(NoSqlConnection conn, String transactionId) throws NoSqlException;
    
    /** Rollback a transaction */
    void rollback(NoSqlConnection conn, String transactionId) throws NoSqlException;
    
    // === Statistics ===
    
    /** Count nodes with optional label filter */
    long countNodes(NoSqlConnection conn, String label) throws NoSqlException;
    
    /** Count relationships with optional type filter */
    long countRelationships(NoSqlConnection conn, String type) throws NoSqlException;
}
```

---

## 플러그인 구현 예시

### MongoDB Plugin

```
dbear-plugins/
└── dbear-plugin-mongodb/
    ├── pom.xml
    ├── src/main/java/org/dbear/plugin/mongodb/
    │   ├── MongoDbPlugin.java
    │   ├── MongoDbDriverProvider.java
    │   └── MongoDbConnection.java
    └── src/main/resources/
        └── plugin.xml
```

#### plugin.xml

```xml
<?xml version="1.0" encoding="UTF-8"?>
<plugin>
    <id>dbear-plugin-mongodb</id>
    <name>MongoDB Driver</name>
    <version>1.0.0</version>
    <provider>DBear</provider>
    <class>org.dbear.plugin.mongodb.MongoDbPlugin</class>
    
    <dependencies>
        <dependency>
            <groupId>org.mongodb</groupId>
            <artifactId>mongodb-driver-sync</artifactId>
            <version>5.2.0</version>
        </dependency>
        <dependency>
            <groupId>org.mongodb</groupId>
            <artifactId>bson</artifactId>
            <version>5.2.0</version>
        </dependency>
    </dependencies>
</plugin>
```

#### MongoDbDriverProvider.java

```java
package org.dbear.plugin.mongodb;

import com.mongodb.client.*;
import com.mongodb.ConnectionString;
import org.bson.Document;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.model.*;
import org.pf4j.Extension;

import java.util.*;

@Extension
public class MongoDbDriverProvider implements DocumentProvider {
    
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
            new MavenArtifact("org.mongodb", "mongodb-driver-sync", "5.2.0"),
            new MavenArtifact("org.mongodb", "bson", "5.2.0")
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
    public NoSqlConnection connect(String url, String user, String password,
                                   Map<String, String> properties) throws NoSqlException {
        try {
            ConnectionString connStr = new ConnectionString(url);
            MongoClient client = MongoClients.create(connStr);
            return new MongoDbConnection(client, connStr.getDatabase());
        } catch (Exception e) {
            throw new NoSqlException("Failed to connect: " + e.getMessage(), e);
        }
    }
    
    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        MongoClient client = ((MongoDbConnection) conn).getClient();
        List<String> databases = new ArrayList<>();
        for (String name : client.listDatabaseNames()) {
            databases.add(name);
        }
        return databases;
    }
    
    @Override
    public List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException {
        MongoClient client = ((MongoDbConnection) conn).getClient();
        MongoDatabase db = client.getDatabase(database);
        
        List<CollectionInfo> collections = new ArrayList<>();
        for (String name : db.listCollectionNames()) {
            CollectionInfo info = new CollectionInfo();
            info.setName(name);
            // Get stats
            Document stats = db.runCommand(new Document("collStats", name));
            info.setDocumentCount(stats.getLong("count"));
            info.setSizeBytes(stats.getLong("size"));
            collections.add(info);
        }
        return collections;
    }
    
    @Override
    public DocumentResult find(NoSqlConnection conn, String database, String collection,
                              String filterJson, String projectionJson,
                              int skip, int limit) throws NoSqlException {
        MongoClient client = ((MongoDbConnection) conn).getClient();
        MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
        
        Document filter = filterJson != null ? Document.parse(filterJson) : new Document();
        Document projection = projectionJson != null ? Document.parse(projectionJson) : null;
        
        FindIterable<Document> iterable = coll.find(filter);
        if (projection != null) {
            iterable = iterable.projection(projection);
        }
        if (skip > 0) {
            iterable = iterable.skip(skip);
        }
        if (limit > 0) {
            iterable = iterable.limit(limit);
        }
        
        List<String> documents = new ArrayList<>();
        for (Document doc : iterable) {
            documents.add(doc.toJson());
        }
        
        DocumentResult result = new DocumentResult();
        result.setDocuments(documents);
        result.setCount(documents.size());
        return result;
    }
    
    @Override
    public SchemaInfo inferSchema(NoSqlConnection conn, String database, String collection,
                                 int sampleSize) throws NoSqlException {
        MongoClient client = ((MongoDbConnection) conn).getClient();
        MongoCollection<Document> coll = client.getDatabase(database).getCollection(collection);
        
        // Sample documents and infer schema
        Map<String, Set<String>> fieldTypes = new HashMap<>();
        
        for (Document doc : coll.find().limit(sampleSize)) {
            inferFieldTypes(doc, "", fieldTypes);
        }
        
        SchemaInfo schema = new SchemaInfo();
        List<FieldInfo> fields = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : fieldTypes.entrySet()) {
            FieldInfo field = new FieldInfo();
            field.setName(entry.getKey());
            field.setTypes(new ArrayList<>(entry.getValue()));
            fields.add(field);
        }
        schema.setFields(fields);
        return schema;
    }
    
    private void inferFieldTypes(Document doc, String prefix, Map<String, Set<String>> fieldTypes) {
        for (String key : doc.keySet()) {
            String fullKey = prefix.isEmpty() ? key : prefix + "." + key;
            Object value = doc.get(key);
            
            String type = inferType(value);
            fieldTypes.computeIfAbsent(fullKey, k -> new HashSet<>()).add(type);
            
            if (value instanceof Document) {
                inferFieldTypes((Document) value, fullKey, fieldTypes);
            }
        }
    }
    
    private String inferType(Object value) {
        if (value == null) return "null";
        if (value instanceof String) return "string";
        if (value instanceof Integer || value instanceof Long) return "integer";
        if (value instanceof Double || value instanceof Float) return "number";
        if (value instanceof Boolean) return "boolean";
        if (value instanceof Document) return "object";
        if (value instanceof List) return "array";
        if (value instanceof Date) return "date";
        return "unknown";
    }
    
    // ... other methods
}
```

---

## Thrift 스키마 확장

### nosql.thrift

```thrift
namespace java org.dbear.thrift.nosql

enum NoSqlCategory {
    DOCUMENT = 1,
    KEY_VALUE = 2,
    WIDE_COLUMN = 3,
    GRAPH = 4,
    TIME_SERIES = 5,
    SEARCH = 6
}

struct NoSqlDriverInfo {
    1: required string driverId,
    2: required string driverName,
    3: required NoSqlCategory category,
    4: required i32 defaultPort,
    5: required string urlTemplate,
    6: required bool isLoaded
}

// Document DB types
struct DocumentResult {
    1: required list<string> documents,  // JSON strings
    2: required i64 count,
    3: optional bool hasMore,
    4: optional string cursorId
}

struct CollectionInfo {
    1: required string name,
    2: optional i64 documentCount,
    3: optional i64 sizeBytes
}

// Key-Value types
struct ScanResult {
    1: required string cursor,
    2: required list<string> keys
}

enum KeyType {
    STRING = 1,
    LIST = 2,
    SET = 3,
    ZSET = 4,
    HASH = 5,
    STREAM = 6,
    NONE = 7
}

// Graph types
struct GraphResult {
    1: required list<string> columns,
    2: required list<GraphRecord> records,
    3: optional i64 nodesCreated,
    4: optional i64 relationshipsCreated
}

struct GraphRecord {
    1: required list<GraphValue> values
}

union GraphValue {
    1: string stringValue,
    2: i64 intValue,
    3: double floatValue,
    4: bool boolValue,
    5: GraphNode nodeValue,
    6: GraphRelationship relationshipValue,
    7: list<GraphValue> listValue
}

struct GraphNode {
    1: required i64 id,
    2: required list<string> labels,
    3: required map<string, string> properties
}

struct GraphRelationship {
    1: required i64 id,
    2: required string type,
    3: required i64 startNodeId,
    4: required i64 endNodeId,
    5: required map<string, string> properties
}

// NoSQL Service
service NoSqlService {
    // Driver management
    list<NoSqlDriverInfo> listNoSqlDrivers(),
    NoSqlDriverInfo checkNoSqlDriver(1: string driverId),
    NoSqlDriverInfo downloadNoSqlDriver(1: string driverId),
    
    // Connection
    string connectNoSql(1: string driverId, 2: string url, 3: string user, 
                        4: string password, 5: map<string, string> properties),
    void disconnectNoSql(1: string connectionId),
    
    // Document operations (MongoDB, CouchDB)
    list<string> listDatabases(1: string connectionId),
    list<CollectionInfo> listCollections(1: string connectionId, 2: string database),
    DocumentResult findDocuments(1: string connectionId, 2: string database, 
                                 3: string collection, 4: string filterJson,
                                 5: string projectionJson, 6: i32 skip, 7: i32 limit),
    string insertDocument(1: string connectionId, 2: string database,
                         3: string collection, 4: string documentJson),
    i64 updateDocuments(1: string connectionId, 2: string database,
                       3: string collection, 4: string filterJson, 5: string updateJson),
    i64 deleteDocuments(1: string connectionId, 2: string database,
                       3: string collection, 4: string filterJson),
    DocumentResult aggregate(1: string connectionId, 2: string database,
                            3: string collection, 4: string pipelineJson),
    
    // Key-Value operations (Redis)
    ScanResult scanKeys(1: string connectionId, 2: string cursor, 
                       3: string pattern, 4: i32 count),
    KeyType getKeyType(1: string connectionId, 2: string key),
    string getValue(1: string connectionId, 2: string key),
    void setValue(1: string connectionId, 2: string key, 3: string value, 4: i64 ttl),
    map<string, string> getHash(1: string connectionId, 2: string key),
    list<string> getList(1: string connectionId, 2: string key, 3: i64 start, 4: i64 stop),
    string executeRedisCommand(1: string connectionId, 2: string command, 3: list<string> args),
    
    // Graph operations (Neo4j)
    list<string> listLabels(1: string connectionId),
    list<string> listRelationshipTypes(1: string connectionId),
    GraphResult executeCypher(1: string connectionId, 2: string cypher,
                             3: map<string, string> parameters)
}
```

---

## 구현 로드맵

### Phase 1: 인프라 (2주)

1. **Plugin API 확장**
   - `NoSqlDriverProvider` 인터페이스 추가
   - `DocumentProvider`, `KeyValueProvider`, `GraphProvider` 추가
   - Model 클래스 추가

2. **Thrift 스키마 확장**
   - `nosql.thrift` 추가
   - `NoSqlService` 정의

3. **Java Bridge 확장**
   - `NoSqlRequestHandler` 추가
   - 플러그인 로딩 로직 확장

4. **Rust Core 확장**
   - NoSQL Thrift 클라이언트 추가
   - Emacs IPC 메시지 타입 추가

### Phase 2: MongoDB Plugin (2주)

1. `dbear-plugin-mongodb` 구현
2. Emacs MQL 에디터 모드
3. JSON 결과 뷰어
4. 스키마 추론 및 자동완성

### Phase 3: Redis Plugin (1주)

1. `dbear-plugin-redis` 구현
2. Emacs Redis 명령 에디터
3. Key 브라우저

### Phase 4: Neo4j Plugin (2주)

1. `dbear-plugin-neo4j` 구현
2. Emacs Cypher 에디터
3. 그래프 결과 뷰어

---

---

## Thrift RPC API 확장

### 기존 dbear.thrift 확장

NoSQL 지원을 위해 기존 `dbear.thrift`에 새로운 타입과 서비스를 추가합니다.

#### 새로운 타입 정의

```thrift
// ============================================================================
// NoSQL Common Types
// ============================================================================

enum NoSqlCategory {
    DOCUMENT = 1,      // MongoDB, CouchDB
    KEY_VALUE = 2,     // Redis, Memcached
    WIDE_COLUMN = 3,   // Cassandra
    GRAPH = 4,         // Neo4j
    TIME_SERIES = 5,   // InfluxDB
    SEARCH = 6         // Elasticsearch
}

struct NoSqlDriverInfo {
    1: required string id,
    2: required string name,
    3: required string version,
    4: required NoSqlCategory category,
    5: required bool available,
    6: required i32 defaultPort,
    7: required string urlTemplate,
    8: required list<string> mavenArtifacts
}

struct NoSqlConnectionInfo {
    1: required string connectionId,
    2: required string driverId,
    3: required NoSqlCategory category,
    4: required string host,
    5: required i32 port,
    6: optional string database,
    7: required string state,
    8: required i64 connectedAt,
    9: required i64 lastUsedAt
}

// ============================================================================
// Document Database Types (MongoDB, CouchDB)
// ============================================================================

struct CollectionInfo {
    1: required string name,
    2: optional i64 documentCount,
    3: optional i64 sizeBytes,
    4: optional i64 indexCount
}

struct DocumentResult {
    1: required list<JsonString> documents,  // JSON strings
    2: required i64 totalCount,
    3: required bool hasMore,
    4: optional string cursorId
}

struct SchemaField {
    1: required string name,
    2: required list<string> types,
    3: required double frequency,  // 0.0 - 1.0
    4: optional list<SchemaField> nestedFields
}

struct InferredSchema {
    1: required string collection,
    2: required i32 sampleSize,
    3: required list<SchemaField> fields
}

struct DocumentWriteResult {
    1: optional string insertedId,
    2: optional list<string> insertedIds,
    3: optional i64 matchedCount,
    4: optional i64 modifiedCount,
    5: optional i64 deletedCount
}

// ============================================================================
// Key-Value Database Types (Redis)
// ============================================================================

enum RedisKeyType {
    STRING = 1,
    LIST = 2,
    SET = 3,
    ZSET = 4,
    HASH = 5,
    STREAM = 6,
    NONE = 7
}

struct KeyInfo {
    1: required string key,
    2: required RedisKeyType type,
    3: optional i64 ttl,  // -1 = no expiry, -2 = key doesn't exist
    4: optional i64 memoryBytes
}

struct ScanResult {
    1: required string cursor,
    2: required list<KeyInfo> keys,
    3: required bool isComplete  // cursor == "0"
}

struct ScoredMember {
    1: required string member,
    2: required double score
}

union RedisValue {
    1: string stringValue,
    2: list<string> listValue,
    3: set<string> setValue,
    4: list<ScoredMember> zsetValue,
    5: map<string, string> hashValue,
    6: string errorValue
}

// ============================================================================
// Graph Database Types (Neo4j)
// ============================================================================

struct GraphNode {
    1: required i64 id,
    2: required list<string> labels,
    3: required map<string, JsonString> properties
}

struct GraphRelationship {
    1: required i64 id,
    2: required string type,
    3: required i64 startNodeId,
    4: required i64 endNodeId,
    5: required map<string, JsonString> properties
}

struct GraphPath {
    1: required list<GraphNode> nodes,
    2: required list<GraphRelationship> relationships
}

union GraphValue {
    1: bool boolValue,
    2: i64 intValue,
    3: double floatValue,
    4: string stringValue,
    5: list<GraphValue> listValue,
    6: map<string, GraphValue> mapValue,
    7: GraphNode nodeValue,
    8: GraphRelationship relationshipValue,
    9: GraphPath pathValue
}

struct GraphRecord {
    1: required list<GraphValue> values
}

struct GraphResult {
    1: required list<string> columns,
    2: required list<GraphRecord> records,
    3: optional i64 nodesCreated,
    4: optional i64 nodesDeleted,
    5: optional i64 relationshipsCreated,
    6: optional i64 relationshipsDeleted,
    7: optional i64 propertiesSet
}

struct GraphConstraint {
    1: required string name,
    2: required string type,  // UNIQUE, EXISTS, NODE_KEY
    3: required string label,
    4: required list<string> properties
}

struct GraphIndex {
    1: required string name,
    2: required string type,  // BTREE, FULLTEXT, LOOKUP
    3: required string entityType,  // NODE, RELATIONSHIP
    4: optional string label,
    5: required list<string> properties
}

// ============================================================================
// NoSQL Requests
// ============================================================================

struct NoSqlConnectRequest {
    1: required string connectionId,
    2: required string driverId,
    3: required string url,
    4: optional string user,
    5: optional string password,
    6: optional map<string, string> properties
}

// Document requests
struct ListCollectionsRequest {
    1: required string connectionId,
    2: required string database
}

struct FindDocumentsRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: optional JsonString filter,
    5: optional JsonString projection,
    6: optional JsonString sort,
    7: optional i32 skip,
    8: optional i32 limit
}

struct InsertDocumentRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString document
}

struct InsertDocumentsRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required list<JsonString> documents
}

struct UpdateDocumentRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString filter,
    5: required JsonString update,
    6: optional bool upsert,
    7: optional bool multi
}

struct DeleteDocumentRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString filter,
    5: optional bool multi
}

struct AggregateRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString pipeline
}

struct InferSchemaRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: optional i32 sampleSize  // default 100
}

// Key-Value requests
struct ScanKeysRequest {
    1: required string connectionId,
    2: optional string cursor,  // default "0"
    3: optional string pattern,  // default "*"
    4: optional i32 count  // default 100
}

struct GetValueRequest {
    1: required string connectionId,
    2: required string key
}

struct SetValueRequest {
    1: required string connectionId,
    2: required string key,
    3: required string value,
    4: optional i64 ttlSeconds
}

struct HashGetAllRequest {
    1: required string connectionId,
    2: required string key
}

struct ListRangeRequest {
    1: required string connectionId,
    2: required string key,
    3: required i64 start,
    4: required i64 stop
}

struct ExecuteRedisCommandRequest {
    1: required string connectionId,
    2: required string command,
    3: optional list<string> args
}

// Graph requests
struct ExecuteCypherRequest {
    1: required string connectionId,
    2: required string cypher,
    3: optional map<string, JsonString> parameters,
    4: optional string transactionId
}

struct GraphTransactionRequest {
    1: required string connectionId,
    2: optional string transactionId  // for commit/rollback
}
```

#### NoSQL 서비스 정의

```thrift
// ============================================================================
// NoSQL Database Service (extends DatabaseService)
// ============================================================================

service NoSqlService {
    // === Driver Management ===
    list<NoSqlDriverInfo> listNoSqlDrivers() throws (1: DBearException error),
    NoSqlDriverInfo checkNoSqlDriver(1: string driverId) throws (1: DBearException error),
    NoSqlDriverInfo downloadNoSqlDriver(1: string driverId) throws (1: DBearException error),
    
    // === Connection Management ===
    NoSqlConnectionInfo connectNoSql(1: NoSqlConnectRequest request) throws (1: DBearException error),
    void disconnectNoSql(1: string connectionId) throws (1: DBearException error),
    NoSqlConnectionInfo getNoSqlConnectionInfo(1: string connectionId) throws (1: DBearException error),
    
    // === Document Database Operations (MongoDB, CouchDB) ===
    list<string> listDatabases(1: string connectionId) throws (1: DBearException error),
    list<CollectionInfo> listCollections(1: ListCollectionsRequest request) throws (1: DBearException error),
    DocumentResult findDocuments(1: FindDocumentsRequest request) throws (1: DBearException error),
    DocumentResult fetchMoreDocuments(1: string connectionId, 2: string cursorId, 3: i32 limit) throws (1: DBearException error),
    DocumentWriteResult insertDocument(1: InsertDocumentRequest request) throws (1: DBearException error),
    DocumentWriteResult insertDocuments(1: InsertDocumentsRequest request) throws (1: DBearException error),
    DocumentWriteResult updateDocument(1: UpdateDocumentRequest request) throws (1: DBearException error),
    DocumentWriteResult deleteDocument(1: DeleteDocumentRequest request) throws (1: DBearException error),
    DocumentResult aggregate(1: AggregateRequest request) throws (1: DBearException error),
    InferredSchema inferSchema(1: InferSchemaRequest request) throws (1: DBearException error),
    
    // === Key-Value Database Operations (Redis) ===
    ScanResult scanKeys(1: ScanKeysRequest request) throws (1: DBearException error),
    RedisKeyType getKeyType(1: string connectionId, 2: string key) throws (1: DBearException error),
    i64 getKeyTtl(1: string connectionId, 2: string key) throws (1: DBearException error),
    RedisValue getValue(1: GetValueRequest request) throws (1: DBearException error),
    void setValue(1: SetValueRequest request) throws (1: DBearException error),
    map<string, string> hashGetAll(1: HashGetAllRequest request) throws (1: DBearException error),
    list<string> listRange(1: ListRangeRequest request) throws (1: DBearException error),
    set<string> setMembers(1: string connectionId, 2: string key) throws (1: DBearException error),
    list<ScoredMember> zrangeWithScores(1: string connectionId, 2: string key, 3: i64 start, 4: i64 stop) throws (1: DBearException error),
    JsonString executeRedisCommand(1: ExecuteRedisCommandRequest request) throws (1: DBearException error),
    map<string, string> redisInfo(1: string connectionId) throws (1: DBearException error),
    i64 redisDbSize(1: string connectionId) throws (1: DBearException error),
    i64 deleteKeys(1: string connectionId, 2: list<string> keys) throws (1: DBearException error),
    
    // === Graph Database Operations (Neo4j) ===
    list<string> listLabels(1: string connectionId) throws (1: DBearException error),
    list<string> listRelationshipTypes(1: string connectionId) throws (1: DBearException error),
    list<string> listPropertyKeys(1: string connectionId) throws (1: DBearException error),
    list<GraphConstraint> listConstraints(1: string connectionId) throws (1: DBearException error),
    list<GraphIndex> listGraphIndexes(1: string connectionId) throws (1: DBearException error),
    GraphResult executeCypher(1: ExecuteCypherRequest request) throws (1: DBearException error),
    string beginGraphTransaction(1: GraphTransactionRequest request) throws (1: DBearException error),
    void commitGraphTransaction(1: GraphTransactionRequest request) throws (1: DBearException error),
    void rollbackGraphTransaction(1: GraphTransactionRequest request) throws (1: DBearException error),
    i64 countNodes(1: string connectionId, 2: string label) throws (1: DBearException error),
    i64 countRelationships(1: string connectionId, 2: string type) throws (1: DBearException error)
}
```

---

## 플러그인 자동 언로드 (Auto-Unload)

### 개요

메모리 효율성을 위해 일정 시간 동안 사용되지 않는 NoSQL 플러그인을 자동으로 언로드합니다.

### 설계

#### 1. PluginLifecycleManager

```java
package org.dbear.plugin;

import org.pf4j.PluginManager;
import org.pf4j.PluginState;
import org.pf4j.PluginWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.*;

/**
 * Manages plugin lifecycle with automatic unloading of idle plugins.
 */
public class PluginLifecycleManager {
    private static final Logger log = LoggerFactory.getLogger(PluginLifecycleManager.class);
    
    // Configuration
    private static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration CHECK_INTERVAL = Duration.ofMinutes(1);
    
    private final PluginManager pluginManager;
    private final Map<String, PluginUsageInfo> pluginUsage = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Duration idleTimeout;
    
    // Track active connections per plugin
    private final Map<String, Integer> activeConnections = new ConcurrentHashMap<>();
    
    public PluginLifecycleManager(PluginManager pluginManager) {
        this(pluginManager, DEFAULT_IDLE_TIMEOUT);
    }
    
    public PluginLifecycleManager(PluginManager pluginManager, Duration idleTimeout) {
        this.pluginManager = pluginManager;
        this.idleTimeout = idleTimeout;
        startIdleChecker();
    }
    
    /**
     * Record plugin usage (called on every operation).
     */
    public void recordUsage(String pluginId) {
        pluginUsage.compute(pluginId, (id, info) -> {
            if (info == null) {
                return new PluginUsageInfo(Instant.now());
            }
            info.lastUsed = Instant.now();
            info.usageCount++;
            return info;
        });
    }
    
    /**
     * Record connection opened for a plugin.
     */
    public void connectionOpened(String pluginId) {
        activeConnections.merge(pluginId, 1, Integer::sum);
        recordUsage(pluginId);
        log.debug("Connection opened for plugin {}, active: {}", pluginId, activeConnections.get(pluginId));
    }
    
    /**
     * Record connection closed for a plugin.
     */
    public void connectionClosed(String pluginId) {
        activeConnections.compute(pluginId, (id, count) -> {
            if (count == null || count <= 1) {
                return 0;
            }
            return count - 1;
        });
        recordUsage(pluginId);
        log.debug("Connection closed for plugin {}, active: {}", pluginId, activeConnections.get(pluginId));
    }
    
    /**
     * Get active connection count for a plugin.
     */
    public int getActiveConnectionCount(String pluginId) {
        return activeConnections.getOrDefault(pluginId, 0);
    }
    
    /**
     * Check if a plugin can be unloaded (no active connections and idle).
     */
    public boolean canUnload(String pluginId) {
        // Cannot unload if there are active connections
        if (getActiveConnectionCount(pluginId) > 0) {
            return false;
        }
        
        PluginUsageInfo info = pluginUsage.get(pluginId);
        if (info == null) {
            return true;  // Never used, can unload
        }
        
        Duration idleTime = Duration.between(info.lastUsed, Instant.now());
        return idleTime.compareTo(idleTimeout) > 0;
    }
    
    /**
     * Manually unload a plugin.
     */
    public boolean unloadPlugin(String pluginId) {
        if (getActiveConnectionCount(pluginId) > 0) {
            log.warn("Cannot unload plugin {} - has {} active connections", 
                     pluginId, getActiveConnectionCount(pluginId));
            return false;
        }
        
        PluginWrapper plugin = pluginManager.getPlugin(pluginId);
        if (plugin == null) {
            log.warn("Plugin not found: {}", pluginId);
            return false;
        }
        
        if (plugin.getPluginState() == PluginState.STARTED) {
            log.info("Stopping plugin: {}", pluginId);
            pluginManager.stopPlugin(pluginId);
        }
        
        log.info("Unloading plugin: {}", pluginId);
        boolean result = pluginManager.unloadPlugin(pluginId);
        
        if (result) {
            pluginUsage.remove(pluginId);
            activeConnections.remove(pluginId);
        }
        
        return result;
    }
    
    /**
     * Load and start a plugin on demand.
     */
    public boolean loadPlugin(String pluginId) {
        PluginWrapper plugin = pluginManager.getPlugin(pluginId);
        
        if (plugin == null) {
            // Try to load from plugins directory
            log.info("Loading plugin: {}", pluginId);
            String loadedId = pluginManager.loadPlugin(
                pluginManager.getPluginsRoot().resolve(pluginId + ".jar"));
            if (loadedId == null) {
                log.error("Failed to load plugin: {}", pluginId);
                return false;
            }
            plugin = pluginManager.getPlugin(loadedId);
        }
        
        if (plugin.getPluginState() != PluginState.STARTED) {
            log.info("Starting plugin: {}", pluginId);
            pluginManager.startPlugin(pluginId);
        }
        
        recordUsage(pluginId);
        return true;
    }
    
    /**
     * Ensure a plugin is loaded before use.
     */
    public void ensureLoaded(String pluginId) {
        PluginWrapper plugin = pluginManager.getPlugin(pluginId);
        if (plugin == null || plugin.getPluginState() != PluginState.STARTED) {
            loadPlugin(pluginId);
        }
        recordUsage(pluginId);
    }
    
    /**
     * Start the background idle checker.
     */
    private void startIdleChecker() {
        scheduler.scheduleAtFixedRate(this::checkIdlePlugins, 
            CHECK_INTERVAL.toMillis(), 
            CHECK_INTERVAL.toMillis(), 
            TimeUnit.MILLISECONDS);
        log.info("Started plugin idle checker (timeout: {}, interval: {})", idleTimeout, CHECK_INTERVAL);
    }
    
    /**
     * Check and unload idle plugins.
     */
    private void checkIdlePlugins() {
        log.debug("Checking for idle plugins...");
        
        for (PluginWrapper plugin : pluginManager.getStartedPlugins()) {
            String pluginId = plugin.getPluginId();
            
            // Skip core plugins (JDBC drivers are always needed)
            if (isCorePl(pluginId)) {
                continue;
            }
            
            if (canUnload(pluginId)) {
                log.info("Unloading idle plugin: {} (idle for > {})", pluginId, idleTimeout);
                unloadPlugin(pluginId);
            }
        }
    }
    
    /**
     * Check if a plugin is a core plugin that should not be unloaded.
     * 
     * Currently, only the plugin-api itself is protected.
     * All database plugins (JDBC and NoSQL) can be unloaded when idle.
     */
    private boolean isCorePlugin(String pluginId) {
        // Only the plugin API is protected - it's required for plugin system itself
        return pluginId.equals("dbear-plugin-api");
    }
    
    /**
     * Get plugin usage statistics.
     */
    public Map<String, PluginStats> getPluginStats() {
        Map<String, PluginStats> stats = new ConcurrentHashMap<>();
        
        for (PluginWrapper plugin : pluginManager.getPlugins()) {
            String pluginId = plugin.getPluginId();
            PluginUsageInfo usage = pluginUsage.get(pluginId);
            
            PluginStats stat = new PluginStats();
            stat.pluginId = pluginId;
            stat.state = plugin.getPluginState().toString();
            stat.activeConnections = getActiveConnectionCount(pluginId);
            stat.lastUsed = usage != null ? usage.lastUsed : null;
            stat.usageCount = usage != null ? usage.usageCount : 0;
            stat.canUnload = canUnload(pluginId);
            
            stats.put(pluginId, stat);
        }
        
        return stats;
    }
    
    /**
     * Shutdown the lifecycle manager.
     */
    public void shutdown() {
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
    
    // Inner classes
    
    private static class PluginUsageInfo {
        Instant lastUsed;
        long usageCount;
        
        PluginUsageInfo(Instant lastUsed) {
            this.lastUsed = lastUsed;
            this.usageCount = 1;
        }
    }
    
    public static class PluginStats {
        public String pluginId;
        public String state;
        public int activeConnections;
        public Instant lastUsed;
        public long usageCount;
        public boolean canUnload;
    }
}
```

#### 2. Thrift 확장 - 플러그인 관리 API

```thrift
// ============================================================================
// Plugin Management (added to ControlService)
// ============================================================================

struct PluginStats {
    1: required string pluginId,
    2: required string state,
    3: required i32 activeConnections,
    4: optional i64 lastUsedTimestamp,
    5: required i64 usageCount,
    6: required bool canUnload
}

struct PluginConfig {
    1: required i64 idleTimeoutMinutes,  // default 10
    2: required i64 checkIntervalMinutes  // default 1
}

// Add to ControlService:
service ControlService {
    // ... existing methods ...
    
    // Plugin lifecycle management
    list<PluginStats> getPluginStats(),
    bool loadPlugin(1: string pluginId),
    bool unloadPlugin(1: string pluginId),
    void setPluginIdleTimeout(1: i64 minutes),
    PluginConfig getPluginConfig()
}
```

#### 3. 사용 예시

```java
// In NoSqlRequestHandler

public class NoSqlRequestHandler {
    private final PluginLifecycleManager lifecycleManager;
    private final Map<String, NoSqlConnection> connections = new ConcurrentHashMap<>();
    
    public NoSqlConnectionInfo connectNoSql(NoSqlConnectRequest request) throws NoSqlException {
        String pluginId = "dbear-plugin-" + request.getDriverId();
        
        // Ensure plugin is loaded
        lifecycleManager.ensureLoaded(pluginId);
        
        // Get the provider
        NoSqlDriverProvider provider = getProvider(request.getDriverId());
        
        // Connect
        NoSqlConnection conn = provider.connect(
            request.getUrl(), 
            request.getUser(), 
            request.getPassword(),
            request.getProperties()
        );
        
        // Track connection
        connections.put(request.getConnectionId(), conn);
        lifecycleManager.connectionOpened(pluginId);
        
        return buildConnectionInfo(request.getConnectionId(), conn);
    }
    
    public void disconnectNoSql(String connectionId) throws NoSqlException {
        NoSqlConnection conn = connections.remove(connectionId);
        if (conn != null) {
            String pluginId = "dbear-plugin-" + conn.getDriverId();
            conn.close();
            lifecycleManager.connectionClosed(pluginId);
        }
    }
    
    // All operations should record usage
    public DocumentResult findDocuments(FindDocumentsRequest request) throws NoSqlException {
        NoSqlConnection conn = getConnection(request.getConnectionId());
        String pluginId = "dbear-plugin-" + conn.getDriverId();
        
        lifecycleManager.recordUsage(pluginId);
        
        DocumentProvider provider = (DocumentProvider) getProvider(conn.getDriverId());
        return provider.find(conn, request.getDatabase(), request.getCollection(), ...);
    }
}
```

---

## 설정 옵션

### application.properties

```properties
# Plugin auto-unload settings
dbear.plugin.idle-timeout-minutes=10
dbear.plugin.check-interval-minutes=1

# NoSQL specific settings
dbear.nosql.mongodb.default-batch-size=100
dbear.nosql.redis.scan-count=100
dbear.nosql.neo4j.max-transaction-timeout-seconds=30
```

### Emacs 설정

```elisp
(defcustom dbear-plugin-idle-timeout 10
  "Minutes of inactivity before a NoSQL plugin is unloaded."
  :type 'integer
  :group 'dbear)

(defun dbear-set-plugin-idle-timeout (minutes)
  "Set the plugin idle timeout."
  (interactive "nIdle timeout (minutes): ")
  (dbear-core-request "set_plugin_idle_timeout" `((minutes . ,minutes))))

(defun dbear-get-plugin-stats ()
  "Display plugin statistics."
  (interactive)
  (dbear-core-request "get_plugin_stats" nil
    :callback (lambda (response)
                (dbear-display-plugin-stats (alist-get 'data response)))))
```

---

## 결론

Java Bridge 플러그인 방식의 장점:

1. **Rust 백엔드 경량화**: NoSQL 드라이버가 Rust에 포함되지 않음
2. **오류 격리**: Bridge 크래시가 Rust에 영향 없음
3. **공식 드라이버 사용**: MongoDB, Redis, Neo4j 공식 Java 드라이버
4. **동적 로딩**: 필요한 드라이버만 다운로드
5. **일관된 아키텍처**: JDBC 플러그인과 동일한 패턴
6. **유지보수 용이**: 플러그인별 독립적 업데이트
7. **메모리 효율**: 자동 언로드로 유휴 플러그인 메모리 해제
8. **완전한 RPC API**: Thrift로 정의된 타입 안전한 인터페이스

이 설계를 통해 기존 DBear 아키텍처를 유지하면서 NoSQL 지원을 추가할 수 있습니다.

---

## Java SDK Reference Table

### Vector Databases

| Database | Java SDK | Maven Coordinates | Main Client | Query Language | Status |
|----------|----------|-------------------|-------------|----------------|--------|
| **Milvus** | Official | `io.milvus:milvus-sdk-java:2.6.12` | `MilvusServiceClient` | Milvus API | ✅ Supported |
| **Pinecone** | Official | `io.pinecone:pinecone-client:6.0.0` | `PineconeClient` | Pinecone API | ✅ Supported |
| **Weaviate** | Official | `io.weaviate:client:5.5.0` | `WeaviateClient` | GraphQL | ✅ Supported |
| **Qdrant** | Official | `io.qdrant:client:1.15.0` | `QdrantClient` | Qdrant API | ✅ Supported |
| **Vespa** | Official | `com.yahoo.vespa:vespa-http-client:8.631.39` | `DocumentHttpClient` | YQL | ✅ Supported |
| **Chroma** | Community | `io.github.amikos-tech:chromadb-java-client:0.1.5` | `ChromaClient` | Chroma API | ⚠️ Unofficial |
| **LanceDB** | Official | `com.lancedb:lance-core:1.0.0-beta.2` | `LanceClient` | Lance API | ✅ Beta |
| **Deep Lake** | None | - | - | - | ❌ Python only |
| **Faiss** | JNI | `com.criteo.jfaiss:jfaiss-cpu:1.7.0-1` | JNI wrapper | - | ⚠️ JNI only |

### Document Stores

| Database | Java SDK | Maven Coordinates | Main Client | Query Language | Status |
|----------|----------|-------------------|-------------|----------------|--------|
| **Firebase Firestore** | Official | `com.google.cloud:google-cloud-firestore:3.35.1` | `Firestore` | Firestore Query | ✅ Supported |
| **MongoDB** | Official | `org.mongodb:mongodb-driver-sync:5.2.0` | `MongoClient` | MQL | ✅ Supported |
| **CouchDB** | Community | `org.lightcouch:lightcouch:0.2.0` | `CouchDbClient` | Mango Query | ⚠️ Unofficial |

### Wide-Column Stores

| Database | Java SDK | Maven Coordinates | Main Client | Query Language | Status |
|----------|----------|-------------------|-------------|----------------|--------|
| **Google Bigtable** | Official | `com.google.cloud:google-cloud-bigtable:2.70.0` | `BigtableDataClient` | Bigtable API | ✅ Supported |
| **Apache Cassandra** | Official | `com.datastax.oss:java-driver-core:4.17.0` | `CqlSession` | CQL | ✅ Supported |

### Graph Databases

| Database | Java SDK | Maven Coordinates | Main Client | Query Language | Status |
|----------|----------|-------------------|-------------|----------------|--------|
| **Neo4j** | Official | `org.neo4j.driver:neo4j-java-driver:6.0.2` | `Driver` | Cypher | ✅ Supported |
| **ArangoDB** | Official | `com.arangodb:arangodb-java-driver:7.25.0` | `ArangoDB` | AQL | ✅ Supported |
| **OrientDB** | Official | `com.orientechnologies:orientdb-client:3.2.48` | `OrientDB` | SQL-like | ✅ Supported |
| **JanusGraph** | Official | `org.janusgraph:janusgraph-core:1.2.0` | `JanusGraph` | Gremlin | ✅ Supported |
| **SurrealDB** | Official | `com.surrealdb:surrealdb:1.0.0-beta.1` | `Surreal` | SurrealQL | ✅ Beta |
| **Apache TinkerPop** | Official | `org.apache.tinkerpop:gremlin-driver:3.8.0` | `Client` | Gremlin | ✅ Supported |

### Key-Value Stores

| Database | Java SDK | Maven Coordinates | Main Client | Query Language | Status |
|----------|----------|-------------------|-------------|----------------|--------|
| **Redis** | Official | `redis.clients:jedis:5.1.0` | `Jedis` | Redis Commands | ✅ Supported |
| **Lettuce** | Official | `io.lettuce:lettuce-core:6.3.0` | `RedisClient` | Redis Commands | ✅ Supported |

### Summary Statistics

| Category | Total | Supported | Unofficial | Unsupported |
|----------|-------|-----------|------------|-------------|
| Vector DB | 9 | 5 | 2 | 2 |
| Document Store | 3 | 2 | 1 | 0 |
| Wide-Column | 2 | 2 | 0 | 0 |
| Graph DB | 6 | 6 | 0 | 0 |
| Key-Value | 2 | 2 | 0 | 0 |
| **Total** | **22** | **17** | **3** | **2** |

---

## VectorProvider Interface

Vector databases require a specialized interface for similarity search operations.

### 1. NoSqlCategory 확장

```java
public enum NoSqlCategory {
    DOCUMENT,      // MongoDB, CouchDB, Firestore
    KEY_VALUE,     // Redis, Memcached
    WIDE_COLUMN,   // Cassandra, Bigtable
    GRAPH,         // Neo4j, JanusGraph
    TIME_SERIES,   // InfluxDB
    SEARCH,        // Elasticsearch
    VECTOR         // Milvus, Pinecone, Qdrant, Weaviate (NEW)
}
```

### 2. VectorProvider 인터페이스

```java
package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;
import java.util.List;
import java.util.Map;

/**
 * Provider for vector databases (Milvus, Pinecone, Qdrant, Weaviate).
 * Supports similarity search operations on high-dimensional vectors.
 */
public interface VectorProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.VECTOR;
    }
    
    // === Collection/Index Management ===
    
    /** List all collections/indexes */
    List<VectorCollectionInfo> listCollections(NoSqlConnection conn) throws NoSqlException;
    
    /** Create a new collection with schema */
    void createCollection(NoSqlConnection conn, CreateCollectionRequest request) throws NoSqlException;
    
    /** Drop a collection */
    void dropCollection(NoSqlConnection conn, String collectionName) throws NoSqlException;
    
    /** Get collection statistics */
    VectorCollectionStats getCollectionStats(NoSqlConnection conn, String collectionName) throws NoSqlException;
    
    /** Describe collection schema */
    VectorSchema describeCollection(NoSqlConnection conn, String collectionName) throws NoSqlException;
    
    // === Vector Operations ===
    
    /** Insert vectors with metadata */
    InsertVectorResult insert(NoSqlConnection conn, String collectionName,
                              List<VectorRecord> records) throws NoSqlException;
    
    /** Upsert vectors (insert or update) */
    UpsertVectorResult upsert(NoSqlConnection conn, String collectionName,
                              List<VectorRecord> records) throws NoSqlException;
    
    /** Delete vectors by IDs */
    DeleteVectorResult deleteByIds(NoSqlConnection conn, String collectionName,
                                   List<String> ids) throws NoSqlException;
    
    /** Delete vectors by filter expression */
    DeleteVectorResult deleteByFilter(NoSqlConnection conn, String collectionName,
                                      String filterExpression) throws NoSqlException;
    
    // === Search Operations ===
    
    /** 
     * Similarity search - find nearest neighbors to a query vector.
     * This is the core operation for vector databases.
     */
    SearchResult search(NoSqlConnection conn, SearchRequest request) throws NoSqlException;
    
    /**
     * Hybrid search - combine vector similarity with metadata filtering.
     */
    SearchResult hybridSearch(NoSqlConnection conn, HybridSearchRequest request) throws NoSqlException;
    
    /**
     * Batch search - search for multiple query vectors at once.
     */
    List<SearchResult> batchSearch(NoSqlConnection conn, String collectionName,
                                   List<float[]> queryVectors, int topK) throws NoSqlException;
    
    // === Fetch Operations ===
    
    /** Fetch vectors by IDs */
    List<VectorRecord> fetchByIds(NoSqlConnection conn, String collectionName,
                                  List<String> ids) throws NoSqlException;
    
    /** Query vectors by filter expression */
    QueryResult query(NoSqlConnection conn, String collectionName,
                      String filterExpression, int limit) throws NoSqlException;
    
    // === Index Management ===
    
    /** Create an index on a collection */
    void createIndex(NoSqlConnection conn, String collectionName,
                     CreateIndexRequest request) throws NoSqlException;
    
    /** List indexes on a collection */
    List<VectorIndexInfo> listIndexes(NoSqlConnection conn, String collectionName) throws NoSqlException;
    
    /** Drop an index */
    void dropIndex(NoSqlConnection conn, String collectionName, String indexName) throws NoSqlException;
}
```

### 3. Vector Model Classes

```java
package org.dbear.plugin.api.nosql.model;

import java.util.List;
import java.util.Map;

/**
 * A single vector record with ID, vector data, and metadata.
 */
public class VectorRecord {
    private String id;
    private float[] vector;
    private Map<String, Object> metadata;
    private Double score;  // Populated in search results
    
    // Constructors, getters, setters...
}

/**
 * Collection information for vector databases.
 */
public class VectorCollectionInfo {
    private String name;
    private int dimension;
    private String metricType;  // COSINE, L2, IP (inner product)
    private long vectorCount;
    private String status;
    
    // Getters, setters...
}

/**
 * Vector collection schema definition.
 */
public class VectorSchema {
    private String collectionName;
    private int dimension;
    private String metricType;
    private List<FieldSchema> fields;
    
    // Getters, setters...
}

/**
 * Field schema for metadata fields.
 */
public class FieldSchema {
    private String name;
    private String dataType;  // INT64, VARCHAR, FLOAT, BOOL, JSON
    private boolean isPrimaryKey;
    private boolean isPartitionKey;
    private Integer maxLength;  // For VARCHAR
    
    // Getters, setters...
}

/**
 * Request for similarity search.
 */
public class SearchRequest {
    private String collectionName;
    private float[] queryVector;
    private int topK;
    private String metricType;  // Optional override
    private String filterExpression;  // Optional metadata filter
    private List<String> outputFields;  // Fields to return
    private Map<String, Object> searchParams;  // Index-specific params (nprobe, ef, etc.)
    
    // Builder pattern recommended
}

/**
 * Request for hybrid search (vector + metadata).
 */
public class HybridSearchRequest extends SearchRequest {
    private String textQuery;  // For databases supporting text search
    private float vectorWeight;  // Weight for vector similarity (0-1)
    private float textWeight;    // Weight for text relevance (0-1)
    
    // Getters, setters...
}

/**
 * Search result containing matched vectors.
 */
public class SearchResult {
    private List<VectorRecord> matches;
    private long searchTimeMs;
    private String queryId;
    
    // Getters, setters...
}

/**
 * Request for creating a collection.
 */
public class CreateCollectionRequest {
    private String collectionName;
    private int dimension;
    private String metricType;  // COSINE, L2, IP
    private List<FieldSchema> fields;
    private int shards;  // For distributed databases
    private int replicas;
    
    // Builder pattern recommended
}

/**
 * Request for creating an index.
 */
public class CreateIndexRequest {
    private String fieldName;
    private String indexType;  // IVF_FLAT, IVF_SQ8, HNSW, ANNOY, etc.
    private String metricType;
    private Map<String, Object> params;  // nlist, M, efConstruction, etc.
    
    // Builder pattern recommended
}

/**
 * Vector index information.
 */
public class VectorIndexInfo {
    private String indexName;
    private String fieldName;
    private String indexType;
    private String metricType;
    private Map<String, Object> params;
    private String status;  // BUILDING, READY, FAILED
    
    // Getters, setters...
}
```

### 4. Thrift Schema for Vector Operations

```thrift
// ============================================================================
// Vector Database Types
// ============================================================================

enum MetricType {
    COSINE = 1,
    L2 = 2,           // Euclidean distance
    IP = 3,           // Inner product
    HAMMING = 4,      // For binary vectors
    JACCARD = 5
}

enum VectorIndexType {
    FLAT = 1,         // Brute force
    IVF_FLAT = 2,     // Inverted file with flat quantization
    IVF_SQ8 = 3,      // Inverted file with scalar quantization
    IVF_PQ = 4,       // Inverted file with product quantization
    HNSW = 5,         // Hierarchical Navigable Small World
    ANNOY = 6,        // Approximate Nearest Neighbors Oh Yeah
    DISKANN = 7       // Disk-based ANN
}

struct VectorCollectionInfo {
    1: required string name,
    2: required i32 dimension,
    3: required MetricType metricType,
    4: required i64 vectorCount,
    5: required string status
}

struct VectorRecord {
    1: required string id,
    2: required list<double> vector,
    3: optional map<string, string> metadata,
    4: optional double score
}

struct SearchRequest {
    1: required string collectionName,
    2: required list<double> queryVector,
    3: required i32 topK,
    4: optional MetricType metricType,
    5: optional string filterExpression,
    6: optional list<string> outputFields,
    7: optional map<string, string> searchParams
}

struct SearchResult {
    1: required list<VectorRecord> matches,
    2: required i64 searchTimeMs,
    3: optional string queryId
}

struct CreateCollectionRequest {
    1: required string collectionName,
    2: required i32 dimension,
    3: required MetricType metricType,
    4: optional i32 shards,
    5: optional i32 replicas
}

struct CreateIndexRequest {
    1: required string collectionName,
    2: required string fieldName,
    3: required VectorIndexType indexType,
    4: required MetricType metricType,
    5: optional map<string, string> params
}

// Add to NoSqlService:
service NoSqlService {
    // ... existing methods ...
    
    // === Vector Database Operations ===
    list<VectorCollectionInfo> listVectorCollections(1: string connectionId) throws (1: DBearException error),
    void createVectorCollection(1: string connectionId, 2: CreateCollectionRequest request) throws (1: DBearException error),
    void dropVectorCollection(1: string connectionId, 2: string collectionName) throws (1: DBearException error),
    
    void insertVectors(1: string connectionId, 2: string collectionName, 3: list<VectorRecord> records) throws (1: DBearException error),
    void deleteVectorsByIds(1: string connectionId, 2: string collectionName, 3: list<string> ids) throws (1: DBearException error),
    
    SearchResult searchVectors(1: string connectionId, 2: SearchRequest request) throws (1: DBearException error),
    list<SearchResult> batchSearchVectors(1: string connectionId, 2: string collectionName, 3: list<list<double>> queryVectors, 4: i32 topK) throws (1: DBearException error),
    
    list<VectorRecord> fetchVectorsByIds(1: string connectionId, 2: string collectionName, 3: list<string> ids) throws (1: DBearException error),
    
    void createVectorIndex(1: string connectionId, 2: CreateIndexRequest request) throws (1: DBearException error),
    void dropVectorIndex(1: string connectionId, 2: string collectionName, 3: string indexName) throws (1: DBearException error)
}
```

---

## Implementation Roadmap (Updated)

### Phase 1: Core NoSQL Infrastructure (2 weeks)

**Week 1: Plugin API & Thrift**
- [ ] Add `NoSqlDriverProvider` interface to plugin-api
- [ ] Add `DocumentProvider`, `KeyValueProvider`, `GraphProvider` interfaces
- [ ] Add `VectorProvider` interface (NEW)
- [ ] Add model classes for all categories
- [ ] Extend `dbear.thrift` with NoSQL types and services

**Week 2: Java Bridge & Rust Core**
- [ ] Add `NoSqlRequestHandler` to Java bridge
- [ ] Extend plugin loading for NoSQL plugins
- [ ] Add NoSQL Thrift client to Rust core
- [ ] Add Emacs IPC message types for NoSQL

### Phase 2: MongoDB Plugin (2 weeks)

Priority: **#1** - Most popular document database

| Task | Effort |
|------|--------|
| `dbear-plugin-mongodb` implementation | 3 days |
| Emacs MQL editor mode | 2 days |
| JSON result viewer | 2 days |
| Schema inference & autocompletion | 3 days |

**Maven Dependencies:**
```xml
<dependency>
    <groupId>org.mongodb</groupId>
    <artifactId>mongodb-driver-sync</artifactId>
    <version>5.2.0</version>
</dependency>
```

### Phase 3: Redis Plugin (1 week)

Priority: **#2** - Most popular key-value store

| Task | Effort |
|------|--------|
| `dbear-plugin-redis` implementation | 2 days |
| Emacs Redis command editor | 1 day |
| Key browser with pattern matching | 2 days |

**Maven Dependencies:**
```xml
<dependency>
    <groupId>redis.clients</groupId>
    <artifactId>jedis</artifactId>
    <version>5.1.0</version>
</dependency>
```

### Phase 4: Neo4j Plugin (2 weeks)

Priority: **#3** - Most popular graph database

| Task | Effort |
|------|--------|
| `dbear-plugin-neo4j` implementation | 3 days |
| Emacs Cypher editor mode | 2 days |
| Graph result viewer | 3 days |
| Node/relationship browser | 2 days |

**Maven Dependencies:**
```xml
<dependency>
    <groupId>org.neo4j.driver</groupId>
    <artifactId>neo4j-java-driver</artifactId>
    <version>6.0.2</version>
</dependency>
```

### Phase 5: Vector Database - Milvus (2 weeks)

Priority: **#4** - Leading open-source vector database

| Task | Effort |
|------|--------|
| `dbear-plugin-milvus` implementation | 3 days |
| Vector search UI in Emacs | 2 days |
| Collection browser | 2 days |
| Index management UI | 3 days |

**Maven Dependencies:**
```xml
<dependency>
    <groupId>io.milvus</groupId>
    <artifactId>milvus-sdk-java</artifactId>
    <version>2.6.12</version>
</dependency>
```

### Phase 6: Cloud Databases (2 weeks)

Priority: **#5-6** - Google Cloud integration

| Plugin | Effort | Maven Coordinates |
|--------|--------|-------------------|
| `dbear-plugin-firestore` | 3 days | `com.google.cloud:google-cloud-firestore:3.35.1` |
| `dbear-plugin-bigtable` | 3 days | `com.google.cloud:google-cloud-bigtable:2.70.0` |
| Shared Google Cloud auth | 2 days | `com.google.auth:google-auth-library-oauth2-http` |

### Phase 7: Additional Vector Databases (2 weeks)

Priority: **#7-9** - Expand vector DB support

| Plugin | Effort | Maven Coordinates |
|--------|--------|-------------------|
| `dbear-plugin-qdrant` | 3 days | `io.qdrant:client:1.15.0` |
| `dbear-plugin-pinecone` | 3 days | `io.pinecone:pinecone-client:6.0.0` |
| `dbear-plugin-weaviate` | 3 days | `io.weaviate:client:5.5.0` |

### Phase 8: Additional Graph Databases (2 weeks)

Priority: **#10-12** - Expand graph DB support

| Plugin | Effort | Maven Coordinates |
|--------|--------|-------------------|
| `dbear-plugin-arangodb` | 3 days | `com.arangodb:arangodb-java-driver:7.25.0` |
| `dbear-plugin-janusgraph` | 3 days | `org.janusgraph:janusgraph-core:1.2.0` |
| `dbear-plugin-orientdb` | 3 days | `com.orientechnologies:orientdb-client:3.2.48` |

### Timeline Summary

| Phase | Duration | Databases |
|-------|----------|-----------|
| 1. Infrastructure | 2 weeks | - |
| 2. MongoDB | 2 weeks | MongoDB |
| 3. Redis | 1 week | Redis |
| 4. Neo4j | 2 weeks | Neo4j |
| 5. Milvus | 2 weeks | Milvus |
| 6. Cloud | 2 weeks | Firestore, Bigtable |
| 7. Vector DBs | 2 weeks | Qdrant, Pinecone, Weaviate |
| 8. Graph DBs | 2 weeks | ArangoDB, JanusGraph, OrientDB |
| **Total** | **15 weeks** | **12 databases** |

### Plugins NOT from DBeaver

These plugins are DBear-specific and should be excluded from DBeaver change detection scripts:

```
# Vector databases (not in DBeaver)
dbear-plugin-milvus
dbear-plugin-pinecone
dbear-plugin-weaviate
dbear-plugin-qdrant
dbear-plugin-chroma
dbear-plugin-lancedb

# Cloud databases (DBear-specific implementations)
dbear-plugin-firestore
dbear-plugin-bigtable

# NoSQL (DBear-specific implementations)
dbear-plugin-mongodb
dbear-plugin-redis
dbear-plugin-neo4j
dbear-plugin-arangodb
dbear-plugin-janusgraph
dbear-plugin-orientdb
dbear-plugin-surrealdb
```
