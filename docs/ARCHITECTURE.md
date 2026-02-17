# DBear Architecture - Driver Management & Connection Flow

## Overview

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                              Emacs (dbear.el)                               │
│  ┌─────────────┐  ┌─────────────┐  ┌─────────────┐  ┌─────────────────────┐ │
│  │ dbear-home  │  │dbear-connect│  │dbear-browser│  │   dbear-query       │ │
│  └──────┬──────┘  └──────┬──────┘  └──────┬──────┘  └──────────┬──────────┘ │
│         │                │                │                     │           │
│         └────────────────┴────────────────┴─────────────────────┘           │
│                                    │                                        │
│                            msgpack (async)                                  │
└────────────────────────────────────┼────────────────────────────────────────┘
                                     │
┌────────────────────────────────────┼────────────────────────────────────────┐
│                          Rust Core (dbear-core)                             │
│  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────────────────┐  │
│  │ Driver Registry │  │ Connection Mgr  │  │     DuckDB (Config)         │  │
│  │  - Native (Rust)│  │  - Pool         │  │  - Encrypted Config         │  │
│  │  - Java Bridge  │  │  - State        │  │  - Saved Connections        │  │
│  └────────┬────────┘  └────────┬────────┘  └─────────────────────────────┘  │
│           │                    │                                            │
│           └────────────────────┴────────────────────────────────────────────┤
│                                    │                                        │
│                    Thrift IPC (control + data)                              │
└────────────────────────────────────┼────────────────────────────────────────┘
                                     │
┌────────────────────────────────────┼────────────────────────────────────────┐
│                         Java Bridge (dbear-jdbc)                            │
│  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────────────────┐  │
│  │ Driver Manager  │  │ Plugin Loader   │  │   JDBC Connection Pool      │  │
│  │  - DBeaver XML  │  │  - Maven DL     │  │   - Metadata                │  │
│  │  - Driver Cache │  │  - Progress     │  │   - Query Execution         │  │
│  └─────────────────┘  └─────────────────┘  │   - Autocompletion          │  │
│                                            └─────────────────────────────┘  │
└─────────────────────────────────────────────────────────────────────────────┘
```

## 1. Driver Management

### 1.1 Driver Sources

| Source | Description | Examples |
|--------|-------------|----------|
| **Rust Native** | Built-in Rust drivers | DuckDB (via duckdb-rs) |
| **Java Bridge** | JDBC drivers via Java | PostgreSQL, MySQL, Oracle, etc. |

### 1.2 Driver Registry (Rust)

```rust
pub struct DriverRegistry {
    native_drivers: HashMap<String, NativeDriver>,
    java_drivers: HashMap<String, JavaDriverDescriptor>,
}

pub struct JavaDriverDescriptor {
    id: String,
    label: String,
    driver_class: String,
    sample_url: String,
    default_port: Option<u16>,
    maven_artifacts: Vec<MavenArtifact>,
    installed: bool,
}

pub struct MavenArtifact {
    group_id: String,
    artifact_id: String,
    version: String,
    downloaded: bool,
    path: Option<PathBuf>,
}
```

### 1.3 Driver Discovery Flow

```
1. Emacs requests: list_drivers
   ↓
2. Rust checks native drivers (DuckDB, etc.)
   ↓
3. Rust requests Java bridge: list_available_drivers
   ↓
4. Java parses DBeaver plugin.xml files
   ↓
5. Java returns driver list with installation status
   ↓
6. Rust merges and returns to Emacs
```

## 2. Connection Flow

### 2.1 New Connection

```
┌─────────┐     ┌──────────┐     ┌──────────┐     ┌──────────┐
│  Emacs  │────▶│   Rust   │────▶│   Java   │────▶│ Database │
└─────────┘     └──────────┘     └──────────┘     └──────────┘
     │               │                │                │
     │ 1. connect    │                │                │
     │──────────────▶│                │                │
     │               │ 2. check_driver│                │
     │               │───────────────▶│                │
     │               │                │                │
     │               │ 3. driver_status                │
     │               │◀───────────────│                │
     │               │                │                │
     │  [If driver not installed]     │                │
     │               │                │                │
     │ 4. driver_    │                │                │
     │    required   │                │                │
     │◀──────────────│                │                │
     │               │                │                │
     │ 5. confirm_   │                │                │
     │    download   │                │                │
     │──────────────▶│                │                │
     │               │ 6. download_   │                │
     │               │    driver      │                │
     │               │───────────────▶│                │
     │               │                │ (Maven DL)     │
     │ 7. progress   │ 8. progress    │                │
     │◀──────────────│◀───────────────│                │
     │               │                │                │
     │  [Driver ready]                │                │
     │               │                │                │
     │               │ 9. jdbc_connect│                │
     │               │───────────────▶│───────────────▶│
     │               │                │                │
     │               │10. connected   │                │
     │               │◀───────────────│◀───────────────│
     │               │                │                │
     │11. connected  │                │                │
     │◀──────────────│                │                │
