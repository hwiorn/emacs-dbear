# LSP Semantic Analysis Support by Database

This document analyzes the current LSP semantic analysis capabilities in DBear and identifies gaps that need implementation work.

## Current Implementation Status

### Rust LSP Server Capabilities

The DBear Rust LSP server (`dbear-core/src/lsp/`) provides:

| Feature | Status | Implementation |
|---------|--------|----------------|
| SQL Parsing | ✅ Full | `sqlparser` crate |
| Syntax Validation | ✅ Full | `diagnostics.rs` |
| Schema-aware Completion | ✅ Full | `completion.rs` |
| Hover Information | ✅ Full | `server.rs` |
| SQL Formatting | ✅ Full | `formatter.rs` + `sqlformat` crate |
| Dialect Support | ⚠️ Partial | `dialect.rs` |

### sqlparser Dialect Support

The `sqlparser` crate provides parsing support for these dialects:

| Dialect | sqlparser Support | DBear Mapping | Semantic Analysis |
|---------|-------------------|---------------|-------------------|
| PostgreSQL | ✅ Full | `PostgreSqlDialect` | ✅ Full |
| MySQL | ✅ Full | `MySqlDialect` | ✅ Full |
| SQLite | ✅ Full | `SQLiteDialect` | ✅ Full |
| MS SQL Server | ✅ Full | `MsSqlDialect` | ✅ Full |
| ClickHouse | ✅ Full | `ClickHouseDialect` | ✅ Full |
| DuckDB | ✅ Full | `DuckDbDialect` | ✅ Full |
| BigQuery | ✅ Full | `BigQueryDialect` | ✅ Full |
| Snowflake | ✅ Full | `SnowflakeDialect` | ✅ Full |
| Redshift | ✅ Full | `RedshiftSqlDialect` | ✅ Full |
| Hive | ✅ Full | `HiveDialect` | ✅ Full |
| Databricks | ✅ Full | `DatabricksDialect` | ✅ Full |
| ANSI SQL | ✅ Full | `AnsiDialect` | ✅ Full |
| Generic | ✅ Full | `GenericDialect` | ⚠️ Basic |

### Databases Using Generic Dialect (Limited Semantic Analysis)

These databases fall back to `GenericDialect` and have limited semantic analysis:

| Database | Plugin | Reason | Impact |
|----------|--------|--------|--------|
| Oracle | oracle | No Oracle dialect in sqlparser | PL/SQL not parsed correctly |
| DB2 | db2, db2_i, db2_zos | No DB2 dialect | DB2-specific syntax errors |
| Informix | generic | No Informix dialect | Limited syntax support |
| Teradata | generic | No Teradata dialect | Limited syntax support |
| Vertica | generic | No Vertica dialect | Limited syntax support |
| Exasol | generic | No Exasol dialect | Limited syntax support |
| Netezza | generic | No Netezza dialect | Limited syntax support |
| Firebird | jaybird | No Firebird dialect | Limited syntax support |
| Derby | generic | No Derby dialect | Limited syntax support |
| HSQLDB | generic | No HSQLDB dialect | Limited syntax support |
| H2 | h2 | No H2 dialect | Limited syntax support |
| Dameng | dameng | No Dameng dialect | Chinese RDBMS, limited |
| Kingbase | kingbase | No Kingbase dialect | Chinese RDBMS, limited |
| GBase8s | gbase8s | No GBase dialect | Chinese RDBMS, limited |
| GaussDB | gaussdb | No GaussDB dialect | Huawei, limited |
| Altibase | altibase | No Altibase dialect | Korean RDBMS, limited |
| CUBRID | cubrid | No CUBRID dialect | Korean RDBMS, limited |
| IoTDB | iotdb | Time series SQL | Limited syntax support |
| Athena | athena | Presto-based | Uses Generic |
| Presto/Trino | generic | No Presto dialect | Uses Generic |

---

## Semantic Analysis Gap Analysis

### Tier 1: Full Support (No Work Needed)

These databases have full sqlparser dialect support:

- PostgreSQL (and derivatives: TimescaleDB, YugabyteDB, CockroachDB, Greenplum, etc.)
- MySQL (and derivatives: MariaDB, TiDB, OceanBase, StarRocks, etc.)
- SQLite (and LibSQL)
- MS SQL Server (and Azure SQL, Sybase, SAP ASE)
- ClickHouse
- DuckDB
- BigQuery
- Snowflake
- Redshift
- Hive
- Databricks/Spark SQL

### Tier 2: Partial Support (Generic Dialect Works)

These databases use standard SQL with minor extensions. Generic dialect provides reasonable support:

- H2 (PostgreSQL-like)
- Derby (ANSI SQL)
- HSQLDB (ANSI SQL)
- Vertica (PostgreSQL-like)
- Exasol (ANSI SQL)

