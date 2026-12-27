;;; dbear.el --- Modern Database Manager for Emacs -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Version: 0.4.0
;; Package-Requires: ((emacs "29.1") (magit-section "3.3.0") (transient "0.5.0"))
;; Keywords: database, tools, sql
;; URL: https://github.com/hwiorn/emacs-dbear

;;; Commentary:
;;
;; DBear is a modern database management tool for Emacs, inspired by
;; DBeaver and emacs-edbi.  It provides a powerful, extensible, and
;; user-friendly interface for database operations within Emacs.
;;
;; Features:
;; - Modern UI using vtable.el, magit-section, and transient.el
;; - Multiple database support: PostgreSQL, MySQL, SQLite
;; - Lazy loading for large datasets
;; - Encrypted configuration storage
;; - Tree view for database hierarchy
;; - Connection wizard with history
;;
;; Usage:
;;   M-x dbear          - Open DBear home screen
;;   M-x dbear-connect  - Open connection wizard
;;   M-x dbear-browser  - Open the database browser (requires active connection)
;;
;; Architecture:
;;   Emacs (dbear.el) <--msgpack--> dbear-core (Rust) <--Thrift--> Java (JDBC)
;;
;; The Rust binary handles:
;;   - Java process management (JDBC bridge)
;;   - Configuration storage (DuckDB with encryption)
;;   - Thrift IPC with cursor-based pagination for large datasets

;;; Code:

