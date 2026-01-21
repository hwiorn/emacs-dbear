;;; test-entity-model.el --- Tests for DBear entity model -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Unit tests for the DBear entity model (dbear-eieio.el)

;;; Code:

(require 'ert)
(require 'dbear-eieio)

;;; Connection Tests

(ert-deftest dbear-test-connection-creation ()
  "Test creating a connection entity."
  (let ((conn (dbear-make-connection "test-conn"
                                     :name "Test DB"
                                     :driver "postgresql"
                                     :host "localhost"
                                     :port 5432
                                     :database "testdb"
                                     :user "testuser"
                                     :state 'connected)))
    (should (dbear-connection-p conn))
    (should (equal (dbear-connection-id conn) "test-conn"))
    (should (equal (dbear-entity-name conn) "Test DB"))
    (should (equal (dbear-connection-driver conn) "postgresql"))
    (should (equal (dbear-connection-host conn) "localhost"))
    (should (equal (dbear-connection-port conn) 5432))
    (should (equal (dbear-connection-database conn) "testdb"))
    (should (equal (dbear-connection-user conn) "testuser"))
    (should (eq (dbear-connection-state conn) 'connected))
    (should (dbear-connection-connected-p conn))))

(ert-deftest dbear-test-connection-disconnected ()
  "Test connection state checking."
  (let ((conn (dbear-make-connection "test" :state 'disconnected)))
    (should-not (dbear-connection-connected-p conn))))

;;; Database Tests

(ert-deftest dbear-test-database-creation ()
  "Test creating a database entity."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn)))
    (should (dbear-database-p db))
    (should (equal (dbear-entity-name db) "mydb"))
    (should (eq (dbear-entity-parent db) conn))
    (should (eq (dbear-entity-connection db) conn))))

(ert-deftest dbear-test-database-full-name ()
  "Test database full name generation."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn)))
    (should (equal (dbear-entity-full-name db) "TestConn.mydb"))))

;;; Schema Tests

(ert-deftest dbear-test-schema-creation ()
  "Test creating a schema entity."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db)))
    (should (dbear-schema-p schema))
    (should (equal (dbear-entity-name schema) "public"))
    (should (eq (dbear-entity-parent schema) db))
    (should (eq (dbear-entity-connection schema) conn))))

(ert-deftest dbear-test-schema-full-name ()
  "Test schema full name generation."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db)))
    (should (equal (dbear-entity-full-name schema) "TestConn.mydb.public"))))

;;; Table Tests

(ert-deftest dbear-test-table-creation ()
  "Test creating a table entity."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema :table-type "TABLE")))
    (should (dbear-table-p table))
    (should (equal (dbear-entity-name table) "users"))
    (should (equal (dbear-table-type table) "TABLE"))
    (should (eq (dbear-entity-parent table) schema))
    (should (eq (dbear-entity-connection table) conn))))

(ert-deftest dbear-test-table-full-name ()
  "Test table full name generation."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema)))
    (should (equal (dbear-entity-full-name table) "TestConn.mydb.public.users"))))

;;; Column Tests

(ert-deftest dbear-test-column-creation ()
  "Test creating a column entity."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema))
         (col (dbear-make-column "id" table
                                 :data-type "INTEGER"
                                 :size 10
                                 :nullable-p nil
                                 :primary-key-p t
                                 :ordinal 1)))
    (should (dbear-column-p col))
    (should (equal (dbear-entity-name col) "id"))
    (should (equal (dbear-column-data-type col) "INTEGER"))
    (should (equal (dbear-column-size col) 10))
    (should-not (dbear-column-nullable-p col))
    (should (dbear-column-primary-key-p col))
    (should (equal (dbear-column-ordinal col) 1))
    (should (eq (dbear-entity-parent col) table))
    (should (eq (dbear-entity-connection col) conn))))

(ert-deftest dbear-test-column-type-display ()
  "Test column type display formatting."
  (let* ((conn (dbear-make-connection "test"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema)))
    ;; Simple type
    (let ((col1 (dbear-make-column "id" table :data-type "INTEGER")))
      (should (equal (dbear-column-type-display col1) "INTEGER")))
    ;; Type with size
    (let ((col2 (dbear-make-column "name" table :data-type "VARCHAR" :size 255)))
      (should (equal (dbear-column-type-display col2) "VARCHAR(255)")))
    ;; Type with size and scale
    (let ((col3 (dbear-make-column "price" table :data-type "DECIMAL" :size 10 :scale 2)))
      (should (equal (dbear-column-type-display col3) "DECIMAL(10,2)")))))

;;; View Tests

(ert-deftest dbear-test-view-creation ()
  "Test creating a view entity."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (view (dbear-make-view "user_view" schema :materialized-p nil)))
    (should (dbear-view-p view))
    (should (equal (dbear-entity-name view) "user_view"))
    (should-not (dbear-view-materialized-p view))
    (should (eq (dbear-entity-parent view) schema))
    (should (eq (dbear-entity-connection view) conn))))

