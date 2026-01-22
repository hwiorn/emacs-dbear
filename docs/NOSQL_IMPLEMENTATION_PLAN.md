# NoSQL Plugin Implementation Plan

This document outlines the detailed implementation plan for NoSQL database support in DBear, including E2E testing requirements.

## Overview

### Implementation Phases

| Phase | Duration | Focus | Databases |
|-------|----------|-------|-----------|
| 1 | 2 weeks | Infrastructure | Plugin API, Thrift, Java Bridge |
| 2 | 2 weeks | Document Store | MongoDB, Firestore |
| 3 | 2 weeks | Key-Value (Core) | Redis, Valkey, Hazelcast, Ignite |
| 3.5 | 1 week | Key-Value (Redis-Compatible) | KeyDB, DragonflyDB, Garnet, Kvrocks, PikiwiDB |
| 4 | 2 weeks | Graph DB | Neo4j, TinkerPop |
| 5 | 2 weeks | Vector DB | Milvus, Pinecone |
| 6 | 2 weeks | Additional Vector | Qdrant, Weaviate |
| 7 | 1 week | Wide-Column | Bigtable, Cassandra |
| 8 | 1 week | Multi-Model | ArangoDB |
| **Total** | **15 weeks** | | **20 databases** |

### Testable vs Skipped Databases

**Docker Container Required (23 databases):**
- MongoDB, CouchDB, Redis, Memcached
- Valkey, KeyDB, DragonflyDB, Microsoft Garnet, Apache Kvrocks, PikiwiDB
- Neo4j, ArangoDB, JanusGraph, OrientDB, SurrealDB
- Milvus, Qdrant, Weaviate, Chroma, Vespa
- Cassandra
- Pinecone Local, Firestore Emulator

**Unit Test Only - No Docker (6 databases):**
- TinkerPop/Gremlin (TinkerGraph in-memory)
- Bigtable (BigtableEmulatorRule JUnit)
- LanceDB (embedded, like SQLite)
- Faiss (in-memory JNI library)
- Hazelcast (embedded in-memory)
- Apache Ignite (embedded in-memory)

**Skipped (5 databases):**
- Deep Lake (no Java SDK, Python-only)
- Skytable (no Java SDK)
- AWS ElastiCache (cloud-only)
- AWS MemoryDB (cloud-only)
- Upstash (cloud-only)

---

## Phase 1: Infrastructure (Week 1-2)

### Week 1: Plugin API & Thrift

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `nosql/` package in plugin-api | 2h | - | :white_large_square: |
| Implement `NoSqlDriverProvider` interface | 4h | - | :white_large_square: |
| Implement `DocumentProvider` interface | 4h | - | :white_large_square: |
| Implement `KeyValueProvider` interface | 4h | - | :white_large_square: |
| Implement `GraphProvider` interface | 4h | - | :white_large_square: |
| Implement `VectorProvider` interface | 4h | - | :white_large_square: |
| Create model classes (Document, KeyValue, etc.) | 4h | - | :white_large_square: |
| Add NoSQL types to `dbear.thrift` | 4h | - | :white_large_square: |
| Add `NoSqlService` to Thrift | 4h | - | :white_large_square: |
| Generate Thrift code | 1h | - | :white_large_square: |

#### Deliverables
- [ ] `dbear-plugin-api/src/main/java/org/dbear/plugin/api/nosql/`
- [ ] Updated `thrift/dbear.thrift`
- [ ] Generated Thrift Java classes

### Week 2: Java Bridge & Rust Core

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `NoSqlRequestHandler` in Java bridge | 8h | - | :white_large_square: |
| Extend `PluginManagerFactory` for NoSQL | 4h | - | :white_large_square: |
| Add NoSQL Thrift client to Rust core | 8h | - | :white_large_square: |
| Add Emacs IPC message types for NoSQL | 4h | - | :white_large_square: |
| Create `dbear-nosql.el` Emacs module | 8h | - | :white_large_square: |
| Unit tests for infrastructure | 4h | - | :white_large_square: |

#### Deliverables
- [ ] `dbear-jdbc/src/main/java/org/dbear/handler/NoSqlRequestHandler.java`
- [ ] `dbear-core/src/nosql/` module
- [ ] `lisp/dbear-nosql.el`

