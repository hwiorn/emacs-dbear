# Changelog

All notable changes to DBear are documented in this file.

## [0.4.0] - 2026-12-27

### Added
- **18 new plugins** (83 runtime plugins in total): GizmoSQL, ArangoDB, Chroma, CouchDB, CrateDB, DuckDB HTTP, FalkorDB, Infinity, InfluxDB 2, Manticore, Redis Search, Redis Vector Set, SurrealDB, Vearch, Vespa, Weaviate, document search (Elasticsearch/OpenSearch), and HTTP search (Meilisearch/Typesense). See [plugin details](docs/PLUGINS.md) for supported operations.
- **Database operations**: Added a native ClickHouse JDBC option, collection lifecycle operations for vector providers, and expanded key-value and document workflows.

### Fixed
- **Data integrity**: Enforced read-only restrictions for NoSQL writes, guarded document deletion, and kept result edits, BLOBs, and exports tied to the correct rows during paging, sorting, and filtering.
- **Connections**: Honored the selected JDBC driver in both pooled and direct connections, avoided logging raw JDBC URLs, and corrected Milvus and Qdrant transport handling.
- **Performance**: Reduced repeated work when handling fragmented MessagePack input and displaying pages of large results.
- **Plugin activation**: Re-enabling Redis no longer selects a similarly named Redis Search or Vector Set JAR.
- **Release testing**: Run all top-level ERT suites and check that every plugin and both matching bridge artifacts are present before publishing.

