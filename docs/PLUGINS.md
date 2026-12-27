# DBear Plugin System

## Overview

DBear uses a PF4J-based plugin architecture inspired by DBeaver, where **one plugin can support multiple database drivers**. This design reduces maintenance overhead and allows related databases to share common code.

**Current Status**:
- **Total Plugins**: 83 (50 SQL + 33 NoSQL; excludes the shared API)
- **SQL driver IDs**: 149 distinct (153 descriptors; four IDs also occur in a second plugin)
- **NoSQL driver IDs**: 35
- The counts describe the Maven reactor and plugin descriptors, not certification against every server version.

> **Note**: Following DBeaver's approach, JDBC drivers are NOT included as Maven dependencies.
> They are defined in `plugin.xml` and downloaded at runtime when needed.

---

## Architecture

### Before vs After Consolidation

```
Before (1:1 mapping - inefficient):
  81 plugins → 81 drivers
  dbear-plugin-postgresql/     → PostgreSQL only
  dbear-plugin-timescaledb/    → TimescaleDB only

After (1:N mapping - DBeaver-style):
  50 SQL plugins → 149 distinct JDBC driver IDs
  dbear-plugin-postgresql/     → PostgreSQL, TimescaleDB, YugabyteDB, 
                                  CockroachDB, Redshift, etc. (13 drivers)
  dbear-plugin-mysql/          → MySQL, MariaDB, StarRocks (5 drivers)
  dbear-plugin-generic/        → Informix, Teradata, Trino, etc. (54 drivers)
```

### Directory Structure

```
dbear-plugins/
├── pom.xml                           # Parent POM
├── dbear-plugin-api/                 # Core API
│   └── src/main/java/org/dbear/plugin/api/
│       ├── DriverInfo.java           # Driver metadata
│       ├── DriverProvider.java       # Driver interface
│       ├── DriverRegistry.java       # Runtime plugin.xml parser
│       └── MavenArtifact.java        # Maven dependency info
├── dbear-plugin-postgresql/          # PostgreSQL (13 drivers)
├── dbear-plugin-mysql/               # MySQL (5 drivers)
├── dbear-plugin-generic/             # Generic (54 drivers)
└── ... (83 runtime plugins total)
```

---

## Build Status

Run `mvn -B -ntp clean verify` in `dbear-plugins/` with JDK 21. SQL drivers such as `gizmosql` (Arrow JDBC, encrypted by default), `com_clickhouse` (HTTP, 8123), and `clickhouse_native` (TCP, 9000) are selected by ID. Two drivers may accept the same JDBC URL. DBear uses the selected driver for direct and pooled connections.

Following DBeaver's architecture:
- JDBC drivers are **NOT** Maven dependencies
- Drivers are defined in `plugin.xml` only
- Drivers are downloaded at **runtime** when user connects
- Custom Maven repositories supported (e.g., `https://maven.cubrid.org`)

### Key Plugins

| Plugin | Drivers | Examples |
|--------|---------|----------|
| dbear-plugin-postgresql | 13 | PostgreSQL, TimescaleDB, CockroachDB, Redshift |
| dbear-plugin-mysql | 5 | MySQL, MariaDB, StarRocks |
| dbear-plugin-mssql | 9 | SQL Server, Sybase, SAP ASE |
| dbear-plugin-generic | 54 | Informix, Teradata, Trino, Derby, HSQLDB |
| dbear-plugin-sqlite | 2 | SQLite, LibSQL |
| dbear-plugin-oracle | 1 | Oracle Database |
| dbear-plugin-snowflake | 1 | Snowflake |
| dbear-plugin-clickhouse | 3 | ClickHouse (legacy, HTTP, native TCP) |
| dbear-plugin-duckdb | 1 | DuckDB |
| ... | ... | 33 more plugins |

---

## NoSQL Plugins

