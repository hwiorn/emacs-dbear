# DBear Metadata Tree Architecture

## Overview

This document describes the extended metadata tree structure for DBear, inspired by DBeaver's database navigator.

## DBeaver-Style Tree Structure

```
Connection (DataSource)
├── Databases (Catalogs)
│   ├── database1
│   │   ├── Schemas
│   │   │   ├── public
│   │   │   │   ├── Tables
│   │   │   │   │   ├── users
│   │   │   │   │   │   ├── Columns
│   │   │   │   │   │   ├── Constraints
│   │   │   │   │   │   │   ├── Primary Keys
│   │   │   │   │   │   │   ├── Foreign Keys
│   │   │   │   │   │   │   ├── Unique Keys
│   │   │   │   │   │   │   └── Check Constraints
│   │   │   │   │   │   ├── Indexes
│   │   │   │   │   │   ├── Triggers
│   │   │   │   │   │   └── Partitions (if applicable)
│   │   │   │   │   └── orders
│   │   │   │   ├── Views
│   │   │   │   │   ├── active_users
│   │   │   │   │   └── Columns
│   │   │   │   ├── Materialized Views (PostgreSQL)
│   │   │   │   ├── Functions
│   │   │   │   ├── Procedures
│   │   │   │   ├── Sequences
│   │   │   │   ├── Types (User-defined)
│   │   │   │   └── Aggregates (PostgreSQL)
│   │   │   └── information_schema
│   │   ├── Event Triggers (PostgreSQL)
│   │   ├── Extensions (PostgreSQL)
│   │   ├── Foreign Data Wrappers (PostgreSQL)
│   │   ├── Publications (PostgreSQL - Logical Replication)
│   │   ├── Subscriptions (PostgreSQL - Logical Replication)
│   │   └── Storage
│   │       ├── Tablespaces
│   │       └── Data Files
│   └── postgres
│       └── ...
├── Roles / Users
│   ├── postgres (superuser)
│   ├── app_user
│   └── readonly_user
├── Administer (requires privileges)
│   ├── Sessions / Connections
│   ├── Locks
│   ├── Jobs (pg_cron, etc.)
│   └── Replication Slots
└── System Info
    ├── Access Methods
    ├── Casts
    ├── Collations
    ├── Conversions
    ├── Encodings
    ├── Event Triggers
    ├── Languages
    ├── Operators
    ├── Operator Classes
    └── Available Extensions
```

## Database-Specific Features

### PostgreSQL
- Event Triggers
- Extensions (pg_stat_statements, postgis, etc.)
- Foreign Data Wrappers
- Publications/Subscriptions (Logical Replication)
- Materialized Views
- Partitioned Tables
- Row-Level Security Policies

### MySQL/MariaDB
- Engines (InnoDB, MyISAM, etc.)
- Character Sets
- Events (Scheduled Tasks)
- Partitions

### SQL Server
- Filegroups
- Full-Text Catalogs
- Service Broker
- Linked Servers
- SQL Agent Jobs

### Oracle
- Tablespaces
- Database Links
- Directories
- Scheduler Jobs
- Materialized View Logs

## Metadata Categories

### 1. Structural Metadata (JDBC Standard)
Retrieved via `DatabaseMetaData`:
- `getCatalogs()` - Databases
- `getSchemas()` - Schemas
- `getTables()` - Tables, Views
- `getColumns()` - Columns
- `getPrimaryKeys()` - Primary Keys
- `getImportedKeys()` / `getExportedKeys()` - Foreign Keys
- `getIndexInfo()` - Indexes
- `getProcedures()` / `getFunctions()` - Stored Procedures/Functions
- `getUDTs()` - User-Defined Types

### 2. Extended Metadata (DB-Specific Queries)
Retrieved via custom SQL queries per database type:

#### PostgreSQL
```sql
-- Extensions
SELECT * FROM pg_extension;

-- Event Triggers
SELECT * FROM pg_event_trigger;

-- Roles
SELECT * FROM pg_roles;

-- Tablespaces
SELECT * FROM pg_tablespace;

-- Triggers
SELECT * FROM information_schema.triggers WHERE trigger_schema = ?;

-- Sequences
SELECT * FROM information_schema.sequences WHERE sequence_schema = ?;

-- Materialized Views
SELECT * FROM pg_matviews WHERE schemaname = ?;

-- Partitions
SELECT * FROM pg_partitioned_table;

-- Row-Level Security Policies
SELECT * FROM pg_policies;
```

