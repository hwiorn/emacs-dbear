# NoSQL Interface Design

## Overview

NoSQL 데이터베이스는 카테고리별로 완전히 다른 데이터 모델과 인터페이스를 가지고 있습니다.
단일 추상화가 불가능하므로, 카테고리별로 별도의 인터페이스를 설계해야 합니다.

## NoSQL 카테고리 분류

| 카테고리 | 데이터 모델 | 쿼리 언어 | 대표 DB |
|----------|------------|----------|---------|
| **Document** | JSON/BSON 문서 | MQL, N1QL | MongoDB, CouchDB |
| **Key-Value** | Key → Value | Commands | Redis, Memcached |
| **Wide-Column** | Row → Column Family | CQL | Cassandra, HBase |
| **Graph** | Node + Edge | Cypher, Gremlin | Neo4j, JanusGraph |
| **Time Series** | Timestamp → Metrics | Flux, InfluxQL | InfluxDB, TimescaleDB |
| **Search** | Document + Index | Query DSL | Elasticsearch |

---

## 1. Document Database Interface

### 대상: MongoDB, CouchDB, Cosmos DB

### Java Driver: MongoDB Java Driver

```xml
<dependency>
    <groupId>org.mongodb</groupId>
    <artifactId>mongodb-driver-sync</artifactId>
    <version>5.2.0</version>
</dependency>
```

### 핵심 인터페이스

```java
// 연결
MongoClient client = MongoClients.create("mongodb://localhost:27017");
MongoDatabase database = client.getDatabase("mydb");
MongoCollection<Document> collection = database.getCollection("users");

// CRUD Operations
collection.insertOne(document);
collection.insertMany(documents);
collection.find(filter);
collection.updateOne(filter, update);
collection.deleteOne(filter);

// Aggregation
collection.aggregate(pipeline);
```

### DBear 인터페이스 설계

```rust
// Rust trait for Document databases
pub trait DocumentDriver: Send + Sync {
    // Connection
    async fn connect(&self, uri: &str) -> Result<DocumentConnection>;
    
    // Database operations
    async fn list_databases(&self, conn: &DocumentConnection) -> Result<Vec<String>>;
    async fn list_collections(&self, conn: &DocumentConnection, db: &str) -> Result<Vec<CollectionInfo>>;
    
    // Document CRUD
    async fn find(&self, conn: &DocumentConnection, db: &str, collection: &str, 
                  filter: Document, options: FindOptions) -> Result<Vec<Document>>;
    async fn insert_one(&self, conn: &DocumentConnection, db: &str, collection: &str, 
                        doc: Document) -> Result<InsertResult>;
    async fn update_one(&self, conn: &DocumentConnection, db: &str, collection: &str,
                        filter: Document, update: Document) -> Result<UpdateResult>;
    async fn delete_one(&self, conn: &DocumentConnection, db: &str, collection: &str,
                        filter: Document) -> Result<DeleteResult>;
    
    // Aggregation
    async fn aggregate(&self, conn: &DocumentConnection, db: &str, collection: &str,
                       pipeline: Vec<Document>) -> Result<Vec<Document>>;
    
    // Schema inference (for autocompletion)
    async fn infer_schema(&self, conn: &DocumentConnection, db: &str, collection: &str,
                          sample_size: usize) -> Result<SchemaInfo>;
}

pub struct CollectionInfo {
    pub name: String,
    pub doc_count: Option<u64>,
    pub size_bytes: Option<u64>,
}

pub struct SchemaInfo {
    pub fields: Vec<FieldInfo>,
}

pub struct FieldInfo {
    pub name: String,
    pub field_type: FieldType,
    pub nullable: bool,
    pub nested: Option<Vec<FieldInfo>>,
}
```

### Emacs UI 요구사항

- **Browser**: Database → Collection 트리
- **Query Editor**: JSON 기반 MQL 에디터
- **Result Viewer**: JSON 트리 뷰 + 테이블 뷰 전환

---

## 2. Key-Value Database Interface

### 대상: Redis, Memcached, DynamoDB

### Java Driver: Lettuce (Redis)

```xml
<dependency>
    <groupId>io.lettuce</groupId>
    <artifactId>lettuce-core</artifactId>
    <version>6.3.2.RELEASE</version>
</dependency>
```

### 핵심 인터페이스

