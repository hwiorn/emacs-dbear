# Query Language Support Research

This document tracks the research and planning for query language intelligence across all DBear plugins.

## Overview

DBear supports 42 plugins with 130+ database drivers. Each database may use different query languages:

| Category | Query Language | Plugins |
|----------|---------------|---------|
| **SQL (ANSI)** | Standard SQL | Most RDBMS |
| **SQL Dialects** | PostgreSQL, MySQL, T-SQL, PL/SQL | postgresql, mysql, mssql, oracle |
| **NoSQL Query** | MongoDB Query, Elasticsearch DSL | elasticsearch |
| **Graph Query** | Cypher, Gremlin, SPARQL | (future) |
| **Time Series** | InfluxQL, Flux, PromQL | iotdb |
| **Big Data SQL** | HiveQL, SparkSQL, Presto SQL | hive, databricks, athena |

---

## Plugin Classification by Query Language

### 1. Standard SQL (ANSI SQL + Dialects)

| Plugin | Dialect | LSP Options | Notes |
|--------|---------|-------------|-------|
| postgresql | PostgreSQL | sqls, pgFormatter | PL/pgSQL support needed |
| mysql | MySQL | sqls, sql-language-server | |
| sqlite | SQLite | sqls | |
| mssql | T-SQL | sql-language-server | |
| sqlserver | T-SQL | sql-language-server | |
| oracle | PL/SQL | (commercial only) | Complex dialect |
| db2, db2_i, db2_zos | DB2 SQL | None known | IBM proprietary |
| h2, h2gis | H2 SQL | sqls (generic) | H2-specific functions |
| duckdb | DuckDB SQL | None | PostgreSQL-like |
| clickhouse | ClickHouse SQL | None | Unique syntax |
| snowflake | Snowflake SQL | None | ANSI + extensions |
| bigquery | BigQuery SQL | None | Google proprietary |
| athena | Presto SQL | None | AWS managed |
| databricks | Spark SQL | None | Databricks runtime |
| hive | HiveQL | None | Hadoop ecosystem |
| vertica | Vertica SQL | None | Analytics-focused |
| exasol | Exasol SQL | None | In-memory analytics |
| greenplum, cloudberry, greengage | PostgreSQL | sqls | PG-based MPP |
| tidb | MySQL | sqls | MySQL compatible |
| oceanbase | MySQL/Oracle | sqls | Dual mode |
| cockroachdb (via postgresql) | PostgreSQL | sqls | PG wire protocol |
| yugabytedb (via postgresql) | PostgreSQL | sqls | PG compatible |

### 2. NoSQL / Document Query

| Plugin | Query Language | LSP Options | Notes |
|--------|---------------|-------------|-------|
| elasticsearch | Elasticsearch Query DSL (JSON) | None | REST API based |
| open-distro-elasticsearch | OpenSearch Query DSL | None | Fork of ES |
| mongodb (future) | MongoDB Query Language | mongodb-language-server | JSON-like syntax |

### 3. Time Series Query

| Plugin | Query Language | LSP Options | Notes |
|--------|---------------|-------------|-------|
| iotdb | IoTDB SQL | None | Time series specific |
| timescaledb (via postgresql) | PostgreSQL + time functions | sqls | PG extension |
| influxdb (future) | InfluxQL / Flux | None | Two languages |

### 4. Graph Query (Future)

| Database | Query Language | LSP Options | Notes |
|----------|---------------|-------------|-------|
| Neo4j | Cypher | cypher-language-support | Most mature |
| JanusGraph | Gremlin | None | Apache TinkerPop |
| Amazon Neptune | Cypher/Gremlin/SPARQL | Varies | Multi-language |

### 5. Big Data / Analytics SQL

| Plugin | Query Language | LSP Options | Notes |
|--------|---------------|-------------|-------|
| hive | HiveQL | None | Hadoop SQL |
| databricks | Spark SQL | None | Delta Lake |
| athena | Presto SQL | None | Serverless |
| denodo | Denodo VQL | None | Data virtualization |
| generic (trino) | Trino SQL | None | Presto fork |
| generic (presto) | Presto SQL | None | Distributed SQL |

### 6. Specialized / Regional

| Plugin | Query Language | Notes |
|--------|---------------|-------|
| dameng | DM SQL | Chinese RDBMS |
| kingbase | KingbaseES SQL | Chinese RDBMS |
| gbase8s | GBase SQL | Chinese RDBMS |
| gaussdb | GaussDB SQL | Huawei |
| altibase | Altibase SQL | Korean RDBMS |
| cubrid | CUBRID SQL | Korean RDBMS |