(require 'cl-lib)
(require 'eieio)

;;; Customization

(defgroup dbear nil
  "Modern database manager for Emacs."
  :group 'tools
  :group 'applications
  :prefix "dbear-")

(defcustom dbear-auto-start-core t
  "Whether to automatically start the dbear-core process."
  :type 'boolean
  :group 'dbear)

;;; Version

(defconst dbear-version "0.4.0"
  "Version of DBear.")

;;; Autoloads

;; Core IPC
(autoload 'dbear-core-start "dbear-core" "Start the dbear-core process." t)
(autoload 'dbear-core-stop "dbear-core" "Stop the dbear-core process." t)
(autoload 'dbear-core-restart "dbear-core" "Restart the dbear-core process." t)
(autoload 'dbear-core-status "dbear-core" "Show dbear-core status." t)
(autoload 'dbear-core-ping "dbear-core" "Ping the dbear-core process." t)
(autoload 'dbear-core-running-p "dbear-core" "Check if dbear-core is running.")

;; Connection
(autoload 'dbear-connect "dbear-connect" "Open the connection wizard." t)
(autoload 'dbear-connect-postgresql "dbear-connect" "Connect to PostgreSQL." t)
(autoload 'dbear-connect-mysql "dbear-connect" "Connect to MySQL." t)
(autoload 'dbear-connect-sqlite "dbear-connect" "Connect to SQLite." t)
(autoload 'dbear-connect-disconnect "dbear-connect" "Disconnect from database." t)
(autoload 'dbear-connect-list-active "dbear-connect" "List active connections.")

;; Browser
(autoload 'dbear-browser-open "dbear-browser" "Open the database browser." t)

;; Query
(autoload 'dbear-query-open "dbear-query" "Open a query editor." t)
(autoload 'dbear-query-execute-sql "dbear-query" "Execute SQL query.")

;; Result
(autoload 'dbear-result-display "dbear-result" "Display query results.")

;; Table Definition
(autoload 'dbear-tabledef-open "dbear-tabledef" "Open table definition viewer.")

;; ERD Viewer
(autoload 'dbear-erd-open "dbear-erd" "Open live ERD diagram for a database connection." t)
(autoload 'dbear-erd-demo "dbear-erd" "Show a demo ERD diagram." t)
(autoload 'dbear-erd-show "dbear-erd" "Display an ERD diagram for entities and associations.")

;; Workspace Layout & Session Tabs
(autoload 'dbear-layout-display-buffer "dbear-layout" "Display buffer in DBear workspace layout.")
(autoload 'dbear-layout-pop-to-buffer "dbear-layout" "Pop to buffer in DBear workspace layout.")
(autoload 'dbear-layout-reset "dbear-layout" "Reset DBear workspace layout." t)
(autoload 'dbear-layout-toggle-sidebar "dbear-layout" "Toggle DBear sidebar window." t)
(autoload 'dbear-layout-toggle-bottom "dbear-layout" "Toggle DBear bottom panel." t)
(autoload 'dbear-layout-focus-sidebar "dbear-layout" "Focus DBear sidebar window." t)
(autoload 'dbear-layout-focus-main "dbear-layout" "Focus DBear main window." t)
(autoload 'dbear-layout-focus-bottom "dbear-layout" "Focus DBear bottom panel." t)
(autoload 'dbear-layout-new-script "dbear-layout" "Open a new SQL script tab in the active session." t)
(autoload 'dbear-layout-next-tab "dbear-layout" "Switch to next tab in the active DBear session." t)
(autoload 'dbear-layout-prev-tab "dbear-layout" "Switch to previous tab in the active DBear session." t)
(autoload 'dbear-layout-list-tabs "dbear-layout" "List and switch tabs in the active DBear session." t)
(autoload 'dbear-layout-close-tab "dbear-layout" "Close current DBear tab and save to reopen history." t)
(autoload 'dbear-layout-reopen-closed-tab "dbear-layout" "Reopen the most recently closed DBear tab." t)
(autoload 'dbear-layout-switch-session "dbear-layout" "Switch between DBear connection workspace sessions." t)

;; Notifications
(autoload 'dbear-notify "dbear-notify" "Show a desktop notification.")
(autoload 'dbear-notify-test "dbear-notify" "Test the notification system." t)

;; Home
(autoload 'dbear-home "dbear-home" "Open DBear home screen." t)
(autoload 'dbear-home-refresh "dbear-home" "Refresh DBear home screen.")

;; Plugin Manager
(autoload 'dbear-plugin-manager "dbear-plugin" "Open DBear plugin manager." t)
(autoload 'dbear-plugin-refresh "dbear-plugin" "Refresh plugin list." t)
(autoload 'dbear-plugin-install "dbear-plugin" "Install a plugin." t)
(autoload 'dbear-plugin-uninstall "dbear-plugin" "Uninstall a plugin." t)
(autoload 'dbear-plugin-update-all "dbear-plugin" "Update all plugins." t)

;; Release Binary Setup
(autoload 'dbear-setup "dbear-setup" "Download and install DBear binaries from GitHub Releases." t)
(autoload 'dbear-setup-status "dbear-setup" "Show DBear binary installation status." t)

;; Master Menu, Safety, Productivity Tools, Monitor & Org-Babel
(autoload 'dbear-menu "dbear-menu" "Open DBear master transient command hub." t)
(autoload 'dbear-safety-configure-connection "dbear-safety" "Configure environment and read-only guard." t)
(autoload 'dbear-safety-toggle-read-only "dbear-safety" "Toggle read-only guard for current connection." t)
(autoload 'dbear-search-objects "dbear-tools" "Fuzzy-search database objects on active connection." t)
(autoload 'dbear-import-csv "dbear-tools" "Import CSV file into SQL INSERT statements." t)
(autoload 'dbear-import-json "dbear-tools" "Import JSON file into SQL INSERT statements." t)
(autoload 'dbear-import-dbeaver-connections "dbear-tools" "Import connections from DBeaver data-sources.json." t)
(autoload 'dbear-monitor-open "dbear-monitor" "Open database session/activity monitor." t)
(autoload 'dbear-query-attach-connection "dbear-query" "Attach active DBear connection to current .sql buffer." t)
(autoload 'dbear-query-benchmark "dbear-query" "Benchmark current SQL query latency." t)
(autoload 'dbear-erd-filter-neighborhood "dbear-erd" "Display sub-ERD within N FK hops of a table." t)
(autoload 'dbear-backup-dump "dbear-backup" "Run native database dump backup." t)
(autoload 'dbear-bookmark-save "dbear-bookmarks" "Save SQL bookmark." t)
(autoload 'dbear-bookmark-insert "dbear-bookmarks" "Insert SQL bookmark." t)
(autoload 'dbear-bookmark-delete "dbear-bookmarks" "Delete SQL bookmark." t)
(autoload 'dbear-history-open "dbear-history" "Open persistent SQL query history browser." t)
(autoload 'dbear-lint-buffer "dbear-lint" "Run SQL anti-pattern linter on current buffer." t)
(autoload 'dbear-codegen-generate "dbear-codegen" "Generate typed model code from table schema.")
(autoload 'dbear-codegen-from-table "dbear-codegen" "Generate typed model code from a live DB table." t)
(autoload 'dbear-export-schema-ddl "dbear-tools" "Export full schema CREATE TABLE DDL." t)
(autoload 'dbear-generate-mock-sql "dbear-tools" "Generate mock INSERT SQL for a live DB table." t)
(autoload 'dbear-storage-inspect "dbear-storage" "Inspect table and index storage sizes." t)
(autoload 'dbear-storage-unused-indexes "dbear-storage" "Inspect unused indexes." t)
(autoload 'dbear-refactor-extract-cte "dbear-refactor" "Extract SQL into CTE." t)
(autoload 'dbear-refactor-uppercase-keywords "dbear-refactor" "Uppercase SQL keywords." t)
(autoload 'dbear-refactor-rename-alias "dbear-refactor" "Rename SQL table alias." t)
(autoload 'dbear-refactor-convert-dialect "dbear-refactor" "Convert SQL between PG/MySQL/SQLite." t)
(autoload 'dbear-transfer-table "dbear-tools" "Transfer table rows between two connections." t)
(autoload 'dbear-data-diff "dbear-tools" "Diff rows of a table across two connections." t)
(autoload 'dbear-generate-migration-file "dbear-tools" "Create Flyway/Goose migration file." t)
(autoload 'dbear-find-usages "dbear-tools" "Find FKs and views referencing a table." t)
(autoload 'dbear-monitor-locks "dbear-monitor" "Inspect blocking database locks." t)
(autoload 'dbear-monitor-roles "dbear-monitor" "Inspect database users and roles." t)
(autoload 'dbear-project-init "dbear-project" "Create project-local .dbear.el config." t)
(autoload 'dbear-project-apply "dbear-project" "Apply project-local .dbear.el config." t)
(autoload 'dbear-project-auto-mode "dbear-project" "Auto-apply .dbear.el in sql-mode." t)
(autoload 'dbear-schema-properties "dbear-tabledef" "Inspect database schema properties." t)
(autoload 'dbear-schema-alter "dbear-tabledef" "Alter database schema properties." t)
(autoload 'dbear-remote-bootstrap "dbear-remote" "Download and install DBear on final SSH hop server." t)
(autoload 'dbear-connect-hop-form-add-from-ssh-config "dbear-connect-hop-form" "Add SSH hop from ~/.ssh/config." t)
(autoload 'dbear-schema-diff "dbear-tools" "Compare two live database schemas." t)
(autoload 'dbear-ssh-config-hosts "dbear-tools" "Browse ~/.ssh/config hosts for tunnels." t)
(autoload 'dbear-favorite-toggle "dbear-tools" "Pin or unpin a favorite table." t)
(autoload 'dbear-backup-restore "dbear-backup" "Run native database restore." t)
(autoload 'dbear-cloud-auth-fetch-token "dbear-cloud-auth" "Fetch short-lived cloud IAM DB auth token." t)
(autoload 'dbear-health-check "dbear-health" "Ping all active DBear connections and display health." t)
(autoload 'dbear-evil-setup "dbear-evil" "Install Evil normal-state keybindings for DBear." t)
(autoload 'org-babel-execute:dbear "ob-dbear" "Execute Org-Babel dbear SQL block.")

;; NoSQL Support
(autoload 'dbear-nosql-connect "dbear-nosql" "Connect to a NoSQL database." t)
(autoload 'dbear-nosql-list-drivers "dbear-nosql" "List available NoSQL drivers.")
(autoload 'dbear-nosql-connect-mongodb "dbear-nosql" "Connect to MongoDB." t)
(autoload 'dbear-nosql-connect-redis "dbear-nosql" "Connect to Redis." t)
(autoload 'dbear-nosql-connect-neo4j "dbear-nosql" "Connect to Neo4j." t)
(autoload 'dbear-nosql-connect-cassandra "dbear-nosql" "Connect to Cassandra/ScyllaDB." t)
(autoload 'dbear-nosql-connect-milvus "dbear-nosql" "Connect to Milvus." t)
(autoload 'dbear-nosql-connect-chroma "dbear-nosql" "Connect to Chroma." t)
(autoload 'dbear-nosql-connect-surrealdb "dbear-nosql" "Connect to SurrealDB." t)
(autoload 'dbear-nosql-connect-qdrant "dbear-nosql" "Connect to Qdrant." t)
(autoload 'dbear-nosql-connect-couchdb "dbear-nosql" "Connect to CouchDB." t)
(autoload 'dbear-nosql-connect-arangodb "dbear-nosql" "Connect to ArangoDB." t)
(autoload 'dbear-nosql-connect-opensearch-doc "dbear-nosql" "Connect to OpenSearch (Documents)." t)
(autoload 'dbear-nosql-connect-elasticsearch-doc "dbear-nosql" "Connect to Elasticsearch (Documents)." t)
(autoload 'dbear-nosql-connect-meilisearch "dbear-nosql" "Connect to Meilisearch." t)
(autoload 'dbear-nosql-connect-typesense "dbear-nosql" "Connect to Typesense." t)
(autoload 'dbear-nosql-connect-influxdb2 "dbear-nosql" "Connect to InfluxDB 2." t)
(autoload 'dbear-nosql-connect-vespa "dbear-nosql" "Connect to Vespa." t)
(autoload 'dbear-nosql-connect-weaviate "dbear-nosql" "Connect to Weaviate." t)
(autoload 'dbear-nosql-connect-vearch "dbear-nosql" "Connect to Vearch." t)
(autoload 'dbear-nosql-connect-infinity "dbear-nosql" "Connect to Infinity." t)
(autoload 'dbear-nosql-connect-cratedb-http "dbear-nosql" "Connect to CrateDB (HTTP)." t)
(autoload 'dbear-nosql-connect-duckdb-http "dbear-nosql" "Connect to DuckDB (HTTP)." t)
(autoload 'dbear-nosql-connect-manticore-http "dbear-nosql" "Connect to Manticore Search (HTTP)." t)
(autoload 'dbear-nosql-connect-redis-vectorset "dbear-nosql" "Connect to Redis Vector Set." t)
(autoload 'dbear-nosql-connect-redis-search "dbear-nosql" "Connect to Redis Search." t)
(autoload 'dbear-nosql-connect-falkordb "dbear-nosql" "Connect to FalkorDB." t)
(autoload 'dbear-nosql-browser-open "dbear-nosql-browser" "Open NoSQL database browser." t)
(autoload 'dbear-nosql-query-open "dbear-nosql-query" "Open NoSQL query editor." t)
(autoload 'dbear-nosql-result-show "dbear-nosql-result" "Display NoSQL query results.")
(autoload 'dbear-nosql-result-show-value "dbear-nosql-result" "Display a NoSQL key-value result.")
(autoload 'dbear-nosql-result-show-keys "dbear-nosql-result" "Display NoSQL keys.")
(autoload 'dbear-nosql-result-show-graph "dbear-nosql-result" "Display NoSQL graph results.")

;; LSP Integration
(autoload 'dbear-lsp-setup "dbear-lsp" "Setup DBear LSP integration.")
(autoload 'dbear-lsp-start "dbear-lsp" "Start LSP for query buffer." t)
(autoload 'dbear-lsp-stop "dbear-lsp" "Stop LSP for query buffer." t)
(autoload 'dbear-lsp-restart "dbear-lsp" "Restart LSP for query buffer." t)
(autoload 'dbear-lsp-sync-schema "dbear-lsp" "Sync schema to LSP server." t)
(autoload 'dbear-lsp-refresh-schema "dbear-lsp" "Refresh schema in LSP server." t)
(autoload 'dbear-lsp-maybe-enable "dbear-lsp" "Enable LSP if conditions are met.")
(autoload 'dbear-lsp-check-server "dbear-lsp" "Check if LSP server is reachable." t)

;; Register LSP hooks (autoload ensures lazy loading)
(dbear-lsp-setup)

(require 'dbear-eieio)

;;; Main Entry Points

;;;###autoload
(defun dbear ()
  "Open DBear database manager.
This is the main entry point for DBear.  It opens the home screen
where you can manage connections and access database features."
  (interactive)
  (require 'dbear-core)
  (when (and dbear-auto-start-core
             (not (dbear-core-running-p)))
    (dbear-core-start))
  (require 'dbear-home)
  (dbear-home))

;;;###autoload
(defun dbear-browser ()
  "Open the database browser for an active connection.
If multiple connections are active, prompts for selection."
  (interactive)
  (require 'dbear-connect)
  (require 'dbear-browser)
  (let ((connections (dbear-connect-list-active)))
    (cond
     ((null connections)
      (if (yes-or-no-p "No active connections. Open connection wizard? ")
           (call-interactively #'dbear-connect)
         (user-error "No active connections")))
      ((= (length connections) 1)
       (dbear-browser-open (car connections)))
      (t
       (let ((conn-id (completing-read "Connection: " connections nil t)))
         (dbear-browser-open conn-id))))))

;;;###autoload
(defun dbear-query ()
  "Open a SQL query editor for an active connection.
If multiple connections are active, prompts for selection."
  (interactive)
  (require 'dbear-connect)
  (require 'dbear-query)
  (let ((connections (dbear-connect-list-active)))
    (cond
     ((null connections)
      (if (yes-or-no-p "No active connections. Open connection wizard? ")
           (call-interactively #'dbear-connect)
         (user-error "No active connections")))
     ((= (length connections) 1)
      (dbear-query-open (car connections)))
     (t
      (let ((conn-id (completing-read "Connection: " connections nil t)))
        (dbear-query-open conn-id))))))

;;;###autoload
(defun dbear-nosql ()
  "Open a NoSQL database connection or browser.
Prompts for connection selection if multiple active."
  (interactive)
  (require 'dbear-nosql)
  (require 'dbear-nosql-browser)
  (call-interactively #'dbear-nosql-connect))

;;; Utility Functions

(defun dbear-version ()
  "Display the DBear version."
  (interactive)
  (message "DBear version %s" dbear-version))

(defun dbear-status ()
  "Display the status of DBear."
  (interactive)
  (require 'dbear-core)
  (require 'dbear-connect)
  (let ((core-running (dbear-core-running-p))
        (connections (dbear-connect-list-active))
        (socket-concurrency (or (getenv "DBEAR_SOCKET_CONCURRENCY") "default"))
        (socket-pool (or (getenv "DBEAR_SOCKET_POOL_SIZE") "default"))
        (response-queue (or (getenv "DBEAR_RESPONSE_CHANNEL_SIZE") "default"))
        (query-timeout (or (getenv "DBEAR_QUERY_TIMEOUT_MS") "default"))
        (ipc-metrics (or (getenv "DBEAR_IPC_METRICS") "0")))
    (message "DBear: Core %s | Connections: %d | IPC: pool=%s concurrency=%s queue=%s timeout=%s metrics=%s"
             (if core-running "running" "stopped")
             (length connections)
             socket-pool
             socket-concurrency
             response-queue
             query-timeout
             ipc-metrics)))

;;; Cleanup

(defun dbear-quit ()
  "Quit DBear and disconnect all connections."
  (interactive)
  (require 'dbear-connect)
  (require 'dbear-core)
  (when (yes-or-no-p "Disconnect all connections and stop DBear? ")
    ;; Disconnect all connections
    (dolist (conn-id (dbear-connect-list-active))
      (dbear-connect-disconnect conn-id))
    ;; Stop core process
    (when (dbear-core-running-p)
      (dbear-core-stop))
    (message "DBear stopped")))

;;; Provide

(autoload 'dbear-query-execute-script "dbear-query" nil t)
(autoload 'dbear-query-toggle-autocommit "dbear-query" nil t)
(autoload 'dbear-query-set-isolation-level "dbear-query" nil t)
(autoload 'dbear-result-stage-insert-row "dbear-result" nil t)
(autoload 'dbear-result-stage-delete-row "dbear-result" nil t)
(autoload 'dbear-result-inspect-blob "dbear-result" nil t)
(autoload 'dbear-result-preview-pending-sql "dbear-result" nil t)
(autoload 'dbear-nosql-browser-extended-actions "dbear-nosql-browser" nil t)
(autoload 'dbear-erd-save-pinned-positions "dbear-erd" nil t)
(autoload 'dbear-connect-configure-jump-hosts "dbear-connect" nil t)

(provide 'dbear)
;;; dbear.el ends here
