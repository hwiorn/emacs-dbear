# DBear - Emacs Database Manager

## Project Overview

DBear is a modern database management tool for Emacs, inspired by DBeaver and emacs-edbi. It provides a powerful, extensible, and user-friendly interface for database operations within Emacs.

## Architecture

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                              Emacs (dbear.el)                               │
│  ┌─────────────┐  ┌─────────────┐  ┌─────────────┐  ┌─────────────────────┐ │
│  │ dbear-home  │  │dbear-connect│  │dbear-browser│  │   dbear-query       │ │
│  └──────┬──────┘  └──────┬──────┘  └──────┬──────┘  └──────────┬──────────┘ │
│         └────────────────┴────────────────┴─────────────────────┘           │
│                                    │ msgpack (async)                        │
└────────────────────────────────────┼────────────────────────────────────────┘
                                     │
┌────────────────────────────────────┼────────────────────────────────────────┐
│                          Rust Core (dbear-core)                             │
│  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────────────────┐  │
│  │ Driver Registry │  │ Connection Mgr  │  │     DuckDB (Config)         │  │
│  └────────┬────────┘  └────────┬────────┘  └─────────────────────────────┘  │
│           └────────────────────┴────────────────────────────────────────────┤
│                    Thrift IPC (all Rust ↔ Java ops)                         │
└────────────────────────────────────┼────────────────────────────────────────┘
                                     │
┌────────────────────────────────────┼────────────────────────────────────────┐
│                         Java Bridge (dbear-jdbc)                            │
│  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────────────────┐  │
│  │ Plugin Manager  │  │ Driver Loader   │  │   JDBC Connection Pool      │  │
│  │  (PF4J)         │  │  (Maven DL)     │  │   - Metadata                │  │
│  └─────────────────┘  └─────────────────┘  │   - Query Execution         │  │
│                                            └─────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────────────────┘
                                     │
         ┌───────────────────────────┼───────────────────────────┐
         │                           │                           │
         ▼                           ▼                           ▼
