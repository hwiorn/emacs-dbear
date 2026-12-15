<p align="center">
  <img src="assets/logo.webp" alt="DBear Logo" width="200"/>
</p>

<h1 align="center">DBear</h1>

<p align="center">
  <strong>A Modern Database Manager for Emacs</strong>
</p>

<p align="center">
  <em>Feature Complete - Active Development</em>
</p>

---

## Overview

DBear (/diːˈbɛər/) is a modern database management tool for Emacs, inspired by DBeaver and emacs-edbi. It provides a powerful, extensible, and user-friendly interface for database operations within Emacs.

### Workspace Layout & Navigation Demo

<p align="center">
  <img src="assets/demo.gif" alt="DBear 3-Pane IDE Workspace Navigation & Session Tabs Demo" width="900"/>
</p>

| Action | Keybinding / Command | Description |
|--------|----------------------|-------------|
| New SQL Script Tab | `C-c w n` (`dbear-layout-new-script`) | Open a new SQL script tab in the active session |
| Next / Previous Tab | `C-c w ]` / `C-c w [` (`dbear-layout-next-tab` / `prev-tab`) | Cycle across SQL, TableDef, and ERD tabs in the header-line tab bar |
| Close / Reopen Tab | `C-c w k` / `C-c w u` (`dbear-layout-close-tab` / `reopen-closed-tab`) | Close current tab and restore from per-session reopen history |
| Focus Panes | `M-x dbear-layout-focus-sidebar` / `main` / `bottom` | Move focus across Sidebar (25%), Main Tabs, and Bottom Result Panel (35%) |
| Toggle Panes | `M-x dbear-layout-toggle-sidebar` / `toggle-bottom` | Collapse or restore side/bottom panes for full-width grids |
| Switch Session | `M-x dbear-layout-switch-session` | Switch between isolated per-connection workspaces (independent tabs & sidebar) |

### Architecture

```
┌──────────────────┐      msgpack       ┌──────────────────┐      Thrift      ┌──────────────────┐
│                  │  (stdin/stdout)     │                  │   (IPC socket)   │                  │
│  Emacs (dbear.el)│◄──────────────────►│ dbear-core (Rust)│◄────────────────►│ Java Bridge      │
│                  │                    │                  │                  │ (JDBC + Plugins) │
└────────┬─────────┘                    └────────┬─────────┘                  └──────────────────┘
         │                                       │
         │  eglot (LSP)                          │ LSP Server
         └──────────────────────────────────────►│ (TCP:9257)
                                                 │ SQL Intelligence
```

Notes: Emacs requests include `request_id` for async correlation; Rust handles requests concurrently with per-connection serialization and uses a bounded socket pool for Thrift IPC. Concurrency and performance are configurable via environment variables: `DBEAR_SOCKET_CONCURRENCY` (max concurrent requests to Java Bridge), `DBEAR_SOCKET_POOL_SIZE` (Thrift socket pool size), `DBEAR_RESPONSE_CHANNEL_SIZE` (Rust-Emacs response queue buffer), `DBEAR_QUERY_TIMEOUT_MS` (query execution timeout), and `DBEAR_MSGPACK_CHUNK_ROWS` (rows per msgpack chunk for large result sets). Note that per-connection serialization in Rust prevents concurrent JDBC operations on the same connection. Thrift bindings are generated via `scripts/generate-thrift.sh` from `thrift/dbear.thrift`.

Example configuration:
```bash
export DBEAR_SOCKET_CONCURRENCY=8
export DBEAR_SOCKET_POOL_SIZE=8
export DBEAR_RESPONSE_CHANNEL_SIZE=128
export DBEAR_QUERY_TIMEOUT_MS=30000
export DBEAR_MSGPACK_CHUNK_ROWS=1000
export DBEAR_IPC_METRICS=1
```

Manual cancel test:
- `scripts/cancel-inflight/run.sh` starts a local Postgres container and runs the ignored `cancel_inflight` test.

### Key Features

