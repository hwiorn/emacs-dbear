<p align="center">
  <img src="assets/logo.webp" alt="DBear Logo" width="200"/>
</p>

<h1 align="center">DBear</h1>

<p align="center">
  <strong>A modern SQL &amp; NoSQL database IDE for Emacs</strong><br/>
  Inspired by DBeaver and DataGrip — built with Emacs Lisp, Rust, and Java (PF4J).
</p>

<p align="center">
  <a href="https://github.com/hwiorn/emacs-dbear/releases/latest"><img src="https://img.shields.io/github/v/release/hwiorn/emacs-dbear?style=flat-square&color=blue" alt="Latest Release"/></a>
  <img src="https://img.shields.io/badge/Emacs-29%2B-7F5AB6?style=flat-square&logo=gnuemacs&logoColor=white" alt="Emacs 29+"/>
  <img src="https://img.shields.io/badge/Rust-Core%20%2B%20LSP-DEA584?style=flat-square&logo=rust&logoColor=black" alt="Rust"/>
  <img src="https://img.shields.io/badge/Java-21%20(PF4J)-ED8B00?style=flat-square&logo=openjdk&logoColor=white" alt="Java 21"/>
  <img src="https://img.shields.io/badge/Plugins-83%20(50%20SQL%20%2B%2033%20NoSQL)-2ea44f?style=flat-square" alt="83 Plugins"/>
</p>

---

## Live Demo (3-Pane IDE Workspace)

Captured directly from GNU Emacs running `dbear-layout.el`, `dbear-lsp.el`, `dbear-erd.el`, and `vtable`:

<p align="center">
  <img src="assets/demo.gif" alt="DBear 3-Pane IDE Workspace Live Capture in GNU Emacs" width="960"/>
</p>

- **3-Pane IDE Layout:** Collapsible Database Browser Sidebar (`25%`), tabbed Main Workspace (`SQL` / `TableDef` / `ERD`), and Bottom Result Panel (`35%` `vtable`)
- **LSP &amp; Schema-Aware Completions:** Built-in Rust SQL LSP + `completion-at-point` with table/column type annotations (`users.` → `id : bigint`, `email : varchar(255)`)
- **Quick Table Search &amp; Table View:** Temporary object search popup (`dbear-search-objects`), Table Definition (`Columns` / `Indexes` / `FKs`), and live orthogonal ASCII/SVG ERD
- **Per-Connection Sessions:** Each database connection maintains its own independent tabs, sidebar state, and closed-tab reopen history (`C-c w u`)

---

## Architecture

DBear separates UI responsiveness, systems/LSP performance, and broad JDBC/NoSQL driver compatibility into three clean tiers:

```mermaid
flowchart TB
    subgraph EMACS["Emacs UI Layer (lisp/ — Emacs 29+)"]
        direction LR
        UI_LAYOUT["dbear-layout.el<br/>3-Pane IDE &amp; Session Tabs"]
        UI_BROWSER["dbear-browser / tree<br/>magit-section Object Tree"]
        UI_QUERY["dbear-query / lsp<br/>SQL Editor, Params &amp; Eglot"]
        UI_RESULT["dbear-result / explain<br/>vtable Grid, Inline DML &amp; EXPLAIN"]
        UI_EXTRA["dbear-erd / nosql / ob-dbear<br/>ASCII &amp; SVG ERD, NoSQL, Org-Babel"]
    end

    subgraph RUST["Rust Core (dbear-core)"]
        direction LR
        R_CORE["Async Tokio Runtime<br/>Process &amp; Cursor Lifecycle"]
        R_LSP["Built-in SQL LSP<br/>sqlparser + sqlformat"]
        R_CFG["Encrypted Config Store<br/>DuckDB + AES-256-GCM"]
        R_NET["NetworkPath Tunneling<br/>Multi-hop SSH &amp; SOCKS/HTTP Proxy"]
    end

    subgraph JAVA["Java Bridge (dbear-jdbc — JDK 21)"]
        direction LR
        J_PF4J["PF4J Plugin Manager<br/>Hot-Reload Lifecycle"]
        J_MAVEN["Maven Driver Loader<br/>Auto-download to ~/.dbear/drivers/"]
        J_EXEC["JDBC Pool &amp; NoSQL Registry<br/>Metadata, Streaming Cursors, CRUD"]
    end

    subgraph PLUGINS["Plugin Ecosystem (83 Plugins)"]
        direction LR
        P_SQL["50 SQL Plugins (149 driver IDs)<br/>PostgreSQL, MySQL, MariaDB, Oracle,<br/>MSSQL, SQLite, DuckDB, ClickHouse, ..."]
        P_NOSQL["33 NoSQL Plugins<br/>MongoDB, Redis, Valkey, Neo4j, Cassandra,<br/>ScyllaDB, Milvus, Qdrant, Turso, DataStax"]
    end

    EMACS <-->|"Async MessagePack (stdin/stdout or SSH Remote)"| RUST
    RUST <-->|"Apache Thrift RPC (Unix Socket / Loopback)"| JAVA
    JAVA --> PLUGINS
```

