# DBear Plugin System

## Overview

DBear uses a PF4J-based plugin architecture inspired by DBeaver, where **one plugin can support multiple database drivers**. This design reduces maintenance overhead and allows related databases to share common code.

**Current Status**:
- **Total Plugins**: 42
- **Total Drivers**: 130+
- **Successfully Building**: 37 (88%)
- **Skipped**: 5 (unavailable dependencies)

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

### Successfully Building (37 plugins)

| Plugin | Drivers | Status |
|--------|---------|--------|
| dbear-plugin-api | - | ✅ Core API |
| dbear-plugin-postgresql | 13 | ✅ PostgreSQL, TimescaleDB, etc. |
| dbear-plugin-mysql | 5 | ✅ MySQL, MariaDB, etc. |
| dbear-plugin-mssql | 9 | ✅ SQL Server variants |
| dbear-plugin-sqlite | 2 | ✅ SQLite, LibSQL |
| dbear-plugin-h2 | 3 | ✅ |
| dbear-plugin-clickhouse | 2 | ✅ |
| dbear-plugin-duckdb | 1 | ✅ |
| dbear-plugin-oracle | 1 | ✅ |
| dbear-plugin-snowflake | 1 | ✅ |
| ... | ... | ✅ 27 more plugins |

### Skipped Plugins (5)

| Plugin | Reason | Workaround |
|--------|--------|------------|
| dbear-plugin-cubrid | `cubrid-jdbc` not in Maven Central | Manual download |
| dbear-plugin-generic | Multiple proprietary drivers unavailable | Marked optional |
| dbear-plugin-google_spanner | `nl.topicus:spanner-jdbc` unavailable | Use official Google driver |
| dbear-plugin-hana | SAP HANA requires license | Manual download from SAP |
| dbear-plugin-hive | Complex dependency conflicts | Needs resolution |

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
