# Changelog

All notable changes to DBear are documented in this file.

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