### Layer Responsibilities

| Layer | Technology | Responsibilities |
|-------|------------|------------------|
| **Emacs UI** (`lisp/`) | Emacs Lisp (29+), `vtable`, `magit-section`, `transient`, `eglot` | 3-pane IDE layout, per-connection tab sessions, SQL/NoSQL editors, inline table editing, live ERD, Org-Babel, safety guardrails |
| **Rust Core** (`dbear-core/`) | Rust (Tokio, `sqlparser`, `sqlformat`, DuckDB, `rmp-serde`) | Async IPC broker, encrypted connection vault (AES-256-GCM), embedded SQL LSP server, multi-hop SSH & proxy chaining |
| **Java Bridge** (`dbear-jdbc/`) | Java 21, Apache Thrift, PF4J, Maven Resolver | Dynamic JDBC driver downloads on demand, PF4J hot-reloadable plugin host, cursor-paginated query execution, native NoSQL providers |
| **Plugins** (`dbear-plugins/`) | 50 SQL + 33 NoSQL PF4J JARs | Dialect metadata, driver descriptors, and native NoSQL protocol implementations |

> See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/PLUGINS.md](docs/PLUGINS.md) for deep technical details.

---

## Key Features

- **Unified 3-Pane IDE & Session Isolation:** Sidebar object browser, header-line tabbed main area (`Query`, `TableDef`, `ERD`), bottom `vtable` result panel, and per-connection workspaces with closed-tab reopen stack (`C-c w u`).
- **SQL Intelligence (Built-in Rust LSP):** Schema-aware completion, syntax diagnostics, statement-scoped hover info, dialect hints (PostgreSQL, MySQL, Oracle PL/SQL, DB2, MSSQL, SQLite, DuckDB, ClickHouse), and SQL formatting via `eglot` (with automatic `capf` fallback).
- **Interactive Data Grid & Safe Inline Editing:** Paginated `vtable` results with lazy fetch-more, column sorting/filtering, inline cell edit/insert/delete staging with SQL preview, BLOB inspection, lossless TSV/CSV/JSON/SQL-INSERT export, and safe read-only Watch mode.
- **SQL & NoSQL Coverage (83 Plugins):** 149 SQL driver IDs plus 35 NoSQL driver IDs (Document, Key-Value, Graph/Cypher, Wide-Column, Vector, Distributed SQL).
- **Live ERD Diagrams:** Crisp ASCII/Unicode box-drawing and SVG ERD views with orthogonal FK routing (`M-x dbear-erd-open`, `M-x dbear-erd-demo`).
- **Network Tunneling & Remote Mode:** Multi-hop SSH bastion chains (`SSH → SSH → DB`), SOCKS4/5 & HTTP proxy chaining, and Remote Execution mode (`dbear-remote.el`) running `dbear-core` + Java Bridge directly on a remote host over SSH/TRAMP.
- **Safety Guardrails & Org-Babel:** Per-connection environment profiles (`DEV`/`STAGING`/`PROD`), read-only mode, destructive DML confirmation, and `#+begin_src dbear` Org-Babel execution (`ob-dbear.el`).
- **Zero-Friction Binary Setup:** `M-x dbear-setup` downloads the direct native executable and `dbear-jdbc.jar` from GitHub Releases — no archive extraction tools required.

