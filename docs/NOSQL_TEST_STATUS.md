# NoSQL Plugin Test Status

This document tracks the build and E2E test status for all NoSQL plugins.

## Test Infrastructure

### Docker Compose Files

| File | Purpose |
|------|---------|
| `docker-compose.test.yml` | Existing JDBC database tests |
| `docker-compose.nosql.yml` | NoSQL database tests (NEW) |
| `docker-compose.vector.yml` | Vector database tests (NEW) |

### Test Requirements

Each plugin must pass:
1. **Build Test**: Plugin compiles successfully with `mvn package`
2. **Unit Test**: Basic functionality tests without external dependencies
3. **E2E Test**: Full integration test with real database container

---

## Plugin Status Summary

> **Note**: Of the databases researched below, 16 were implemented as PF4J plugins via the Java Bridge.
> All 16 implemented plugins compile successfully. E2E testing has not yet been performed.

| Category | Researched | Implemented | Build OK | E2E Tested |
|----------|-----------|-------------|----------|------------|
| Document Store | 3 | 2 (MongoDB, DataStax) | 2 | 0 |
| Key-Value | 14 | 8 (Redis, Valkey, KeyDB, DragonflyDB, Garnet, Kvrocks, Hazelcast, Ignite) | 8 | 0 |
| Graph DB | 6 | 1 (Neo4j) | 1 | 0 |
| Vector DB | 9 | 2 (Milvus, Qdrant) | 2 | 0 |
| Wide-Column | 2 | 2 (Cassandra, ScyllaDB) | 2 | 0 |
| Distributed SQL | 0 | 1 (Turso) | 1 | 0 |
| **Total** | **34** | **16** | **16** | **0** |

---

## Document Stores

### MongoDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-mongodb` |
| **Maven Coordinates** | `org.mongodb:mongodb-driver-sync:5.3.1` |
| **Docker Image** | `mongo:8` |
| **Container Port** | 27017 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Official Docker image available |

**Docker Compose Config:**
```yaml
mongodb:
  image: mongo:8
  container_name: dbear-test-mongodb
  environment:
    MONGO_INITDB_ROOT_USERNAME: dbear
    MONGO_INITDB_ROOT_PASSWORD: dbear_test
    MONGO_INITDB_DATABASE: dbear_test
  ports:
    - "27017:27017"
  healthcheck:
    test: ["CMD", "mongosh", "--eval", "db.adminCommand('ping')"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### Firebase Firestore

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-firestore` |
| **Maven Coordinates** | `com.google.firebase:firebase-admin:9.4.3` |
| **Docker Image** | Firebase Emulator (via gcloud CLI or Firebase CLI) |
| **Container Port** | 8080 (default) |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Use Firebase/gcloud Emulator for local testing. Requires Java 21+. |

**Test Method:** Firebase Emulator (Docker or local installation)

```bash
# Option 1: gcloud CLI
gcloud emulators firestore start --host-port=localhost:8080

# Option 2: Firebase CLI
firebase emulators:start --only firestore

# Java connection (set environment variable)
export FIRESTORE_EMULATOR_HOST=localhost:8080
```

```java
// Java Admin SDK connects to emulator via environment variable
FirebaseOptions options = FirebaseOptions.builder()
    .setCredentials(GoogleCredentials.getApplicationDefault())
    .setProjectId("test-project")
    .build();
FirebaseApp.initializeApp(options);
Firestore db = FirestoreClient.getFirestore();
```

### CouchDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-couchdb` |
| **Maven Coordinates** | `org.lightcouch:lightcouch:0.2.0` (Community) |
| **Docker Image** | `couchdb:3` |
| **Container Port** | 5984 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Unofficial Java client, lower priority |

---

## Key-Value Stores