```java
// 연결
RedisClient client = RedisClient.create("redis://localhost:6379");
StatefulRedisConnection<String, String> connection = client.connect();
RedisCommands<String, String> commands = connection.sync();

// String commands
commands.set("key", "value");
commands.get("key");

// Hash commands
commands.hset("hash", "field", "value");
commands.hgetall("hash");

// List commands
commands.lpush("list", "value");
commands.lrange("list", 0, -1);

// Set commands
commands.sadd("set", "member");
commands.smembers("set");

// Sorted Set commands
commands.zadd("zset", 1.0, "member");
commands.zrange("zset", 0, -1);
```

### DBear 인터페이스 설계

```rust
// Rust trait for Key-Value databases
pub trait KeyValueDriver: Send + Sync {
    // Connection
    async fn connect(&self, uri: &str) -> Result<KvConnection>;
    
    // Key operations
    async fn keys(&self, conn: &KvConnection, pattern: &str) -> Result<Vec<String>>;
    async fn scan(&self, conn: &KvConnection, cursor: u64, pattern: &str, count: usize) 
        -> Result<ScanResult>;
    async fn key_type(&self, conn: &KvConnection, key: &str) -> Result<KeyType>;
    async fn ttl(&self, conn: &KvConnection, key: &str) -> Result<Option<i64>>;
    async fn delete(&self, conn: &KvConnection, keys: &[&str]) -> Result<u64>;
    
    // String operations
    async fn get(&self, conn: &KvConnection, key: &str) -> Result<Option<String>>;
    async fn set(&self, conn: &KvConnection, key: &str, value: &str, ttl: Option<u64>) -> Result<()>;
    
    // Hash operations
    async fn hgetall(&self, conn: &KvConnection, key: &str) -> Result<HashMap<String, String>>;
    async fn hset(&self, conn: &KvConnection, key: &str, field: &str, value: &str) -> Result<()>;
    
    // List operations
    async fn lrange(&self, conn: &KvConnection, key: &str, start: i64, stop: i64) -> Result<Vec<String>>;
    
    // Set operations
    async fn smembers(&self, conn: &KvConnection, key: &str) -> Result<HashSet<String>>;
    
    // Sorted Set operations
    async fn zrange(&self, conn: &KvConnection, key: &str, start: i64, stop: i64) -> Result<Vec<(String, f64)>>;
    
    // Raw command execution
    async fn execute(&self, conn: &KvConnection, command: &str, args: &[&str]) -> Result<RedisValue>;
    
    // Server info
    async fn info(&self, conn: &KvConnection) -> Result<ServerInfo>;
    async fn dbsize(&self, conn: &KvConnection) -> Result<u64>;
}

pub enum KeyType {
    String,
    List,
    Set,
    ZSet,
    Hash,
    Stream,
    Unknown,
}

pub struct ScanResult {
    pub cursor: u64,
    pub keys: Vec<String>,
}

pub enum RedisValue {
    Nil,
    String(String),
    Integer(i64),
    Array(Vec<RedisValue>),
    Error(String),
}
```

### Emacs UI 요구사항

- **Browser**: Key 목록 (패턴 필터링, 타입별 아이콘)
- **Query Editor**: Redis 명령어 에디터 (자동완성)
- **Result Viewer**: 타입별 뷰어 (String, Hash, List, Set, ZSet)

---

## 3. Wide-Column Database Interface

### 대상: Cassandra, HBase, ScyllaDB

### Java Driver: DataStax Java Driver

```xml
<dependency>
    <groupId>com.datastax.oss</groupId>
    <artifactId>java-driver-core</artifactId>
    <version>4.17.0</version>
</dependency>
```

### 핵심 인터페이스

```java
// 연결
CqlSession session = CqlSession.builder()
    .addContactPoint(new InetSocketAddress("localhost", 9042))
    .withLocalDatacenter("datacenter1")
    .build();

// CQL 실행
ResultSet rs = session.execute("SELECT * FROM keyspace.table WHERE id = ?", id);
for (Row row : rs) {
    String value = row.getString("column");
}

// Prepared statements
PreparedStatement prepared = session.prepare("INSERT INTO keyspace.table (id, value) VALUES (?, ?)");
session.execute(prepared.bind(id, value));
```

### DBear 인터페이스 설계

