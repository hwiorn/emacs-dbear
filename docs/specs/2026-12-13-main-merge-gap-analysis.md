# DBear `main` Merge: Architecture, Design & Functional Gap Analysis

Date: 2026-12-13
Branches merged into `main`: `origin/dev` (ff to `8deadb3`), `origin/dev-erd` (merged at `29fad84`)

## 1. Current 3-Layer Architecture Review

DBear follows a clean 3-process architecture:

1. **Emacs UI Layer (`lisp/*.el`)**:
   - EIEIO domain model (`dbear-eieio.el`), async barrier (`dbear-async.el`), msgpack IPC client (`dbear-core.el`).
   - Interactive views: Dashboard (`dbear-home.el`), SQL Browser (`dbear-browser.el`), Query Editor (`dbear-query.el`), Result Grid (`dbear-result.el`), Table Definition (`dbear-tabledef.el`), EXPLAIN Viewer (`dbear-explain.el`), SQL LSP (`dbear-lsp.el`), NoSQL subsystem (`dbear-nosql*.el`), and newly merged ERD Viewer (`dbear-erd.el`, `dbear-erd-layout.el`, `dbear-erd-render.el`).
2. **Rust Core Layer (`dbear-core/`)**:
   - DuckDB encrypted config/history store (`AES-256-GCM`), msgpack stdin/stdout server (`src/emacs/msgpack.rs`), structured metadata parser (`src/schema/provider.rs`), Thrift IPC bridge client (`src/ipc/thrift_bridge.rs`).
3. **Java JDBC/NoSQL Bridge (`dbear-jdbc/`, `dbear-plugins/`)**:
   - PF4J plugin host with 58 plugins (42 SQL / 16 NoSQL), HikariCP pooling, JSch SSH tunneling, Thrift request handler (`ThriftRequestHandler.java`).

## 2. Identified Gaps & Root Causes

### P0 — Critical Bugs & Broken Tests

| # | Component | File & Line | Root Cause | Impact |
|---|-----------|-------------|------------|--------|
| 1 | EIEIO Class Type | `lisp/dbear-eieio.el:147-149` | Redundant `(cl-deftype dbear-connection ...)` after `(defclass dbear-connection ...)` | Fatal load/byte-compile error on Emacs 31+: `Type dbear-connection already in another class: eieio--class`; breaks 3 ERT suites |
| 2 | Core IPC Resync | `lisp/dbear-core.el:681` | `cl-return-from` used inside plain `defun` instead of `cl-defun` | Free variable `--cl-block-dbear-core--try-resync--` warning; runtime crash on stream resync |
| 3 | SQL LSP Schema Sync | `lisp/dbear-lsp.el:69-125` | Parses legacy raw JDBC `rows` arrays instead of structured `tables`/`columns` returned by `dbear-core/src/schema/provider.rs` | Live SQL LSP schema sync silently receives empty table list |
| 4 | SQL LSP Completions | `lisp/dbear-lsp.el:273` | `dbear-lsp--get-completions (prefix)` requires `prefix` argument | Breaks 2 ERT tests calling `(dbear-lsp--get-completions)` with 0 args |
| 5 | Core Response ID Test | `test/dbear-core-request-id-test.el:28-39` | Outdated test asserts insecure fallback-to-last-id, conflicting with security hardening (`900041a`) in `dbear-core.el:746-750` | 1 ERT failure in CI |
| 6 | ERD Headless / SVG Fallback | `lisp/dbear-erd.el:259` & render path | Checks `(not (display-graphic-p))` without checking `(image-type-available-p 'svg)` | 7 ERT failures `(error "Invalid image type 'svg'")` in batch/terminal mode on zoom/pan |

### P1 — Architectural & Functional Gaps

| # | Area | Gap Description | Design Resolution |
|---|------|-----------------|-------------------|
| 7 | ERD Integration & Live Loading | `dev-erd` only provides `dbear-erd-demo` (mock data) and low-level `dbear-erd-show`. Zero autoloads in `dbear.el`, zero bindings in `dbear-browser.el` / `dbear-home.el`, and no live database schema loader. | Add pure `dbear-erd--build-schema-data` + async `dbear-erd-open (connection-id &optional schema-name catalog-name)` using `dbear-core-metadata` (`tables`, `columns`, `primary_keys`, `foreign_keys`) + `dbear-async-barrier-create`. Wire autoloads in `dbear.el`, `E` in `dbear-browser.el` and `dbear-home.el`. |
| 8 | Rust Core Completions | `dbear-core/src/emacs/msgpack.rs:1681-1709` has `TODO` and returns hardcoded fake tables `["users", "orders", "products"]` on cache miss. | Fetch real tables via `bridge.get_metadata(&connection_id, "tables", None, None)` + `SchemaProvider`, cache in `completion_cache`, and fall back to empty `tables: vec![]` + SQL keywords/types on error/disconnected. |
| 9 | Byte-Compile Hygiene | Missing `declare-function` in `dbear-core.el` / `dbear-lsp.el`, unused lexical vars in `dbear-erd*.el`, missing `lexical-binding: t` in `test/dbear-connect-transient-test.el`. | Add declarations, prefix unused args with `_`, add lexical-binding cookie. |

### P2 — Repository Hygiene & GitHub CI/CD Gaps

| # | Area | Gap Description | Resolution |
|---|------|-----------------|------------|
| 10 | Stray Committed Artifacts | `E-Commerce Demo-erd.svg`, `ascii.txt`, `session-ses_4217.md` committed to root. | Remove with `git rm`. |
| 11 | `.gitignore` Dotfile Bug | Trailing `.*` in `.gitignore` suppresses `.github/`, `.mvn/`, `.gitignore` unless force-added. | Replace blanket `.*` with targeted ignore rules and explicit negations (`!.github/`, `!.gitignore`, `!.mvn/`). |
| 12 | GitHub CI Coverage | `.github/workflows/ci.yml` only triggers on `v*` tags (never on `push`/`pull_request`), runs only 2/9 ERT files, skips byte-compile, skips Rust clippy/full tests, skips Java Maven tests. | Upgrade `ci.yml` to run on `push`/`pull_request` (`main`, `dev`) with parallel jobs: `elisp-test` (Emacs 29.4 & 30.1 + `magit-section`/`transient` + byte-compile + all ERT suites), `rust-core` (`cargo clippy` + `cargo test`), `java-bridge` (JDK 21 + `dbear-plugin-api` + `dbear-jdbc` `mvn test`), `thrift-check`. |
| 13 | Release Workflow Bug | `.github/workflows/release.yml:103` references nonexistent `dtolnay/rust-action@stable`. | Fix to `dtolnay/rust-toolchain@stable`. |

## 3. Out-of-Scope / Future Roadmap Items (Documented)

- Live Docker multi-DB E2E tests (`docker-compose.test.yml`, `docker-compose.nosql.yml`) remain opt-in / manual (`workflow_dispatch`) to keep PR CI fast.
- Full `dbear-plugins` (58 plugin JARs) build remains in `release.yml` to avoid 15-minute PR CI times; PR CI validates `dbear-plugin-api` + `dbear-jdbc`.
- `dbear-remote.el:336` async SSH binary upload and `nosql_thrift_helpers.rs` request-only `read()` stubs are low-priority follow-ups (not blocking `main` release).
