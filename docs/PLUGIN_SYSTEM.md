# DBear Plugin System

## Overview

DBear uses a PF4J-based plugin architecture inspired by DBeaver, where **one plugin can support multiple database drivers**. This design reduces maintenance overhead and allows related databases to share common code.

## Architecture

### Before vs After

```
Before (1:1 mapping - inefficient):
  81 plugins → 81 drivers
  dbear-plugin-postgresql/     → PostgreSQL only
  dbear-plugin-timescaledb/    → TimescaleDB only
  dbear-plugin-yugabytedb/     → YugabyteDB only

After (1:N mapping - DBeaver-style):
  42 plugins → 130 drivers
  dbear-plugin-postgresql/     → PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB,
                                  Redshift, Materialize, EDB, CrateDB, RisingWave,
                                  Greenplum, Yellowbrick, Google Cloud SQL (13 drivers)
  dbear-plugin-mysql/          → MySQL, MariaDB, StarRocks, NDB Cluster (5 drivers)
  dbear-plugin-generic/        → Informix, Teradata, Phoenix, Trino, Dremio, ... (54 drivers)
```

### Directory Structure

```
dbear-plugins/
├── pom.xml                           # Parent POM with all modules
├── dbear-plugin-api/                 # Core API
│   └── src/main/java/org/dbear/plugin/api/
│       ├── DriverInfo.java           # Driver metadata
│       ├── DriverProvider.java       # Driver interface
│       ├── DriverRegistry.java       # Runtime plugin.xml parser
│       ├── MavenArtifact.java        # Maven dependency info
│       └── MetadataProvider.java     # Database metadata interface
├── dbear-plugin-postgresql/          # PostgreSQL plugin (13 drivers)
│   ├── pom.xml
│   └── src/main/
│       ├── java/org/dbear/plugin/postgresql/
│       │   ├── PostgresqlPlugin.java
│       │   ├── PostgresqlDriverProvider.java
│       │   └── PostgresqlMetadataProvider.java
│       └── resources/
│           └── plugin.xml            # Driver definitions
├── dbear-plugin-mysql/               # MySQL plugin (5 drivers)
├── dbear-plugin-generic/             # Generic plugin (54 drivers)
└── ... (42 plugins total)
```

## plugin.xml Format

Each plugin defines its drivers in `src/main/resources/plugin.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<dbear-plugin id="postgresql" version="0.1.0">
    <name>PostgreSQL</name>
    <description>PostgreSQL and compatible databases</description>

    <drivers>
        <!-- Primary driver -->
        <driver id="postgres-jdbc"
                name="PostgreSQL"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="5432"
                default-database="postgres"
                default-user="postgres"
                icon="icons/postgresql_icon.png"
                categories="sql"
                description="PostgreSQL JDBC driver">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.2"/>
            <maven group="net.postgis" artifact="postgis-jdbc" version="2.5.0"/>
            <properties>
                <property name="loginTimeout" value="20"/>
                <property name="connectTimeout" value="20"/>
            </properties>
            <parameters>
                <parameter name="serverType" value="postgresql"/>
            </parameters>
        </driver>

        <!-- Compatible database: TimescaleDB -->
        <driver id="postgres-timescale-jdbc"
                name="TimescaleDB"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="5432"
                categories="timeseries">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.2"/>
            <parameters>
                <parameter name="serverType" value="timescale"/>
            </parameters>
        </driver>

        <!-- Compatible database: CockroachDB -->
        <driver id="postgres-cockroach-jdbc"
                name="CockroachDB"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="26257"
                default-database="system"
                default-user="root">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.2"/>
            <parameters>
                <parameter name="serverType" value="cockroach"/>
            </parameters>
        </driver>
    </drivers>
</dbear-plugin>
```

### Driver Attributes

| Attribute | Required | Description |
|-----------|----------|-------------|
| `id` | Yes | Unique driver identifier |
| `name` | Yes | Display name |
| `class` | Yes | JDBC driver class |
| `url-template` | Yes | JDBC URL template with placeholders |
| `default-port` | No | Default connection port |
| `default-database` | No | Default database name |
| `default-user` | No | Default username |
| `icon` | No | Icon path |
| `categories` | No | Comma-separated categories |
| `embedded` | No | Whether driver is embedded (no server) |
| `description` | No | Driver description |

### Child Elements

- `<maven>` - Maven dependency (group, artifact, version)
- `<properties>` - Default connection properties
- `<parameters>` - Driver-specific parameters

## DriverRegistry API

The `DriverRegistry` class parses plugin.xml at runtime:

```java
// Get singleton instance
DriverRegistry registry = DriverRegistry.getInstance();

// Load drivers from plugin.xml
try (InputStream xml = getClass().getResourceAsStream("/plugin.xml")) {
    registry.loadFromPluginXml(xml, "postgresql");
}

// Get specific driver
Optional<DriverInfo> driver = registry.getDriver("postgres-jdbc");

// Get all drivers for a plugin
List<DriverInfo> pgDrivers = registry.getDriversForPlugin("postgresql");
// Returns: PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB, Redshift, etc.

// Get all registered drivers
Collection<DriverInfo> allDrivers = registry.getAllDrivers();
// Returns: 130 drivers from 42 plugins

// Get driver count
int count = registry.getDriverCount();
```

## Key Consolidations