---

## Phase 2: MongoDB Plugin (Week 3-4)

### Week 3: Core Implementation

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-mongodb` module | 2h | - | :white_large_square: |
| Implement `MongoDbPlugin.java` | 2h | - | :white_large_square: |
| Implement `MongoDbDriverProvider.java` | 8h | - | :white_large_square: |
| Implement `MongoDbConnection.java` | 4h | - | :white_large_square: |
| Create `plugin.xml` with Maven deps | 1h | - | :white_large_square: |
| Unit tests | 4h | - | :white_large_square: |
| E2E test with Docker container | 4h | - | :white_large_square: |

#### E2E Test Procedure

```bash
# 1. Start MongoDB container
docker-compose -f docker-compose.nosql.yml up -d mongodb

# 2. Wait for healthy status
docker-compose -f docker-compose.nosql.yml ps mongodb

# 3. Build plugin
cd dbear-plugins
mvn package -pl dbear-plugin-mongodb -DskipTests

# 4. Run integration tests
mvn test -pl dbear-plugin-mongodb -Dtest.integration=true \
  -Dmongodb.host=localhost \
  -Dmongodb.port=27017 \
  -Dmongodb.user=dbear \
  -Dmongodb.password=dbear_test

# 5. Stop container
docker-compose -f docker-compose.nosql.yml down mongodb
```

#### Test Cases

| Test ID | Description | Expected Result |
|---------|-------------|-----------------|
| MONGO-001 | Connect to MongoDB | Connection established |
| MONGO-002 | List databases | Returns database list |
| MONGO-003 | List collections | Returns collection list |
| MONGO-004 | Insert document | Document inserted with ID |
| MONGO-005 | Find documents | Returns matching documents |
| MONGO-006 | Update document | Document updated |
| MONGO-007 | Delete document | Document deleted |
| MONGO-008 | Aggregation pipeline | Returns aggregated results |
| MONGO-009 | Schema inference | Returns inferred schema |
| MONGO-010 | Disconnect | Connection closed |

### Week 4: Emacs Integration

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-mongodb.el` | 4h | - | :white_large_square: |
| MQL query editor mode | 8h | - | :white_large_square: |
| JSON result viewer | 4h | - | :white_large_square: |
| Collection browser in tree view | 4h | - | :white_large_square: |
| Schema inference display | 4h | - | :white_large_square: |
| Emacs integration tests | 4h | - | :white_large_square: |

#### Deliverables
- [ ] `dbear-plugins/dbear-plugin-mongodb/`
- [ ] `lisp/dbear-mongodb.el`
- [ ] E2E test passing
- [ ] Update `NOSQL_TEST_STATUS.md`

---

## Phase 3: Key-Value Core (Week 5-6)

### Week 5: Redis & Valkey

#### Redis Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-redis` module | 2h | - | :white_large_square: |
| Implement `RedisDriverProvider.java` | 6h | - | :white_large_square: |
| Implement key operations (GET, SET, etc.) | 4h | - | :white_large_square: |
| Implement data type operations (Hash, List, Set) | 4h | - | :white_large_square: |
| Create `dbear-redis.el` | 4h | - | :white_large_square: |
| Key browser UI | 4h | - | :white_large_square: |
| Redis command editor | 4h | - | :white_large_square: |
| Unit tests | 2h | - | :white_large_square: |
| E2E test with Docker container | 4h | - | :white_large_square: |

#### Valkey Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-valkey` module | 2h | - | :white_large_square: |
| Implement `ValkeyDriverProvider.java` | 4h | - | :white_large_square: |
| E2E test with Docker container | 2h | - | :white_large_square: |

**Note:** Valkey uses official `io.valkey:valkey-java` client (Jedis fork).

### Week 6: Hazelcast & Apache Ignite (Embedded)

#### Hazelcast Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-hazelcast` module | 2h | - | :white_large_square: |
| Implement `HazelcastDriverProvider.java` | 6h | - | :white_large_square: |
| Implement IMap, IQueue, ISet operations | 4h | - | :white_large_square: |
| Unit test with embedded Hazelcast | 2h | - | :white_large_square: |

