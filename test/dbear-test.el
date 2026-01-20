;;; dbear-test.el --- Tests for DBear -*- lexical-binding: t; -*-

;;; Code:

(require 'ert)

(defvar dbear-test-load-path
  (expand-file-name "../lisp" (file-name-directory (or load-file-name buffer-file-name))))

(add-to-list 'load-path dbear-test-load-path)

(require 'dbear)

(ert-deftest dbear-test-driver-lookup ()
  "Test driver lookup by ID."
  (let ((pg-driver (dbear-get-driver "postgresql"))
        (mysql-driver (dbear-get-driver "mysql"))
        (sqlite-driver (dbear-get-driver "sqlite"))
        (unknown-driver (dbear-get-driver "unknown")))
    (should pg-driver)
    (should mysql-driver)
    (should sqlite-driver)
    (should-not unknown-driver)
    (should (equal (oref pg-driver name) "PostgreSQL"))
    (should (equal (oref pg-driver default-port) 5432))
    (should (equal (oref mysql-driver default-port) 3306))
    (should-not (oref sqlite-driver default-port))))

(ert-deftest dbear-test-connection-create ()
  "Test connection object creation."
  (let* ((driver (dbear-get-driver "postgresql"))
         (conn (dbear-connection-create
                :id "test-conn-1"
                :name "Test Connection"
                :driver driver
                :host "localhost"
                :port 5432
                :database "testdb"
                :user "testuser")))
    (should (dbear-connection-p conn))
    (should (equal (oref conn id) "test-conn-1"))
    (should (equal (oref conn name) "Test Connection"))
    (should (equal (oref conn host) "localhost"))
    (should (equal (oref conn port) 5432))
    (should (equal (oref conn database) "testdb"))
    (should (equal (oref conn user) "testuser"))
    (should (equal (oref conn state) 'disconnected))))

(ert-deftest dbear-test-connection-p ()
  "Test dbear-connection-p predicate."
  (let* ((driver (dbear-get-driver "sqlite"))
         (conn (dbear-connection-create
                :id "test-2"
                :name "SQLite Test"
                :driver driver
                :database "/tmp/test.db")))
    (should (dbear-connection-p conn))
    (should-not (dbear-connection-p nil))
    (should-not (dbear-connection-p "not a connection"))
    (should-not (dbear-connection-p '(:id "fake")))))

(ert-deftest dbear-test-driver-class ()
  "Test dbear-driver class structure."
  (let ((driver (dbear-driver :id "test-driver"
                              :name "Test Driver"
                              :icon "test-icon"
                              :default-port 9999
                              :url-template "jdbc:test://{host}:{port}/{database}")))
    (should (cl-typep driver 'dbear-driver))
    (should (equal (oref driver id) "test-driver"))
    (should (equal (oref driver name) "Test Driver"))
    (should (equal (oref driver icon) "test-icon"))
    (should (equal (oref driver default-port) 9999))
    (should (equal (oref driver url-template) "jdbc:test://{host}:{port}/{database}"))))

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
                           :type "integer"
                           :nullable nil
                           :primary-key t)))
    (should (cl-typep col 'dbear-column))
    (should (equal (oref col name) "id"))
    (should (equal (oref col type) "integer"))
    (should-not (oref col nullable))
    (should (oref col primary-key))))

(ert-deftest dbear-test-nested-structure ()
  "Test nested database structure."
  (let* ((col1 (dbear-column :name "id" :type "integer" :primary-key t))
         (col2 (dbear-column :name "name" :type "varchar"))
         (table (dbear-table :name "users" :columns (list col1 col2)))
         (schema (dbear-schema :name "public" :tables (list table)))
         (db (dbear-database :name "mydb" :schemas (list schema))))
    (should (equal (length (oref db schemas)) 1))
    (should (equal (oref (car (oref db schemas)) name) "public"))
    (should (equal (length (oref (car (oref db schemas)) tables)) 1))
    (should (equal (oref (car (oref (car (oref db schemas)) tables)) name) "users"))
    (should (equal (length (oref (car (oref (car (oref db schemas)) tables)) columns)) 2))))

(provide 'dbear-test)
;;; dbear-test.el ends here
