;;; dbear-storage-test.el --- Tests for DBA storage inspector & live codegen/mock -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-storage)
(require 'dbear-codegen)
(require 'dbear-tools)

(ert-deftest dbear-storage-test-table-sizes-and-unused-indexes ()
  "Generates dialect-specific storage size and unused index queries."
  (should (string-match-p "pg_total_relation_size" (dbear-storage-table-sizes-sql "postgresql")))
  (should (string-match-p "information_schema.TABLES" (dbear-storage-table-sizes-sql "mysql")))
  (should (string-match-p "allocation_units" (dbear-storage-table-sizes-sql "mssql")))
  (should (string-match-p "system.parts" (dbear-storage-table-sizes-sql "clickhouse")))
  (should (string-match-p "pg_stat_user_indexes" (dbear-storage-unused-indexes-sql "postgresql")))
  (should (string-match-p "table_io_waits_summary_by_index_usage" (dbear-storage-unused-indexes-sql "mysql"))))

(ert-deftest dbear-codegen-test-live-from-table-mocked ()
  "Fetches table columns via metadata RPC and generates Rust model buffer."
  (require 'dbear-core)
  (require 'dbear-layout)
  (let ((dbear-layout-enabled nil))
    (unwind-protect
        (cl-letf (((symbol-function 'dbear-core-metadata)
                   (lambda (_conn-id _type &rest args)
                     (funcall (plist-get args :callback)
                              '((data . ((columns . (((name . "id") (type . "BIGINT") (nullable . nil))
                                                     ((name . "title") (type . "VARCHAR") (nullable . t)))))))))))
          (dbear-codegen-from-table "conn-1" "posts" 'rust)
          (let ((buf (get-buffer "*DBear Model: posts (rust)*")))
            (should (buffer-live-p buf))
            (with-current-buffer buf
              (should (string-match-p "pub struct Posts" (buffer-string)))
              (should (string-match-p "pub title: Option<String>," (buffer-string))))))
      (when-let* ((b (get-buffer "*DBear Model: posts (rust)*")))
        (kill-buffer b)))))

(provide 'dbear-storage-test)
;;; dbear-storage-test.el ends here