#### Apache Ignite Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-ignite` module | 2h | - | :white_large_square: |
| Implement `IgniteDriverProvider.java` | 6h | - | :white_large_square: |
| Implement IgniteCache operations | 4h | - | :white_large_square: |
| Unit test with embedded Ignite | 2h | - | :white_large_square: |

### E2E Test Procedure (Redis)

```bash
docker-compose -f docker-compose.nosql.yml up -d redis
mvn test -pl dbear-plugin-redis -Dtest.integration=true \
  -Dredis.host=localhost \
  -Dredis.port=6379 \
  -Dredis.password=dbear_test
docker-compose -f docker-compose.nosql.yml down redis
```

### Test Cases (Redis)

| Test ID | Description | Expected Result |
|---------|-------------|-----------------|
| REDIS-001 | Connect to Redis | Connection established |
| REDIS-002 | PING command | Returns PONG |
| REDIS-003 | SET/GET string | Value stored and retrieved |
| REDIS-004 | SCAN keys | Returns matching keys |
| REDIS-005 | HSET/HGETALL hash | Hash operations work |
| REDIS-006 | LPUSH/LRANGE list | List operations work |
| REDIS-007 | SADD/SMEMBERS set | Set operations work |
| REDIS-008 | ZADD/ZRANGE sorted set | Sorted set operations work |
| REDIS-009 | TTL/EXPIRE | TTL operations work |
| REDIS-010 | Disconnect | Connection closed |

#### Deliverables
- [ ] `dbear-plugins/dbear-plugin-redis/`
- [ ] `dbear-plugins/dbear-plugin-valkey/`
- [ ] `dbear-plugins/dbear-plugin-hazelcast/`
- [ ] `dbear-plugins/dbear-plugin-ignite/`
- [ ] `lisp/dbear-redis.el`
- [ ] E2E tests passing
- [ ] Update `NOSQL_TEST_STATUS.md`

---

## Phase 3.5: Redis-Compatible Key-Value DBs (Week 7)

These databases are Redis protocol compatible and use Jedis client.

### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-keydb` module | 1h | - | :white_large_square: |
| Create `dbear-plugin-dragonfly` module | 1h | - | :white_large_square: |
| Create `dbear-plugin-garnet` module | 1h | - | :white_large_square: |
| Create `dbear-plugin-kvrocks` module | 1h | - | :white_large_square: |
| Create `dbear-plugin-pikiwidb` module | 1h | - | :white_large_square: |
| Implement shared `RedisCompatibleDriverProvider` base | 4h | - | :white_large_square: |
| E2E tests for all Redis-compatible DBs | 4h | - | :white_large_square: |

**Note:** All these databases use `redis.clients:jedis` client since they implement Redis RESP protocol.

### Redis-Compatible Database Summary

| Database | Docker Image | Port | Notes |
|----------|--------------|------|-------|
| KeyDB | `eqalpha/keydb` | 6379 | Multi-threaded Redis fork |
| DragonflyDB | `docker.dragonflydb.io/dragonflydb/dragonfly` | 6379 | High-performance |
| Microsoft Garnet | `ghcr.io/microsoft/garnet` | 6379 | Microsoft Research |
| Apache Kvrocks | `apache/kvrocks` | 6666 | RocksDB storage |
| PikiwiDB | `pikadb/pika` | 9221 | Qihoo 360, RocksDB |

#### Deliverables
- [ ] `dbear-plugins/dbear-plugin-keydb/`
- [ ] `dbear-plugins/dbear-plugin-dragonfly/`
- [ ] `dbear-plugins/dbear-plugin-garnet/`
- [ ] `dbear-plugins/dbear-plugin-kvrocks/`
- [ ] `dbear-plugins/dbear-plugin-pikiwidb/`
- [ ] E2E tests passing
- [ ] Update `NOSQL_TEST_STATUS.md`

---

## Phase 4: Neo4j Plugin (Week 6-7)

