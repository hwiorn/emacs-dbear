;;; dbear-menu.el --- Master Transient Command Hub for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, menu

;; This file is part of DBear.

;;; Commentary:
;;
;; Single unified `transient' command hub (`M-x dbear-menu') giving quick
;; access to Connections, Workspace Tabs/Sessions, ERD, Safety Guards,
;; Productivity Tools, Activity Monitor, Plugins, and Release Setup.

;;; Code:

(require 'transient)

;;;###autoload
(transient-define-prefix dbear-menu ()
  "DBear Master Command Hub."
  [["Connections & Navigation"
    ("h" "Home Dashboard" dbear-home)
    ("c" "Connect to Database" dbear-connect)
    ("o" "Search DB Objects" dbear-search-objects)
    ("e" "Open Live ERD" dbear-erd-open)
    ("E" "ERD Demo" dbear-erd-demo)]
   ["Workspace & Session Tabs"
    ("n" "New SQL Script Tab" dbear-layout-new-script)
    ("]" "Next Tab" dbear-layout-next-tab)
    ("[" "Previous Tab" dbear-layout-prev-tab)
    ("t" "List/Switch Tabs" dbear-layout-list-tabs)
    ("k" "Close Tab" dbear-layout-close-tab)
    ("u" "Reopen Closed Tab" dbear-layout-reopen-closed-tab)
    ("s" "Switch Session" dbear-layout-switch-session)
    ("1" "Toggle Sidebar" dbear-layout-toggle-sidebar)
    ("2" "Toggle Bottom Panel" dbear-layout-toggle-bottom)
    ("r" "Reset 3-Pane Layout" dbear-layout-reset)]]
  [["Tools, Refactor & Safety"
    ("P" "Configure Safety / Env" dbear-safety-configure-connection)
    ("R" "Toggle Read-Only" dbear-safety-toggle-read-only)
    ("a" "Attach .sql File to Conn" dbear-query-attach-connection)
    ("i" "Import CSV -> SQL" dbear-import-csv)
    ("j" "Import JSON -> SQL" dbear-import-json)
    ("D" "Import DBeaver Connections" dbear-import-dbeaver-connections)
    ("d" "Schema Diff (2 Conns)" dbear-schema-diff)
    ("~" "Row Data Diff (2 Conns)" dbear-data-diff)
    (">" "Transfer Table (2 Conns)" dbear-transfer-table)
    ("%" "Convert SQL Dialect" dbear-refactor-convert-dialect)
    ("m" "Activity Monitor" dbear-monitor-open)
    ("O" "Blocking Lock Tree" dbear-monitor-locks)
    ("U" "Users & Roles" dbear-monitor-roles)
    ("f" "Find Table Usages" dbear-find-usages)
    ("*" "Pin/Unpin Favorite Table" dbear-favorite-toggle)
    ("F" "New Migration File" dbear-generate-migration-file)
    ("W" "Init Project .dbear.el" dbear-project-init)
    ("w" "Apply Project .dbear.el" dbear-project-apply)
    ("B" "Native DB Backup Dump" dbear-backup-dump)
    ("V" "Native DB Restore" dbear-backup-restore)
    ("b" "Insert SQL Bookmark" dbear-bookmark-insert)
    ("M" "Save SQL Bookmark" dbear-bookmark-save)
    ("H" "Query History Browser" dbear-history-open)
    ("L" "SQL Anti-Pattern Lint" dbear-lint-buffer)
    ("G" "Codegen Model from Table" dbear-codegen-from-table)
    ("X" "Export Full Schema DDL" dbear-export-schema-ddl)
    ("K" "Generate Mock INSERT SQL" dbear-generate-mock-sql)
    ("z" "Table Storage Inspector" dbear-storage-inspect)
    ("I" "Unused Indexes Inspector" dbear-storage-unused-indexes)
    ("A" "Cloud IAM Auth Token" dbear-cloud-auth-fetch-token)
    ("C" "SSH Config Hosts" dbear-ssh-config-hosts)
    ("J" "Bootstrap Remote SSH Server" dbear-remote-bootstrap)
    ("Y" "Schema Properties" dbear-schema-properties)
    ("Z" "Alter Schema Property" dbear-schema-alter)
    ("!" "Connection Healthcheck" dbear-health-check)
    ("T" "Benchmark Current SQL" dbear-query-benchmark)]
   ["System & Plugins"
    ("p" "Plugin Manager" dbear-plugin-manager)
    ("S" "Setup / Download Binaries" dbear-setup)
    ("?" "Setup Status" dbear-setup-status)
    ("q" "Quit Menu" transient-quit-one)]
   ["Transactions, Grid & Remote"
    ("ta" "Toggle Auto-Commit" dbear-query-toggle-autocommit)
    ("ti" "Set Isolation Level" dbear-query-set-isolation-level)
    ("tx" "Execute Multi-SQL Script" dbear-query-execute-script)
    ("gi" "Stage INSERT Row" dbear-result-stage-insert-row)
    ("gd" "Stage DELETE Row" dbear-result-stage-delete-row)
    ("gp" "Preview Pending SQL" dbear-result-preview-pending-sql)
    ("gb" "Inspect BLOB / Hex" dbear-result-inspect-blob)
    ("ne" "NoSQL Extended Actions" dbear-nosql-browser-extended-actions)
    ("ep" "Save ERD Pinned Layout" dbear-erd-save-pinned-positions)
    ("rj" "Configure SSH Jump Hops" dbear-connect-configure-jump-hosts)]])

(provide 'dbear-menu)
;;; dbear-menu.el ends here