### Tier 3: Limited Support (Custom Dialect Needed)

These databases have significant syntax differences that require custom dialect implementation:

| Database | Missing Features | Priority | Effort |
|----------|------------------|----------|--------|
| **Oracle** | PL/SQL blocks, CONNECT BY, ROWNUM, (+) joins | High | High |
| **DB2** | FETCH FIRST, WITH UR, CURRENT DATE syntax | Medium | Medium |
| **Informix** | FIRST/SKIP, OUTER joins syntax | Low | Medium |
| **Teradata** | QUALIFY, SAMPLE, NORMALIZE | Low | Medium |

### Tier 4: Non-SQL (Out of Scope)

These use non-SQL query languages and are out of scope for the current LSP:

- MongoDB (MongoDB Query Language)
- Redis (Redis Commands)
- Neo4j (Cypher)
- Cassandra (CQL)
- Elasticsearch native Query DSL (JSON-based)

**Note**: Elasticsearch and OpenSearch plugins use JDBC SQL drivers, so they work with the current SQL LSP.

---

## Recommended Implementation Roadmap

### Phase 1: Improve Generic Dialect Handling (Low Effort)

1. Add better error messages for unsupported syntax
2. Implement fallback completion for unknown databases
3. Add database-specific keyword/function lists (already done in `dialect.rs`)

### Phase 2: Oracle Dialect Support (High Priority)

Oracle is widely used and has significant syntax differences:

**Required Features:**
- PL/SQL block parsing (BEGIN/END, DECLARE)
- CONNECT BY hierarchical queries
- ROWNUM pseudo-column
- (+) outer join syntax
- DUAL table recognition
- Oracle-specific functions (NVL, DECODE, etc.)

**Implementation Options:**
1. Contribute Oracle dialect to sqlparser-rs (upstream)
2. Implement custom Oracle parser in DBear
3. Use hybrid approach: sqlparser for DML, custom for PL/SQL

### Phase 3: DB2 Dialect Support (Medium Priority)

DB2 has some unique syntax:

**Required Features:**
- FETCH FIRST n ROWS ONLY
- WITH UR/CS/RS/RR isolation hints
- CURRENT DATE/TIME/TIMESTAMP special registers
- DB2-specific functions

### Phase 4: Regional Database Support (Low Priority)

Chinese and Korean databases (Dameng, Kingbase, GBase, GaussDB, Altibase, CUBRID) typically follow PostgreSQL or MySQL syntax closely. Current generic support may be sufficient.

---

## Current Milestone Status

### Milestone 6: SQL Intelligence (Core) - ✅ Complete

- [x] Schema-aware autocompletion
- [x] SQL syntax validation
- [x] SQL hover information
- [x] LSP server integration (TCP port 9257)
- [x] Schema synchronization
- [x] Eglot integration with fallback
- [x] SQL formatting/beautification

### Milestone 7: Extended SQL Dialects - ✅ Complete

Improved semantic analysis for databases with limited sqlparser support:

- [x] Oracle PL/SQL keywords and functions (150+ keywords, 100+ functions)
- [x] DB2 syntax improvements (FETCH FIRST, WITH UR, special registers)
- [x] Better error messages for unsupported syntax
- [x] Dialect-specific completion enhancements for Oracle and DB2

### Milestone 8: NoSQL Support - ✅ Complete

NoSQL databases implemented via Java Bridge with native Java drivers (not Rust native drivers).
16 NoSQL plugins supporting Document, Key-Value, Graph, Wide-Column, and Vector databases.

**Note**: Elasticsearch/OpenSearch work via JDBC SQL drivers (already supported).

---

## Testing Recommendations

### Unit Tests (Rust)

```bash
# Run all LSP tests
cd dbear-core && cargo test lsp

# Run specific module tests
cargo test lsp::completion
cargo test lsp::diagnostics
cargo test lsp::formatter
cargo test lsp::dialect
```

### Integration Tests (Emacs)

```bash
# Run ERT tests
emacs --batch -L lisp -L test -l dbear-lsp-test.el -f ert-run-tests-batch-and-exit
```

### Manual Testing

1. Start DBear and connect to a database
2. Open a query buffer
3. Verify completion works (type `SELECT ` and trigger completion)
4. Verify diagnostics work (type invalid SQL)
5. Verify formatting works (`M-x eglot-format-buffer`)
6. Verify hover works (hover over table/column names)

---

## References

- [sqlparser-rs](https://github.com/sqlparser-rs/sqlparser-rs) - SQL parser library
- [sqlformat](https://github.com/shssoichiro/sqlformat-rs) - SQL formatter library
- [tower-lsp](https://github.com/ebkalderon/tower-lsp) - LSP server framework
- [LSP Specification](https://microsoft.github.io/language-server-protocol/)