#### MySQL
```sql
-- Engines
SHOW ENGINES;

-- Character Sets
SHOW CHARACTER SET;

-- Events
SELECT * FROM information_schema.EVENTS WHERE EVENT_SCHEMA = ?;

-- Triggers
SELECT * FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA = ?;
```

### 3. Administrative Metadata
- Active Sessions: `pg_stat_activity`, `SHOW PROCESSLIST`
- Locks: `pg_locks`, `SHOW ENGINE INNODB STATUS`
- Replication Status: `pg_stat_replication`, `SHOW SLAVE STATUS`

## Implementation Status

### Current State (as of Milestone 12)

The metadata tree is functional for the core structural metadata types.
All layers (Rust backend, Java bridge, EIEIO classes, tree sections) are implemented.

#### Backend (Rust `schema/provider.rs`)

Supports 15+ metadata types via `GetMetadataRequest`:

| Metadata Type | Backend | Notes |
|---------------|---------|-------|
| `catalogs` | :white_check_mark: | Databases/catalogs |
| `schemas` | :white_check_mark: | Schema namespaces |
| `tables` | :white_check_mark: | Regular tables |
| `views` | :white_check_mark: | Views |
| `materialized_views` | :white_check_mark: | PostgreSQL materialized views |
| `columns` | :white_check_mark: | Table/view columns |
| `indexes` | :white_check_mark: | Table indexes |
| `primary_keys` | :white_check_mark: | Primary key constraints |
| `foreign_keys` | :white_check_mark: | Foreign key constraints |
| `triggers` | :white_check_mark: | Table triggers |
| `procedures` | :white_check_mark: | Stored procedures/functions |
| `sequences` | :white_check_mark: | Sequences |
| `extensions` | :white_check_mark: | PostgreSQL extensions |
| `roles` | :white_check_mark: | Database roles/users |
| `tablespaces` | :white_check_mark: | Tablespaces |
| `sessions` | :white_check_mark: | Active sessions |
| `locks` | :white_check_mark: | Database locks |

#### Emacs EIEIO Classes (`dbear-eieio.el`)

All 15 entity types have full EIEIO class definitions with slots:

| Class | Slots | Factory |
|-------|-------|---------|
| `dbear-connection` | id, driver, host, port, database, user, state, databases | `dbear-make-connection` |
| `dbear-database` | schemas, default-schema | `dbear-make-database` |
| `dbear-schema` | tables, views, procedures, sequences, types | `dbear-make-schema` |
| `dbear-table` | table-type, columns, indexes, constraints, triggers, row-count, comment | `dbear-make-table` |
| `dbear-view` | columns, definition, materialized-p | `dbear-make-view` |
| `dbear-column` | data-type, sql-type, size, scale, nullable-p, primary-key-p, auto-increment-p, default-value, ordinal, comment | `dbear-make-column` |
| `dbear-index` | unique-p, primary-p, columns, index-type | `dbear-make-index` |
| `dbear-constraint` | constraint-type, columns, ref-table, ref-columns, check-clause | `dbear-make-constraint` |
| `dbear-trigger` | event, timing, definition | `dbear-make-trigger` |
| `dbear-procedure` | procedure-type, parameters, return-type, definition | `dbear-make-procedure` |
| `dbear-sequence` | start-value, increment, min-value, max-value, current-value | `dbear-make-sequence` |
| `dbear-extension` | version, schema, description | `dbear-make-extension` |
| `dbear-role` | superuser-p, can-login-p, create-db-p, create-role-p, inherit-p, connection-limit, valid-until | `dbear-make-role` |
| `dbear-tablespace` | location, owner, size | `dbear-make-tablespace` |
| `dbear-session` | pid, user, database, client-addr, state, query, query-start, backend-start | `dbear-make-session` |
| `dbear-lock` | pid, lock-type, mode, granted-p, relation, waiting-p | `dbear-make-lock` |
| `dbear-category` | category-type, items | `dbear-make-category` |

#### Tree Sections (`dbear-tree.el`)

All 15 magit-section classes are defined with rendering methods and icons
(unicode, nerd-font, text variants):

