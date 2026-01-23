# New Database Analysis

## Already Supported (No Action Needed)

| Database | Plugin | Notes |
|----------|--------|-------|
| ScyllaDB | dbear-cassandra | Cassandra-compatible, uses CQL |
| Amazon Keyspaces | dbear-cassandra | AWS managed Cassandra |
| Astra DB | dbear-cassandra | DataStax cloud Cassandra |
| DataStax | dbear-cassandra | Enterprise Cassandra |
| CockroachDB | dbear-plugin-postgresql | PostgreSQL wire protocol |
| TimescaleDB | dbear-plugin-postgresql | PostgreSQL extension |
| ClickHouse | dbear-plugin-clickhouse | Already has dedicated plugin |

## Recommended Additions

### 1. QuestDB (High Priority)
- **Type**: Time-series database
- **Protocol**: PostgreSQL wire protocol
- **JDBC**: `org.questdb:questdb-jdbc:1.0.0` (unofficial) or use PostgreSQL driver
- **Action**: Add to `dbear-plugin-postgresql` as new driver
- **Effort**: Low (PostgreSQL compatible)

### 2. Apache Doris (High Priority)
- **Type**: Analytical database
- **Protocol**: MySQL wire protocol
- **JDBC**: `org.apache.doris:doris-fe:2.0.0` or MySQL driver
- **Action**: Add to `dbear-plugin-mysql` as new driver
- **Effort**: Low (MySQL compatible)

### 3. Turso / LibSQL (Medium Priority)
- **Type**: Embedded database (SQLite fork)
- **Protocol**: SQLite compatible + HTTP API
- **JDBC**: `org.sqlite:sqlite-jdbc` works for local, HTTP needs custom
- **Action**: Already in `dbear-plugin-sqlite` as LibSQL driver
- **Effort**: Already done

### 4. Apache Pinot (Medium Priority)
- **Type**: Real-time OLAP
- **Protocol**: Custom + JDBC
- **JDBC**: `org.apache.pinot:pinot-jdbc-client:1.0.0`
- **Action**: Add to `dbear-plugin-generic`
- **Effort**: Low

### 5. Couchbase (Medium Priority)
- **Type**: Document/Key-Value database
- **Protocol**: N1QL (SQL-like) + native
- **JDBC**: `com.couchbase.client:couchbase-jdbc:1.0.0`
- **Action**: Add to `dbear-plugin-generic` or create new plugin
- **Effort**: Medium

### 6. InfluxDB (Medium Priority)
- **Type**: Time-series database
- **Protocol**: InfluxQL, Flux, SQL (v3)
- **JDBC**: `org.influxdb:influxdb-java` (v1/v2), Flight SQL (v3)
- **Action**: Create new plugin or add to generic
- **Effort**: Medium (different query languages per version)

### 7. Kuzu (Low Priority)
- **Type**: Embedded graph database
- **Protocol**: Cypher
- **JDBC**: No official JDBC driver
- **Action**: Would need NoSQL plugin like Neo4j
- **Effort**: High (native driver needed)

### 8. Apache Parquet (Low Priority)
- **Type**: File format, not database
- **Protocol**: N/A
- **Access**: Via DuckDB (`SELECT * FROM 'file.parquet'`)
- **Action**: Already supported via DuckDB
- **Effort**: None (use DuckDB)

### 9. chDB (Low Priority)
- **Type**: Embedded ClickHouse
- **Protocol**: ClickHouse SQL
- **JDBC**: No JDBC, Python-focused
- **Action**: Not feasible for Java bridge
- **Effort**: N/A

## Implementation Plan

### Phase 1: PostgreSQL/MySQL Compatible (Easy)
1. Add QuestDB driver to `dbear-plugin-postgresql`
2. Add Apache Doris driver to `dbear-plugin-mysql`

### Phase 2: Generic JDBC (Medium)
3. Add Apache Pinot to `dbear-plugin-generic`
4. Add Couchbase to `dbear-plugin-generic`

### Phase 3: Specialized (Hard)
5. InfluxDB plugin (if demand exists)
6. Kuzu NoSQL plugin (if demand exists)

## Driver Configurations

### QuestDB (PostgreSQL compatible)
```xml
<driver id="questdb" name="QuestDB" class="org.postgresql.Driver">
    <maven-artifact group="org.postgresql" artifact="postgresql" version="42.7.1"/>
    <default-port>8812</default-port>
    <url-template>jdbc:postgresql://{host}:{port}/{database}</url-template>
</driver>
```

### Apache Doris (MySQL compatible)
```xml
<driver id="doris" name="Apache Doris" class="com.mysql.cj.jdbc.Driver">
    <maven-artifact group="com.mysql" artifact="mysql-connector-j" version="8.3.0"/>
    <default-port>9030</default-port>
    <url-template>jdbc:mysql://{host}:{port}/{database}</url-template>
</driver>
```

### Apache Pinot
```xml
<driver id="pinot" name="Apache Pinot" class="org.apache.pinot.client.PinotDriver">
    <maven-artifact group="org.apache.pinot" artifact="pinot-jdbc-client" version="1.0.0"/>
    <default-port>8099</default-port>
    <url-template>jdbc:pinot://{host}:{port}</url-template>
</driver>
```