┌───────────────────┐    ┌───────────────────┐    ┌───────────────────┐
│  PostgreSQL Plugin │    │    MySQL Plugin   │    │   SQLite Plugin   │
│  (13 drivers)      │    │   (5 drivers)     │    │   (2 drivers)     │
└───────────────────┘    └───────────────────┘    └───────────────────┘
```

**IPC Protocol**: MessagePack for all inter-process communication
- **Emacs ↔ Rust**: msgpack over stdin/stdout
- **Rust ↔ Java**: msgpack over stdin/stdout (control) + Unix socket (database ops)
- **Large Data**: Thrift IPC with cursor-based pagination (fetch-more)

> 📖 **Detailed Architecture**: See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

---

## Components

### 1. Emacs UI Layer (dbear.el)

Modern Emacs UI using:
- **EIEIO** - Object-oriented class system
- **vtable.el** - Emacs 29+ table display
- **magit-section** - Collapsible tree view
- **transient.el** - Connection wizard

### 2. Rust Core (dbear-core)

Async runtime managing:
- Java process lifecycle
- Connection state
- Configuration storage (DuckDB + AES-256-GCM encryption)
- Driver registry

### 3. Java Bridge (dbear-jdbc)

JDBC connectivity via:
- PF4J plugin system
- Dynamic driver loading from Maven
- Thrift IPC with cursor-based result pagination

### 4. Plugin System (dbear-plugins)

**65 plugins supporting 140+ SQL databases + 16 NoSQL databases** using DBeaver-style architecture.

| Plugin Type | Count | Examples |
|-------------|-------|----------|
| **SQL Plugins** | 49 | PostgreSQL, MySQL, Oracle, SQL Server, SQLite, Cloudflare D1, GreptimeDB |
| **NoSQL Plugins** | 16 | MongoDB, Redis, Neo4j, Cassandra, Milvus, Turso, ScyllaDB, DataStax |

**SQL Plugin Examples**:
| Plugin | Drivers | Examples |
|--------|---------|----------|
| postgresql | 13 | PostgreSQL, TimescaleDB, CockroachDB, Redshift |
| mysql | 5 | MySQL, MariaDB, StarRocks |
| mssql | 9 | SQL Server, Sybase, SAP ASE |
| generic | 54 | Informix, Teradata, Trino, Derby, HSQLDB |
| sqlite | 2 | SQLite, LibSQL |

**NoSQL Plugin Examples**:
| Plugin | Category | Driver |
|--------|----------|--------|
| mongodb | Document | mongodb-driver-sync 5.3.1 |
| redis | Key-Value | jedis 5.2.0 |
| neo4j | Graph | neo4j-java-driver 5.27.0 |
| cassandra | Wide-Column | java-driver-core 4.18.1 + AWS SigV4 auth |
| milvus | Vector | milvus-sdk-java 2.4.8 |
| turso | Distributed SQL | OkHttp 4.12.0 (Platform API) |
| scylladb | Wide-Column | AWS SDK DynamoDB v2 (Alternator API) |
| datastax | Document | Stargate SDK 2.3.7 (Document API) |

**Build Status**: 65/65 plugins compile successfully (100%)

> 📖 **Plugin Details**: See [docs/PLUGINS.md](docs/PLUGINS.md)

---

## Project Structure

```
emacs-dbear/
├── AGENTS.md                    # This document (overview)
├── README.md                    # User documentation
├── lisp/                        # Emacs Lisp (52 files)
│   ├── dbear.el                 # Main entry point
│   ├── dbear-core.el            # Rust core process management
│   ├── dbear-eieio.el           # EIEIO class definitions
│   ├── dbear-faces.el           # Face definitions
│   ├── dbear-session.el         # Session management
│   ├── dbear-notify.el          # Notification system
│   ├── dbear-home.el            # Home screen
│   ├── dbear-connect.el         # Connection wizard
│   ├── dbear-connect-form.el    # Connection form widgets
│   ├── dbear-connect-hop-form.el # SSH hop configuration
│   ├── dbear-connections.el     # Connection state management
│   ├── dbear-browser.el         # Database browser
│   ├── dbear-tree.el            # Database tree view
│   ├── dbear-query.el           # Query editor
│   ├── dbear-result.el          # Result viewer
│   ├── dbear-explain.el         # EXPLAIN visualization
│   ├── dbear-tabledef.el        # Table definition viewer
│   ├── dbear-nosql.el           # NoSQL main module
│   ├── dbear-nosql-browser.el   # NoSQL database browser
│   ├── dbear-nosql-query.el     # NoSQL query editor
│   ├── dbear-nosql-result.el    # NoSQL result viewer
│   ├── dbear-nosql-completion.el # NoSQL autocompletion
│   ├── dbear-nosql-connect-form.el # NoSQL connection form
│   ├── dbear-lsp.el             # LSP/eglot integration
│   ├── dbear-error.el           # Error handling & recovery
│   ├── dbear-plugin.el          # Plugin manager UI
│   ├── dbear-remote.el          # Remote execution
│   └── dbear-widget.el          # Shared UI widgets
├── dbear-core/                  # Rust core
│   ├── Cargo.toml
│   └── src/
├── dbear-jdbc/                  # Java bridge
│   ├── pom.xml
│   └── src/
├── dbear-plugins/               # Database plugins (65 plugins: 49 SQL + 16 NoSQL)
│   ├── pom.xml
│   ├── dbear-plugin-api/        # Core plugin API
│   ├── dbear-plugin-postgresql/
│   ├── dbear-plugin-mysql/
│   └── ...
├── scripts/                     # Build & maintenance scripts
│   ├── extract-dbeaver-drivers.py
│   ├── fix-release-versions.py
│   └── test-build-plugins.sh
├── docs/                        # Detailed documentation (17 files)
│   ├── ARCHITECTURE.md          # Detailed architecture
│   ├── PLUGINS.md               # Plugin system documentation
│   ├── QUERY_LANGUAGES.md       # Query language support research
│   ├── LSP_IMPLEMENTATION_PLAN.md # LSP server implementation plan
│   ├── LSP_SEMANTIC_ANALYSIS.md # LSP semantic analysis details
│   ├── NOSQL_PLAN.md            # NoSQL support planning
│   ├── NOSQL_JAVA_BRIDGE_DESIGN.md # NoSQL Java Bridge design
│   ├── NOSQL_IMPLEMENTATION_PLAN.md # NoSQL implementation plan
│   ├── NOSQL_INTERFACE_DESIGN.md # NoSQL provider interfaces
│   ├── NOSQL_SPECIALIZED_FEATURES.md # NoSQL extended features
│   ├── NOSQL_TEST_STATUS.md     # NoSQL plugin test status
│   ├── SSH_TUNNEL.md            # SSH tunnel documentation
│   ├── THRIFT_MIGRATION.md      # Thrift migration guide
│   ├── METADATA_TREE.md         # Database metadata tree structure
│   ├── NEW_DATABASES_ANALYSIS.md # New database analysis
│   ├── DBEAVER_ANALYSIS.md      # DBeaver code analysis
│   └── DBEAVER_SQL_ANALYSIS.md  # DBeaver SQL analysis
└── test/                        # Tests
    └── dbear-test.el            # ERT tests