```

### 2.2 Saved Connection

```
1. Emacs: connect_saved(id)
   ↓
2. Rust: Load from DuckDB (encrypted credentials)
   ↓
3. Rust: Check driver availability
   ↓
4. [If driver missing] → Download flow
   ↓
5. Rust → Java: Connect with credentials
   ↓
6. Return connection handle
```

## 3. Message Protocol

### 3.1 Emacs ↔ Rust (msgpack)

```
// Request: List available drivers
{
  "type": "list_drivers"
}

// Response
{
  "type": "drivers_list",
  "data": {
    "drivers": [
      {
        "id": "postgresql",
        "label": "PostgreSQL",
        "category": "sql",
        "source": "java",
        "installed": true,
        "default_port": 5432,
        "sample_url": "jdbc:postgresql://{host}:{port}/{database}"
      },
      {
        "id": "duckdb",
        "label": "DuckDB",
        "category": "sql",
        "source": "native",
        "installed": true
      }
    ]
  }
}

// Request: Connect
{
  "type": "connect",
  "data": {
    "id": "conn-123",
    "name": "My Database",
    "driver": "postgresql",
    "host": "localhost",
    "port": 5432,
    "database": "mydb",
    "user": "user",
    "password": "pass",
    "save_password": true
  }
}

// Response: Driver required
{
  "type": "driver_required",
  "data": {
    "driver_id": "postgresql",
    "artifacts": [
      {
        "group_id": "org.postgresql",
        "artifact_id": "postgresql",
        "version": "42.7.2",
        "size_bytes": 1024000
      }
    ],
    "total_size": 1024000
  }
}

// Request: Download driver
{
  "type": "download_driver",
  "data": {
    "driver_id": "postgresql"
  }
}

// Progress notification (async)
{
  "type": "download_progress",
  "data": {
    "driver_id": "postgresql",
    "artifact": "org.postgresql:postgresql",
    "downloaded": 512000,
    "total": 1024000,
    "percent": 50
  }
}
```

Emacs sends requests with a unique `request_id` over `stdin/stdout` using `msgpack`. Rust processes these requests concurrently in separate tasks and correlates asynchronous responses using the `request_id`, serializing them back to `stdout`. Requests for a single connection are serialized in Rust with an async lock to avoid concurrent JDBC operations on the same connection. The `DBEAR_RESPONSE_CHANNEL_SIZE` environment variable controls the buffer size for responses sent from Rust to Emacs. Per-connection serialization ensures that concurrent JDBC operations are prevented on the same connection.

### 3.2 Rust ↔ Java (Thrift over Unix socket)

Rust communicates with the Java Bridge via Apache Thrift, using a dedicated Unix socket per request and a bounded socket pool to allow concurrent processing. JDBC operations within the Java Bridge are synchronous, but Rust can initiate multiple concurrent requests up to a configurable concurrency cap. This design enables parallel operations across connections while preventing the Java process from being overwhelmed. The concurrency cap is set by `DBEAR_SOCKET_CONCURRENCY`, and the `DBEAR_SOCKET_POOL_SIZE` defines the number of reusable Thrift sockets. `DBEAR_QUERY_TIMEOUT_MS` sets the maximum duration for a query. The `cancel_inflight` test in `dbear-core/tests/cancel_inflight.rs` uses these environment variables to verify cancellation behavior, but the actual test is currently ignored. Generated Thrift bindings live under `dbear-core/src/generated/` and `dbear-jdbc/src/main/java/org/dbear/thrift/` and are updated via `scripts/generate-thrift.sh` whenever `thrift/dbear.thrift` changes.

```
// Example: Thrift service definition (IDL)
service JavaBridgeService {
    Response executeQuery(1: Request request)
    Response fetchMore(1: Request request)
    Response listDrivers(1: Request request)
    // ... other operations
}
```

## 4. Metadata Browser

### 4.1 Object Hierarchy (PostgreSQL example)

```
Connection
└── Database (Catalog)
    └── Schema
        ├── Tables
        │   └── Table
        │       ├── Columns
        │       ├── Constraints (PK, FK, Unique, Check)
        │       ├── Indexes
        │       └── Triggers
        ├── Views
        │   └── View
        │       ├── Columns
        │       └── Triggers
        ├── Materialized Views (PostgreSQL specific)
        │   └── Materialized View
        │       ├── Columns
        │       └── Indexes
        ├── Sequences
        ├── Functions/Procedures
        ├── Types
        └── Aggregates