| Section Class | Icon Key | Rendering |
|---------------|----------|-----------|
| `dbear-connection-section` | `connection` | :white_check_mark: |
| `dbear-database-section` | `database` | :white_check_mark: |
| `dbear-schema-section` | `schema` | :white_check_mark: |
| `dbear-category-section` | `category` | :white_check_mark: |
| `dbear-table-section` | `table` | :white_check_mark: |
| `dbear-view-section` | `view` / `materialized` | :white_check_mark: |
| `dbear-column-section` | `column` / `column-pk` | :white_check_mark: |
| `dbear-index-section` | `index` | :white_check_mark: |
| `dbear-constraint-section` | `constraint` | :white_check_mark: |
| `dbear-trigger-section` | `trigger` | :white_check_mark: |
| `dbear-procedure-section` | `procedure` / `function` | :white_check_mark: |
| `dbear-sequence-section` | `sequence` | :white_check_mark: |
| `dbear-extension-section` | `extension` | :white_check_mark: |
| `dbear-role-section` | `role` | :white_check_mark: |
| `dbear-tablespace-section` | `tablespace` | :white_check_mark: |
| `dbear-session-section` | `session` | :white_check_mark: |
| `dbear-lock-section` | `lock` | :white_check_mark: |

#### Data Loading (`dbear-entity-load-children`)

| Entity | Loads | Status |
|--------|-------|--------|
| Connection | catalogs → databases | :white_check_mark: |
| Database | schemas | :white_check_mark: |
| Schema | tables, views, procedures, materialized_views, sequences, triggers | :white_check_mark: |
| Table | columns, indexes, primary_keys, foreign_keys | :white_check_mark: |
| View | columns | :white_check_mark: |
| Category(extensions) | extensions via lazy load | :white_check_mark: |
| Category(roles) | roles via lazy load | :white_check_mark: |
| Category(tablespaces) | tablespaces via lazy load | :white_check_mark: |
| Category(sessions) | sessions via lazy load | :white_check_mark: |
| Category(locks) | locks via lazy load | :white_check_mark: |
| Category(triggers) | triggers via lazy load at schema level | :white_check_mark: |
| Category(sequences) | sequences via lazy load at schema level | :white_check_mark: |

#### Tree Children (`dbear-object-children`)

| Entity | Children Returned | Status |
|--------|-------------------|--------|
| Connection | databases | :white_check_mark: |
| Database | schemas + Extensions/Roles/Tablespaces/Sessions/Locks categories | :white_check_mark: |
| Schema | Tables/Views/Procedures/Sequences/Triggers categories | :white_check_mark: |
| Table | Columns/Indexes/Constraints/Triggers categories | :white_check_mark: |
| View | columns | :white_check_mark: |
| Category | items | :white_check_mark: |

#### Browser Rendering (`dbear-browser.el`)

| Group | Rendered | Status |
|-------|----------|--------|
| Tables | :white_check_mark: | With column expansion |
| Views | :white_check_mark: | With names |
| Procedures | :white_check_mark: | With names |
| Sequences | :white_check_mark: | Via schema categories |
| Triggers | :white_check_mark: | Via schema categories |
| Extensions | :white_check_mark: | Under database node |
| Roles | :white_check_mark: | Under database node |
| Tablespaces | :white_check_mark: | Under database node |
| Sessions | :white_check_mark: | Under database node |
| Locks | :white_check_mark: | Under database node |

#### Browser Keybindings

| Key | Function | Status |
|-----|----------|--------|
| `RET` | Show table/view data | :white_check_mark: |
| `SPC` | Show DDL definition | :white_check_mark: |
| `c` / `C` | Open query editor | :white_check_mark: |
| `g` | Refresh | :white_check_mark: |
| `i` | Show entity properties | :white_check_mark: |
| `TAB` | Expand/collapse | :white_check_mark: |
| `?` | Help | :white_check_mark: |
| `H` | Go to home screen | :white_check_mark: |
| `q` | Quit | :white_check_mark: |

### Rendered Tree Structure

```
Connection [connected]
├── database1
│   ├── Schemas
│   │   ├── public
│   │   │   ├── Tables (N)
│   │   │   │   ├── users
│   │   │   │   │   ├── Columns (M)
│   │   │   │   │   ├── Indexes (K)
│   │   │   │   │   ├── Constraints (J)
│   │   │   │   │   └── Triggers (L)
│   │   │   │   └── orders
│   │   │   ├── Views (N)
│   │   │   ├── Procedures (N)
│   │   │   ├── Sequences (N)
│   │   │   └── Triggers (N)
│   │   └── information_schema
│   ├── Extensions (N)        ← lazy-loaded category
│   ├── Roles (N)             ← lazy-loaded category
│   ├── Tablespaces (N)       ← lazy-loaded category
│   ├── Sessions (N)          ← lazy-loaded category
│   └── Locks (N)             ← lazy-loaded category
└── database2
    └── ...
```

## Implementation Plan

### Phase 1: Core Metadata Extension (:white_check_mark: Complete)
1. ~~Extend `GetMetadataRequest` to support more metadata types~~
2. ~~Add database-specific metadata handlers in Java~~
3. ~~Update Rust schema types~~
4. ~~Update Emacs EIEIO classes~~