---

## Installation

### Requirements

- **Emacs 29.1+** (`vtable` and `eglot` built-in)
- **Java 21+** (runtime for `dbear-jdbc` and database plugins)
- Emacs packages: `magit-section` 3.3.0+ and `transient` 0.5.0+

### Emacs Configuration (`elpaca` / `use-package`)

```elisp
(use-package dbear
  :ensure (:host github
           :repo "hwiorn/emacs-dbear"
           :files ("lisp/*.el" "assets"))
  :defer t
  :commands (dbear dbear-home dbear-connect dbear-setup dbear-erd-demo)
  :custom
  (dbear-setup-auto-install t)
  (dbear-erd-prefer-ascii t))
```

### Automatic Binary Setup

Run `M-x dbear-setup` inside Emacs (or let `dbear-setup-auto-install` run automatically on first launch). DBear detects your OS/CPU architecture and downloads the direct executable binary and `dbear-jdbc.jar` into `~/.dbear/`:

| Platform | Architecture | Release Binary Asset |
|----------|--------------|----------------------|
| **Linux** | x86_64 | `dbear-x86_64-unknown-linux-gnu` |
| **Linux** | ARM64 | `dbear-aarch64-unknown-linux-gnu` |
| **macOS** | Intel (x86_64) | `dbear-x86_64-apple-darwin` |
| **macOS** | Apple Silicon (ARM64) | `dbear-aarch64-apple-darwin` |
| **Windows** | x86_64 | `dbear-x86_64-pc-windows-msvc.exe` |
| **Windows** | ARM64 | `dbear-aarch64-pc-windows-msvc.exe` |

> All release binaries are compiled with Parallel ThinLTO (`lto = "thin"`, `opt-level = 3`) and stripped symbols (`strip = "symbols"`).

### Building from Source

```bash
# 1. Build Rust core
cd dbear-core && cargo build --release && cd ..

# 2. Build Plugin API, plugins, and Java Bridge (JDK 21 + Maven 3.9+)
cd dbear-plugins
mvn -B -ntp -pl dbear-plugin-api -am install -DskipTests
mvn -B -ntp package -pl '!dbear-plugin-api' -DskipTests
cd ../dbear-jdbc
mvn -B -ntp package -DskipTests
```

---

## Supported Databases

| Category | Databases (Examples) |
|----------|----------------------|
| **SQL (50 plugins)** | PostgreSQL, TimescaleDB, CockroachDB, Redshift, Greenplum, MySQL, MariaDB, TiDB, StarRocks, Apache Doris, PolarDB-X, OceanBase, Oracle, SQL Server, Sybase/SAP ASE, SQLite, LibSQL, DuckDB, H2, ClickHouse, Snowflake, BigQuery, Databricks, Trino, Hive, Spark, DB2, SAP HANA, Firebird, Informix, Teradata, Cloudflare D1, GreptimeDB, GizmoSQL |
| **Document NoSQL** | MongoDB, DataStax Astra, CouchDB, ArangoDB, SurrealDB, OpenSearch, Elasticsearch, Meilisearch, Typesense, Vespa, CrateDB, Manticore Search, InfluxDB 2, DuckDB HTTP |
| **Key-Value NoSQL** | Redis, Valkey, KeyDB, DragonflyDB, Garnet, Kvrocks, Hazelcast, Apache Ignite |
| **Graph & Wide-Column** | Neo4j and FalkorDB (Cypher), Apache Cassandra (incl. AWS SigV4), ScyllaDB (Alternator API) |
| **Vector & Distributed SQL** | Milvus, Qdrant, Chroma, Weaviate, Vearch, Infinity, Redis Vector Sets, Redis/Valkey Search, Turso (Platform API) |

After `M-x dbear-setup`, run `M-x dbear-plugin-manager` and press `i` to install the plugin for your database. For example, install `http-search` for Meilisearch or Typesense.