### Week 6: Core Implementation

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-neo4j` module | 2h | - | :white_large_square: |
| Implement `Neo4jDriverProvider.java` | 8h | - | :white_large_square: |
| Implement Cypher query execution | 4h | - | :white_large_square: |
| Implement schema discovery (labels, types) | 4h | - | :white_large_square: |
| Implement transaction support | 4h | - | :white_large_square: |
| Unit tests | 4h | - | :white_large_square: |
| E2E test with Docker container | 4h | - | :white_large_square: |

### E2E Test Procedure

```bash
docker-compose -f docker-compose.nosql.yml up -d neo4j
# Wait for Neo4j to initialize (takes ~30s)
sleep 30
mvn test -pl dbear-plugin-neo4j -Dtest.integration=true \
  -Dneo4j.uri=bolt://localhost:7687 \
  -Dneo4j.user=neo4j \
  -Dneo4j.password=dbear_test123
docker-compose -f docker-compose.nosql.yml down neo4j
```

### Test Cases

| Test ID | Description | Expected Result |
|---------|-------------|-----------------|
| NEO4J-001 | Connect via Bolt | Connection established |
| NEO4J-002 | List labels | Returns node labels |
| NEO4J-003 | List relationship types | Returns relationship types |
| NEO4J-004 | Create node | Node created |
| NEO4J-005 | Create relationship | Relationship created |
| NEO4J-006 | Execute Cypher query | Returns results |
| NEO4J-007 | Transaction commit | Changes persisted |
| NEO4J-008 | Transaction rollback | Changes reverted |
| NEO4J-009 | Count nodes | Returns count |
| NEO4J-010 | Disconnect | Connection closed |

### Week 7: Emacs Integration

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-neo4j.el` | 4h | - | :white_large_square: |
| Cypher query editor mode | 8h | - | :white_large_square: |
| Graph result viewer | 8h | - | :white_large_square: |
| Node/relationship browser | 4h | - | :white_large_square: |
| Emacs integration tests | 4h | - | :white_large_square: |

#### Deliverables
- [ ] `dbear-plugins/dbear-plugin-neo4j/`
- [ ] `lisp/dbear-neo4j.el`
- [ ] E2E test passing
- [ ] Update `NOSQL_TEST_STATUS.md`

---

## Phase 5: Milvus Plugin (Week 8-9)

### Week 8: Core Implementation

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-milvus` module | 2h | - | :white_large_square: |
| Implement `MilvusDriverProvider.java` | 8h | - | :white_large_square: |
| Implement collection management | 4h | - | :white_large_square: |
| Implement vector insert/upsert | 4h | - | :white_large_square: |
| Implement similarity search | 6h | - | :white_large_square: |
| Implement index management | 4h | - | :white_large_square: |
| Unit tests | 4h | - | :white_large_square: |
| E2E test with Docker container | 4h | - | :white_large_square: |

### E2E Test Procedure

```bash
# Milvus requires multiple containers
docker-compose -f docker-compose.vector.yml up -d milvus-etcd milvus-minio milvus
# Wait for Milvus to initialize (takes ~60s)
sleep 60
mvn test -pl dbear-plugin-milvus -Dtest.integration=true \
  -Dmilvus.host=localhost \
  -Dmilvus.port=19530
docker-compose -f docker-compose.vector.yml down
```

### Test Cases

| Test ID | Description | Expected Result |
|---------|-------------|-----------------|
| MILVUS-001 | Connect to Milvus | Connection established |
| MILVUS-002 | Create collection | Collection created |
| MILVUS-003 | List collections | Returns collection list |
| MILVUS-004 | Insert vectors | Vectors inserted |
| MILVUS-005 | Create index | Index created |
| MILVUS-006 | Search vectors (L2) | Returns nearest neighbors |
| MILVUS-007 | Search vectors (Cosine) | Returns nearest neighbors |
| MILVUS-008 | Hybrid search (filter) | Returns filtered results |
| MILVUS-009 | Delete vectors | Vectors deleted |
| MILVUS-010 | Drop collection | Collection dropped |

### Week 9: Emacs Integration

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-milvus.el` | 4h | - | :white_large_square: |
| Vector search UI | 8h | - | :white_large_square: |
| Collection browser | 4h | - | :white_large_square: |
| Index management UI | 4h | - | :white_large_square: |
| Search result visualization | 4h | - | :white_large_square: |
| Emacs integration tests | 4h | - | :white_large_square: |

#### Deliverables
- [ ] `dbear-plugins/dbear-plugin-milvus/`
- [ ] `lisp/dbear-milvus.el`
- [ ] E2E test passing
- [ ] Update `NOSQL_TEST_STATUS.md`