**33 NoSQL plugins** support Document, Key-Value, Graph, Wide-Column, Vector, and Distributed SQL databases. Unlike SQL plugins which use JDBC, NoSQL plugins use native clients or HTTP APIs via the PF4J plugin system.

Drivers expose different subsets of their provider interfaces. Unsupported operations should return an error, not silently fall back to another protocol.

### NoSQL Plugin List

| Plugin | Category | Driver | Notes |
|--------|----------|--------|-------|
| dbear-mongodb | Document | mongodb-driver-sync 5.3.1 | MongoDB |
| dbear-datastax | Document | Stargate SDK 2.3.7 | DataStax Astra (Document API) |
| dbear-redis | Key-Value | jedis 5.2.0 | Redis |
| dbear-valkey | Key-Value | valkey-java 5.3.0 | Valkey (Redis fork) |
| dbear-keydb | Key-Value | jedis 5.2.0 | KeyDB (Redis-compatible) |
| dbear-dragonfly | Key-Value | jedis 5.2.0 | DragonflyDB (Redis-compatible) |
| dbear-garnet | Key-Value | jedis 5.2.0 | Microsoft Garnet (Redis-compatible) |
| dbear-kvrocks | Key-Value | jedis 5.2.0 | Apache Kvrocks (Redis-compatible) |
| dbear-hazelcast | Key-Value | hazelcast 5.5.0 | Hazelcast (embedded) |
| dbear-ignite | Key-Value | ignite-core 2.16.0 | Apache Ignite (embedded) |
| dbear-neo4j | Graph | neo4j-java-driver 5.27.0 | Neo4j |
| dbear-cassandra | Wide-Column | java-driver-core 4.18.1 | Cassandra + AWS SigV4 auth |
| dbear-scylladb | Wide-Column | AWS SDK DynamoDB v2 | ScyllaDB (Alternator API) |
| dbear-milvus | Vector | milvus-sdk-java 2.4.8 | Milvus |
| dbear-qdrant | Vector | qdrant-client 1.12.0 | Qdrant |
| dbear-turso | Distributed SQL | OkHttp 4.12.0 | Turso (Platform API) |

### Additional provider contracts

Open `M-x dbear-nosql-connect-<driver>` using the driver ID below, not the module name. HTTP credentials belong in the credential fields, never in the URL. Use HTTPS or a trusted TLS terminator; for keyed gRPC/Redis connections enable TLS. Each service must have its required schema or module before writes. These document adapters are not general-purpose SQL drivers.

| Module | Driver ID | Scope and write semantics |
|---|---|---|
| dbear-surrealdb | `surrealdb` | HTTP RPC, namespace and database. Use ordinary document fields as filters. |
| dbear-couchdb | `couchdb` | Existing database, collection `documents`. Writes respect revisions; bulk writes are bounded and may partially succeed. |
| dbear-arangodb | `arangodb` | Existing database and document collection; use `_key`. |
| dbear-document-search | `elasticsearch-doc`, `opensearch-doc` | Concrete index, not an alias, in logical database `default`. Exact `_id` and access to index alias metadata are required for mutations. |
| dbear-http-search | `meilisearch`, `typesense` | One ID per operation. Typesense requires a collection schema. Meilisearch checks for duplicate IDs before writing; concurrent clients can still race. |
| dbear-influxdb | `influxdb2` | Organization, token and bucket. Only DBear-managed numeric points: `id`, UTC `timestamp` and `value`. Edits and deletions target one ID and timestamp. |
| dbear-cratedb | `cratedb-http` | HTTP SQL on `doc`, existing two-column table: `id TEXT PRIMARY KEY, title TEXT`. |
| dbear-duckdb-http | `duckdb-http` | Neb-specific HTTPS `POST /query` with a bearer token, not a DuckDB file. Existing table in `main`: `id VARCHAR PRIMARY KEY, title VARCHAR`. |
| dbear-manticore-http | `manticore-http` | Existing table; positive numeric `_id`. Edit integer attributes, not full-text fields. |
| dbear-vespa | `vespa` | Use an anonymous endpoint or an HTTPS Basic gateway for a deployed document type and namespace. Exact `_id` only; no schema deployment. |
| dbear-falkordb | `falkordb` | Graph name required. Use Cypher with scalar return fields; no nested node values or parameter binding. |
| dbear-chroma | `chroma` | Chroma v2 tenant and database. Username plus password selects Basic; token alone selects Chroma token authentication. Smaller distance is closer. |
| dbear-weaviate | `weaviate` | REST vector search, class name starting uppercase, UUID IDs, native distance score. |
| dbear-vearch | `vearch` | Existing database. FLAT index with L2 or inner product; regular inserts pre-check IDs but do not lock other writers. |
| dbear-infinity | `infinity` | Existing database and DBear-managed vector table. Insert first; upsert edits existing IDs without deleting and reinserting. |
| dbear-redis-search | `redis-search` | Requires Redis/Valkey Search and scripting. Remove all members before dropping a DBear-owned collection. |
| dbear-redis-vectorset | `redis-vectorset` | Requires the Vector Set commands, not Search. Use cosine vectors. Remove all members before dropping a DBear-owned collection. |

