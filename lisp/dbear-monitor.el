;;; dbear-monitor.el --- Database Session & Activity Monitor for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, monitor

;; This file is part of DBear.

;;; Commentary:
;;
;; DBeaver-style Session Manager / Activity Monitor supporting PostgreSQL,
;; MySQL/MariaDB, SQL Server, Oracle, ClickHouse, and SQLite.

;;; Code:

(require 'cl-lib)

(declare-function dbear-query-execute-sql "dbear-query" (conn-id sql))

(defun dbear-monitor-activity-sql (driver)
  "Return the active-sessions/processlist SQL query for DRIVER."
  (let ((d (downcase (or driver ""))))
    (cond
     ((string-match-p "postgres\\|cockroach\\|timescale\\|greenplum\\|redshift" d)
      "SELECT pid, usename, datname, state, query_start, LEFT(query, 120) AS query FROM pg_stat_activity ORDER BY query_start DESC;")
     ((string-match-p "mysql\\|mariadb\\|tidb\\|starrocks\\|doris" d)
      "SHOW FULL PROCESSLIST;")
     ((string-match-p "mssql\\|sqlserver\\|azure" d)
      "SELECT r.session_id, s.login_name, r.status, r.command, r.wait_type, r.total_elapsed_time FROM sys.dm_exec_requests r JOIN sys.dm_exec_sessions s ON r.session_id = s.session_id;")
     ((string-match-p "oracle" d)
      "SELECT sid, serial#, username, status, machine, program FROM v$session WHERE username IS NOT NULL;")
     ((string-match-p "clickhouse" d)
      "SELECT query_id, user, elapsed, read_rows, substring(query, 1, 120) AS query FROM system.processes;")
     ((string-match-p "sqlite\\|libsql" d)
      "PRAGMA database_list;")
     (t
      (user-error "Activity monitor SQL not defined for driver: %s" driver)))))

(defun dbear-monitor-kill-sql (driver session-id)
  "Return the terminate-session SQL statement for DRIVER and SESSION-ID."
  (let ((d (downcase (or driver "")))
        (sid (format "%s" session-id)))
    (cond
     ((string-match-p "postgres\\|cockroach\\|timescale\\|greenplum" d)
      (format "SELECT pg_terminate_backend(%s);" sid))
     ((string-match-p "mysql\\|mariadb\\|tidb" d)
      (format "KILL %s;" sid))
     ((string-match-p "mssql\\|sqlserver" d)
      (format "KILL %s;" sid))
     ((string-match-p "clickhouse" d)
      (format "KILL QUERY WHERE query_id = '%s';" (replace-regexp-in-string "'" "''" sid)))
     (t
      (user-error "Kill session SQL not supported for driver: %s" driver)))))

;;;###autoload
(defun dbear-monitor-open (conn-id driver)
  "Open live database session monitor for CONN-ID using DRIVER."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (completing-read "Database driver: "
                          '("postgresql" "mysql" "mariadb" "mssql" "oracle" "clickhouse" "sqlite")
                          nil nil)))
  (require 'dbear-query)
  (dbear-query-execute-sql conn-id (dbear-monitor-activity-sql driver)))

(provide 'dbear-monitor)
;;; dbear-monitor.el ends here
