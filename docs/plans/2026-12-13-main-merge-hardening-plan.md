# Implementation Plan: DBear `main` Merge Hardening, ERD Integration & GitHub CI

- **Goal**: Stabilize the merged `main` branch (`dev` + `dev-erd`), resolve all P0/P1 functional and design gaps, wire live ERD schema loading into DBear, clean up repository hygiene, and establish comprehensive GitHub CI.
- **Spec**: [2026-12-13-main-merge-gap-analysis.md](../specs/2026-12-13-main-merge-gap-analysis.md)
- **Allium Contract**: [2026-12-13-erd-integration-and-ci.allium](../requirements/2026-12-13-erd-integration-and-ci.allium)

## File Map

- **Remove (Hygiene)**: `E-Commerce Demo-erd.svg`, `ascii.txt`, `session-ses_4217.md`
- **Modify (Hygiene)**: `.gitignore`
- **Modify (Emacs Core & LSP Fixes)**:
  - `lisp/dbear-eieio.el` (remove redundant `cl-deftype dbear-connection`)
  - `lisp/dbear-core.el` (`cl-defun dbear-core--try-resync`, `declare-function`s)
  - `lisp/dbear-lsp.el` (structured metadata parsing + optional `prefix` + `declare-function`)
  - `test/dbear-core-request-id-test.el` (align with security contract)
  - `test/dbear-lsp-test.el` (add structured metadata sync test)
  - `test/dbear-connect-transient-test.el` (add `lexical-binding: t`)
- **Modify (ERD Headless Fix & Live Integration)**:
  - `lisp/dbear-erd.el` (SVG availability guard, `dbear-erd--build-schema-data`, `dbear-erd-open`, clean byte-compile warnings)
  - `lisp/dbear-erd-layout.el` & `lisp/dbear-erd-render.el` (clean byte-compile warnings)
  - `lisp/dbear.el` (autoloads for `dbear-erd-open`, `dbear-erd-demo`)
  - `lisp/dbear-browser.el` (`dbear-browser-open-erd` on `E`)
  - `lisp/dbear-home.el` (`dbear-home-open-erd` on `E`)
  - `test/dbear-erd-test.el` (add tests for `dbear-erd--build-schema-data` & live metadata transformation)
- **Modify (Rust Core)**:
  - `dbear-core/src/emacs/msgpack.rs` (remove fake hardcoded tables in `GetCompletions`, fetch live tables from bridge on cache miss, add unit test)
- **Modify (GitHub CI & Release)**:
  - `.github/workflows/ci.yml` (push/PR triggers, Emacs matrix with `magit-section` + byte-compile + all ERT suites, Rust clippy + full test, Java Maven test, Thrift check)
  - `.github/workflows/release.yml` (fix `dtolnay/rust-action@stable` -> `dtolnay/rust-toolchain@stable`)

## Tasks (TDD Order)

1. **Task 1 — Repo Hygiene**: Remove stray artifacts (`E-Commerce Demo-erd.svg`, `ascii.txt`, `session-ses_4217.md`) and fix `.gitignore` dotfile rules.
2. **Task 2 — Emacs 31 EIEIO & Core IPC Fixes**:
   - Fix `dbear-eieio.el` `cl-deftype` collision.
   - Fix `dbear-core.el` `cl-defun dbear-core--try-resync` and `declare-function`s.
   - Update `test/dbear-core-request-id-test.el` for no-ID security contract and add `lexical-binding: t` to `test/dbear-connect-transient-test.el`.
   - Verify ERT suites: `dbear-eieio` / `dbear-test`, `test-entity-model`, `dbear-connect-transient-test`, `dbear-core-request-id-test`.
3. **Task 3 — SQL LSP Structured Schema Sync & Optional Prefix**:
   - Write failing ERT test in `test/dbear-lsp-test.el` verifying `dbear-lsp--fetch-schema` handles structured `tables`/`columns` metadata responses.
   - Update `lisp/dbear-lsp.el` (`dbear-lsp--fetch-schema` + optional `prefix` in `dbear-lsp--get-completions` + `declare-function`).
   - Verify `test/dbear-lsp-test.el` passes 100%.
4. **Task 4 — ERD Headless SVG Guard, Live Schema Loader & UI Wiring**:
   - Write failing ERT tests in `test/dbear-erd-test.el` for `dbear-erd--build-schema-data` (PK/FK marking, composite FK deduplication, cardinality) and `dbear-erd-open` async flow.
   - Fix SVG availability check in `lisp/dbear-erd.el` (`(image-type-available-p 'svg)`), implement `dbear-erd--build-schema-data` and `dbear-erd-open`, clean byte-compile warnings across `dbear-erd*.el`.
   - Wire autoloads in `lisp/dbear.el`, `E` binding in `lisp/dbear-browser.el` and `lisp/dbear-home.el`.
   - Verify `dbear-erd-layout-test.el`, `dbear-erd-render-test.el`, `dbear-erd-test.el` pass 100%.
5. **Task 5 — Rust Core `GetCompletions` Real Fetch**:
   - Write failing Rust unit test verifying `GetCompletions` does not return fake hardcoded `users`/`orders`/`products` when disconnected/cache-miss.
   - Implement real bridge `tables` fetch + caching in `dbear-core/src/emacs/msgpack.rs`.
   - Verify `cargo test` and `cargo clippy` pass.
6. **Task 6 — GitHub CI & Release Workflows**:
   - Update `.github/workflows/ci.yml` and `.github/workflows/release.yml`.
   - Validate YAML syntax via Python `yaml.safe_load` / `gh` workflow checks.
7. **Task 7 — Full Verification & GStack Completion Review**:
   - Run all ERT tests, Elisp byte-compilation, Rust `cargo test` & `cargo clippy`, and record verdict via `omnia_task_review`.