Qdrant uses the gRPC port (normally 6334), not HTTP 6333. Use explicit `upsert` on this driver: it does not claim atomic insert-only support. For ScyllaDB CQL, use the Cassandra driver; the dedicated ScyllaDB plugin targets the Alternator API.

### NoSQL Provider Interfaces

| Interface | Operations | Used By |
|-----------|-----------|---------|
| DocumentProvider | find, insert, update, delete, aggregate, listDatabases, listCollections | MongoDB, DataStax |
| KeyValueProvider | get, set, delete, scan, ttl, expire, type | Redis, Valkey, KeyDB, DragonflyDB, Garnet, Kvrocks, Hazelcast, Ignite |
| GraphProvider | query, listLabels, listRelationshipTypes, CRUD nodes/relationships | Neo4j |
| WideColumnProvider | batch ops, TTL, lightweight transactions, prepared statements | Cassandra, ScyllaDB |
| VectorProvider | search, hybridSearch, insert, upsert, createCollection, createIndex | Milvus, Qdrant |

> 📖 **NoSQL Details**: See [NOSQL_PLAN.md](NOSQL_PLAN.md), [NOSQL_JAVA_BRIDGE_DESIGN.md](NOSQL_JAVA_BRIDGE_DESIGN.md), [NOSQL_INTERFACE_DESIGN.md](NOSQL_INTERFACE_DESIGN.md)

---

## Build Commands

```bash
# Build all plugins (with skip list)
./scripts/test-build-plugins.sh

# Or manually:
cd dbear-plugins
./mvnw clean compile -pl '!dbear-plugin-cubrid,!dbear-plugin-generic,!dbear-plugin-google_spanner,!dbear-plugin-hana,!dbear-plugin-hive'

# Build specific plugins
./mvnw compile -pl dbear-plugin-api,dbear-plugin-postgresql
```

---

## plugin.xml Format

Each plugin defines its drivers in `src/main/resources/plugin.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<dbear-plugin id="postgresql" version="0.1.0">
    <name>PostgreSQL</name>
    <description>PostgreSQL and compatible databases</description>

    <drivers>
        <driver id="postgres-jdbc"
                name="PostgreSQL"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="5432"
                default-database="postgres"
                default-user="postgres">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.4"/>
            <properties>
                <property name="loginTimeout" value="20"/>
            </properties>
        </driver>

        <driver id="postgres-timescale-jdbc"
                name="TimescaleDB"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="5432"
                categories="timeseries">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.4"/>
        </driver>
        
        <!-- More drivers... -->
    </drivers>
</dbear-plugin>
```

### Driver Attributes