---

## Phase 6: Additional Vector DBs (Week 10-11)

### Week 10: Qdrant & Weaviate

#### Qdrant Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-qdrant` module | 2h | - | :white_large_square: |
| Implement `QdrantDriverProvider.java` | 6h | - | :white_large_square: |
| E2E test | 2h | - | :white_large_square: |

#### Weaviate Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-weaviate` module | 2h | - | :white_large_square: |
| Implement `WeaviateDriverProvider.java` | 6h | - | :white_large_square: |
| E2E test | 2h | - | :white_large_square: |

### Week 11: Pinecone Local

#### Tasks

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-pinecone` module | 2h | - | :white_large_square: |
| Implement `PineconeDriverProvider.java` | 6h | - | :white_large_square: |
| E2E test with Pinecone Local | 2h | - | :white_large_square: |

---

## Phase 7: Wide-Column Stores (Week 12)

### Bigtable (Unit Test Only)

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-bigtable` module | 2h | - | :white_large_square: |
| Implement `BigtableDriverProvider.java` | 6h | - | :white_large_square: |
| Unit test with BigtableEmulatorRule | 2h | - | :white_large_square: |

### Cassandra

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-cassandra` module | 2h | - | :white_large_square: |
| Implement `CassandraDriverProvider.java` | 6h | - | :white_large_square: |
| E2E test with Docker | 2h | - | :white_large_square: |

---

## Phase 8: Multi-Model & Additional (Week 13)

### ArangoDB

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-arangodb` module | 2h | - | :white_large_square: |
| Implement `ArangoDbDriverProvider.java` | 8h | - | :white_large_square: |
| AQL query support | 4h | - | :white_large_square: |
| Graph traversal support | 4h | - | :white_large_square: |
| E2E test | 2h | - | :white_large_square: |

### Firestore (Emulator)

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-firestore` module | 2h | - | :white_large_square: |
| Implement `FirestoreDriverProvider.java` | 6h | - | :white_large_square: |
| E2E test with Firebase Emulator | 2h | - | :white_large_square: |

### TinkerPop/Gremlin (Unit Test Only)

| Task | Effort | Owner | Status |
|------|--------|-------|--------|
| Create `dbear-plugin-gremlin` module | 2h | - | :white_large_square: |
| Implement `GremlinDriverProvider.java` | 6h | - | :white_large_square: |
| Unit test with TinkerGraph | 2h | - | :white_large_square: |

---

## Test Infrastructure

### Directory Structure

```
dbear-plugins/
├── dbear-plugin-mongodb/
│   ├── pom.xml
│   ├── src/main/java/
│   ├── src/main/resources/plugin.xml
│   └── src/test/java/
│       ├── MongoDbDriverProviderTest.java      # Unit tests
│       └── MongoDbIntegrationTest.java         # E2E tests
├── dbear-plugin-redis/
│   └── ...
└── ...
```

### Maven Test Configuration

```xml
<!-- pom.xml for each plugin -->
<profiles>
  <profile>
    <id>integration-tests</id>
    <activation>
      <property>
        <name>test.integration</name>
        <value>true</value>
      </property>
    </activation>
    <build>
      <plugins>
        <plugin>
          <groupId>org.apache.maven.plugins</groupId>
          <artifactId>maven-failsafe-plugin</artifactId>
          <version>3.2.5</version>
          <executions>
            <execution>
              <goals>
                <goal>integration-test</goal>
                <goal>verify</goal>
              </goals>
            </execution>
          </executions>
        </plugin>
      </plugins>
    </build>
  </profile>
</profiles>
```

### CI/CD Integration

```yaml
# .github/workflows/nosql-tests.yml
name: NoSQL Plugin Tests

on:
  push:
    paths:
      - 'dbear-plugins/dbear-plugin-mongodb/**'
      - 'dbear-plugins/dbear-plugin-redis/**'
      - 'dbear-plugins/dbear-plugin-neo4j/**'
      - 'dbear-plugins/dbear-plugin-milvus/**'

