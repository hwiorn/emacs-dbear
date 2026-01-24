;;; dbear-test.el --- Tests for DBear -*- lexical-binding: t; -*-

;;; Code:

(require 'ert)

(defvar dbear-test-load-path
  (expand-file-name "../lisp" (file-name-directory (or load-file-name buffer-file-name))))

(add-to-list 'load-path dbear-test-load-path)

(require 'dbear)

(ert-deftest dbear-test-driver-lookup ()
  "Test connection driver field handling."
  (let* ((conn (make-instance 'dbear-connection
                              :id "test-conn"
                              :driver "postgresql")))
    (should (stringp (dbear-connection-driver conn)))
    (should (equal (dbear-connection-driver conn) "postgresql"))))

(ert-deftest dbear-test-connection-create ()
  "Test connection object creation."
  (let ((conn (make-instance 'dbear-connection
                             :id "test-conn-1"
                             :name "Test Connection"
                             :driver "postgresql"
                             :host "localhost"
                             :port 5432
                             :database "testdb"
                             :user "testuser")))
    (should (dbear-connection-p conn))
    (should (equal (dbear-connection-id conn) "test-conn-1"))
    (should (equal (dbear-entity-name conn) "Test Connection"))
    (should (equal (dbear-connection-host conn) "localhost"))
    (should (equal (dbear-connection-port conn) 5432))
    (should (equal (dbear-connection-database conn) "testdb"))
    (should (equal (dbear-connection-user conn) "testuser"))
    (should (equal (dbear-connection-state conn) 'disconnected))))

(ert-deftest dbear-test-connection-p ()
  "Test dbear-connection-p predicate."
  (let ((conn (make-instance 'dbear-connection
                             :id "test-2"
                             :name "SQLite Test"
                             :driver "sqlite"
                             :database "/tmp/test.db")))
    (should (dbear-connection-p conn))
    (should-error (dbear-connection-p nil))
    (should-error (dbear-connection-p "not a connection"))
    (should-error (dbear-connection-p '(:id "fake")))))

(ert-deftest dbear-test-driver-class ()
  "Test connection driver defaults."
  (let ((conn (make-instance 'dbear-connection :id "test-driver-defaults")))
    (should (dbear-connection-p conn))
    (should (equal (dbear-connection-driver conn) "generic"))
    (should (equal (dbear-connection-host conn) "localhost"))
    (should (null (dbear-connection-port conn)))))

(ert-deftest dbear-test-database-class ()
  "Test dbear-database class structure."
  (let ((db (dbear-database :name "mydb")))
    (should (cl-typep db 'dbear-database))
    (should (equal (oref db name) "mydb"))
    (should (null (oref db schemas)))))

(ert-deftest dbear-test-schema-class ()
  "Test dbear-schema class structure."
  (let ((schema (dbear-schema :name "public")))
    (should (cl-typep schema 'dbear-schema))
    (should (equal (oref schema name) "public"))
    (should (null (oref schema tables)))
    (should (null (oref schema views)))
    (should (null (oref schema procedures)))))

(ert-deftest dbear-test-table-class ()
  "Test dbear-table class structure."
  (let ((table (dbear-table :name "users")))
    (should (cl-typep table 'dbear-table))
    (should (equal (oref table name) "users"))
    (should (null (oref table columns)))
    (should (null (oref table indexes)))
    (should (null (oref table constraints)))))

(ert-deftest dbear-test-column-class ()
  "Test dbear-column class structure."
  (let ((col (dbear-column :name "id"
                           :data-type "integer"
                           :nullable-p nil
                           :primary-key-p t)))
    (should (cl-typep col 'dbear-column))
    (should (equal (dbear-entity-name col) "id"))
    (should (equal (dbear-column-data-type col) "integer"))
    (should-not (dbear-column-nullable-p col))
    (should (dbear-column-primary-key-p col))))

(ert-deftest dbear-test-nested-structure ()
  "Test nested database structure."
  (let* ((col1 (dbear-column :name "id" :data-type "integer" :primary-key-p t))
         (col2 (dbear-column :name "name" :data-type "varchar"))
         (table (dbear-table :name "users" :columns (list col1 col2)))
         (schema (dbear-schema :name "public" :tables (list table)))
         (db (dbear-database :name "mydb" :schemas (list schema))))
    (should (equal (length (dbear-database-schemas db)) 1))
    (should (equal (dbear-entity-name (car (dbear-database-schemas db))) "public"))
    (should (equal (length (dbear-schema-tables (car (dbear-database-schemas db)))) 1))
    (should (equal (dbear-entity-name (car (dbear-schema-tables (car (dbear-database-schemas db))))) "users"))
    (should (equal (length (dbear-table-columns (car (dbear-schema-tables (car (dbear-database-schemas db)))))) 2))))

(provide 'dbear-test)
;;; dbear-test.el ends here