```

### 4.2 Metadata Request Types

| Type | Description |
|------|-------------|
| `catalogs` | List databases/catalogs |
| `schemas` | List schemas in catalog |
| `tables` | List tables in schema |
| `views` | List views in schema |
| `materialized_views` | List materialized views (PG) |
| `columns` | List columns in table/view |
| `indexes` | List indexes on table |
| `constraints` | List constraints on table |
| `procedures` | List procedures/functions |
| `sequences` | List sequences |

## 5. Multiple Connection Management

### 5.1 Connection State

```rust
pub struct ConnectionState {
    id: String,
    name: String,
    driver: String,
    status: ConnectionStatus,
    created_at: DateTime<Utc>,
    last_used: DateTime<Utc>,
}

pub enum ConnectionStatus {
    Connected,
    Disconnected,
    Connecting,
    Error(String),
}
```

### 5.2 Connection Switching (Emacs)

```elisp
;; Active connections stored in hash table
(defvar dbear--active-connections (make-hash-table :test 'equal))

;; Current connection for each buffer
(defvar-local dbear--current-connection nil)

;; Switch connection
(defun dbear-switch-connection ()
  (interactive)
  (let* ((connections (dbear-list-connections))
         (selected (completing-read "Connection: " connections)))
    (setq dbear--current-connection selected)
    (dbear-refresh-browser)))
```

## 6. History Management (DuckDB)

### 6.1 Schema

```sql
CREATE TABLE connections (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    driver TEXT NOT NULL,
    host TEXT,
    port INTEGER,
    database TEXT,
    user TEXT,
    password_encrypted BLOB,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    last_used TIMESTAMP
);

CREATE TABLE query_history (
    id INTEGER PRIMARY KEY,
    connection_id TEXT REFERENCES connections(id),
    sql TEXT NOT NULL,
    executed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    duration_ms INTEGER,
    row_count INTEGER,
    error TEXT
);

CREATE TABLE sql_scripts (
    id INTEGER PRIMARY KEY,
    connection_id TEXT REFERENCES connections(id),
    name TEXT NOT NULL,
    path TEXT,
    content TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    last_used TIMESTAMP
);

CREATE INDEX idx_history_connection ON query_history(connection_id);
CREATE INDEX idx_history_time ON query_history(executed_at DESC);
CREATE INDEX idx_scripts_connection ON sql_scripts(connection_id);
```

## 7. Implementation Status

### Phase 1: Driver Management ✅
1. [x] Parse DBeaver plugin.xml files in Java
2. [x] Implement driver registry in Rust
3. [x] Add `list_drivers` API
4. [x] Implement Maven artifact download in Java
5. [x] Add download progress streaming

### Phase 2: Connection Flow ✅
1. [x] Add driver check before connect
2. [x] Implement driver download prompt in Emacs
3. [x] Add async download with progress UI
4. [x] Update connection wizard with dynamic driver list

### Phase 3: Metadata Browser ✅
1. [x] Implement full metadata API in Java
2. [x] Add PostgreSQL-specific objects (materialized views, etc.)
3. [x] Update browser UI with full hierarchy
4. [x] Add lazy loading for large schemas

### Phase 4: Multi-Connection ✅
1. [x] Implement connection switching UI
2. [x] Add connection indicator in mode line
3. [x] Support multiple query buffers per connection

### Phase 5: History & Scripts ✅
1. [x] Implement DuckDB history storage
2. [x] Add history browser UI
3. [x] Implement SQL script management
4. [ ] Add recent scripts to home screen
