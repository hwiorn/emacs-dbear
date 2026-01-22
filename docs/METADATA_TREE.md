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

## Implementation Plan

### Phase 1: Core Metadata Extension
1. Extend `GetMetadataRequest` to support more metadata types
2. Add database-specific metadata handlers in Java
3. Update Rust schema types
4. Update Emacs EIEIO classes

### Phase 2: Category Grouping
1. Add metadata category concept (Structural, Administrative, System)
2. Implement lazy loading per category
3. Add tree node grouping in Emacs UI

### Phase 3: Database-Specific Features
1. Implement PostgreSQL-specific metadata
2. Implement MySQL-specific metadata
3. Add plugin-based metadata providers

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
