;;; dbear-safety-test.el --- Tests for connection safety guards & env badges -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-safety)

(ert-deftest dbear-safety-test-classify-sql ()
  "Classifies read, transaction, bounded DML, unbounded DML, and destructive DDL."
  (should (eq (dbear-safety-classify-sql "SELECT * FROM users") 'read))
  (should (eq (dbear-safety-classify-sql "-- DROP TABLE fake\nSELECT 'DROP TABLE x'") 'read))
  (should (eq (dbear-safety-classify-sql "WITH cte AS (SELECT 1) SELECT * FROM cte") 'read))
  (should (eq (dbear-safety-classify-sql "BEGIN;") 'transaction))
  (should (eq (dbear-safety-classify-sql "UPDATE users SET active = 1 WHERE id = 5") 'dml-write))
  (should (eq (dbear-safety-classify-sql "DELETE FROM users") 'dml-unbounded))
  (should (eq (dbear-safety-classify-sql "UPDATE users SET active = 0") 'dml-unbounded))
  (should (eq (dbear-safety-classify-sql "DROP TABLE users") 'ddl-destructive))
  (should (eq (dbear-safety-classify-sql "TRUNCATE TABLE logs") 'ddl-destructive)))

(ert-deftest dbear-safety-test-readonly-blocks-writes ()
  "Read-only connection allows SELECT but blocks INSERT/UPDATE/DELETE/DROP."
  (let ((dbear-safety--profiles (make-hash-table :test 'equal))
        (dbear-safety-enabled t))
    (dbear-safety-set-profile "ro-db" 'prod t)
    (should (dbear-safety-check-execution "ro-db" "SELECT 1"))
    (should-error (dbear-safety-check-execution "ro-db" "INSERT INTO t VALUES (1)") :type 'user-error)
    (should-error (dbear-safety-check-execution "ro-db" "DROP TABLE t") :type 'user-error)
    (let ((badge (dbear-safety-badge "ro-db")))
      (should (string-match-p "PROD" badge))
      (should (string-match-p "\\[RO\\]" badge)))))

(ert-deftest dbear-safety-test-prod-destructive-requires-yes ()
  "Prod destructive queries require typing YES and abort otherwise."
  (let ((dbear-safety--profiles (make-hash-table :test 'equal))
        (dbear-safety-enabled t))
    (dbear-safety-set-profile "prod-db" 'prod nil)
    (cl-letf (((symbol-function 'read-string) (lambda (&rest _) "no")))
      (should-error (dbear-safety-check-execution "prod-db" "DROP TABLE orders") :type 'user-error))
    (cl-letf (((symbol-function 'read-string) (lambda (&rest _) "YES")))
      (should (dbear-safety-check-execution "prod-db" "DROP TABLE orders")))))

(provide 'dbear-safety-test)
;;; dbear-safety-test.el ends here
