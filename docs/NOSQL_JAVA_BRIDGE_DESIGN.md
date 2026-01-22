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

## 결론

Java Bridge 플러그인 방식의 장점:

1. **Rust 백엔드 경량화**: NoSQL 드라이버가 Rust에 포함되지 않음
2. **오류 격리**: Bridge 크래시가 Rust에 영향 없음
3. **공식 드라이버 사용**: MongoDB, Redis, Neo4j 공식 Java 드라이버
4. **동적 로딩**: 필요한 드라이버만 다운로드
5. **일관된 아키텍처**: JDBC 플러그인과 동일한 패턴
6. **유지보수 용이**: 플러그인별 독립적 업데이트

이 설계를 통해 기존 DBear 아키텍처를 유지하면서 NoSQL 지원을 추가할 수 있습니다.