| Plugin | Drivers | Databases |
|--------|---------|-----------|
| **generic** | 54 | Informix, Teradata, NuoDB, Phoenix, Trino, Dremio, Ignite, Drill, Impala, Spark, Kyuubi, Derby, HSQLDB, Cache, IRIS, Ingres, Mimer, Virtuoso, Machbase, TDengine, DolphinDB, OrientDB, Presto, Solr, MonetDB, OmniSci, CrateDB, SQream, Calcite, Kylin, Teiid, ODBC, etc. |
| **postgresql** | 13 | PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB, Redshift, Materialize, EDB, CrateDB, RisingWave, Greenplum, Yellowbrick, Google Cloud SQL |
| **mssql** | 9 | SQL Server (various), Sybase jTDS, Sybase jConnect, SAP ASE |
| **mysql** | 5 | MySQL, MariaDB, StarRocks, NDB Cluster |
| **sqlserver** | 4 | SQL Server, Azure SQL, Babelfish, jTDS |
| **h2** | 3 | H2 Server, H2 Embedded, H2 Embedded V.2 |
| **clickhouse** | 2 | ClickHouse (Legacy), ClickHouse (New) |
| **sqlite** | 2 | SQLite, LibSQL |

## Scripts

### Extract Drivers from DBeaver

```bash
python3 scripts/extract-dbeaver-drivers.py
```

Parses DBeaver's Eclipse/OSGI plugin.xml files and generates DBear plugin.xml files.

### Consolidate Plugins

```bash
# Dry run - see what would change
python3 scripts/consolidate-plugins.py --dry-run

# Apply changes
python3 scripts/consolidate-plugins.py
```

Merges individual plugins into consolidated structure.

### Build Plugins

```bash
cd dbear-plugins

# Build all plugins
./mvnw clean compile

# Build specific plugins
./mvnw compile -pl dbear-plugin-api,dbear-plugin-postgresql

# Build and package
./mvnw clean package
```

## Adding a New Driver

### To an Existing Plugin

1. Edit `plugin.xml` in the appropriate plugin directory
2. Add `<driver>` element with required attributes
3. Add Maven dependencies if needed
4. Rebuild: `./mvnw compile -pl dbear-plugin-<name>`

### Creating a New Plugin

1. Create directory `dbear-plugin-<name>/`
2. Create `pom.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0
                             http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>org.dbear</groupId>
        <artifactId>dbear-plugins</artifactId>
        <version>0.1.0-SNAPSHOT</version>
        <relativePath>../pom.xml</relativePath>
    </parent>

    <artifactId>dbear-plugin-newdb</artifactId>
    <packaging>jar</packaging>
    <name>DBear Plugin - NewDB</name>

    <dependencies>
        <dependency>
            <groupId>org.dbear</groupId>
            <artifactId>dbear-plugin-api</artifactId>
            <version>${project.version}</version>
        </dependency>
        <dependency>
            <groupId>org.pf4j</groupId>
            <artifactId>pf4j</artifactId>
        </dependency>
        <!-- JDBC driver -->
        <dependency>
            <groupId>com.newdb</groupId>
            <artifactId>newdb-jdbc</artifactId>
            <version>1.0.0</version>
        </dependency>
    </dependencies>
</project>
```

3. Create `src/main/resources/plugin.xml`
4. Create Java classes:
   - `NewdbPlugin.java` - PF4J plugin class
   - `NewdbDriverProvider.java` - Driver provider
   - `NewdbMetadataProvider.java` - Metadata provider
5. Add module to parent `pom.xml`

## Future: SQL Dialect Support

### Current Status

The current plugin system focuses on **JDBC connectivity** - connecting to databases and executing queries. It does not yet include SQL dialect support for:

- SQL syntax highlighting
- Auto-completion of keywords, tables, columns
- SQL validation
- Database-specific SQL generation

### DBeaver's Approach

DBeaver implements SQL dialect support through:

1. **SQLDialect Interface** (`org.jkiss.dbeaver.model.sql.SQLDialect`)
   - Defines database-specific SQL syntax rules
   - Identifier quoting, string literals, comments
   - Reserved keywords, functions, data types
   - Query transformations (LIMIT, TOP, etc.)

2. **Database-specific Implementations**
   - `PostgreSQLDialect`, `MySQLDialect`, `OracleDialect`, etc.
   - Each defines keywords, functions, operators for that database

3. **SQL Parser** (JSQLParser + Antlr4)
   - Parses SQL for syntax validation
   - Enables intelligent auto-completion

### Planned DBear Implementation

For Emacs integration, we plan to leverage existing tools:

1. **sql-mode** - Emacs built-in SQL mode with basic highlighting
2. **Company/Corfu** - Completion frameworks
3. **LSP Integration** - Potential use of SQL Language Servers:
   - [sql-language-server](https://github.com/joe-re/sql-language-server)
   - [sqls](https://github.com/lighttiger2505/sqls)

The plugin system will provide:
- Database metadata (tables, columns, types) for completion
- Connection context for LSP servers
- Dialect hints for syntax highlighting

This is tracked as a future milestone.

## References

- [DBeaver Plugin Architecture](https://github.com/dbeaver/dbeaver/wiki)
- [PF4J - Plugin Framework for Java](https://pf4j.org/)
- [JDBC Driver Specification](https://docs.oracle.com/javase/8/docs/technotes/guides/jdbc/)