jobs:
  test-mongodb:
    runs-on: ubuntu-latest
    services:
      mongodb:
        image: mongo:8
        ports:
          - 27017:27017
        env:
          MONGO_INITDB_ROOT_USERNAME: dbear
          MONGO_INITDB_ROOT_PASSWORD: dbear_test
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          java-version: '21'
          distribution: 'temurin'
      - name: Build and test
        run: |
          cd dbear-plugins
          mvn test -pl dbear-plugin-mongodb -Dtest.integration=true

  test-redis:
    runs-on: ubuntu-latest
    services:
      redis:
        image: redis:8-alpine
        ports:
          - 6379:6379
        options: >-
          --health-cmd "redis-cli ping"
          --health-interval 10s
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          java-version: '21'
          distribution: 'temurin'
      - name: Build and test
        run: |
          cd dbear-plugins
          mvn test -pl dbear-plugin-redis -Dtest.integration=true
```

---

## Acceptance Criteria

### Per Plugin

Each plugin must satisfy:

1. **Build**: `mvn package` succeeds without errors
2. **Unit Tests**: All unit tests pass
3. **E2E Tests**: All integration tests pass with Docker container
4. **Documentation**: Test status updated in `NOSQL_TEST_STATUS.md`
5. **Emacs Integration**: Basic operations work from Emacs

### Overall

- [ ] All 20 plugins pass tests (E2E or Unit depending on type)
  - Docker E2E: MongoDB, Firestore, Redis, Valkey, KeyDB, DragonflyDB, Garnet, Kvrocks, PikiwiDB, Neo4j, Milvus, Pinecone, Qdrant, Weaviate, Cassandra, ArangoDB
  - Unit Test: TinkerPop, Bigtable, LanceDB, Faiss, Hazelcast, Ignite
- [ ] `NOSQL_TEST_STATUS.md` fully updated
- [ ] CI/CD pipeline configured
- [ ] User documentation updated

---

## Risk Mitigation

| Risk | Mitigation |
|------|------------|
| SDK version incompatibility | Pin specific versions, test before upgrade |
| Container startup time | Add sufficient health check retries |
| Flaky tests | Add retry logic, increase timeouts |
| Resource constraints | Run tests sequentially, limit parallel containers |
| API changes | Monitor SDK changelogs, use stable versions |
| Redis-compatible DB differences | Test each DB individually, document quirks |

---

## Timeline Summary

```
Week 1-2:   Infrastructure (Plugin API, Thrift, Java Bridge)
Week 3-4:   MongoDB + Firestore (Document Stores)
Week 5-6:   Redis, Valkey, Hazelcast, Ignite (Key-Value Core)
Week 7:     KeyDB, DragonflyDB, Garnet, Kvrocks, PikiwiDB (Redis-Compatible)
Week 8-9:   Neo4j + TinkerPop (Graph DBs)
Week 10-11: Milvus + Pinecone (Vector DBs)
Week 12-13: Qdrant + Weaviate (Vector DBs)
Week 14:    Bigtable + Cassandra (Wide-Column)
Week 15:    ArangoDB (Multi-Model)
```

**Total: 15 weeks for 20 fully tested NoSQL plugins**

### Test Method Summary

| Test Method | Plugins | Notes |
|-------------|---------|-------|
| Docker Container | MongoDB, Firestore*, Redis, Valkey, KeyDB, DragonflyDB, Garnet, Kvrocks, PikiwiDB, Neo4j, Milvus, Pinecone, Qdrant, Weaviate, Cassandra, ArangoDB | Standard E2E testing |
| Unit Test (In-Memory) | TinkerPop, Bigtable, LanceDB, Faiss, Hazelcast, Ignite | No Docker required |

*Firestore uses Firebase Emulator (Docker or local gcloud CLI)

### Key-Value Database Summary

| Category | Databases | Java Client |
|----------|-----------|-------------|
| **Official Redis** | Redis | `redis.clients:jedis` |
| **Redis Fork** | Valkey | `io.valkey:valkey-java` |
| **Redis-Compatible** | KeyDB, DragonflyDB, Garnet, Kvrocks, PikiwiDB | `redis.clients:jedis` |
| **Embedded/In-Memory** | Hazelcast, Ignite | Native Java SDK |
| **Cloud-Only (Skipped)** | ElastiCache, MemoryDB, Upstash | N/A |
| **No Java SDK (Skipped)** | Skytable | N/A |
