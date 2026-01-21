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
│                    msgpack (IPC) + Arrow Flight (data)                      │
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
- **Large Data**: Arrow Flight for efficient data transfer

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
- Arrow Flight server for large datasets

### 4. Plugin System (dbear-plugins)

**42 plugins supporting 130+ database drivers** using DBeaver-style architecture.

| Plugin | Drivers | Examples |
|--------|---------|----------|
| postgresql | 13 | PostgreSQL, TimescaleDB, CockroachDB, Redshift |
| mysql | 5 | MySQL, MariaDB, StarRocks |
| mssql | 9 | SQL Server, Sybase, SAP ASE |
| generic | 54 | Informix, Teradata, Trino, Derby, HSQLDB |
| sqlite | 2 | SQLite, LibSQL |

**Build Status**: 42/42 plugins compile successfully (100%)

> 📖 **Plugin Details**: See [docs/PLUGINS.md](docs/PLUGINS.md)

---

## Project Structure

```
emacs-dbear/
├── AGENTS.md                    # This document (overview)
├── README.md                    # User documentation
├── lisp/                        # Emacs Lisp
│   ├── dbear.el                 # Main entry point
│   ├── dbear-tree.el            # Database tree view
│   ├── dbear-connect.el         # Connection wizard
│   ├── dbear-query.el           # Query editor
│   └── dbear-result.el          # Result viewer
├── dbear-core/                  # Rust core
│   ├── Cargo.toml
│   └── src/
├── dbear-jdbc/                  # Java bridge
│   ├── pom.xml
│   └── src/
├── dbear-plugins/               # Database plugins (42 plugins)
│   ├── pom.xml
│   ├── dbear-plugin-api/        # Core plugin API
│   ├── dbear-plugin-postgresql/
│   ├── dbear-plugin-mysql/
│   └── ...
├── scripts/                     # Build & maintenance scripts
│   ├── extract-dbeaver-drivers.py
│   ├── fix-release-versions.py
│   └── test-build-plugins.sh
├── docs/                        # Detailed documentation
│   ├── ARCHITECTURE.md          # Detailed architecture
│   ├── PLUGINS.md               # Plugin system documentation
│   └── DBEAVER_ANALYSIS.md      # DBeaver code analysis
└── test/
    └── dbear-test.el            # ERT tests
```

---

## Development Roadmap

### ✅ Milestone 1: Foundation (Complete)
- [x] Project structure (Rust, Java, Elisp)
- [x] MessagePack IPC (Emacs ↔ Rust ↔ Java)
- [x] Plugin system: 42 plugins, 130+ drivers
- [x] Build system: 42/42 plugins compile (DBeaver-style runtime driver loading)

### ⏳ Milestone 2: Core Connectivity (In Progress)
- [ ] SQLite driver integration
- [ ] Basic query execution pipeline
- [ ] Result display in Emacs (vtable)
- [ ] Connection configuration storage

### 📋 Milestone 3: UI Framework
- [ ] magit-section database tree
- [ ] transient.el connection wizard
- [ ] Query editor with SQL mode
- [ ] Result viewer with pagination

### 📋 Milestone 4: Multi-Database Support
- [ ] PostgreSQL, MySQL integration
- [ ] Dynamic driver loading
- [ ] Arrow Flight for large results

### 📋 Milestone 5: Polish & Testing
- [ ] Comprehensive test suite
- [ ] Error handling
- [ ] Performance optimization
- [ ] Documentation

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
- tokio, rmp-serde, duckdb, ring, arrow-flight

### Java
- PF4J, jackson-dataformat-msgpack, Apache Arrow Flight

---

## Documentation Index

| Document | Description |
|----------|-------------|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Detailed architecture, message protocols, data flow |
| [docs/PLUGINS.md](docs/PLUGINS.md) | Plugin system, driver list, build status |
| [docs/DBEAVER_ANALYSIS.md](docs/DBEAVER_ANALYSIS.md) | DBeaver code analysis for reference |

---

## License

GPL-3.0