### Redis

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-redis` |
| **Maven Coordinates** | `redis.clients:jedis:5.2.0` |
| **Docker Image** | `redis:8-alpine` |
| **Container Port** | 6379 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Official Docker image available |

**Docker Compose Config:**
```yaml
redis:
  image: redis:8-alpine
  container_name: dbear-test-redis
  command: redis-server --requirepass dbear_test
  ports:
    - "6379:6379"
  healthcheck:
    test: ["CMD", "redis-cli", "-a", "dbear_test", "ping"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### Memcached

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-memcached` |
| **Maven Coordinates** | `net.spy:spymemcached:2.12.3` |
| **Docker Image** | `memcached:1.6-alpine` |
| **Container Port** | 11211 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Lower priority, simple key-value only |

### Valkey

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-valkey` |
| **Maven Coordinates** | `io.valkey:valkey-java:5.3.0` |
| **Docker Image** | `valkey/valkey:8` |
| **Container Port** | 6379 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Redis fork by Linux Foundation, official Java client |

### KeyDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-keydb` |
| **Maven Coordinates** | `redis.clients:jedis:5.2.0` (Redis compatible) |
| **Docker Image** | `eqalpha/keydb` |
| **Container Port** | 6379 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Multi-threaded Redis fork, uses Jedis client |

### DragonflyDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-dragonfly` |
| **Maven Coordinates** | `redis.clients:jedis:5.2.0` (Redis compatible) |
| **Docker Image** | `docker.dragonflydb.io/dragonflydb/dragonfly` |
| **Container Port** | 6379 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | High-performance Redis alternative, uses Jedis client |

### Microsoft Garnet

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-garnet` |
| **Maven Coordinates** | `redis.clients:jedis:5.2.0` (Redis compatible) |
| **Docker Image** | `ghcr.io/microsoft/garnet` |
| **Container Port** | 6379 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Microsoft Research cache-store, Redis RESP compatible |

### Apache Kvrocks

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-kvrocks` |
| **Maven Coordinates** | `redis.clients:jedis:5.2.0` (Redis compatible) |
| **Docker Image** | `apache/kvrocks` |
| **Container Port** | 6666 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Redis compatible with RocksDB storage, Apache project |

### PikiwiDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-pikiwidb` |
| **Maven Coordinates** | `redis.clients:jedis:5.1.0` (Redis compatible) |
| **Docker Image** | `pikadb/pika` |
| **Container Port** | 9221 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Redis compatible with RocksDB, by Qihoo 360 |

### Hazelcast

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-hazelcast` |
| **Maven Coordinates** | `com.hazelcast:hazelcast:5.5.0` |
| **Docker Image** | N/A (Embedded) |
| **Container Port** | N/A |
| **Build Status** | :white_check_mark: Build OK |
| **Unit Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Supports embedded mode for unit testing |

**Test Method:** Unit test with embedded Hazelcast (no Docker needed)

```java
// Embedded Hazelcast instance
Config config = new Config();
HazelcastInstance hazelcast = Hazelcast.newHazelcastInstance(config);
IMap<String, String> map = hazelcast.getMap("testMap");
map.put("key", "value");
hazelcast.shutdown();
```

### Apache Ignite

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-ignite` |
| **Maven Coordinates** | `org.apache.ignite:ignite-core:2.16.0` |
| **Docker Image** | N/A (Embedded) |
| **Container Port** | N/A |
| **Build Status** | :white_check_mark: Build OK |
| **Unit Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Supports embedded mode for unit testing |

**Test Method:** Unit test with embedded Ignite (no Docker needed)

```java
// Embedded Ignite instance
Ignite ignite = Ignition.start();
IgniteCache<String, String> cache = ignite.getOrCreateCache("testCache");
cache.put("key", "value");
ignite.close();
```

### Skytable

| Item | Status |
|------|--------|
| **Plugin ID** | N/A |
| **Maven Coordinates** | :x: Not Available |
| **Docker Image** | `skytable/skytable` |
| **Container Port** | 2003 |
| **Build Status** | :no_entry: SKIPPED |
| **E2E Test Status** | :no_entry: SKIPPED |
| **Test Date** | - |
| **Notes** | No official Java SDK (Rust, Python, Node only) |

**Skip Reason:** No Java SDK available. Community drivers exist for C#, Go, PHP but not Java.

### AWS ElastiCache

| Item | Status |
|------|--------|
| **Plugin ID** | N/A |
| **Maven Coordinates** | `com.amazonaws:elasticache-java-cluster-client:1.2.3` |
| **Docker Image** | :x: Not Available |
| **Container Port** | N/A |
| **Build Status** | :no_entry: SKIPPED |
| **E2E Test Status** | :no_entry: SKIPPED |
| **Test Date** | - |
| **Notes** | Cloud-only AWS managed service |

**Skip Reason:** AWS managed service, no local emulator available.

### AWS MemoryDB

| Item | Status |
|------|--------|
| **Plugin ID** | N/A |
| **Maven Coordinates** | `redis.clients:jedis:5.1.0` (Redis compatible) |
| **Docker Image** | :x: Not Available |
| **Container Port** | N/A |
| **Build Status** | :no_entry: SKIPPED |
| **E2E Test Status** | :no_entry: SKIPPED |
| **Test Date** | - |
| **Notes** | Cloud-only AWS managed service |

**Skip Reason:** AWS managed service, no local emulator available.

### Upstash

| Item | Status |
|------|--------|
| **Plugin ID** | N/A |
| **Maven Coordinates** | `redis.clients:jedis:5.1.0` (Redis compatible) |
| **Docker Image** | :x: Not Available |
| **Container Port** | N/A |
| **Build Status** | :no_entry: SKIPPED |
| **E2E Test Status** | :no_entry: SKIPPED |
| **Test Date** | - |
| **Notes** | Cloud-only serverless Redis |

**Skip Reason:** Cloud-only serverless service, no local emulator available.

---

## Graph Databases

### Neo4j

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-neo4j` |
| **Maven Coordinates** | `org.neo4j.driver:neo4j-java-driver:5.27.0` |
| **Docker Image** | `neo4j:5-community` |
| **Container Port** | 7474 (HTTP), 7687 (Bolt) |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Official Docker image available |

**Docker Compose Config:**
```yaml
neo4j:
  image: neo4j:5-community
  container_name: dbear-test-neo4j
  environment:
    NEO4J_AUTH: neo4j/dbear_test123
  ports:
    - "7474:7474"
    - "7687:7687"
  healthcheck:
    test: ["CMD", "wget", "-q", "--spider", "http://localhost:7474"]
    interval: 10s
    timeout: 5s
    retries: 10
```

### ArangoDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-arangodb` |
| **Maven Coordinates** | `com.arangodb:arangodb-java-driver:7.25.0` |
| **Docker Image** | `arangodb:3.12` |
| **Container Port** | 8529 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Official Docker image available |

**Docker Compose Config:**
```yaml
arangodb:
  image: arangodb:3.12
  container_name: dbear-test-arangodb
  environment:
    ARANGO_ROOT_PASSWORD: dbear_test
  ports:
    - "8529:8529"
  healthcheck:
    test: ["CMD", "wget", "-q", "--spider", "http://localhost:8529/_api/version"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### JanusGraph

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-janusgraph` |
| **Maven Coordinates** | `org.janusgraph:janusgraph-core:1.2.0` |
| **Docker Image** | `janusgraph/janusgraph:1.2.0` |
| **Container Port** | 8182 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Uses Gremlin protocol |

**Docker Compose Config:**
```yaml
janusgraph:
  image: janusgraph/janusgraph:1.2.0
  container_name: dbear-test-janusgraph
  ports:
    - "8182:8182"
  healthcheck:
    test: ["CMD-SHELL", "bin/gremlin.sh -e scripts/healthcheck.groovy || exit 1"]
    interval: 10s
    timeout: 10s
    retries: 10
```

### OrientDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-orientdb` |
| **Maven Coordinates** | `com.orientechnologies:orientdb-client:3.2.48` |
| **Docker Image** | `orientdb:3.2` |
| **Container Port** | 2424 (binary), 2480 (HTTP) |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Official Docker image available |

**Docker Compose Config:**
```yaml
orientdb:
  image: orientdb:3.2
  container_name: dbear-test-orientdb
  environment:
    ORIENTDB_ROOT_PASSWORD: dbear_test
  ports:
    - "2424:2424"
    - "2480:2480"
  healthcheck:
    test: ["CMD", "curl", "-f", "http://localhost:2480/listDatabases"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### SurrealDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-surrealdb` |
| **Maven Coordinates** | `com.surrealdb:surrealdb:1.0.0-beta.1` |
| **Docker Image** | `surrealdb/surrealdb:v2` |
| **Container Port** | 8000 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | SDK is beta, may have stability issues |

**Docker Compose Config:**
```yaml
surrealdb:
  image: surrealdb/surrealdb:v2
  container_name: dbear-test-surrealdb
  command: start --user root --pass dbear_test
  ports:
    - "8000:8000"
  healthcheck:
    test: ["CMD", "curl", "-f", "http://localhost:8000/health"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### Apache TinkerPop (TinkerGraph)

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-gremlin` |
| **Maven Coordinates** | `org.apache.tinkerpop:tinkergraph-gremlin:3.7.3` |
| **Docker Image** | N/A (In-memory) |
| **Container Port** | N/A |
| **Build Status** | :white_large_square: Not Started |
| **Unit Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | TinkerGraph provides in-memory graph for unit testing. No Docker required. |

**Test Method:** Unit test with TinkerGraph (in-memory, no Docker needed)

```java
// TinkerGraph runs entirely in-memory
import org.apache.tinkerpop.gremlin.tinkergraph.structure.TinkerGraph;
import org.apache.tinkerpop.gremlin.process.traversal.dsl.graph.GraphTraversalSource;
import static org.apache.tinkerpop.gremlin.process.traversal.AnonymousTraversal.traversal;

Graph graph = TinkerGraph.open();
GraphTraversalSource g = traversal().withEmbedded(graph);

// Execute Gremlin queries
Vertex marko = graph.addVertex("name", "marko", "age", 29);
Vertex lop = graph.addVertex("name", "lop", "lang", "java");
marko.addEdge("created", lop, "weight", 0.6d);

List<String> results = g.V().has("name", "marko").out("created").values("name").toList();
// results = ["lop"]

graph.close();
```

---

## Vector Databases

### Milvus

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-milvus` |
| **Maven Coordinates** | `io.milvus:milvus-sdk-java:2.4.8` |
| **Docker Image** | `milvusdb/milvus:v2.5` |
| **Container Port** | 19530 (gRPC), 9091 (metrics) |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Requires etcd and minio dependencies |

**Docker Compose Config:**
```yaml
# Milvus requires multiple services
etcd:
  image: quay.io/coreos/etcd:v3.5.5
  container_name: dbear-test-milvus-etcd
  environment:
    ETCD_AUTO_COMPACTION_MODE: revision
    ETCD_AUTO_COMPACTION_RETENTION: "1000"
    ETCD_QUOTA_BACKEND_BYTES: "4294967296"
  command: etcd -advertise-client-urls=http://127.0.0.1:2379 -listen-client-urls http://0.0.0.0:2379 --data-dir /etcd

minio:
  image: minio/minio:RELEASE.2023-03-20T20-16-18Z
  container_name: dbear-test-milvus-minio
  environment:
    MINIO_ACCESS_KEY: minioadmin
    MINIO_SECRET_KEY: minioadmin
  command: minio server /minio_data

milvus:
  image: milvusdb/milvus:v2.5-latest
  container_name: dbear-test-milvus
  depends_on:
    - etcd
    - minio
  environment:
    ETCD_ENDPOINTS: etcd:2379
    MINIO_ADDRESS: minio:9000
  ports:
    - "19530:19530"
    - "9091:9091"
  healthcheck:
    test: ["CMD", "curl", "-f", "http://localhost:9091/healthz"]
    interval: 10s
    timeout: 10s
    retries: 10
```

### Qdrant

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-qdrant` |
| **Maven Coordinates** | `io.qdrant:client:1.12.0` |
| **Docker Image** | `qdrant/qdrant:v1.15` |
| **Container Port** | 6333 (HTTP), 6334 (gRPC) |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Simple single-container setup |

**Docker Compose Config:**
```yaml
qdrant:
  image: qdrant/qdrant:v1.15
  container_name: dbear-test-qdrant
  ports:
    - "6333:6333"
    - "6334:6334"
  healthcheck:
    test: ["CMD", "curl", "-f", "http://localhost:6333/"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### Weaviate

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-weaviate` |
| **Maven Coordinates** | `io.weaviate:client:5.5.0` |
| **Docker Image** | `semitechnologies/weaviate:1.28` |
| **Container Port** | 8080 (HTTP), 50051 (gRPC) |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Official Docker image available |

**Docker Compose Config:**
```yaml
weaviate:
  image: semitechnologies/weaviate:1.28
  container_name: dbear-test-weaviate
  environment:
    QUERY_DEFAULTS_LIMIT: 25
    AUTHENTICATION_ANONYMOUS_ACCESS_ENABLED: 'true'
    PERSISTENCE_DATA_PATH: '/var/lib/weaviate'
    DEFAULT_VECTORIZER_MODULE: 'none'
    CLUSTER_HOSTNAME: 'node1'
  ports:
    - "8080:8080"
    - "50051:50051"
  healthcheck:
    test: ["CMD", "curl", "-f", "http://localhost:8080/v1/.well-known/ready"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### Pinecone

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-pinecone` |
| **Maven Coordinates** | `io.pinecone:pinecone-client:6.0.0` |
| **Docker Image** | `ghcr.io/pinecone-io/pinecone-local:v0.7.0` |
| **Container Port** | 5081 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Pinecone Local available for local testing. No API key required. |

**Docker Compose Config:**
```yaml
pinecone:
  image: ghcr.io/pinecone-io/pinecone-local:v0.7.0
  container_name: dbear-test-pinecone
  ports:
    - "5081:5081"
  healthcheck:
    test: ["CMD", "curl", "-f", "http://localhost:5081/health"]
    interval: 5s
    timeout: 5s
    retries: 10
```

**Testcontainers Support:**
```java
// Using Testcontainers for Pinecone Local
PineconeLocalContainer container = new PineconeLocalContainer("ghcr.io/pinecone-io/pinecone-local:v0.7.0");
container.start();
// Connect using container.getHost() and container.getMappedPort(5081)
```

### Vespa

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-vespa` |
| **Maven Coordinates** | `com.yahoo.vespa:vespa-http-client:8.631.39` |
| **Docker Image** | `vespaengine/vespa:8` |
| **Container Port** | 8080, 19071 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Complex setup, requires application package |

### Chroma

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-chroma` |
| **Maven Coordinates** | `io.github.amikos-tech:chromadb-java-client:0.1.5` (Community) |
| **Docker Image** | `chromadb/chroma:0.5` |
| **Container Port** | 8000 |
| **Build Status** | :white_large_square: Not Started |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Unofficial Java client |

**Docker Compose Config:**
```yaml
chroma:
  image: chromadb/chroma:0.5
  container_name: dbear-test-chroma
  ports:
    - "8000:8000"
  healthcheck:
    test: ["CMD", "curl", "-f", "http://localhost:8000/api/v1/heartbeat"]
    interval: 5s
    timeout: 5s
    retries: 10
```

### LanceDB

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-lancedb` |
| **Maven Coordinates** | `com.lancedb:lance-core:1.0.0-beta.2` |
| **Docker Image** | N/A (Embedded) |
| **Container Port** | N/A |
| **Build Status** | :white_large_square: Not Started |
| **Unit Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Embedded database (like SQLite), no server required |

**Test Method:** Unit test with temporary directory (no Docker needed)

```java
// LanceDB connects to local directory
LanceDB db = LanceDB.connect("/tmp/lancedb-test");
Table table = db.createTable("vectors", schema);
table.add(vectors);
List<VectorRecord> results = table.search(queryVector).limit(10).execute();
```

### Deep Lake

| Item | Status |
|------|--------|
| **Plugin ID** | N/A |
| **Maven Coordinates** | :x: Not Available |
| **Docker Image** | :x: Not Available |
| **Container Port** | N/A |
| **Build Status** | :no_entry: SKIPPED |
| **E2E Test Status** | :no_entry: SKIPPED |
| **Test Date** | - |
| **Notes** | Python-only, no Java SDK |

**Skip Reason:** No Java SDK available. Python-only library.

### Faiss

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-faiss` |
| **Maven Coordinates** | `com.criteo.jfaiss:jfaiss-cpu:1.7.0-1` (JNI) |
| **Docker Image** | N/A (Library) |
| **Container Port** | N/A |
| **Build Status** | :white_large_square: Not Started |
| **Unit Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | In-memory vector index library, JNI native dependency required |

**Test Method:** Unit test (no Docker needed, but requires native library)

```java
// Faiss runs in-memory
Index index = new IndexFlatL2(128); // 128-dim vectors
index.add(vectors);
SearchResult result = index.search(queryVector, 10); // top-10
```

**Note:** JNI wrapper requires native Faiss library installed on system.

---

## Wide-Column Stores

### Google Bigtable

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-bigtable` |
| **Maven Coordinates** | `com.google.cloud:google-cloud-bigtable:2.70.0` |
| **Emulator Maven** | `com.google.cloud:google-cloud-bigtable-emulator:0.180.0` |
| **Docker Image** | N/A (JUnit Rule) |
| **Container Port** | N/A |
| **Build Status** | :white_large_square: Not Started |
| **Unit Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Bigtable Emulator available as JUnit Rule. No Docker required. |

**Test Method:** Unit test with BigtableEmulatorRule (in-memory, no Docker needed)

```xml
<!-- Maven dependencies -->
<dependency>
  <groupId>com.google.cloud</groupId>
  <artifactId>google-cloud-bigtable</artifactId>
  <version>2.70.0</version>
</dependency>
<dependency>
  <groupId>com.google.cloud</groupId>
  <artifactId>google-cloud-bigtable-emulator</artifactId>
  <version>0.180.0</version>
  <scope>test</scope>
</dependency>
```

```java
// JUnit Rule starts/stops emulator automatically
public class BigtableTests {
    @Rule
    public final BigtableEmulatorRule bigtableEmulator = BigtableEmulatorRule.create();

    @Test
    public void testBigtableOperations() {
        // Emulator is automatically started before each test
        // and stopped afterwards
        BigtableDataSettings settings = BigtableDataSettings.newBuilderForEmulator(
            bigtableEmulator.getPort()
        ).setProjectId("test-project")
         .setInstanceId("test-instance")
         .build();
        
        try (BigtableDataClient client = BigtableDataClient.create(settings)) {
            // Test operations here
        }
    }
}
```

### Apache Cassandra

| Item | Status |
|------|--------|
| **Plugin ID** | `dbear-plugin-cassandra` |
| **Maven Coordinates** | `com.datastax.oss:java-driver-core:4.18.1` + AWS SigV4 auth |
| **Docker Image** | `cassandra:5` |
| **Container Port** | 9042 |
| **Build Status** | :white_check_mark: Build OK |
| **E2E Test Status** | :white_large_square: Not Started |
| **Test Date** | - |
| **Notes** | Official Docker image available |

**Docker Compose Config:**
```yaml
cassandra:
  image: cassandra:5
  container_name: dbear-test-cassandra
  environment:
    CASSANDRA_CLUSTER_NAME: dbear_test
    CASSANDRA_DC: dc1
  ports:
    - "9042:9042"
  healthcheck:
    test: ["CMD-SHELL", "cqlsh -e 'describe cluster'"]
    interval: 10s
    timeout: 10s
    retries: 20
```

---

## Skipped Plugins Summary

| Plugin | Reason |
|--------|--------|
| Deep Lake | No Java SDK available (Python-only) |
| Skytable | No Java SDK available (Rust, Python, Node only) |
| AWS ElastiCache | Cloud-only AWS managed service |
| AWS MemoryDB | Cloud-only AWS managed service |
| Upstash | Cloud-only serverless Redis |

## Unit Test Only Plugins (No Docker Required)

| Plugin | Test Method | Notes |
|--------|-------------|-------|
| `dbear-plugin-gremlin` | TinkerGraph (in-memory) | `org.apache.tinkerpop:tinkergraph-gremlin` |
| `dbear-plugin-bigtable` | BigtableEmulatorRule (JUnit) | `com.google.cloud:google-cloud-bigtable-emulator` |
| `dbear-plugin-lancedb` | Embedded (local directory) | Like SQLite, no server needed |
| `dbear-plugin-faiss` | In-memory (JNI) | Requires native Faiss library |
| `dbear-plugin-hazelcast` | Embedded (in-memory) | `com.hazelcast:hazelcast` |
| `dbear-plugin-ignite` | Embedded (in-memory) | `org.apache.ignite:ignite-core` |

## Docker/Emulator Required Plugins

| Plugin | Test Method | Notes |
|--------|-------------|-------|
| `dbear-plugin-firestore` | Firebase/gcloud Emulator | `gcloud emulators firestore start` |
| `dbear-plugin-pinecone` | Pinecone Local (Docker) | `ghcr.io/pinecone-io/pinecone-local` |
| `dbear-plugin-valkey` | Docker | `valkey/valkey:8` |
| `dbear-plugin-keydb` | Docker | `eqalpha/keydb` (Jedis compatible) |
| `dbear-plugin-dragonfly` | Docker | `dragonflydb/dragonfly` (Jedis compatible) |
| `dbear-plugin-garnet` | Docker | `ghcr.io/microsoft/garnet` (Jedis compatible) |
| `dbear-plugin-kvrocks` | Docker | `apache/kvrocks` (Jedis compatible) |
| `dbear-plugin-pikiwidb` | Docker | `pikadb/pika` (Jedis compatible) |
| All others | Docker Compose | See individual plugin sections |

---

## Test Execution Commands

### Run All NoSQL Tests

```bash
# Start all NoSQL containers
docker-compose -f docker-compose.nosql.yml up -d

# Wait for healthy status
docker-compose -f docker-compose.nosql.yml ps

# Run plugin tests
cd dbear-plugins
mvn test -pl dbear-plugin-mongodb,dbear-plugin-redis,dbear-plugin-neo4j -Dtest.integration=true

# Stop containers
docker-compose -f docker-compose.nosql.yml down
```

### Run Individual Plugin Test

```bash
# Example: Test MongoDB plugin
docker-compose -f docker-compose.nosql.yml up -d mongodb
mvn test -pl dbear-plugin-mongodb -Dtest.integration=true
docker-compose -f docker-compose.nosql.yml down mongodb
```

---

## Test History

| Date | Plugin | Build | E2E | Notes |
|------|--------|-------|-----|-------|
| - | - | - | - | No tests executed yet |

---

## Legend

| Symbol | Meaning |
|--------|---------|
| :white_large_square: | Not Started |
| :hourglass: | In Progress |
| :white_check_mark: | Passed |
| :x: | Failed |
| :no_entry: | Skipped |

---

## Maintenance Notes

1. **Update this document** after each plugin build/test
2. **Record test date** when E2E test is executed
3. **Document failures** with error messages and resolution
4. **Track SDK version changes** that may affect compatibility