;;; Index Tests

(ert-deftest dbear-test-index-creation ()
  "Test creating an index entity."
  (let* ((conn (dbear-make-connection "test"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema))
         (idx (dbear-make-index "idx_users_email" table
                                :unique-p t
                                :columns '("email"))))
    (should (dbear-index-p idx))
    (should (equal (dbear-entity-name idx) "idx_users_email"))
    (should (dbear-index-unique-p idx))
    (should (equal (dbear-index-columns idx) '("email")))
    (should (eq (dbear-entity-parent idx) table))))

;;; Constraint Tests

(ert-deftest dbear-test-constraint-creation ()
  "Test creating a constraint entity."
  (let* ((conn (dbear-make-connection "test"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema))
         (pk (dbear-make-constraint "pk_users" table
                                    :constraint-type "PRIMARY KEY"
                                    :columns '("id"))))
    (should (dbear-constraint-p pk))
    (should (equal (dbear-entity-name pk) "pk_users"))
    (should (equal (dbear-constraint-type pk) "PRIMARY KEY"))
    (should (equal (dbear-constraint-columns pk) '("id")))
    (should (eq (dbear-entity-parent pk) table))))

;;; Procedure Tests

(ert-deftest dbear-test-procedure-creation ()
  "Test creating a procedure entity."
  (let* ((conn (dbear-make-connection "test"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (proc (dbear-make-procedure "get_user" schema
                                     :procedure-type "FUNCTION"
                                     :return-type "TABLE")))
    (should (dbear-procedure-p proc))
    (should (equal (dbear-entity-name proc) "get_user"))
    (should (equal (dbear-procedure-type proc) "FUNCTION"))
    (should (equal (dbear-procedure-return-type proc) "TABLE"))
    (should (eq (dbear-entity-parent proc) schema))))

;;; Sequence Tests

(ert-deftest dbear-test-sequence-creation ()
  "Test creating a sequence entity."
  (let* ((conn (dbear-make-connection "test"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (seq (dbear-make-sequence "users_id_seq" schema
                                   :start-value 1
                                   :increment 1)))
    (should (dbear-sequence-p seq))
    (should (equal (dbear-entity-name seq) "users_id_seq"))
    (should (equal (dbear-sequence-start-value seq) 1))
    (should (equal (dbear-sequence-increment seq) 1))
    (should (eq (dbear-entity-parent seq) schema))))

;;; Navigation Tests

(ert-deftest dbear-test-entity-navigation ()
  "Test entity parent/connection navigation."
  (let* ((conn (dbear-make-connection "test" :name "TestConn"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema))
         (col (dbear-make-column "id" table)))
    ;; Test parent navigation
    (should (eq (dbear-entity-parent col) table))
    (should (eq (dbear-entity-parent table) schema))
    (should (eq (dbear-entity-parent schema) db))
    (should (eq (dbear-entity-parent db) conn))
    ;; Test connection navigation
    (should (eq (dbear-entity-connection col) conn))
    (should (eq (dbear-entity-connection table) conn))
    (should (eq (dbear-entity-connection schema) conn))
    (should (eq (dbear-entity-connection db) conn))))

;;; Hierarchy Tests

(ert-deftest dbear-test-complete-hierarchy ()
  "Test complete entity hierarchy."
  (let* ((conn (dbear-make-connection "test" :name "TestConn" :driver "postgresql"))
         (db (dbear-make-database "mydb" conn))
         (schema (dbear-make-schema "public" db))
         (table (dbear-make-table "users" schema))
         (col1 (dbear-make-column "id" table :data-type "INTEGER" :primary-key-p t))
         (col2 (dbear-make-column "name" table :data-type "VARCHAR" :size 255))
         (idx (dbear-make-index "idx_name" table :columns '("name")))
         (pk (dbear-make-constraint "pk_users" table :constraint-type "PRIMARY KEY" :columns '("id"))))
    ;; Verify hierarchy
    (should (equal (dbear-entity-full-name conn) "TestConn"))
    (should (equal (dbear-entity-full-name db) "TestConn.mydb"))
    (should (equal (dbear-entity-full-name schema) "TestConn.mydb.public"))
    (should (equal (dbear-entity-full-name table) "TestConn.mydb.public.users"))
    (should (equal (dbear-entity-full-name col1) "TestConn.mydb.public.users.id"))
    (should (equal (dbear-entity-full-name col2) "TestConn.mydb.public.users.name"))
    ;; Verify all entities share the same connection
    (should (eq (dbear-entity-connection col1) conn))
    (should (eq (dbear-entity-connection col2) conn))
    (should (eq (dbear-entity-connection idx) conn))
    (should (eq (dbear-entity-connection pk) conn))))

(provide 'test-entity-model)
;;; test-entity-model.el ends here