```

---

## Development Roadmap

### ✅ Milestone 1: Foundation (Complete)
- [x] Project structure (Rust, Java, Elisp)
- [x] MessagePack IPC (Emacs ↔ Rust ↔ Java)
- [x] Plugin system: 42 plugins, 130+ drivers
- [x] Build system: 42/42 plugins compile (DBeaver-style runtime driver loading)
- [x] Driver download flow (user confirmation → Maven download → auto-retry)

### ✅ Milestone 2: Core Connectivity (Complete)
- [x] SQLite driver integration & end-to-end test
- [x] Basic query execution pipeline verification
- [x] Result display in Emacs (vtable)
- [x] Connection configuration storage (DuckDB encrypted)

### ✅ Milestone 3: UI Framework (Complete)
- [x] magit-section database tree
- [x] transient.el connection wizard
- [x] Query editor with SQL mode
- [x] Result viewer with pagination

### ✅ Milestone 4: Multi-Database Connectivity (Complete)
Verified connectivity for 8 database types with E2E testing.

- [x] Embedded databases: SQLite, H2, DuckDB
- [x] Server databases: PostgreSQL, MySQL, MariaDB, ClickHouse, MSSQL
- [x] JDBC driver compatibility fixes (DuckDB, ClickHouse, MSSQL)
- [x] Thrift IPC migration (replaced msgpack for Java bridge)

### ✅ Milestone 4.5: Network Connectivity (Complete)
Flexible network path chaining for secure database access.

- [x] SSH tunnel support (single hop)
- [x] Multi-hop SSH tunneling (bastion chains)
- [x] Proxy support (SOCKS4, SOCKS5, HTTP)
- [x] Unified NetworkPath system for complex chaining
- [x] Support for: `SSH → SSH → DB`, `Proxy → SSH → DB`, `SSH → Proxy → SSH → DB`
- [x] Emacs UI for network path configuration (N key in connection wizard)

### ✅ Milestone 5: Query Intelligence Research (Complete)
Research and plan LSP/language support for all database query languages.

#### Phase 1: Query Language Inventory
- [x] Categorize all 42 plugins by query language type
- [x] Document query language variants per database
- [x] Identify existing LSP servers and language tools

#### Phase 2: LSP Integration Architecture
- [x] Design pluggable LSP adapter interface
- [x] Implement custom Rust LSP server with sqlparser
- [x] Implement dbear-lsp.el with eglot integration
- [x] Schema sync via dbear/setSchema custom method

> 📖 **Details**: See [docs/QUERY_LANGUAGES.md](docs/QUERY_LANGUAGES.md)

### ✅ Milestone 6: SQL Intelligence (Core) - Complete
- [x] Schema-aware autocompletion (via Rust LSP server)
- [x] SQL syntax validation (via Rust LSP diagnostics)
- [x] SQL hover information (table/column details)
- [x] LSP server integration (TCP on port 9257)
- [x] Schema synchronization (fetch from DB → send to LSP)
- [x] Eglot integration with fallback to completion-at-point
- [x] SQL formatting/beautification (via sqlformat crate)
- [x] Query explain/analysis visualization (via dbear-explain.el)

### ✅ Milestone 7: Extended SQL Dialects - Complete
Improved semantic analysis for databases with limited sqlparser support.

- [x] Oracle PL/SQL keywords and functions (150+ keywords, 100+ functions)
- [x] DB2 syntax improvements (FETCH FIRST, WITH UR, special registers)
- [x] Dialect-specific completion enhancements for Oracle and DB2
- [x] Better error messages for unsupported syntax
  - Oracle: CONNECT BY, START WITH, PIVOT/UNPIVOT, MODEL, MATCH_RECOGNIZE
  - DB2: WITH UR/RR/CS, special registers
  - General: XMLTABLE, JSON_TABLE, FOR UPDATE OF

> 📖 **Details**: See [docs/LSP_SEMANTIC_ANALYSIS.md](docs/LSP_SEMANTIC_ANALYSIS.md)

### ✅ Milestone 8: NoSQL Support - Complete
NoSQL databases require native protocol implementations and different query language parsers.

#### Phase 1: Infrastructure (Complete)
- [x] Thrift NoSqlService with all operation types
- [x] Java Bridge NoSqlRequestHandler with provider registry
- [x] Rust NoSQL client integration
- [x] Plugin API interfaces (DocumentProvider, KeyValueProvider, GraphProvider, VectorProvider, WideColumnProvider)
- [x] Emacs UI layer (dbear-nosql.el, dbear-nosql-browser.el, dbear-nosql-query.el, dbear-nosql-result.el)

#### Phase 2: NoSQL Plugins (16 plugins implemented)
- [x] **Document**: MongoDB (mongodb-driver-sync 5.3.1), DataStax Astra (stargate-sdk 2.3.7)
- [x] **Key-Value**: Redis (jedis 5.2.0), Valkey (valkey-java 5.3.0)
- [x] **Key-Value (Redis-compatible)**: KeyDB, DragonflyDB, Garnet, Kvrocks (all using jedis 5.2.0)
- [x] **Key-Value (Embedded)**: Hazelcast (hazelcast 5.5.0), Apache Ignite (ignite-core 2.16.0)
- [x] **Graph**: Neo4j (neo4j-java-driver 5.27.0)
- [x] **Wide-Column**: Cassandra (java-driver-core 4.18.1 + AWS SigV4), ScyllaDB (AWS DynamoDB SDK v2)
- [x] **Vector**: Milvus (milvus-sdk-java 2.4.8), Qdrant (qdrant-client 1.12.0)
- [x] **Distributed SQL**: Turso (OkHttp 4.12.0 Platform API)

#### Phase 3: Java Bridge Implementation (Complete)
- [x] NoSqlRequestHandler with all operation handlers
- [x] Document operations (find, insert, update, delete, listDatabases, listCollections, aggregate)
- [x] Key-Value operations (get, set, delete, scan, ttl, expire, type)
- [x] Graph operations (listLabels, listRelationshipTypes, listPropertyKeys, query, createNode, createRelationship, getNode, getRelationship, updateNode, updateRelationship, deleteNode, deleteRelationship, countNodes, countRelationships)
- [x] Vector operations (listCollections, getCollectionInfo, createCollection, dropCollection, createIndex, dropIndex, insert, upsert, search, hybridSearch, delete)
- [x] Helper methods (getDocumentProvider, getKeyValueProvider, getGraphProvider, getVectorProvider)
- [x] Conversion methods for all result types

#### Phase 4: Advanced Features (Complete)
- [x] Connection options (SSL, auth mechanisms, timeouts)
- [x] MongoDB aggregation pipeline support
- [x] Vector sparse embedding support (hybrid dense+sparse search)
- [x] Vector index management (create/drop index with params)
- [x] Graph node/relationship CRUD operations
- [x] Cypher query execution in Emacs UI
- [x] Extended provider implementations for database-specific features:
  - MongoDB: GridFS, Transactions, Text/Geo Search, Indexes, Time Series Collections
  - Redis: Pub/Sub, Streams, Lua Scripting, Sorted Sets, HyperLogLog, Geospatial
  - Neo4j: Transactions, Batch Ops, Database Management, Indexes, Constraints, Query Explain/Profile
  - Milvus: Partitions, Collection Loading/Release, Flush, Query, Stats, Aliases
  - Qdrant: Payload Indexes, Scroll, Recommend, Snapshots, Count/Get Points
  - Cassandra: Batch Ops, TTL, Lightweight Transactions, Prepared Statements, Paging, Tracing, Cluster Info, AWS SigV4 Auth
  - Turso: Database/Group/Replica/Branch/Token Management, Usage Tracking (Platform API)
  - ScyllaDB: DynamoDB-compatible operations via Alternator API (Table/Item/Query/Batch)
  - DataStax: Document API operations (Namespace/Collection/Document/Schema Management)

#### Phase 5: Query Language Support (Research Complete)
- [x] **Cypher (Neo4j)**: Official LSP server available (`@neo4j-cypher/language-server`)
  - Install: `npm i -g @neo4j-cypher/language-server`
  - Run: `cypher-language-server --stdio`
  - Features: Syntax validation, autocompletion, error highlighting
- [ ] **MongoDB MQL**: No official LSP server (uses MCP for AI-assisted queries)
  - VS Code extension has built-in autocompletion
  - Natural language → MQL via LangChain integration

**Build Status**: All 16 NoSQL plugins compile successfully

> 📖 **Details**: See [docs/NOSQL_PLAN.md](docs/NOSQL_PLAN.md)

**Note**: Elasticsearch/OpenSearch work via JDBC SQL drivers (already supported).

### ✅ Milestone 9: Polish & Testing - Complete
Error handling, performance optimization, and documentation improvements.

- [x] Fixed config store tests (DuckDB temp file handling)
- [x] Error handling & recovery
  - [x] Created dbear-error.el with error categorization
  - [x] Pattern-based error classification (connection, auth, query, syntax, etc.)
  - [x] Context-aware recovery suggestions
  - [x] Error history tracking and logging
  - [x] Integrated into dbear-query.el (query failures)
  - [x] Integrated into dbear-connect.el (connection failures)
- [x] Performance optimization
  - [x] Large dataset threshold (5000 rows) for optimized handling
  - [x] Page-only sorting option for large datasets
  - [x] Progress reporters for CSV/JSON export
  - [x] Lazy loading support with backend fetch-more
  - [x] Auto-loading on scroll with debounced idle timer
- [x] Documentation updates
  - [x] Updated README.md with current features and usage
  - [x] Updated AGENTS.md with milestone completion

### ✅ Milestone 10: Remote Execution - Complete
Run DBear on remote servers for databases not accessible locally.

- [x] Remote execution module (`dbear-remote.el`)
  - [x] SSH-based process spawning for dbear-core
  - [x] Configurable remote host, port, identity file
  - [x] Remote installation check and status
  - [x] TRAMP auto-detection for seamless remote switching
- [x] Integration with dbear-core.el
  - [x] `dbear-core--start-remote` for SSH-based execution
  - [x] Automatic detection of remote vs local mode
- [x] Remote installation script (`scripts/install-remote.sh`)
  - [x] Copies dbear-core binary and dbear-jdbc.jar to remote
  - [x] Optional plugin installation (`--with-plugins`)
  - [x] Build-first option (`--build-first`)
  - [x] Java version verification on remote
- [x] Connection wizard integration
  - [x] Remote host configuration via `R` key
  - [x] Display current remote host status

**Use Cases**:
- Database only accessible from remote server (firewall/network)
- JDK not available locally but present on remote
- TRAMP-based remote project development

**Architecture**:
```
[Emacs] <--SSH stdin/stdout--> [Remote: dbear-core + Java Bridge] <--> [DB]
```

### ✅ Milestone 11: Plugin Manager - Complete
Plugin management system for installing/updating database drivers from GitHub Releases.

- [x] Plugin download from GitHub Releases
  - [x] `PluginDownloader.java` with GitHub API integration
  - [x] Automatic version detection and comparison
  - [x] Download with progress tracking
- [x] Plugin lifecycle management
  - [x] Install, uninstall, reinstall operations
  - [x] Automatic backup before uninstall/update
  - [x] Rollback to previous versions
  - [x] Update all plugins with dry-run preview
- [x] PF4J hot reload
  - [x] `loadPlugin()`, `unloadPlugin()`, `reloadPlugin()` in PluginManagerFactory
  - [x] Plugins load immediately without Java bridge restart
  - [x] Auto-reload after install/uninstall/update operations
- [x] Thrift API extensions
  - [x] `ReloadPluginRequest/Response`, `ReloadAllPluginsRequest/Response`
  - [x] Request types 21-22 for reload operations
- [x] Emacs UI (`dbear-plugin.el`)
  - [x] vtable-based plugin list with status colors
  - [x] Transient menu for all operations
  - [x] Keybindings: `i` install, `d` uninstall, `r` reinstall, `U` update all, `R` rollback
- [x] GitHub Actions CI/CD (`.github/workflows/release.yml`)
  - [x] Build all plugins on tag push
  - [x] Attach plugin JARs to GitHub Releases

**Plugin Manager Commands**:
| Command | Description |
|---------|-------------|
| `M-x dbear-plugin-manager` | Open plugin manager buffer |
| `M-x dbear-plugin-install` | Install a plugin |
| `M-x dbear-plugin-uninstall` | Uninstall a plugin |
| `M-x dbear-plugin-update-all` | Update all plugins |

**Plugin Manager Enhancements** (v0.1.1):
- Search functionality (`s` or `/` key)
- Status filter (`f` key): all, installed, available, update, local
- Local plugin discovery from `dbear-plugins/*/target/*.jar`
- Local plugin install (`L` key) to copy JAR to `~/.dbear/plugins/`

### ✅ Milestone 12: UI/UX Improvements - Complete
Bug fixes and usability improvements for the connection workflow.

- [x] Fixed msgpack alist encoding for nil values (test_connection error)
- [x] Fixed `:pool-properties` keyword error in connection
- [x] Home screen auto-refresh on core start/stop
- [x] Home screen auto-refresh on connection add/remove
- [x] Connection state change hooks (`dbear-connect--connection-added-hook`, `dbear-connect--connection-removed-hook`)
- [x] Driver download prompt on `DRIVER_NOT_INSTALLED` error
- [x] Use `~/.dbear/drivers/` as primary driver path (where downloaded drivers are stored)
- [x] Fixed race condition between response processing and UI refresh (deferred hooks)

**Driver Path Priority**:
1. `$DBEAR_DRIVER_PATH` environment variable
2. `~/.dbear/drivers/` (user downloaded drivers)
3. `<project>/drivers/` (development fallback)

---

## Quick Start

### Build

```bash
# Build Rust core
cd dbear-core && cargo build --release

# Build Java bridge
cd dbear-jdbc && mvn package -DskipTests

# Build plugins (skip unavailable deps)
cd dbear-plugins && ./scripts/test-build-plugins.sh
```

### Run

```bash
# Start DBear in Emacs
emacs -l lisp/dbear.el -f dbear
```

---

## Dependencies

### Emacs
- Emacs 29+ (vtable.el)
- magit-section, transient

### Rust
- tokio, rmp-serde, duckdb, ring, thrift

### Java
- PF4J, jackson-dataformat-msgpack, Apache Thrift

---

## Documentation Index

| Document | Description |
|----------|-------------|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Detailed architecture, message protocols, data flow |
| [docs/PLUGINS.md](docs/PLUGINS.md) | Plugin system, driver list, build status |
| [docs/QUERY_LANGUAGES.md](docs/QUERY_LANGUAGES.md) | Query language support research, LSP integration plan |
| [docs/DBEAVER_ANALYSIS.md](docs/DBEAVER_ANALYSIS.md) | DBeaver code analysis for reference |

---

## License

GPL-3.0
