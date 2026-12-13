;;; dbear-explain-test.el --- Tests for DBear EXPLAIN visualization -*- lexical-binding: t; -*-

;;; Commentary:
;;
;; ERT tests for dbear-explain.el
;; Tests the parsing and data structure functionality.
;; Display tests require magit-section and are skipped if unavailable.

;;; Code:

(require 'ert)
(require 'cl-lib)

;; Add lisp directory to load path
(defvar dbear-explain-test-load-path
  (expand-file-name "../lisp" (file-name-directory (or load-file-name buffer-file-name))))
(add-to-list 'load-path dbear-explain-test-load-path)

;; Provide a minimal magit-section shim when magit-section is not on load-path
;; so all 17 EXPLAIN parsing and structure tests execute in headless CI.
(defvar dbear-explain-test--magit-available
  (or (condition-case nil
          (progn (require 'magit-section) t)
        (error nil))
      (progn
        (require 'eieio)
        (unless (find-class 'magit-section nil)
          (defclass magit-section () ()))
        (unless (fboundp 'magit-section-mode)
          (define-derived-mode magit-section-mode special-mode "Magit-Section"))
        (unless (fboundp 'magit-insert-section)
          (defmacro magit-insert-section (_type &rest body) `(progn ,@body)))
        (unless (fboundp 'magit-insert-heading)
          (defun magit-insert-heading (&rest args) (apply #'insert args)))
        (provide 'magit-section)
        t)))

;; Only load dbear-explain if magit-section is available
;; Otherwise, we'll test the parsing functions in isolation
(when dbear-explain-test--magit-available
  (require 'dbear-explain))

;;; Test Data

(defconst dbear-explain-test--pg-output
  '(("Seq Scan on users  (cost=0.00..35.50 rows=2550 width=36)")
    ("  Filter: (age > 30)"))
  "Sample PostgreSQL EXPLAIN output.")

(defconst dbear-explain-test--pg-analyze-output
  '(("Seq Scan on users  (cost=0.00..35.50 rows=2550 width=36) (actual time=0.012..0.015 rows=100 loops=1)")
    ("  Filter: (age > 30)")
    ("  Rows Removed by Filter: 50"))
  "Sample PostgreSQL EXPLAIN ANALYZE output.")

(defconst dbear-explain-test--mysql-columns
  '("id" "select_type" "table" "partitions" "type" "possible_keys" "key" "key_len" "ref" "rows" "filtered" "Extra"))

(defconst dbear-explain-test--mysql-rows
  '((1 "SIMPLE" "users" nil "ALL" nil nil nil nil 100 "10.00" "Using where")))

(defconst dbear-explain-test--sqlite-columns
  '("id" "parent" "notused" "detail"))

(defconst dbear-explain-test--sqlite-rows
  '((0 0 0 "SCAN users")
    (1 0 0 "SEARCH orders USING INDEX idx_orders_user_id (user_id=?)")))

;;; Structure Tests

(ert-deftest dbear-explain-test-plan-node-create ()
  "Test plan node creation."
  (skip-unless dbear-explain-test--magit-available)
  (let ((node (dbear-plan-node-create
               :type "Seq Scan"
               :relation "users"
               :cost-total 35.50
               :rows 100)))
    (should (equal (dbear-plan-node-type node) "Seq Scan"))
    (should (equal (dbear-plan-node-relation node) "users"))
    (should (equal (dbear-plan-node-cost-total node) 35.50))
    (should (equal (dbear-plan-node-rows node) 100))))

(ert-deftest dbear-explain-test-plan-node-children ()
  "Test plan node with children."
  (skip-unless dbear-explain-test--magit-available)
  (let* ((child (dbear-plan-node-create :type "Index Scan" :relation "orders"))
         (parent (dbear-plan-node-create :type "Nested Loop" :children (list child))))
    (should (equal (length (dbear-plan-node-children parent)) 1))
    (should (equal (dbear-plan-node-type (car (dbear-plan-node-children parent))) "Index Scan"))))

;;; Parsing Tests

(ert-deftest dbear-explain-test-parse-postgresql ()
  "Test PostgreSQL EXPLAIN parsing."
  (skip-unless dbear-explain-test--magit-available)
  (let ((tree (dbear-explain--parse-postgresql '("QUERY PLAN") dbear-explain-test--pg-output)))
    (should tree)
    (should (equal (dbear-plan-node-type tree) "Seq Scan"))
    (should (equal (dbear-plan-node-relation tree) "users"))))

(ert-deftest dbear-explain-test-parse-mysql ()
  "Test MySQL EXPLAIN parsing."
  (skip-unless dbear-explain-test--magit-available)
  (let ((tree (dbear-explain--parse-mysql dbear-explain-test--mysql-columns
                                          dbear-explain-test--mysql-rows)))
    (should tree)
    (should (equal (dbear-plan-node-type tree) "SIMPLE"))
    (should (equal (dbear-plan-node-relation tree) "users"))
    (should (equal (dbear-plan-node-rows tree) 100))))

(ert-deftest dbear-explain-test-parse-sqlite ()
  "Test SQLite EXPLAIN QUERY PLAN parsing."
  (skip-unless dbear-explain-test--magit-available)
  (let ((tree (dbear-explain--parse-sqlite dbear-explain-test--sqlite-columns
                                           dbear-explain-test--sqlite-rows)))
    (should tree)
    ;; Root should be the SCAN
    (should (or (equal (dbear-plan-node-type tree) "Table Scan")
                (dbear-plan-node-children tree)))))

(ert-deftest dbear-explain-test-parse-generic ()
  "Test generic EXPLAIN parsing."
  (skip-unless dbear-explain-test--magit-available)
  (let ((tree (dbear-explain--parse-generic '("plan") '(("Step 1: Scan table")
                                                        ("Step 2: Filter rows")))))
    (should tree)
    (should (equal (dbear-plan-node-type tree) "Query Plan"))
    (should (equal (length (dbear-plan-node-children tree)) 2))))

;;; Helper Function Tests

(ert-deftest dbear-explain-test-count-leading-spaces ()
  "Test leading space counting."
  (skip-unless dbear-explain-test--magit-available)
  (should (equal (dbear-explain--count-leading-spaces "test") 0))
  (should (equal (dbear-explain--count-leading-spaces "  test") 2))
  (should (equal (dbear-explain--count-leading-spaces "->  test") 2))
  (should (equal (dbear-explain--count-leading-spaces "    ->  test") 6)))

(ert-deftest dbear-explain-test-is-explain-result ()
  "Test EXPLAIN query detection."
  (skip-unless dbear-explain-test--magit-available)
  (should (dbear-explain--is-explain-result-p "EXPLAIN SELECT * FROM users"))
  (should (dbear-explain--is-explain-result-p "explain select * from users"))
  (should (dbear-explain--is-explain-result-p "  EXPLAIN ANALYZE SELECT * FROM users"))
  (should-not (dbear-explain--is-explain-result-p "SELECT * FROM users"))
  (should-not (dbear-explain--is-explain-result-p "-- EXPLAIN SELECT * FROM users")))

;;; Display Tests

(ert-deftest dbear-explain-test-display-creates-buffer ()
  "Test that display creates a buffer."
  (skip-unless dbear-explain-test--magit-available)
  (let ((buf (dbear-explain-display '("QUERY PLAN") dbear-explain-test--pg-output
                                    :sql "EXPLAIN SELECT * FROM users"
                                    :driver "postgresql")))
    (unwind-protect
        (progn
          (should buf)
          (should (buffer-live-p buf))
          (with-current-buffer buf
            (should (eq major-mode 'dbear-explain-mode))))
      (when (buffer-live-p buf)
        (kill-buffer buf)))))

(ert-deftest dbear-explain-test-mode-map ()
  "Test that explain mode has expected keybindings."
  (skip-unless dbear-explain-test--magit-available)
  (should (keymapp dbear-explain-mode-map))
  (should (lookup-key dbear-explain-mode-map (kbd "TAB")))
  (should (lookup-key dbear-explain-mode-map "q"))
  (should (lookup-key dbear-explain-mode-map "c")))

;;; Face Tests

(ert-deftest dbear-explain-test-faces-defined ()
  "Test that all faces are defined."
  (skip-unless dbear-explain-test--magit-available)
  (should (facep 'dbear-explain-node-type))
  (should (facep 'dbear-explain-relation))
  (should (facep 'dbear-explain-cost))
  (should (facep 'dbear-explain-expensive))
  (should (facep 'dbear-explain-timing))
  (should (facep 'dbear-explain-rows)))

;;; Customization Tests

(ert-deftest dbear-explain-test-customization-vars ()
  "Test that customization variables exist."
  (skip-unless dbear-explain-test--magit-available)
  (should (boundp 'dbear-explain-show-costs))
  (should (boundp 'dbear-explain-show-timing))
  (should (boundp 'dbear-explain-highlight-expensive))
  (should (boundp 'dbear-explain-expensive-threshold)))

;;; PostgreSQL Line Parsing Tests

(ert-deftest dbear-explain-test-parse-pg-seq-scan ()
  "Test parsing PostgreSQL Seq Scan line."
  (skip-unless dbear-explain-test--magit-available)
  (let ((node (dbear-explain--parse-pg-line
               "Seq Scan on users  (cost=0.00..35.50 rows=2550 width=36)")))
    (should node)
    (should (equal (dbear-plan-node-type node) "Seq Scan"))
    (should (equal (dbear-plan-node-relation node) "users"))
    (should (equal (dbear-plan-node-cost-startup node) 0.0))
    (should (equal (dbear-plan-node-cost-total node) 35.50))
    (should (equal (dbear-plan-node-rows node) 2550))
    (should (equal (dbear-plan-node-width node) 36))))

(ert-deftest dbear-explain-test-parse-pg-index-scan ()
  "Test parsing PostgreSQL Index Scan line."
  (skip-unless dbear-explain-test--magit-available)
  (let ((node (dbear-explain--parse-pg-line
               "->  Index Scan using users_pkey on users  (cost=0.29..8.30 rows=1 width=36)")))
    (should node)
    (should (equal (dbear-plan-node-type node) "Index Scan"))
    (should (equal (dbear-plan-node-index node) "users_pkey"))
    (should (equal (dbear-plan-node-relation node) "users"))))

(ert-deftest dbear-explain-test-parse-pg-with-actual ()
  "Test parsing PostgreSQL line with actual timing."
  (skip-unless dbear-explain-test--magit-available)
  (let ((node (dbear-explain--parse-pg-line
               "Seq Scan on users  (cost=0.00..35.50 rows=100 width=36) (actual time=0.012..0.015 rows=100 loops=1)")))
    (should node)
    (should (equal (dbear-plan-node-actual-time-start node) 0.012))
    (should (equal (dbear-plan-node-actual-time-total node) 0.015))
    (should (equal (dbear-plan-node-actual-rows node) 100))
    (should (equal (dbear-plan-node-actual-loops node) 1))))

;;; SQLite Detail Parsing Tests

(ert-deftest dbear-explain-test-parse-sqlite-scan ()
  "Test parsing SQLite SCAN detail."
  (skip-unless dbear-explain-test--magit-available)
  (let ((node (dbear-explain--parse-sqlite-detail "SCAN users")))
    (should node)
    (should (equal (dbear-plan-node-type node) "Table Scan"))
    (should (equal (dbear-plan-node-relation node) "users"))))

(ert-deftest dbear-explain-test-parse-sqlite-search ()
  "Test parsing SQLite SEARCH detail."
  (skip-unless dbear-explain-test--magit-available)
  (let ((node (dbear-explain--parse-sqlite-detail
               "SEARCH users USING INDEX idx_users_name (name=?)")))
    (should node)
    (should (equal (dbear-plan-node-type node) "Index Search"))
    (should (equal (dbear-plan-node-relation node) "users"))
    (should (equal (dbear-plan-node-index node) "idx_users_name"))))

(ert-deftest dbear-explain-test-parse-pg-json ()
  "Test parsing PostgreSQL EXPLAIN (ANALYZE, FORMAT JSON) output."
  (skip-unless dbear-explain-test--magit-available)
  (let* ((json "[{\"Plan\":{\"Node Type\":\"Hash Join\",\"Startup Cost\":1.5,\"Total Cost\":42.0,\"Plan Rows\":100,\"Plans\":[{\"Node Type\":\"Seq Scan\",\"Relation Name\":\"users\",\"Total Cost\":15.0,\"Plan Rows\":50}]}}]")
         (root (dbear-explain-parse-json json)))
    (should (dbear-plan-node-p root))
    (should (equal (dbear-plan-node-type root) "Hash Join"))
    (should (= (dbear-plan-node-cost-total root) 42.0))
    (should (= (length (dbear-plan-node-children root)) 1))
    (should (equal (dbear-plan-node-relation (car (dbear-plan-node-children root))) "users"))))

(ert-deftest dbear-explain-test-parse-postgresql-auto-json ()
  "Test that `dbear-explain--parse-postgresql' auto-detects FORMAT JSON rows."
  (skip-unless dbear-explain-test--magit-available)
  (let* ((rows '(("[{\"Plan\":{\"Node Type\":\"Index Scan\",\"Relation Name\":\"orders\",\"Total Cost\":8.2}}]") ))
         (root (dbear-explain--parse-postgresql '("QUERY PLAN") rows)))
    (should (dbear-plan-node-p root))
    (should (equal (dbear-plan-node-type root) "Index Scan"))
    (should (equal (dbear-plan-node-relation root) "orders"))))

(ert-deftest dbear-explain-test-parse-mysql-json ()
  "Test parsing MySQL EXPLAIN FORMAT=JSON output."
  (skip-unless dbear-explain-test--magit-available)
  (let* ((json "{\"query_block\":{\"cost_info\":{\"query_cost\":\"12.50\"},\"nested_loop\":[{\"table\":{\"table_name\":\"users\",\"access_type\":\"ref\",\"key\":\"idx_email\",\"rows_examined_per_scan\":4}}]}}")
         (root (dbear-explain-parse-json json)))
    (should (dbear-plan-node-p root))
    (should (equal (dbear-plan-node-type root) "Query Block"))
    (should (= (dbear-plan-node-cost-total root) 12.5))
    (should (= (length (dbear-plan-node-children root)) 1))
    (should (equal (dbear-plan-node-relation (car (dbear-plan-node-children root))) "users"))
    (should (equal (dbear-plan-node-index (car (dbear-plan-node-children root))) "idx_email"))))

(ert-deftest dbear-explain-test-parse-mysql-auto-json ()
  "Test that `dbear-explain--parse-mysql' auto-detects FORMAT=JSON rows."
  (skip-unless dbear-explain-test--magit-available)
  (let* ((rows '(("{\"query_block\":{\"table\":{\"table_name\":\"orders\",\"access_type\":\"const\"}}}")))
         (root (dbear-explain--parse-mysql '("EXPLAIN") rows)))
    (should (dbear-plan-node-p root))
    (should (equal (dbear-plan-node-type root) "Query Block"))
    (should (equal (dbear-plan-node-relation (car (dbear-plan-node-children root))) "orders"))))

(provide 'dbear-explain-test)
;;; dbear-explain-test.el ends here