| Attribute | Required | Description |
|-----------|----------|-------------|
| `id` | Yes | Unique driver identifier |
| `name` | Yes | Display name |
| `class` | Yes | JDBC driver class |
| `url-template` | Yes | JDBC URL template |
| `default-port` | No | Default connection port |
| `default-database` | No | Default database name |
| `default-user` | No | Default username |
| `categories` | No | Comma-separated categories |

---

## DriverRegistry API

```java
DriverRegistry registry = DriverRegistry.getInstance();

// Load drivers from plugin.xml
try (InputStream xml = getClass().getResourceAsStream("/plugin.xml")) {
    registry.loadFromPluginXml(xml, "postgresql");
}

// Get specific driver
Optional<DriverInfo> driver = registry.getDriver("postgres-jdbc");

// Get all drivers for a plugin
List<DriverInfo> pgDrivers = registry.getDriversForPlugin("postgresql");
// Returns: PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB, etc.

// Get all registered drivers
Collection<DriverInfo> allDrivers = registry.getAllDrivers();
// Returns: 149 distinct SQL driver IDs from 50 SQL plugins
```

---

## Key Consolidations

| Plugin | Drivers | Databases |
|--------|---------|-----------|
| **generic** | 54 | Informix, Teradata, NuoDB, Phoenix, Trino, Dremio, Ignite, Drill, Derby, HSQLDB, Presto, Solr, MonetDB, CrateDB, etc. |
| **postgresql** | 13 | PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB, Redshift, Materialize, EDB, Greenplum, Yellowbrick |
| **mssql** | 9 | SQL Server variants, Sybase jTDS, Sybase jConnect, SAP ASE |
| **mysql** | 5 | MySQL, MariaDB, StarRocks, NDB Cluster |
| **sqlserver** | 4 | SQL Server, Azure SQL, Babelfish, jTDS |
| **h2** | 3 | H2 Server, H2 Embedded, H2 Embedded V.2 |
| **clickhouse** | 3 | ClickHouse (legacy, HTTP, native TCP) |
| **sqlite** | 2 | SQLite, LibSQL |

---

## Scripts

| Script | Description |
|--------|-------------|
| `scripts/test-build-plugins.sh` | Build all plugins with skip list |
| `scripts/fix-release-versions.py` | Replace RELEASE versions with actual versions |
| `scripts/make-deps-optional.py` | Mark unavailable deps as optional |
| `scripts/extract-dbeaver-drivers.py` | Extract drivers from DBeaver plugins |
| `scripts/consolidate-plugins.py` | Consolidate plugins (1:N mapping) |

---

## Adding a New Driver

### To an Existing Plugin

1. Edit `plugin.xml` in the appropriate plugin
2. Add `<driver>` element with required attributes
3. Add Maven dependencies to `pom.xml` if needed
4. Rebuild: `./mvnw compile -pl dbear-plugin-<name>`

### Creating a New Plugin

1. Create directory `dbear-plugin-<name>/`
2. Create `pom.xml` with parent reference
3. Create `src/main/resources/plugin.xml`
4. Create Java classes (Plugin, DriverProvider, MetadataProvider)
5. Add module to parent `pom.xml`

---

## Version Mappings

Key JDBC driver versions (see `scripts/fix-release-versions.py` for full list):

| Driver | Version |
|--------|---------|
| PostgreSQL | 42.7.4 |
| MySQL Connector/J | 9.1.0 |
| SQLite | 3.47.1.0 |
| DuckDB | 1.1.3 |
| H2 | 2.3.232 |
| HSQLDB | 2.7.4 |
| Derby | 10.17.1.0 |
| ClickHouse | 0.7.1 |
| Trino | 465 |
| Presto | 0.289 |

---

## References

- [DBeaver Plugin Architecture](https://github.com/dbeaver/dbeaver/wiki)
- [PF4J - Plugin Framework for Java](https://pf4j.org/)
- [JDBC Driver Specification](https://docs.oracle.com/javase/8/docs/technotes/guides/jdbc/)