### Known limitation
- Managed Vespa returned HTTP 502 at the health endpoint before document operations could be verified ([#1](https://github.com/hwiorn/emacs-dbear/issues/1)). Standalone Vespa 8.806.16 passed document create, read, update, and delete checks.

## [0.3.2] - 2026-12-15

### Added
- **Unused Java Library & Plugin Unloading / Cleanup**: Added `URLClassLoader` tracking & explicit `unloadDriver` / `unloadUnusedDrivers` / `cleanupUnusedDriverJars` (with dry-run preview) in `DriverRegistry`, JAR-retaining `disablePlugin` / `enablePlugin` (`disabled.txt`) & `unloadUnusedPlugins` in `PluginManagerFactory`, backup cleanup in `PluginDownloader`, Thrift JSON handlers (codes 26–30), Rust MsgPack RPCs, and Emacs UI commands (`x`, `e`, `u`, `C`, `M`, `A`) in `dbear-plugin.el`.
- **Timed Auto-Unload (`dbear-resource-auto-unload-mode`)**: Added per-driver and per-plugin last-used idle tracking (`min_idle_seconds`) and a configurable Emacs global minor mode (`dbear-plugin-auto-unload-idle-minutes`, `dbear-plugin-auto-unload-check-interval`) to automatically unload idle unused plugins and JDBC drivers.
- **Complete Lazy-Safe Evil Keybindings (`dbear-evil.el`)**: Expanded Evil normal-state support to all 12 DBear UI modes (`dbear-plugin-mode`, `dbear-tabledef-mode`, `dbear-explain-mode`, `dbear-tree-mode`, `dbear-connections-mode`, `dbear-nosql-browser-mode`, `dbear-nosql-result-mode`, plus `gt`/`gT` tab navigation) using per-feature `with-eval-after-load`.
- **Real GNU Emacs Demo & Rewritten README**: Replaced `assets/demo.gif` with a live 12-frame GNU Emacs capture showcasing 3-pane navigation, LSP schema completions, temporary table search, TableDef, fixed orthogonal ASCII ERD, multi-tab management, and session switching.

### Fixed
- **LSP & Schema Completions (`dbear-lsp.el`, `dbear-query.el`)**: Fixed `dbear-lsp--sql-context` skipping `.` (which prevented `table.` column completions), ensured `dbear-lsp` loads in `dbear-query-mode`, enabled empty-prefix `capf` after `.` and SQL clause keywords, and fixed `eglot` loading checks.
- **TableDef Vector Normalization (`dbear-tabledef.el`)**: Normalized MsgPack vector responses (`[...]`) for columns, indexes, primary keys, and foreign keys, preventing `wrong-type-argument listp` crashes.
- **ASCII & SVG ERD Edge Routing (`dbear-erd.el`, `dbear-erd-layout.el`, `dbear-erd-render.el`)**: Fixed unreachable ASCII corner branches, right-to-left Z-paths, 2-row bridges, box overwrite guards, SVG per-side port staggering, parallel channel offsets, and FK label placement.

## [0.3.1] - 2026-12-15

### Changed
- **Direct Binary Release Assets**: Publish platform Rust core executables directly (`dbear-<target>` / `dbear-<target>.exe`) without `.tar.gz` or `.zip` archive wrapping, and download them directly in `dbear-setup.el` without requiring `tar`/`unzip`/`powershell` extraction.

## [0.3.0] - 2026-12-15

### Added
- **Multi-Architecture Release Binaries**: Added Linux ARM64 (`aarch64-unknown-linux-gnu`), Windows x64 (`x86_64-pc-windows-msvc`), and Windows ARM64 (`aarch64-pc-windows-msvc`) CI/release builds plus automatic platform detection in `dbear-setup.el`.
- **Rust Release Build Optimization**: Enabled Parallel ThinLTO (`lto = "thin"`, `codegen-units = 16`), `opt-level = 3`, and symbol stripping (`strip = "symbols"`) in `dbear-core/Cargo.toml`.

### Fixed
- **Fail-Closed Result Table & Watch SQL Tokenizers (`dbear-result.el`)**: Replaced regex table-name inference with a fail-closed SQL tokenizer supporting quoted identifiers (`"..."`, `` `...` ``, `[...]`), spaced qualified names, PostgreSQL `FROM ONLY`/dollar-quotes/`E'...'`, Oracle `q'...'`/`nq'...'`, MySQL `-- ` whitespace rule/`#` comments, and rejecting table-returning functions, aliased comma joins, and MySQL/MariaDB executable comments (`/*!`, `/*M!`).
- **SQL Statement Splitting, Parameters & Org-Babel (`dbear-query.el`, `ob-dbear.el`)**: Added support for Oracle `q'...'`/`nq'...'`, anonymous `BEGIN ... END;` and nested `DECLARE` local subprograms, `CREATE PROCEDURE/FUNCTION AS` declarations, `AS LANGUAGE`/`EXTERNAL` routines, `/` delimiters, `:NEW.`/`:OLD.`/`:PARENT.` trigger refs, PostgreSQL `PREPARE ... AS $N`, leading-zero string code preservation, parenthesized negative numeric literals, whitespace preservation, dialect-aware balanced quote validation, and `:conn` dynamic binding in Org-Babel.
- **Prefixed Driver ID Consistency (`dbear-core.el`, `dbear-query.el`, `dbear-result.el`, `dbear-browser.el`)**: Unified MySQL-family/backslash-escaping/identifier-quoting dialect matching for registered prefixed driver IDs (`alipay_oceanbase`, `apacheDoris`, `yandex_clickhouse`, `apache_hive2`, `polardbx`, etc., excluding `oceanbase_oracle`).
- **Rust LSP Hover & Completion Scope (`dbear-core/src/lsp/`)**: Scoped hover alias/table lookup to the current SQL statement and stripped SQL comments and string literals before context/alias analysis.
- **NoSQL, Plugin Manager & Data Integrity Hardening**: Closed all P0/P1 findings across 152 cleared-context Codex audit loops (`PASS: P0 0, P1 0`), covering DataStax JSON projections/pagination, PostgreSQL custom ENUM & `BIT`/`VARBIT` casts, SQLite cell-level BLOB metadata, lossless TSV escaping, local/Java plugin JAR cleanup, and config store error propagation.

## [0.2.8] - 2026-12-14

### Fixed
- **`nosql_kv_execute` Split `args` Support (`msgpack.rs`)**: Accepted optional `args: Vec<String>` alongside `command` so both `"GET foo"` and `command="GET", args=["foo"]` execute cleanly.
- **In-Flight Batch Submission Guard (`dbear-result.el`)**: Added `dbear-result--submitting` lock in `dbear-result-submit-changes` to prevent duplicate `INSERT`/`UPDATE`/`DELETE` execution on rapid `C-c C-c`.

## [0.2.7] - 2026-12-14

### Fixed
- **Full-Row Snapshot for Edit-Before-PK-Load (`dbear-result.el`)**: Snapshotted the entire row at cell-edit time so sorting before async PK metadata arrives can never update the wrong row.
- **Per-Statement `delq` Cleanup on Batch Submit (`dbear-result.el`)**: Removed each succeeded statement's exact object references via `delq` immediately on callback, preventing both concurrent-edit deletion and re-execution of already-succeeded statements after partial failure.
- **MongoDB Aggregation Routing (`NoSqlRequestHandler.java`, `MongoDbProvider.java`)**: Routed `documentAggregate` through `provider.aggregateJson(...)` (accepting both raw JSON arrays `[...]` and `{"pipeline":[...]}`), with fallback to `aggregate(...)`.
- **MongoDB Schema Inference & Autocompletion Contract (`msgpack.rs`, `dbear-nosql-completion.el`)**: Honored `sampleSize` (clamped 1..500), emitted `{"path", "nestedFields"}` schema objects, and unwrapped `{type, data}` envelopes in completion.
- **KV Command Execution Routing (`msgpack.rs`)**: Implemented `nosql_kv_execute` command parsing/routing for `GET`, `SET`, `DEL`, `TTL`, `TYPE`, `EXPIRE`, and `SCAN`.

## [0.2.6] - 2026-12-14

### Added & Fixed
- **MongoDB Detailed Schema Inference (`msgpack.rs`)**: Implemented `nosql_mongo_infer_detailed_schema` by sampling up to 50 documents and extracting unique field names for NoSQL autocompletion.
- **Structured `nosql_kv_execute` Response (`msgpack.rs`)**: Handled `nosql_kv_execute` with a clean `NOT_IMPLEMENTED` error instead of raw MessagePack `PARSE_ERROR`.
- **Concurrent-Safe Batch Edit Cleanup (`dbear-result.el`)**: Removed only the exact submitted snapshot entries via `cl-set-difference` on completion so edits added during async submission are never lost.

## [0.2.5] - 2026-12-14

### Added & Fixed
- **Wired 7 Remaining NoSQL Thrift RPCs End-to-End (`nosql_thrift_helpers.rs`, `thrift_bridge.rs`, `msgpack.rs`)**: Added `nosql_document_aggregate` (124), `nosql_list_indexes` (125), `nosql_graph_get_node` (148), `nosql_graph_update_node` (156), `nosql_graph_update_relationship` (157), `nosql_graph_count_nodes` (158), and `nosql_graph_count_relationships` (159).
- **Graph Query Response Unwrapping (`dbear-nosql.el`)**: Unwrapped `{type, data}` envelope and handled vector `records`/`keys` in `dbear-nosql-graph-query` / `dbear-nosql--parse-graph-result`.
- **Explicit `NO_ACTIVE_QUERY` Cancel Response (`ThriftRequestHandler.java`)**: Returned explicit `NO_ACTIVE_QUERY` exception when no active statement exists to cancel.
- **Full Plugin Tests in Release Pipeline (`.github/workflows/release.yml`)**: Enabled unit tests across all 65 plugins during release packaging.

## [0.2.4] - 2026-12-14

### Fixed
- **CI & Release Generic Plugin Build & Java Tests (`.github/workflows/ci.yml`, `.github/workflows/release.yml`)**: Built `dbear-plugin-generic` alongside `dbear-plugin-api` before running `dbear-jdbc` tests so `PluginHotReloadTest` always locates the plugin JAR, and enabled Java tests during release builds.
- **NoSQL Callbacks Restoration (`dbear-nosql.el`)**: Restored clean `dbear-nosql--unwrap` handling for `list-databases`, `kv-expire`, `kv-type`, `graph-list-*`, `graph-count-*`, and `nosql_document_delete`.
- **MongoDB Non-ObjectId Insert (`MongoDbProvider.java`)**: Used `doc.get("_id")` instead of `doc.getObjectId("_id")` in `insertOne`/`insertMany` to prevent `ClassCastException` on string/numeric `_id`s.
- **In-Flight JDBC Query Cancellation (`ConnectionContext.java`, `ThriftRequestHandler.java`)**: Added thread-safe `cancelActiveStatements()` so cancelling a running query cancels in-flight `Statement`s before `ResultSet` creation and propagates driver cancellation errors.

## [0.2.3] - 2026-12-14

### Fixed
- **JDBC Test Plugin JAR Resolution (`PluginHotReloadTest.java`)**: Replaced hardcoded `0.1.0-SNAPSHOT` JAR path with dynamic version-agnostic lookup in `dbear-plugin-generic/target/`.
- **Milvus Reserved Keys & Immutable Map Crash (`MilvusProvider.java`)**: Protected `"id"` and `"vector"` from being overwritten by user metadata on insert/upsert, and used mutable `new HashMap<>()` when `result.getEntity()` is null so `meta.remove("vector")` never throws `UnsupportedOperationException`.
- **NoSQL KV & Document Envelope Unwrapping & Array Encoding (`dbear-nosql.el`, `msgpack.rs`)**: Unwrapped `{type, data}` envelopes in `kv-get`, `kv-delete`, `kv-scan`, `kv-ttl`, `find`, `insert`, and `update` (fixing KV value overwrite with empty string), encoded `documents`/`keys` as msgpack arrays (`vconcat`), and aligned `NoSqlConnect.properties` to `BTreeMap<String, String>`.
- **Multi-SELECT Cursor Isolation & Multi-DML Affected Rows (`dbear-query.el`)**: Forwarded `:cursor-id` for every multi-statement SELECT result buffer and read `update_result.affected_rows` for multi-statement DML counts.
- **Result Buffer `dbear-result--filtered-rows` & Edit Preview/Undo (`dbear-result.el`)**: Declared buffer-local `dbear-result--filtered-rows` (eliminating 6 `void-variable` errors) and unified `dbear-result--build-pending-edit-sql` / `dbear-result-undo-edit` with the 5-element PK-snapshot edit tuple.
- **Partial Connection Update Preservation (`msgpack.rs`)**: Changed `update_connection` optional field forwarding from `Some(opt)` to `opt.map(Some)` so omitted fields are preserved instead of wiped.
- **Manual Release Tag Verification (`release.yml`)**: Checked out `ref: ${{ github.event.inputs.tag || github.ref }}` in `verify-tag` and validated `HEAD` ancestry against `origin/main`.

## [0.2.2] - 2026-12-14

### Fixed
- **7 New SQL Plugins Parent POM Mismatch**: Fixed `<parent><artifactId>dbear-plugins</artifactId></parent>` across `cloudflare-d1`, `greptime`, `timeplus`, `manticore`, `polardbx`, `tidblake`, and `yashandb` so Maven builds all 65 plugins cleanly.
- **Result Grid Edit-Then-Sort PK Corruption (`dbear-result.el`)**: Snapshotted primary key values at cell-edit time so sorting/filtering after editing never targets the wrong row on `UPDATE`.
- **DuckDB Query History Primary Key (`dbear-core/src/config/mod.rs`)**: Added `query_history_id_seq` sequence and explicit `nextval()` on `add_to_history` so DuckDB inserts succeed.
- **SchemaProvider SQL NULL Sentinel Leak (`dbear-core/src/schema/provider.rs`)**: Filtered `"\u{0000}NULL\u{0000}"` in `get_cell` and `parse_schemas` so NULL JDBC metadata never leaks literal sentinel text.
- **Thrift Unix Socket Framing (`ThriftUnixSocketHandler.java`)**: Switched length prefix reads to `readFully` with `EOFException` handling and 64MB frame bounds check.
- **MongoDB & Milvus & Hazelcast & Ignite Hardening**: Added transaction `ClientSession` to `MongoDbProvider.deleteMany`, fixed non-`ObjectId` `_id` `ClassCastException` and `findById`, enabled `enableDynamicField(true)` + metadata return in `MilvusProvider`, escaped glob regexes in Hazelcast/Ignite `scan`, and fixed Hazelcast remaining `ttl()`.
- **Multi-Statement Script & Resultset Render (`dbear-query.el`, `dbear-result.el`)**: Unwrapped `data -> query_result` in `dbear-query--run-script-step` and fixed `dbear-result-switch-resultset` to call `dbear-result--render`.
- **NoSQL Protocol & Browser (`dbear-nosql.el`, `dbear-nosql-result.el`, `dbear-nosql-browser.el`)**: Fixed `connectionId` / `relType` field names, JSON-encoded `_id` delete filter, and defined missing `dbear-nosql-browser--view-document`.
- **Core Auto-Restart Loop & Env Safety (`dbear-core.el`, `dbear-remote.el`)**: Prevented immediate restart-counter reset on crash, omitted `nil` env vars, and shell-quoted remote env paths.
- **Release Workflow (`release.yml`)**: Propagated `ref: ${{ github.event.inputs.tag || github.ref }}` across all checkout jobs and removed Windows binary from release notes.

## [0.2.1] - 2026-12-14

### Fixed
- **JDBC Pagination Row Loss (`ThriftRequestHandler.java`)**: Fixed `while (rowCount < fetchSize && rs.next())` condition order so no row is skipped at page boundaries.
- **Cross-Query Cursor Isolation (`dbear-result.el`, `dbear-query.el`, `dbear-core.el`, `msgpack.rs`)**: Propagated and validated `cursor_id` on `fetch_more` requests (`CURSOR_MISMATCH` guard).
- **MongoDB Transaction Session Propagation (`MongoDbProvider.java`)**: Tracked active `ClientSession` per connection so `insertOne`/`insertMany`/`updateOne`/`updateMany`/`deleteOne` participate in active transactions and roll back cleanly.
- **SQL NULL & PreparedStatement Parameters (`ThriftRequestHandler.java`, `thrift_bridge.rs`, `msgpack.rs`)**: Added lossless SQL NULL sentinel encoding/decoding (fixing Thrift NPE) and wired typed Thrift `SqlParameter` binding via `PreparedStatement`.
- **Pooled Connections & Large Metadata (`ConnectionRegistry.java`, `ThriftRequestHandler.java`)**: Registered primary `ConnectionContext` for pooled connections (`pool.enabled=true`) and raised metadata row cap to `100,000`.
- **CSV / TSV / JSON Export (`dbear-result.el`)**: Captured buffer-local `dbear-result--columns` before entering `with-temp-file` so exported headers and cell values are preserved.
- **DML Affected Rows & PK Detection (`dbear-query.el`, `dbear-result.el`)**: Read `update_result.affected_rows` for DML counts and parsed structured `primary_keys` responses.
- **NoSQL Envelope & Providers (`dbear-nosql.el`, `MilvusProvider.java`, `QdrantProvider.java`, `HazelcastProvider.java`, `IgniteProvider.java`)**: Unwrapped `{type, data}` envelopes, persisted/returned vector metadata payloads, replaced Hazelcast `expire` race with atomic `setTtl`, and added offset-based cursor pagination for Hazelcast & Ignite `scan`.
- **Chunk Assembly & Protocol Resilience (`dbear-core.el`, `msgpack.rs`)**: Replaced O(N²) chunk row `append` with O(N) chunk accumulation, added 30s chunk ACK timeout, and recovered request `id` on `PARSE_ERROR`.
- **CI & Release Hardening (`.github/workflows/ci.yml`, `.github/workflows/release.yml`, `scripts/`)**: Installed parent POM with `-am`, validated Thrift IDL in `/tmp/thrift-check`, removed Unix-incompatible Windows release matrix entry, and honored `workflow_dispatch` tag checkout `ref`.

## [0.2.0] - 2026-12-14

### Added
- **65 Database Plugins (49 SQL + 16 NoSQL)**: Added `cloudflare-d1`, `greptime`, `timeplus`, `manticore`, `polardbx`, `tidblake`, and `yashandb` SQL plugins; verified all 16 NoSQL Emacs connection forms and 28 Thrift RPCs.
- **IDE Workspace & Session Tabs (`dbear-layout.el`)**: 3-pane workspace with per-session multi-tab management, environment badges (`PROD`/`STAGING`/`DEV`), close & reopen history, and session switching.
- **DBeaver & DataGrip 12-Domain Parity (83/83)**: Safety guard (`dbear-safety.el`), Search/Diff/Import/Export/Mock/Migrations/Find Usages (`dbear-tools.el`), Org-Babel (`ob-dbear.el`), Sessions/Locks/Roles monitor (`dbear-monitor.el`), Backup/Restore (`dbear-backup.el`), Bookmarks, History, Analytics (sparklines, pivot, JSONB), 5-language Codegen, Flymake SQL Linter, Cloud Auth, Health Check, Refactoring, Project Auto-Mode (`.dbear.el`), Evil bindings, and unified Transient Menu (`dbear-menu.el`).
- **Table & Schema Designer (`dbear-tabledef.el`)**: Add/alter columns, create indexes, inspect/alter schema properties (`owner`, `comment`, `charset`).
- **Transaction Control & Isolation (`dbear-query.el`, `thrift_bridge.rs`, `msgpack.rs`)**: Wired Thrift transaction RPCs (types 7/8/9: `begin_transaction`, `commit_transaction`, `rollback_transaction`), auto-commit toggle, isolation level switcher, and live `[AC:ON/OFF]` / `[ISOLATION]` header-line badges.
- **Result Grid Enhancements (`dbear-result.el`)**: Multi-resultset tab bar, staged `UPDATE`/`INSERT`/`DELETE` SQL preview and batch submit/discard, and BLOB hex inspector/file saver.
- **LSP SQL Dialect Intelligence (`dialect.rs`, `diagnostics.rs`, `provider.rs`, `dbear-lsp.el`)**: Automatic PK/FK hydration onto columns, `dbear/setSchema` PK/FK transmission, and dialect-specific syntax hint downgrading (`ERROR` -> `HINT`) for Oracle, T-SQL, ClickHouse, and DuckDB extensions.
- **Multi-Hop SSH ProxyJump & Final-Server Bootstrap (`dbear-remote.el`, `dbear-connect.el`)**: `-J` hop chaining in SSH execution and async SCP, plus one-click remote binary/JDBC/plugin bootstrap from GitHub Releases.
- **NoSQL Enhancements**: Driver-aware CAPF (`valkey`, `dragonfly`, `mongodb`, `neo4j`, `cassandra`, `scylladb`), full-category search, extended category actions, Cypher LSP (`cypher-language-server`) auto-detect, and Docker Compose E2E harness (`scripts/test-nosql-e2e.sh`).
- **EXPLAIN JSON & Parser Fixes (`dbear-explain.el`)**: Added PostgreSQL `FORMAT JSON` parser (`dbear-explain-parse-json`) and fixed 3 text/SQLite parser bugs uncovered by activating all 17 `dbear-explain-test.el` tests.
- **ERD Persistence & Auto Theme (`dbear-erd.el`, `dbear-erd-render.el`, `dbear-faces.el`)**: Pinned node coordinate JSON save/load and light/dark frame-adaptive SVG theme support (`'auto`).
- **Packaging & Modernization**: Added `lisp/dbear-pkg.el`, modernized 99 obsolete `when-let`/`if-let` calls across 15 files for Emacs 31, added `dbear-jdbc/.mvn/wrapper/maven-wrapper.properties`, and added zero-cost `./scripts/run-local-ci.sh`.

## [0.1.0] - 2026-12-13

- Initial release with Rust `dbear-core`, Java `dbear-jdbc` Thrift bridge, SQL/NoSQL plugins, ERD viewer, and Emacs UI.