- **Unified 3-Pane IDE Workspace & Session Tabs**: DBeaver-style sidebar/main/bottom layout (`dbear-layout.el`) with per-session multi-tab management, header-line tab bar, close & reopen history, and `M-x dbear-menu` transient command hub
- **65 Database Plugins (49 SQL + 16 NoSQL)**: 140+ SQL drivers synced with DBeaver `devel` (PostgreSQL, MySQL, MariaDB, SQLite, DuckDB/MotherDuck, ClickHouse, BigQuery, Snowflake, Databricks, Cloudflare D1, GreptimeDB, Timeplus, Manticore, PolarDB-X, TiDB Lake, YashanDB, etc.) + 16 NoSQL plugins (MongoDB, Redis, Valkey, DragonflyDB, KeyDB, Garnet, Kvrocks, Hazelcast, Ignite, Neo4j, Cassandra, ScyllaDB, Milvus, Qdrant, DataStax Astra, Turso)
- **Zero-Build Setup (`M-x dbear-setup`)**: Automatically downloads prebuilt `dbear` core binaries and `dbear-jdbc.jar` from GitHub Releases into `~/.dbear/`
- **Interactive ERD Viewer**: Aligned ASCII/text-first diagrams (with SVG toggle & Mermaid/PlantUML/DBML export), live DB schema loader (`M-x dbear-erd-open`), and N-hop neighborhood filter
- **Production Safety Guards**: Per-connection `dev`/`staging`/`prod` profiles, read-only enforcement, and destructive/unbounded SQL confirmation prompts
- **SQL Intelligence & Static Linter**: Schema-aware autocompletion, Flymake real-time anti-pattern lint (`dbear-lint.el`), `:param`/`${var}` substitution, built-in snippets, persistent bookmarks (`dbear-bookmarks.el`), query history browser (`dbear-history.el`), and latency benchmarking
- **Result Grid Power Tools**: Inline cell edit/insert/delete, FK follow (`G`), live watch mode (`T`), PII masking (`P`), column Calc stats (`=`), inline Unicode charts (`z`), in-memory pivot (`X`), JSONB viewer (`J`), and CSV/JSON/INSERT/Markdown export
- **DBA & Developer Productivity**: Schema & row-level Data Diff + sync SQL, full schema DDL export, CSV/JSON/DBeaver `data-sources.json` importers, mock data generator, 5-language model codegen (Rust/Go/TS/Python/Java), native backup/restore (`pg_dump`/`mysqldump`/`sqlite3`/`mongodump`), storage & unused-index inspector, cloud IAM token helpers (AWS/GCP/Azure), Org-Mode Babel (`ob-dbear.el`), and Evil keymaps (`dbear-evil.el`)
- **Network & Security**: Multi-hop SSH tunnels, SOCKS/HTTP proxies, SSL/TLS certs, and DuckDB + AES-256-GCM encrypted credential storage

## Supported Databases

| Category | Databases |
|----------|-----------|
| **Relational** | PostgreSQL, MySQL, MariaDB, SQLite, Oracle, SQL Server, DB2, Informix |
| **Cloud** | Amazon Redshift, Google BigQuery, Snowflake, Azure SQL |
| **Analytical** | ClickHouse, DuckDB, Trino, Presto, Apache Drill |
| **Time Series** | TimescaleDB, QuestDB, InfluxDB (via SQL) |
| **Embedded** | H2, HSQLDB, Derby, LibSQL |

See [docs/PLUGINS.md](docs/PLUGINS.md) for the full list of 130+ supported drivers.

## Installation

### Prerequisites

- Emacs 29.1+
- Rust 1.70+
- Java 21+
- Maven 3.9+

### Build Steps

```bash
# Clone the repository
git clone https://github.com/hwiorn/emacs-dbear.git
cd emacs-dbear

# Build Rust core
cd dbear-core && cargo build --release && cd ..

# Build Java bridge
cd dbear-jdbc && mvn package -DskipTests && cd ..

# Build plugins
cd dbear-plugins && mvn package -DskipTests && cd ..
```

### Emacs Configuration

```elisp
;; Add to your init.el
(add-to-list 'load-path "/path/to/emacs-dbear/lisp")
(require 'dbear)

;; Optional: Set binary paths if not in PATH
(setq dbear-core-binary-path "/path/to/emacs-dbear/dbear-core/target/release/dbear")
```

## Quick Start

### Connect to a Database

```
M-x dbear-connect
```

This opens the connection wizard (transient.el based):
- Press `p` for PostgreSQL
- Press `m` for MySQL/MariaDB
- Press `s` for SQLite
- Press `o` for other databases

### Query Editor

Once connected, press `c` in the browser to open a query editor:

| Keybinding | Action |
|------------|--------|
| `C-c C-c` | Execute query |
| `C-c C-e` | EXPLAIN query |
| `C-c C-a` | EXPLAIN ANALYZE |
| `C-c C-r` | Execute region |
| `C-c C-v` | Jump to result buffer |
| `C-c C-f` | Format SQL |
| `C-c C-k` | Clear buffer |
| `M-p/M-n` | Query history |

### Result Viewer

