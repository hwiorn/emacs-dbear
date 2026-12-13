# DBear Plugin System

## Overview

DBear uses a PF4J-based plugin architecture inspired by DBeaver, where **one plugin can support multiple database drivers**. This design reduces maintenance overhead and allows related databases to share common code.

**Current Status**:
- **Total Plugins**: 65 (49 SQL + 16 NoSQL)
- **Total SQL Drivers**: 130+
- **Total NoSQL Drivers**: 16
- **Successfully Building**: 58/58 (100%)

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
  42 plugins → 130 drivers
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
└── ... (42 plugins total)
```

---

## Build Status

**All 49 SQL plugins build successfully.** (See also: [NoSQL Plugins](#nosql-plugins) below)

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
| dbear-plugin-clickhouse | 2 | ClickHouse |
| dbear-plugin-duckdb | 1 | DuckDB |
| ... | ... | 33 more plugins |

---

## NoSQL Plugins

**16 NoSQL plugins** supporting Document, Key-Value, Graph, Wide-Column, Vector, and Distributed SQL databases. Unlike SQL plugins which use JDBC, NoSQL plugins use native Java drivers via the PF4J plugin system.

**All 16 NoSQL plugins build successfully.**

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
// Returns: 130 drivers from 42 plugins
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
| **clickhouse** | 2 | ClickHouse (Legacy), ClickHouse (New) |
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