Use `M-x dbear-nosql-connect-<driver>` for the NoSQL drivers. For example, `dbear-nosql-connect-redis-vectorset` uses Redis Vector Sets; `dbear-nosql-connect-redis-search` requires a Search module. These are not interchangeable. See [driver IDs, prerequisites, and write limits](docs/PLUGINS.md#additional-provider-contracts).

---

## Quick Keybindings

### Workspace & Tabs (`dbear-layout.el`)

| Keybinding / Command | Action |
|----------------------|--------|
| `C-c w n` (`dbear-layout-new-script`) | Open a new SQL script tab in the active session |
| `C-c w ]` / `C-c w [` (`dbear-layout-next-tab` / `prev-tab`) | Cycle across open tabs (`SQL`, `TableDef`, `ERD`) |
| `C-c w k` / `C-c w u` (`dbear-layout-close-tab` / `reopen-closed-tab`) | Close tab / restore most recently closed tab |
| `C-c w l` (`dbear-layout-list-tabs`) | Switch tab via completion |
| `M-x dbear-layout-focus-sidebar` / `main` / `bottom` | Move focus between the 3 panes |
| `M-x dbear-layout-toggle-sidebar` / `toggle-bottom` | Collapse or restore sidebar / bottom panel |
| `M-x dbear-layout-switch-session` | Switch between isolated per-connection sessions |

### Query Editor & Result Grid

| Keybinding | Context | Action |
|------------|---------|--------|
| `C-c C-c` | Query Editor | Execute statement at point or active region |
| `C-c C-b` | Query Editor | Execute entire buffer as sequential script |
| `C-c C-e` | Query Editor | Run `EXPLAIN` plan visualization |
| `C-c C-f` | Query Editor | Format SQL via Rust `sqlformat` |
| `e` / `C-c i` / `C-c d` | Result Grid | Stage a cell edit / insert / delete |
| `C-c p` / `C-c C-c` / `C-c C-k` | Result Grid | Preview staged SQL / submit changes / discard changes |
| `i` / `M-d` | Result Grid | Insert / delete immediately after confirmation (not staged) |
| `s` / `S` / `/` / `F` | Result Grid | Sort / clear sort / filter / clear filter |
| `x` / `g` | Result Grid | Export loaded rows (CSV, TSV, JSON, SQL) / refresh |

For SQL export, choose **x → SQL**. Select the current view or original rows when
filtered or sorted. If the source table cannot be inferred, enter the target
table name. Export writes UTF-8 INSERT statements; it never runs them.

The **Turso** NoSQL connection uses the management API. Run `SHOW DATABASES;`
in its editor to list database names. It does not forward arbitrary SQL to a database.

---

## Development & Verification

```bash
# Run full local CI (test/*.el suites, Elisp syntax, plugin XML, Rust tests)
./scripts/run-local-ci.sh

# Rust core tests & clippy
(cd dbear-core && cargo test --all-targets && cargo clippy --all-targets)

# Java bridge unit tests (JUnit 5)
(cd dbear-plugins && mvn -B -ntp -pl dbear-plugin-api -am install -DskipTests)
mvn -B -ntp -f dbear-jdbc/pom.xml test

# Optional SQLite roundtrip, after building the core, bridge and SQLite plugin.
# Place the SQLite JDBC driver in drivers/ and the SQLite plugin JAR in plugins/.
DBEAR_CORE_BIN="$PWD/dbear-core/target/release/dbear" \
DBEAR_JDBC_JAR="$PWD/dbear-jdbc/target/dbear-jdbc-0.4.0.jar" \
DBEAR_PLUGIN_PATH="$PWD/plugins" DBEAR_DRIVER_PATH="$PWD/drivers" \
emacs --batch -L lisp -l test/integration/dbear-sqlite-grid-test.el -f ert-run-tests-batch-and-exit
```

---

## Documentation

- [Architecture Overview](docs/ARCHITECTURE.md)
- [Plugin System & Driver Catalog](docs/PLUGINS.md)
- [NoSQL Support Guide](docs/NOSQL_PLAN.md)
- [SSH Tunnel & Proxy Chaining](docs/SSH_TUNNEL.md)
- [SQL LSP & Semantic Analysis](docs/LSP_SEMANTIC_ANALYSIS.md)
- [Changelog](CHANGELOG.md)

## License

MIT License — see [LICENSE](LICENSE) for details.