### Phase 2: Category Grouping (:white_check_mark: Complete)
1. ~~Add metadata category concept (Structural, Administrative, System)~~
2. ~~Implement lazy loading per category~~
3. ~~Add tree node grouping in Emacs UI~~

### Phase 3: Database-Specific Features (Partial)
1. PostgreSQL-specific metadata (extensions, roles, tablespaces) — :white_check_mark: via backend
2. MySQL-specific metadata — :white_check_mark: via JDBC standard calls
3. Plugin-based metadata providers — future enhancement

## API Design

### Thrift Schema Extension

```thrift
enum MetadataCategory {
    STRUCTURAL = 1,
    ADMINISTRATIVE = 2,
    SYSTEM = 3
}

struct GetMetadataRequest {
    1: required string connectionId,
    2: required string metadataType,
    3: optional string catalog,
    4: optional string schema,
    5: optional string table,
    6: optional MetadataCategory category
}

// New metadata types to support:
// - "catalogs" (databases)
// - "schemas"
// - "tables"
// - "views"
// - "materialized_views"
// - "columns"
// - "primary_keys"
// - "foreign_keys"
// - "unique_keys"
// - "check_constraints"
// - "indexes"
// - "triggers"
// - "functions"
// - "procedures"
// - "sequences"
// - "types"
// - "extensions"
// - "roles"
// - "tablespaces"
// - "sessions"
// - "locks"
// - "replication_slots"
```

### Rust Types

```rust
pub enum MetadataType {
    Catalog,
    Schema,
    Table,
    View,
    MaterializedView,
    Column,
    PrimaryKey,
    ForeignKey,
    UniqueKey,
    CheckConstraint,
    Index,
    Trigger,
    Function,
    Procedure,
    Sequence,
    UserType,
    Extension,
    Role,
    Tablespace,
    Session,
    Lock,
}

pub struct MetadataNode {
    pub node_type: MetadataType,
    pub name: String,
    pub parent_path: Vec<String>,
    pub properties: HashMap<String, String>,
    pub has_children: bool,
    pub children_loaded: bool,
}
```

## Tree Node Icons

| Node Type | Icon | Description |
|-----------|------|-------------|
| Connection | 🔌 | Database connection |
| Database | 🗄️ | Database/Catalog |
| Schema | 📁 | Schema namespace |
| Table | 📋 | Regular table |
| View | 👁️ | View |
| Materialized View | 📊 | Materialized view |
| Column | 📝 | Table/View column |
| Primary Key | 🔑 | Primary key constraint |
| Foreign Key | 🔗 | Foreign key constraint |
| Index | 📇 | Index |
| Trigger | ⚡ | Trigger |
| Function | ƒ | Function |
| Procedure | ⚙️ | Stored procedure |
| Sequence | 🔢 | Sequence |
| Extension | 🧩 | Extension/Plugin |
| Role | 👤 | User/Role |
| Tablespace | 💾 | Tablespace |
| Session | 🖥️ | Active session |
| Lock | 🔒 | Database lock |

## CRUD Operations

### Read Operations (All nodes)
- List children
- Get properties/details
- Refresh

### Write Operations (Permission-dependent)

| Node Type | Create | Alter | Drop | Other |
|-----------|--------|-------|------|-------|
| Database | ✅ | ✅ | ✅ | - |
| Schema | ✅ | ✅ | ✅ | - |
| Table | ✅ | ✅ | ✅ | TRUNCATE, VACUUM |
| View | ✅ | ✅ | ✅ | REFRESH (MV) |
| Column | ✅ | ✅ | ✅ | - |
| Index | ✅ | - | ✅ | REINDEX |
| Trigger | ✅ | ✅ | ✅ | ENABLE/DISABLE |
| Function | ✅ | ✅ | ✅ | - |
| Sequence | ✅ | ✅ | ✅ | RESTART |
| Role | ✅ | ✅ | ✅ | GRANT/REVOKE |
| Extension | ✅ | ✅ | ✅ | - |

## References

- [DBeaver Database Navigator](https://dbeaver.com/docs/wiki/Database-Navigator/)
- [PostgreSQL System Catalogs](https://www.postgresql.org/docs/current/catalogs.html)
- [MySQL Information Schema](https://dev.mysql.com/doc/refman/8.0/en/information-schema.html)
- [JDBC DatabaseMetaData](https://docs.oracle.com/javase/8/docs/api/java/sql/DatabaseMetaData.html)
