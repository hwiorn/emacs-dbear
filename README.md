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

- **Modern Emacs UI**: Uses vtable.el, magit-section, and transient.el
- **130+ Database Drivers**: PostgreSQL, MySQL, SQLite, Oracle, DB2, and more via 42 JDBC plugins
- **SQL Intelligence**: Schema-aware autocompletion, syntax validation, hover info via built-in LSP
- **Query EXPLAIN Visualization**: Tree-based query plan display with cost highlighting
- **Network Connectivity**: SSH tunnels (multi-hop), SOCKS/HTTP proxies, flexible path chaining
- **Encrypted Configuration**: Secure credential storage using DuckDB + AES-256-GCM
- **Large Dataset Support**: Pagination, lazy loading, optimized sorting for 5000+ rows
- **Error Recovery**: Categorized errors with context-aware recovery suggestions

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
└── dbear-plugins/               # 42 database plugins
```

## Documentation

| Document | Description |
|----------|-------------|
| [AGENTS.md](AGENTS.md) | Architecture & development roadmap |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Detailed architecture |
| [docs/PLUGINS.md](docs/PLUGINS.md) | Plugin system & driver list |
| [docs/QUERY_LANGUAGES.md](docs/QUERY_LANGUAGES.md) | SQL dialect support |

## Running Tests

```bash
# Rust tests
cd dbear-core && cargo test

# Emacs tests
emacs --batch -L lisp -L test -l dbear-test.el -f ert-run-tests-batch-and-exit
```

## License

GPL-3.0

## Acknowledgments

- Inspired by [DBeaver](https://dbeaver.io/) and [emacs-edbi](https://github.com/kiwanami/emacs-edbi)
- Uses [Apache Thrift](https://thrift.apache.org/) for efficient IPC with cursor-based pagination
- Built with [Rust](https://www.rust-lang.org/), [Java](https://openjdk.org/), and [Emacs Lisp](https://www.gnu.org/software/emacs/)