```rust
// Rust trait for Wide-Column databases
pub trait WideColumnDriver: Send + Sync {
    // Connection
    async fn connect(&self, hosts: &[&str], datacenter: &str) -> Result<WcConnection>;
    
    // Keyspace operations
    async fn list_keyspaces(&self, conn: &WcConnection) -> Result<Vec<KeyspaceInfo>>;
    async fn list_tables(&self, conn: &WcConnection, keyspace: &str) -> Result<Vec<TableInfo>>;
    async fn describe_table(&self, conn: &WcConnection, keyspace: &str, table: &str) -> Result<TableSchema>;
    
    // CQL execution (similar to SQL)
    async fn execute(&self, conn: &WcConnection, cql: &str, params: &[CqlValue]) -> Result<CqlResult>;
    async fn prepare(&self, conn: &WcConnection, cql: &str) -> Result<PreparedStatement>;
    async fn execute_prepared(&self, conn: &WcConnection, stmt: &PreparedStatement, params: &[CqlValue]) -> Result<CqlResult>;
    
    // Metadata
    async fn cluster_info(&self, conn: &WcConnection) -> Result<ClusterInfo>;
}

pub struct KeyspaceInfo {
    pub name: String,
    pub replication_strategy: String,
    pub replication_factor: u32,
}

pub struct TableSchema {
    pub keyspace: String,
    pub name: String,
    pub columns: Vec<ColumnDef>,
    pub partition_key: Vec<String>,
    pub clustering_key: Vec<String>,
}
```

### Emacs UI 요구사항

- **Browser**: Keyspace → Table 트리
- **Query Editor**: CQL 에디터 (SQL과 유사, 기존 LSP 활용 가능)
- **Result Viewer**: 테이블 뷰 (기존 vtable 재사용)

**Note**: CQL은 SQL과 유사하므로 기존 JDBC 인프라 활용 가능 (DataStax JDBC Driver 존재)

---

## 4. Graph Database Interface

### 대상: Neo4j, Amazon Neptune, JanusGraph

### Java Driver: Neo4j Java Driver

```xml
<dependency>
    <groupId>org.neo4j.driver</groupId>
    <artifactId>neo4j-java-driver</artifactId>
    <version>6.0.2</version>
</dependency>
```

### 핵심 인터페이스

```java
// 연결
Driver driver = GraphDatabase.driver("neo4j://localhost:7687", AuthTokens.basic("neo4j", "password"));

// Session & Transaction
try (Session session = driver.session()) {
    // Read
    Result result = session.run("MATCH (n:Person) RETURN n.name AS name");
    while (result.hasNext()) {
        Record record = result.next();
        String name = record.get("name").asString();
    }
    
    // Write
    session.writeTransaction(tx -> {
        tx.run("CREATE (n:Person {name: $name})", parameters("name", "Alice"));
        return null;
    });
}
```

### DBear 인터페이스 설계

```rust
// Rust trait for Graph databases
pub trait GraphDriver: Send + Sync {
    // Connection
    async fn connect(&self, uri: &str, user: &str, password: &str) -> Result<GraphConnection>;
    
    // Schema discovery
    async fn list_labels(&self, conn: &GraphConnection) -> Result<Vec<String>>;
    async fn list_relationship_types(&self, conn: &GraphConnection) -> Result<Vec<String>>;
    async fn list_property_keys(&self, conn: &GraphConnection) -> Result<Vec<String>>;
    async fn get_constraints(&self, conn: &GraphConnection) -> Result<Vec<Constraint>>;
    async fn get_indexes(&self, conn: &GraphConnection) -> Result<Vec<Index>>;
    
    // Cypher execution
    async fn execute(&self, conn: &GraphConnection, cypher: &str, params: HashMap<String, Value>) 
        -> Result<GraphResult>;
    
    // Transaction support
    async fn begin_transaction(&self, conn: &GraphConnection) -> Result<Transaction>;
    async fn commit(&self, tx: Transaction) -> Result<()>;
    async fn rollback(&self, tx: Transaction) -> Result<()>;
    
    // Statistics
    async fn node_count(&self, conn: &GraphConnection, label: Option<&str>) -> Result<u64>;
    async fn relationship_count(&self, conn: &GraphConnection, rel_type: Option<&str>) -> Result<u64>;
}

pub struct GraphResult {
    pub columns: Vec<String>,
    pub records: Vec<Record>,
    pub summary: QuerySummary,
}

pub struct Record {
    pub values: Vec<Value>,
}

pub enum Value {
    Null,
    Boolean(bool),
    Integer(i64),
    Float(f64),
    String(String),
    List(Vec<Value>),
    Map(HashMap<String, Value>),
    Node(Node),
    Relationship(Relationship),
    Path(Path),
}

pub struct Node {
    pub id: i64,
    pub labels: Vec<String>,
    pub properties: HashMap<String, Value>,
}

pub struct Relationship {
    pub id: i64,
    pub rel_type: String,
    pub start_node_id: i64,
    pub end_node_id: i64,
    pub properties: HashMap<String, Value>,
}
```

### Emacs UI 요구사항