| Keybinding | Action |
|------------|--------|
| `n/p`, `j/k` | Navigate rows |
| `h/l`, `TAB/S-TAB` | Navigate columns |
| `SPC/RET` | View cell (JSON pretty-print) |
| `c` | Copy cell |
| `C` | Copy row (TSV) |
| `m` / `M` | Mark selection start / end |
| `w` / `W` | Copy selection (TSV / with headers) |
| `s` | Sort toggle (ASC→DESC→none) |
| `S` | Clear sort |
| `/` | Set local filter |
| `F` | Clear filter |
| `{` / `}`, `,` / `.` | Narrow / widen column |
| `<` / `>` | Previous / next page |
| `L` | Load more rows |
| `e` | Export (CSV/TSV/JSON) |
| `b` | Go to source (query editor/browser) |
| `g` | Refresh query |
| `?` | Help |
| `q` | Quit |

### Database Browser

| Keybinding | Action |
|------------|--------|
| `TAB` | Expand/collapse |
| `RET` | View table data |
| `SPC` | View definition |
| `g` | Refresh |

## SQL Intelligence

DBear includes a built-in LSP server for SQL intelligence:

- **Autocompletion**: Schema-aware suggestions for tables, columns, functions
- **Diagnostics**: Real-time SQL syntax validation
- **Hover**: Table and column information on hover
- **Formatting**: SQL beautification with configurable options

Supports 14 SQL dialects including PostgreSQL, MySQL, Oracle, DB2, SQLite, and more.

## Network Connectivity

DBear supports complex network paths for secure database access:

```
[Your Machine] → [SSH Jump 1] → [SSH Jump 2] → [Proxy] → [Database]
```

Configure via the connection wizard:
- Press `N` to configure network path
- Add SSH hops with `+`
- Add proxy hops with `p`

Supported:
- SSH tunnels (password, public key, agent)
- Multi-hop SSH (bastion chains)
- SOCKS4/SOCKS5/HTTP proxies (empty port becomes 0, default port 1080; status shows disabled when host missing or type is none)

## Plugin Manager

DBear includes a plugin manager for installing database drivers from GitHub Releases:

```
M-x dbear-plugin-manager
```

| Keybinding | Action |
|------------|--------|
| `i` | Install plugin |
| `d` | Uninstall plugin (creates backup) |
| `r` | Reinstall plugin |
| `U` | Update all plugins |
| `R` | Rollback to previous version |
| `b` | List available backups |
| `g` | Refresh plugin list |
| `?` | Show help menu |

Features:
- **Hot Reload**: Plugins load immediately without restarting the Java bridge
- **Automatic Backups**: Uninstall/update operations create backups for rollback
- **Version Management**: Track installed vs. available versions, update notifications

## Project Structure

```
emacs-dbear/
├── lisp/                        # Emacs Lisp
│   ├── dbear.el                 # Main entry point
│   ├── dbear-connect.el         # Connection wizard
│   ├── dbear-browser.el         # Database tree view
│   ├── dbear-query.el           # Query editor
│   ├── dbear-result.el          # Result viewer
│   ├── dbear-explain.el         # EXPLAIN visualization
│   ├── dbear-lsp.el             # LSP integration
│   └── dbear-error.el           # Error handling
├── dbear-core/                  # Rust core
│   └── src/
│       ├── lsp/                 # LSP server
│       ├── schema/              # Schema caching
│       └── config/              # Encrypted config store
├── dbear-jdbc/                  # Java JDBC bridge
└── dbear-plugins/               # 65 database plugins (49 SQL + 16 NoSQL)
```

## Documentation

| Document | Description |
|----------|-------------|
| [AGENTS.md](AGENTS.md) | Architecture & development roadmap |
| [CHANGELOG.md](CHANGELOG.md) | Release notes (`v0.2.0`, `v0.1.0`) |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Detailed architecture |
| [docs/PLUGINS.md](docs/PLUGINS.md) | Plugin system & driver list |
| [docs/QUERY_LANGUAGES.md](docs/QUERY_LANGUAGES.md) | SQL dialect support |

## Running Tests

```bash
# Full local CI (29 ERT suites + 52 Elisp syntax + 49 SQL XML + Rust Core)
./scripts/run-local-ci.sh

# Rust tests only
cd dbear-core && cargo test
```

## License

GPL-3.0

## Acknowledgments

- Inspired by [DBeaver](https://dbeaver.io/) and [emacs-edbi](https://github.com/kiwanami/emacs-edbi)
- Uses [Apache Thrift](https://thrift.apache.org/) for efficient IPC with cursor-based pagination
- Built with [Rust](https://www.rust-lang.org/), [Java](https://openjdk.org/), and [Emacs Lisp](https://www.gnu.org/software/emacs/)
