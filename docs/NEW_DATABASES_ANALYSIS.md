# New Database Analysis

## Compatibility Deep Dive

### Legend
- ✅ **Full**: Works completely through compatible protocol
- ⚠️ **Partial**: Basic operations work, unique features need dedicated support
- ❌ **None**: Requires dedicated driver/plugin

---

## 1. ScyllaDB (Cassandra Compatible)

| Feature | Compatibility | Notes |
|---------|--------------|-------|
| Basic CQL (DDL/DML) | ✅ Full | Standard CRUD works |
| Workload Prioritization | ⚠️ Partial | CQL extensions, needs validation |
| CDC (Change Data Capture) | ⚠️ Partial | Queryable via CQL, management needs tools |
| **Alternator (DynamoDB API)** | ❌ None | Completely separate API |
| **Vector Search** | ❌ None | ScyllaDB-specific functions |
| CQL Extensions (`BYPASS CACHE`) | ⚠️ Partial | Pass-through works, no validation |

**Recommendation**: Create `dbear-scylladb` NoSQL plugin for:
- Alternator (DynamoDB) API support
- Vector search operations
- Workload prioritization management
- CDC stream management

---

## 2. Amazon Keyspaces (Cassandra Compatible)

| Feature | Compatibility | Notes |
|---------|--------------|-------|
| Basic CQL (DDL/DML) | ✅ Full | Standard CRUD works |
| **IAM Authentication** | ⚠️ Partial | Requires AWS SDK integration |
| Encryption (KMS) | ⚠️ Partial | AWS console/API only |
| **Keyspaces CDC** | ❌ None | Different from Cassandra CDC |
| System Tables | ❌ None | Limited access |
| `IN` keyword | ⚠️ Partial | Limited compared to Cassandra |

**Limitations vs Cassandra**:
- No `FROZEN` collections modification
- Limited range delete
- No direct cluster configuration access

**Recommendation**: Enhance `dbear-cassandra` with:
- AWS IAM authentication support (SigV4)
- Keyspaces-specific CDC integration
- CloudWatch metrics integration

---

## 3. Astra DB / DataStax (Cassandra Compatible)

| Feature | Compatibility | Notes |
|---------|--------------|-------|
| Basic CQL (DDL/DML) | ✅ Full | Standard CRUD works |
| **Document API** | ❌ None | REST/JSON API |
| **GraphQL API** | ❌ None | Separate endpoint |
| **DSE Search** | ❌ None | Solr-based, separate API |
| **DSE Graph** | ❌ None | Gremlin/TinkerPop |
| **DSE Analytics** | ❌ None | Spark integration |
| Vector Search | ⚠️ Partial | CQL functions available |

**Recommendation**: Create `dbear-datastax` plugin for:
- Document API (JSON operations)
- GraphQL query support
- DSE Search integration
- Vector search with dedicated UI

---

## 4. Turso / LibSQL (SQLite Compatible)

| Feature | Compatibility | Notes |
|---------|--------------|-------|
| Basic SQL (local file) | ✅ Full | Standard SQLite works |
| **Server Mode (HTTP API)** | ❌ None | Requires HTTP client |
| **Edge Replication** | ❌ None | Turso-specific protocol |
| **Embedded Replicas** | ❌ None | Sync management needed |
| **Vector Search** | ❌ None | LibSQL-specific functions |
| Extensions | ⚠️ Partial | Some may work |

**Key Difference**: SQLite is file-based, Turso is distributed/serverless.

**Recommendation**: Create `dbear-turso` NoSQL plugin for:
- HTTP API connection (not file-based)
- Edge replica management
- Embedded replica sync
- Vector similarity search
- Database branching (Turso feature)

---

## 5. QuestDB (PostgreSQL Compatible)

| Feature | Compatibility | Notes |
|---------|--------------|-------|
| Standard ANSI SQL | ✅ Full | Basic queries work |
| **SAMPLE BY** | ⚠️ Partial | Pass-through, no validation |
| **LATEST ON** | ⚠️ Partial | Pass-through, no validation |
| Timestamp search notation | ⚠️ Partial | QuestDB-specific syntax |
| **ILP Ingestion** | ❌ None | InfluxDB Line Protocol |
| **REST HTTP API** | ❌ None | Separate endpoint |

**Recommendation**: 
- Add QuestDB SQL dialect to LSP (SAMPLE BY, LATEST ON)
- Consider ILP ingestion support via HTTP API

---

## 6. Apache Doris (MySQL Compatible)

| Feature | Compatibility | Notes |
|---------|--------------|-------|
| Standard SQL | ✅ Full | Most queries work |
| Materialized Views | ⚠️ Partial | DDL works, management limited |
| Rollup Tables | ⚠️ Partial | ALTER TABLE ROLLUP syntax |
| **Broker Load** | ⚠️ Partial | Special SQL syntax |
| **Stream Load** | ❌ None | HTTP API |
| Data Types | ⚠️ Partial | No BIT, MEDIUMINT, unsigned TINYINT |