- **Browser**: Labels, Relationship Types, Property Keys 트리
- **Query Editor**: Cypher 에디터 (새로운 LSP 필요)
- **Result Viewer**: 테이블 뷰 + Node/Relationship 상세 뷰

---

## 5. Time Series Database Interface

### 대상: InfluxDB, TimescaleDB, QuestDB

### Java Driver: InfluxDB Java Client

```xml
<dependency>
    <groupId>com.influxdb</groupId>
    <artifactId>influxdb-client-java</artifactId>
    <version>6.12.0</version>
</dependency>
```

### 핵심 인터페이스

```java
// 연결
InfluxDBClient client = InfluxDBClientFactory.create("http://localhost:8086", token);

// Write
WriteApiBlocking writeApi = client.getWriteApiBlocking();
Point point = Point.measurement("temperature")
    .addTag("location", "west")
    .addField("value", 55.0)
    .time(Instant.now(), WritePrecision.NS);
writeApi.writePoint(bucket, org, point);

// Query (Flux)
QueryApi queryApi = client.getQueryApi();
List<FluxTable> tables = queryApi.query("from(bucket:\"my-bucket\") |> range(start: -1h)");
```

### DBear 인터페이스 설계

```rust
// Rust trait for Time Series databases
pub trait TimeSeriesDriver: Send + Sync {
    // Connection
    async fn connect(&self, url: &str, token: &str, org: &str) -> Result<TsConnection>;
    
    // Bucket/Database operations
    async fn list_buckets(&self, conn: &TsConnection) -> Result<Vec<BucketInfo>>;
    async fn list_measurements(&self, conn: &TsConnection, bucket: &str) -> Result<Vec<String>>;
    async fn list_tag_keys(&self, conn: &TsConnection, bucket: &str, measurement: &str) -> Result<Vec<String>>;
    async fn list_field_keys(&self, conn: &TsConnection, bucket: &str, measurement: &str) -> Result<Vec<FieldKey>>;
    
    // Query (Flux or InfluxQL)
    async fn query(&self, conn: &TsConnection, query: &str) -> Result<TimeSeriesResult>;
    
    // Write
    async fn write_points(&self, conn: &TsConnection, bucket: &str, points: Vec<Point>) -> Result<()>;
    
    // Retention policies
    async fn list_retention_policies(&self, conn: &TsConnection, bucket: &str) -> Result<Vec<RetentionPolicy>>;
}

pub struct Point {
    pub measurement: String,
    pub tags: HashMap<String, String>,
    pub fields: HashMap<String, FieldValue>,
    pub timestamp: Option<i64>,
}

pub enum FieldValue {
    Float(f64),
    Integer(i64),
    String(String),
    Boolean(bool),
}

pub struct TimeSeriesResult {
    pub tables: Vec<FluxTable>,
}

pub struct FluxTable {
    pub columns: Vec<FluxColumn>,
    pub records: Vec<FluxRecord>,
}
```

### Emacs UI 요구사항

- **Browser**: Bucket → Measurement → Tags/Fields 트리
- **Query Editor**: Flux 에디터 (새로운 LSP 필요)
- **Result Viewer**: 테이블 뷰 + 시계열 차트 (선택적)

---

## 6. Search Engine Interface

### 대상: Elasticsearch, OpenSearch

### Java Driver: Elasticsearch Java Client

```xml
<dependency>
    <groupId>co.elastic.clients</groupId>
    <artifactId>elasticsearch-java</artifactId>
    <version>8.11.0</version>
</dependency>
```

**Note**: Elasticsearch는 SQL 인터페이스도 제공하므로 JDBC로도 접근 가능 (이미 DBear에서 지원)

### 핵심 인터페이스

```java
// 연결
RestClient restClient = RestClient.builder(new HttpHost("localhost", 9200)).build();
ElasticsearchTransport transport = new RestClientTransport(restClient, new JacksonJsonpMapper());
ElasticsearchClient client = new ElasticsearchClient(transport);

// Index operations
client.indices().create(c -> c.index("my-index"));

// Document CRUD
client.index(i -> i.index("my-index").id("1").document(myDocument));
GetResponse<MyDocument> response = client.get(g -> g.index("my-index").id("1"), MyDocument.class);

// Search
SearchResponse<MyDocument> search = client.search(s -> s
    .index("my-index")
    .query(q -> q.match(m -> m.field("title").query("search term"))),
    MyDocument.class);
```

### DBear 인터페이스 설계

