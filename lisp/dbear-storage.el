;;; dbear-storage.el --- Table Storage Size & Unused Index Inspector -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, storage, dba, performance

;; This file is part of DBear.

;;; Commentary:
;;
;; Multi-dialect DBA storage & index health queries (DBeaver storage
;; inspector): table sizes, index sizes, and unused index detection across
;; PostgreSQL, MySQL/MariaDB, SQL Server, Oracle, ClickHouse, and SQLite.

;;; Code:

(require 'cl-lib)

(declare-function dbear-query-execute-sql "dbear-query" (conn-id sql))

(defun dbear-storage-table-sizes-sql (driver)
  "Return table storage size SQL query for DRIVER."
  (let ((d (downcase (or driver ""))))
    (cond
     ((string-match-p "postgres\\|timescale\\|cockroach\\|greenplum" d)
      "SELECT schemaname, relname AS table_name, pg_size_pretty(pg_total_relation_size(relid)) AS total_size, pg_size_pretty(pg_relation_size(relid)) AS table_size, pg_size_pretty(pg_indexes_size(relid)) AS index_size, n_live_tup AS est_rows FROM pg_catalog.pg_statio_user_tables JOIN pg_catalog.pg_stat_user_tables USING (relid, schemaname, relname) ORDER BY pg_total_relation_size(relid) DESC LIMIT 50;")
     ((string-match-p "mysql\\|mariadb\\|tidb" d)
      "SELECT table_schema, table_name, ROUND((data_length + index_length) / 1048576, 2) AS total_mb, ROUND(data_length / 1048576, 2) AS data_mb, ROUND(index_length / 1048576, 2) AS index_mb, table_rows FROM information_schema.TABLES WHERE table_schema NOT IN ('information_schema','mysql','performance_schema','sys') ORDER BY (data_length + index_length) DESC LIMIT 50;")
     ((string-match-p "mssql\\|sqlserver\\|azure" d)
      "SELECT TOP 50 t.name AS table_name, p.rows, CAST(ROUND((SUM(a.total_pages) * 8) / 1024.0, 2) AS NUMERIC(18,2)) AS total_mb FROM sys.tables t JOIN sys.indexes i ON t.object_id = i.object_id JOIN sys.partitions p ON i.object_id = p.object_id AND i.index_id = p.index_id JOIN sys.allocation_units a ON p.partition_id = a.container_id GROUP BY t.name, p.rows ORDER BY total_mb DESC;")
     ((string-match-p "clickhouse" d)
      "SELECT database, table, formatReadableSize(sum(bytes_on_disk)) AS disk_size, sum(rows) AS total_rows, count() AS parts FROM system.parts WHERE active GROUP BY database, table ORDER BY sum(bytes_on_disk) DESC LIMIT 50;")
     ((string-match-p "oracle" d)
      "SELECT owner, segment_name, ROUND(SUM(bytes)/1048576, 2) AS total_mb FROM dba_segments WHERE segment_type = 'TABLE' GROUP BY owner, segment_name ORDER BY total_mb DESC FETCH FIRST 50 ROWS ONLY;")
     ((string-match-p "sqlite\\|libsql" d)
      "SELECT name, type FROM sqlite_master WHERE type IN ('table','index') ORDER BY type, name;")
     (t
      (user-error "Table size inspection not defined for driver: %s" driver)))))

(defun dbear-storage-unused-indexes-sql (driver)
  "Return unused index inspection SQL query for DRIVER."
  (let ((d (downcase (or driver ""))))
    (cond
     ((string-match-p "postgres\\|timescale\\|cockroach" d)
      "SELECT schemaname, relname AS table_name, indexrelname AS index_name, idx_scan, pg_size_pretty(pg_relation_size(indexrelid)) AS index_size FROM pg_stat_user_indexes WHERE idx_scan = 0 AND indexrelname NOT LIKE '%_pkey' ORDER BY pg_relation_size(indexrelid) DESC LIMIT 50;")
     ((string-match-p "mysql\\|mariadb" d)
      "SELECT object_schema, object_name AS table_name, index_name FROM performance_schema.table_io_waits_summary_by_index_usage WHERE index_name IS NOT NULL AND count_star = 0 AND index_name <> 'PRIMARY' ORDER BY object_schema, object_name LIMIT 50;")
     ((string-match-p "mssql\\|sqlserver" d)
      "SELECT TOP 50 OBJECT_NAME(i.object_id) AS table_name, i.name AS index_name, s.user_seeks, s.user_scans, s.user_updates FROM sys.indexes i LEFT JOIN sys.dm_db_index_usage_stats s ON i.object_id = s.object_id AND i.index_id = s.index_id WHERE i.is_primary_key = 0 AND COALESCE(s.user_seeks, 0) + COALESCE(s.user_scans, 0) = 0 ORDER BY s.user_updates DESC;")
     (t
      (user-error "Unused index inspection not defined for driver: %s" driver)))))

;;;###autoload
(defun dbear-storage-inspect (conn-id driver)
  "Inspect table and index storage sizes on CONN-ID for DRIVER."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (completing-read "Database driver: "
                          '("postgresql" "mysql" "mariadb" "mssql" "clickhouse" "oracle" "sqlite")
                          nil nil)))
  (require 'dbear-query)
  (dbear-query-execute-sql conn-id (dbear-storage-table-sizes-sql driver)))

;;;###autoload
(defun dbear-storage-unused-indexes (conn-id driver)
  "Inspect unused indexes on CONN-ID for DRIVER."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (completing-read "Database driver: " '("postgresql" "mysql" "mariadb" "mssql") nil nil)))
  (require 'dbear-query)
  (dbear-query-execute-sql conn-id (dbear-storage-unused-indexes-sql driver)))

(provide 'dbear-storage)
;;; dbear-storage.el ends here