---

## Available LSP Servers

### SQL LSP Servers

| Server | Language | Databases | Features | Maturity |
|--------|----------|-----------|----------|----------|
| **[sqls](https://github.com/sqls-server/sqls)** | Go | MySQL, PostgreSQL, SQLite3, MSSQL, H2, Vertica, BigQuery, Spanner | Completion, Hover, Diagnostics, Formatting | ⭐⭐⭐⭐ |
| **[sql-language-server](https://github.com/joe-re/sql-language-server)** | TypeScript | MySQL, PostgreSQL, SQLite3 | Completion, Lint | ⭐⭐⭐ |
| **[pgFormatter](https://github.com/darold/pgFormatter)** | Perl | PostgreSQL | Formatting only | ⭐⭐⭐⭐ |
| **[sqlfluff](https://github.com/sqlfluff/sqlfluff)** | Python | Many dialects | Linting, Formatting | ⭐⭐⭐⭐ |

### NoSQL / Specialized

| Server | Language | Target | Features | Maturity |
|--------|----------|--------|----------|----------|
| **[mongodb-language-server](https://github.com/mongodb-js/vscode)** | TypeScript | MongoDB | Completion, Validation | ⭐⭐⭐ |
| **[cypher-language-support](https://github.com/neo4j/cypher-language-support)** | TypeScript | Neo4j Cypher | Completion, Syntax | ⭐⭐⭐ |

---

## Recommended Architecture

### Option A: Single LSP with Dialect Switching

```
┌─────────────────────────────────────────────────────────────┐
│                        Emacs                                 │
│  ┌─────────────┐  ┌─────────────┐  ┌─────────────────────┐  │
│  │ lsp-mode    │  │   eglot     │  │  dbear-query-mode   │  │
│  └──────┬──────┘  └──────┬──────┘  └──────────┬──────────┘  │
│         └────────────────┴─────────────────────┘            │
│                          │                                   │
└──────────────────────────┼───────────────────────────────────┘
                           │ LSP Protocol
                           ▼
┌──────────────────────────────────────────────────────────────┐
│                    sqls (primary)                            │
│  ┌──────────┐  ┌──────────┐  ┌──────────┐  ┌──────────┐     │
│  │ MySQL    │  │ PostgreSQL│  │ SQLite   │  │ MSSQL    │     │
│  └──────────┘  └──────────┘  └──────────┘  └──────────┘     │
└──────────────────────────────────────────────────────────────┘
```

**Pros**: Simple, single process
**Cons**: Limited dialect support, no NoSQL

### Option B: Pluggable LSP Adapter (Recommended)

```
┌─────────────────────────────────────────────────────────────┐
│                        Emacs                                 │
│  ┌─────────────────────────────────────────────────────┐    │
│  │              dbear-lsp-adapter                       │    │
│  │  ┌─────────┐  ┌─────────┐  ┌─────────┐  ┌────────┐ │    │
│  │  │ SQL     │  │ MongoDB │  │ Cypher  │  │ Custom │ │    │
│  │  │ Adapter │  │ Adapter │  │ Adapter │  │ Adapter│ │    │
│  │  └────┬────┘  └────┬────┘  └────┬────┘  └───┬────┘ │    │
│  └───────┼────────────┼────────────┼───────────┼──────┘    │
└──────────┼────────────┼────────────┼───────────┼────────────┘
           │            │            │           │
           ▼            ▼            ▼           ▼
       ┌───────┐   ┌─────────┐  ┌────────┐  ┌─────────┐
       │ sqls  │   │ mongo-ls│  │cypher-ls│  │ custom  │
       └───────┘   └─────────┘  └────────┘  └─────────┘
```

**Pros**: Extensible, best-of-breed per language
**Cons**: More complex, multiple processes

### Option C: Hybrid (Java-based + External LSP)

```
┌─────────────────────────────────────────────────────────────┐
│                        Emacs                                 │
└──────────────────────────┬───────────────────────────────────┘
                           │
        ┌──────────────────┼──────────────────┐
        │                  │                  │
        ▼                  ▼                  ▼
┌───────────────┐  ┌───────────────┐  ┌───────────────┐
│ dbear-jdbc    │  │ sqls (LSP)    │  │ Other LSP     │
│ (Metadata)    │  │ (Completion)  │  │ (NoSQL)       │
│ - Tables      │  │ - Syntax      │  │               │
│ - Columns     │  │ - Formatting  │  │               │
│ - Functions   │  │ - Diagnostics │  │               │
└───────────────┘  └───────────────┘  └───────────────┘
```

**Pros**: Leverages existing Java metadata, accurate schema info
**Cons**: Coordination complexity

---

## Verified Database Connectivity (E2E Tested)

The following databases have been verified with full E2E testing:

| Database | Driver | Status | Notes |
|----------|--------|--------|-------|
| SQLite | sqlite | ✅ Verified | Embedded, file-based |
| H2 | h2 | ✅ Verified | Embedded, Java |
| DuckDB | duckdb | ✅ Verified | Embedded, analytics |
| PostgreSQL | postgresql | ✅ Verified | Docker tested |
| MySQL | mysql | ✅ Verified | Docker tested |
| MariaDB | mariadb | ✅ Verified | Docker tested |
| ClickHouse | clickhouse | ✅ Verified | Docker tested, compress=0 required |
| MSSQL | mssql | ✅ Verified | Docker tested, encrypt=false required |

---

## Implementation Plan

### Phase 1: Research & Inventory (Complete)
- [x] List all plugins and their query languages
- [x] Survey available LSP servers
- [x] Document architecture options
- [x] Verify core database connectivity (8 databases tested)
- [x] Evaluate sqls for SQL databases
- [ ] Evaluate mongodb-language-server for document DBs
- [x] Test LSP integration with Emacs (eglot)

### Phase 2: Core SQL Support (✅ Complete - Milestone 6)
- [x] Implement custom Rust LSP server with sqlparser
- [x] Implement dbear-lsp.el with eglot integration
- [x] Schema synchronization via dbear/setSchema custom method
- [x] Dialect switching based on connection (12+ dialects)
- [x] SQL syntax validation and diagnostics
- [x] Schema-aware completion (tables, columns, keywords)
- [x] Hover information for tables and columns
- [x] SQL formatting/beautification

### Phase 3: Extended SQL Dialects (✅ Complete - Milestone 7)
- [x] Improve Oracle PL/SQL support (150+ keywords, 100+ functions, CONNECT BY)
- [x] Improve DB2 syntax support (FETCH FIRST, WITH UR, special registers)
- [x] Better error messages for unsupported syntax
- [x] Dialect-specific completion enhancements for Oracle and DB2

### Phase 4: NoSQL Support (✅ Complete - Milestone 8)
- [x] MongoDB query language support (via Java Bridge plugin)
- [x] Redis commands support (via Java Bridge plugin)
- [x] Neo4j Cypher support (via Java Bridge plugin)
- [x] 16 NoSQL plugins implemented (MongoDB, Redis, Neo4j, Cassandra, Milvus, Qdrant, etc.)

**Note**: Elasticsearch and OpenSearch plugins use JDBC SQL drivers and work with the current Rust LSP server.

### Phase 5: Graph & Specialized
- [ ] Cypher (Neo4j) support
- [ ] Gremlin support
- [ ] Time series query languages

---

## Emacs Integration Options

### Option 1: lsp-mode

```elisp
(use-package lsp-mode
  :hook (dbear-query-mode . lsp-deferred)
  :config
  (lsp-register-client
   (make-lsp-client
    :new-connection (lsp-stdio-connection '("sqls"))
    :major-modes '(dbear-query-mode)
    :server-id 'sqls)))
```

### Option 2: eglot (Built-in Emacs 29+)

```elisp
(add-to-list 'eglot-server-programs
             '(dbear-query-mode . ("sqls")))
```

### Option 3: Custom Integration (Recommended for DBear)

```elisp
;; dbear-lsp.el - Custom LSP integration
(defun dbear-lsp--get-server-for-driver (driver)
  "Return LSP server command for DRIVER."
  (pcase driver
    ((or "postgresql" "mysql" "sqlite") '("sqls"))
    ("mongodb" '("mongodb-language-server"))
    ("neo4j" '("cypher-language-server"))
    (_ nil)))

(defun dbear-lsp-start ()
  "Start appropriate LSP server for current connection."
  (when-let* ((conn-id dbear-query--connection-id)
              (info (dbear-connect-get-active conn-id))
              (driver (alist-get 'driver info))
              (server (dbear-lsp--get-server-for-driver driver)))
    (eglot-ensure)))
```

---

## Priority Matrix

| Priority | Language | Plugins Affected | LSP Available | Effort |
|----------|----------|------------------|---------------|--------|
| **P0** | PostgreSQL SQL | postgresql, greenplum, cockroach, yugabyte | sqls ✅ | Low |
| **P0** | MySQL SQL | mysql, tidb, oceanbase | sqls ✅ | Low |
| **P0** | SQLite SQL | sqlite, duckdb | sqls ✅ | Low |
| **P1** | T-SQL | mssql, sqlserver | sql-language-server ✅ | Medium |
| **P1** | Elasticsearch DSL | elasticsearch | Custom needed | High |
| **P2** | PL/SQL | oracle | None free | High |
| **P2** | MongoDB Query | (future) | mongodb-ls ✅ | Medium |
| **P3** | Cypher | (future) | cypher-ls ✅ | Medium |
| **P3** | HiveQL | hive | None | High |
| **P3** | Spark SQL | databricks | None | High |

---

## Next Steps

1. ~~**Immediate**: Test sqls with PostgreSQL/MySQL/SQLite connections~~ ✅
2. ~~**Short-term**: Implement dbear-lsp.el with dialect switching~~ ✅
3. ~~**Medium-term**: Add schema sync from dbear-jdbc to LSP~~ ✅
4. ~~**Current**: Improve Oracle and DB2 dialect support (Milestone 7)~~ ✅
5. ~~**Long-term**: Evaluate NoSQL language support (Milestone 8)~~ ✅ (16 plugins implemented)

## Current Implementation

### Rust LSP Server (dbear-core/src/lsp/)

**Status**: ✅ **Complete** (Milestone 6)

DBear now uses a **custom Rust LSP server** instead of external tools like sqls. The server is built into the Rust core and provides:

| Feature | Status | Implementation |
|---------|--------|----------------|
| **SQL Parsing** | ✅ Complete | `sqlparser` crate with 12+ dialect support |
| **Syntax Validation** | ✅ Complete | `diagnostics.rs` - Real-time error detection |
| **Schema-aware Completion** | ✅ Complete | `completion.rs` - Tables, columns, keywords |
| **Hover Information** | ✅ Complete | `server.rs` - Table/column metadata |
| **SQL Formatting** | ✅ Complete | `formatter.rs` + `sqlformat` crate |
| **Dialect Support** | ⚠️ Partial | `dialect.rs` - See semantic analysis doc |

### Supported SQL Dialects (Full Support)

The Rust LSP server provides **full semantic analysis** for:

- PostgreSQL (and derivatives: TimescaleDB, YugabyteDB, CockroachDB, Greenplum)
- MySQL (and derivatives: MariaDB, TiDB, OceanBase, StarRocks)
- SQLite (and LibSQL)
- MS SQL Server (and Azure SQL, Sybase, SAP ASE)
- ClickHouse
- DuckDB
- BigQuery
- Snowflake
- Redshift
- Hive
- Databricks/Spark SQL

### Databases with Limited Support

These databases use `GenericDialect` and have basic support:

- Oracle (PL/SQL blocks not fully supported)
- DB2 (DB2-specific syntax limited)
- H2, Derby, HSQLDB (ANSI SQL works)
- Vertica, Exasol (PostgreSQL-like, mostly works)
- Regional databases (Dameng, Kingbase, GBase, GaussDB, Altibase, CUBRID)

> 📖 **Details**: See [LSP_SEMANTIC_ANALYSIS.md](LSP_SEMANTIC_ANALYSIS.md) for gap analysis

### dbear-lsp.el

Located at `lisp/dbear-lsp.el`, provides:

- **Automatic LSP connection** to Rust backend (TCP port 9257)
- **Schema synchronization** via `dbear/setSchema` custom LSP method
- **eglot integration** for Emacs 29+
- **completion-at-point fallback** when eglot unavailable
- **Dialect detection** based on database driver

Usage:
```elisp
;; Enable LSP in DBear query buffers
(require 'dbear-lsp)
(dbear-lsp-setup)

;; Or manually start LSP
M-x dbear-lsp-start
```

Requirements:
- Emacs 29+ (for eglot)
- Rust LSP server runs automatically with dbear-core

---

## References

- [sqls GitHub](https://github.com/sqls-server/sqls)
- [sql-language-server GitHub](https://github.com/joe-re/sql-language-server)
- [sqlfluff GitHub](https://github.com/sqlfluff/sqlfluff)
- [LSP Specification](https://microsoft.github.io/language-server-protocol/)
- [Emacs lsp-mode](https://emacs-lsp.github.io/lsp-mode/)
- [Emacs eglot](https://github.com/joaotavora/eglot)