```rust
// Rust trait for Search engines
pub trait SearchDriver: Send + Sync {
    // Connection
    async fn connect(&self, hosts: &[&str]) -> Result<SearchConnection>;
    
    // Index operations
    async fn list_indices(&self, conn: &SearchConnection) -> Result<Vec<IndexInfo>>;
    async fn get_mapping(&self, conn: &SearchConnection, index: &str) -> Result<Mapping>;
    async fn create_index(&self, conn: &SearchConnection, index: &str, mapping: Mapping) -> Result<()>;
    async fn delete_index(&self, conn: &SearchConnection, index: &str) -> Result<()>;
    
    // Document operations
    async fn get_document(&self, conn: &SearchConnection, index: &str, id: &str) -> Result<Document>;
    async fn index_document(&self, conn: &SearchConnection, index: &str, id: Option<&str>, doc: Document) -> Result<String>;
    async fn delete_document(&self, conn: &SearchConnection, index: &str, id: &str) -> Result<()>;
    
    // Search
    async fn search(&self, conn: &SearchConnection, index: &str, query: SearchQuery) -> Result<SearchResult>;
    
    // Aggregations
    async fn aggregate(&self, conn: &SearchConnection, index: &str, aggs: Aggregations) -> Result<AggregationResult>;
    
    // Cluster info
    async fn cluster_health(&self, conn: &SearchConnection) -> Result<ClusterHealth>;
}

pub struct SearchQuery {
    pub query: QueryDsl,
    pub from: Option<usize>,
    pub size: Option<usize>,
    pub sort: Option<Vec<SortField>>,
}

pub struct SearchResult {
    pub total: u64,
    pub hits: Vec<SearchHit>,
    pub took_ms: u64,
}
```

### Emacs UI 요구사항

- **Browser**: Index → Mapping 트리
- **Query Editor**: JSON Query DSL 에디터 또는 SQL 에디터 (기존 지원)
- **Result Viewer**: 테이블 뷰 + JSON 상세 뷰

---

## 구현 전략

### Phase 1: 공통 인프라

1. **NoSQL 카테고리 enum 정의**
```rust
pub enum NoSqlCategory {
    Document,
    KeyValue,
    WideColumn,
    Graph,
    TimeSeries,
    Search,
}
```

2. **공통 Result 타입**
```rust
pub enum NoSqlResult {
    Documents(Vec<serde_json::Value>),
    KeyValues(Vec<(String, serde_json::Value)>),
    Table { columns: Vec<String>, rows: Vec<Vec<serde_json::Value>> },
    Graph { nodes: Vec<Node>, relationships: Vec<Relationship> },
}
```

3. **Emacs 통합**
```elisp
;; 카테고리별 major-mode
(define-derived-mode dbear-mql-mode js-mode "DBear-MQL")
(define-derived-mode dbear-redis-mode prog-mode "DBear-Redis")
(define-derived-mode dbear-cypher-mode prog-mode "DBear-Cypher")
(define-derived-mode dbear-flux-mode prog-mode "DBear-Flux")
```

### Phase 2: 우선순위별 구현

| 순위 | 카테고리 | DB | 이유 |
|------|---------|-----|------|
| 1 | Document | MongoDB | 가장 인기 있는 NoSQL, 좋은 Rust 드라이버 |
| 2 | Key-Value | Redis | 널리 사용됨, 간단한 인터페이스 |
| 3 | Graph | Neo4j | 고유한 사용 사례, Cypher 지원 |
| 4 | Wide-Column | Cassandra | CQL은 SQL과 유사 (JDBC 활용 가능) |
| 5 | Time Series | InfluxDB | 특수 사용 사례 |
| 6 | Search | Elasticsearch | 이미 JDBC SQL 지원 |

### Phase 3: Java Bridge vs Rust Native

| 접근 방식 | 장점 | 단점 |
|-----------|------|------|
| **Java Bridge** | 공식 드라이버 사용, 안정성 | JVM 오버헤드, 복잡한 IPC |
| **Rust Native** | 성능, 단순한 아키텍처 | 드라이버 성숙도 다양 |

**권장**: MongoDB, Redis, Neo4j는 Rust 네이티브 드라이버 사용 (성숙한 크레이트 존재)
Cassandra는 JDBC 활용 검토 (DataStax JDBC Driver)

---

## 다음 단계

1. [ ] MongoDB Rust 드라이버 PoC 구현
2. [ ] `DocumentDriver` 트레이트 구현
3. [ ] Emacs MQL 에디터 모드 구현
4. [ ] JSON 결과 뷰어 구현
5. [ ] Redis 지원 추가
6. [ ] Neo4j 지원 추가