**Recommendation**: 
- Add Doris-specific DDL to LSP
- Stream Load HTTP API integration

---

## Implementation Priority

### High Priority (Unique Architecture/APIs) - ✅ COMPLETE

| Database | Reason | Status |
|----------|--------|--------|
| **Turso/LibSQL** | Distributed vs file-based | ✅ NoSQL plugin created (Platform API) |
| **ScyllaDB** | Alternator API, Vector Search | ✅ NoSQL plugin created (DynamoDB SDK) |
| **Astra DB/DataStax** | Document/GraphQL/DSE APIs | ✅ NoSQL plugin created (Stargate SDK) |

### Medium Priority (Enhanced Features) - ✅ MOSTLY COMPLETE

| Database | Reason | Status |
|----------|--------|--------|
| **QuestDB** | SAMPLE BY, LATEST ON, ILP | ✅ LSP dialect added |
| **Apache Doris** | Stream Load, Materialized Views | ⏸️ Deferred (low priority) |
| **Amazon Keyspaces** | IAM auth, Keyspaces CDC | ✅ SigV4 auth added to Cassandra |

### Low Priority (Minor Enhancements)

| Database | Reason | Action |
|----------|--------|--------|
| CockroachDB | Fully PostgreSQL compatible | Already works |
| TimescaleDB | PostgreSQL extension | Already works |

---

## Current Status Summary

| Database | Current Support | Full Feature Access | Action Needed |
|----------|----------------|---------------------|---------------|
| ScyllaDB | ✅ NoSQL plugin (Alternator API) | ✅ DynamoDB-compatible ops | None |
| Amazon Keyspaces | ✅ Cassandra + SigV4 auth | ✅ IAM authentication | None |
| Astra DB/DataStax | ✅ NoSQL plugin (Document API) | ✅ Stargate Document API | None |
| Turso/LibSQL | ✅ NoSQL plugin (Platform API) | ✅ DB/Replica/Branch mgmt | None |
| QuestDB | ✅ Via PostgreSQL + LSP dialect | ✅ Time-series keywords | None |
| Apache Doris | Via MySQL | ⚠️ No Stream Load | Add HTTP API (low priority) |
| CockroachDB | Via PostgreSQL | ✅ Full | None |
| TimescaleDB | Via PostgreSQL | ✅ Full | None |
| ClickHouse | Dedicated plugin | ✅ Full | None |

---

## Already Added Drivers

### QuestDB (PostgreSQL plugin)
```xml
<driver id="postgres-questdb-jdbc"
        name="QuestDB"
        class="org.postgresql.Driver"
        default-port="8812"
        description="QuestDB - Time-series with PostgreSQL wire protocol">
```
**Status**: Basic SQL works. LSP now supports QuestDB-specific keywords (SAMPLE BY, LATEST ON, ASOF JOIN, SPLICE JOIN, FILL, ALIGN CALENDAR) and functions (TIMESTAMP_FLOOR, TIMESTAMP_CEIL, VWAP, SPREAD, etc.).

### Apache Doris (MySQL plugin)
```xml
<driver id="apacheDoris"
        name="Apache Doris"
        class="com.mysql.cj.jdbc.Driver"
        default-port="9030"
        description="Apache Doris - Real-time analytical database">
```
**Status**: Basic SQL works. Stream Load needs HTTP API integration.

### Apache Pinot (Generic plugin)
```xml
<driver id="apache_pinot"
        name="Apache Pinot"
        class="org.apache.pinot.client.PinotDriver"
        default-port="8099">
```

### Couchbase (Generic plugin)
```xml
<driver id="couchbase"
        name="Couchbase"
        class="com.couchbase.client.jdbc.CouchbaseDriver"
        default-port="8093">
```

### InfluxDB v3 (Generic plugin)
```xml
<driver id="influxdb"
        name="InfluxDB"
        class="org.apache.arrow.adbc.driver.flightsql.FlightSqlDriver"
        default-port="8086">
```

---

## Newly Implemented Plugins

### Turso/LibSQL (dbear-turso)
**Status**: Implemented with full Platform API support.

Features:
- Database management (create, delete, list)
- Group management (create, delete, list)
- Replica management (add, remove, list)
- Branch management (create, delete, list)
- Token management (create, revoke)
- Usage statistics

Uses DBeaver's LibSQL JDBC driver for SQL queries and OkHttp for Turso Platform API.

### ScyllaDB Alternator (dbear-scylladb)
**Status**: Implemented with DynamoDB-compatible API.

Features:
- Table management (create, delete, describe, list)
- Item operations (get, put, update, delete)
- Query and Scan with filter expressions
- Batch operations (batchWriteItems, batchGetItems)

Uses AWS DynamoDB SDK v2 to connect to ScyllaDB's Alternator API.
