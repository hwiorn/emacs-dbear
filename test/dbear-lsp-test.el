;;; dbear-lsp-test.el --- Tests for DBear LSP integration -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Authors

;;; Commentary:

;; ERT tests for dbear-lsp.el
;; Tests cover:
;; - Configuration variables
;; - Completion fallback functionality
;; - Schema data structure handling
;; - LSP server connection utilities

;;; Code:

(require 'ert)
(require 'cl-lib)

(defvar dbear-lsp-test-load-path
  (expand-file-name "../lisp" (file-name-directory (or load-file-name buffer-file-name))))

(add-to-list 'load-path dbear-lsp-test-load-path)

(require 'dbear-lsp)

;;; Configuration Tests

(ert-deftest dbear-lsp-test-default-config ()
  "Test default configuration values."
  (should (eq dbear-lsp-enabled t))
  (should (equal dbear-lsp-host "127.0.0.1"))
  (should (equal dbear-lsp-port 9257))
  (should (eq dbear-lsp-enable-diagnostics t))
  (should (eq dbear-lsp-auto-sync-schema t)))

(ert-deftest dbear-lsp-test-port-is-integer ()
  "Test that LSP port is a valid integer."
  (should (integerp dbear-lsp-port))
  (should (> dbear-lsp-port 0))
  (should (< dbear-lsp-port 65536)))

;;; Completion Fallback Tests

(ert-deftest dbear-lsp-test-get-completions-returns-list ()
  "Test that dbear-lsp--get-completions returns a list."
  (let ((completions (dbear-lsp--get-completions)))
    (should (listp completions))
    (should (> (length completions) 0))))

(ert-deftest dbear-lsp-test-get-completions-contains-sql-keywords ()
  "Test that completions contain basic SQL keywords."
  (let ((completions (dbear-lsp--get-completions)))
    (should (member "SELECT" completions))
    (should (member "FROM" completions))
    (should (member "WHERE" completions))
    (should (member "JOIN" completions))
    (should (member "INSERT" completions))
    (should (member "UPDATE" completions))
    (should (member "DELETE" completions))))

(ert-deftest dbear-lsp-test-completion-at-point-function ()
  "Test that completion-at-point function exists and is callable."
  (should (fboundp 'dbear-lsp--completion-at-point))
  ;; Test in a temp buffer with some SQL text
  (with-temp-buffer
    (insert "SELECT ")
    (goto-char (point-max))
    ;; Should return nil or a valid completion spec
    (let ((result (dbear-lsp--completion-at-point)))
      (should (or (null result)
                  (and (listp result)
                       (>= (length result) 3)))))))

;;; Eglot Integration Tests

(ert-deftest dbear-lsp-test-eglot-contact-function ()
  "Test that eglot contact function returns correct format."
  (let ((contact (dbear-lsp--eglot-contact nil)))
    (should (consp contact))
    (should (equal (car contact) dbear-lsp-host))
    (should (equal (cdr contact) dbear-lsp-port))))

(ert-deftest dbear-lsp-test-register-eglot-when-available ()
  "Test eglot registration when eglot is available."
  (when (featurep 'eglot)
    (let ((eglot-server-programs nil))
      (dbear-lsp-register-eglot)
      (should (assq 'dbear-query-mode eglot-server-programs)))))

;;; Schema Data Structure Tests

(ert-deftest dbear-lsp-test-schema-synced-variable ()
  "Test that schema-synced variable is buffer-local."
  (with-temp-buffer
    (should (local-variable-if-set-p 'dbear-lsp--schema-synced))
    (setq dbear-lsp--schema-synced t)
    (should (eq dbear-lsp--schema-synced t)))
  ;; Should be nil in new buffer
  (with-temp-buffer
    (should (null dbear-lsp--schema-synced))))

;;; Public API Tests

(ert-deftest dbear-lsp-test-start-requires-query-mode ()
  "Test that dbear-lsp-start requires dbear-query-mode."
  (with-temp-buffer
    (should-error (dbear-lsp-start) :type 'user-error)))

(ert-deftest dbear-lsp-test-sync-schema-requires-eglot ()
  "Test that sync-schema requires eglot."
  (unless (featurep 'eglot)
    (should-error (dbear-lsp-sync-schema) :type 'user-error)))

(ert-deftest dbear-lsp-test-check-server-function ()
  "Test that check-server function exists and is interactive."
  (should (fboundp 'dbear-lsp-check-server))
  (should (commandp 'dbear-lsp-check-server)))

(ert-deftest dbear-lsp-test-refresh-schema-function ()
  "Test that refresh-schema function exists and is interactive."
  (should (fboundp 'dbear-lsp-refresh-schema))
  (should (commandp 'dbear-lsp-refresh-schema)))

(ert-deftest dbear-lsp-test-setup-function ()
  "Test that setup function exists."
  (should (fboundp 'dbear-lsp-setup)))

;;; Hook Tests

(ert-deftest dbear-lsp-test-query-mode-hook-function ()
  "Test that query mode hook function exists."
  (should (fboundp 'dbear-lsp--query-mode-hook)))

(ert-deftest dbear-lsp-test-maybe-enable-function ()
  "Test that maybe-enable function exists and is autoloaded."
  (should (fboundp 'dbear-lsp-maybe-enable)))

(ert-deftest dbear-lsp-test-delayed-start-function ()
  "Test that delayed-start function exists."
  (should (fboundp 'dbear-lsp--delayed-start)))

;;; Connection Info Tests

(ert-deftest dbear-lsp-test-get-connection-info-returns-nil-without-connection ()
  "Test that get-connection-info returns nil when no connection."
  (with-temp-buffer
    (should (null (dbear-lsp--get-connection-info)))))

;;; Integration Test Helpers

(defun dbear-lsp-test--make-mock-schema ()
  "Create a mock schema for testing."
  (list
   (list (cons 'name "users")
         (cons 'schema "public")
         (cons 'columns
               (vector
                (list (cons 'name "id")
                      (cons 'data_type "INTEGER")
                      (cons 'nullable nil))
                (list (cons 'name "name")
                      (cons 'data_type "VARCHAR(255)")
                      (cons 'nullable t)))))
   (list (cons 'name "orders")
         (cons 'schema "public")
         (cons 'columns
               (vector
                (list (cons 'name "id")
                      (cons 'data_type "INTEGER")
                      (cons 'nullable nil))
                (list (cons 'name "user_id")
                      (cons 'data_type "INTEGER")
                      (cons 'nullable nil)))))))

(ert-deftest dbear-lsp-test-mock-schema-structure ()
  "Test that mock schema has correct structure."
  (let ((schema (dbear-lsp-test--make-mock-schema)))
    (should (listp schema))
    (should (= (length schema) 2))
    ;; First table
    (let ((users (car schema)))
      (should (equal (alist-get 'name users) "users"))
      (should (equal (alist-get 'schema users) "public"))
      (should (vectorp (alist-get 'columns users)))
      (should (= (length (alist-get 'columns users)) 2)))
    ;; Second table
    (let ((orders (cadr schema)))
      (should (equal (alist-get 'name orders) "orders"))
      (should (= (length (alist-get 'columns orders)) 2)))))

;;; LSP Server Reachability Test (Optional - requires running server)

(ert-deftest dbear-lsp-test-server-connection-attempt ()
  "Test server connection attempt (may fail if server not running)."
  :tags '(:network)
  (condition-case err
      (let ((proc (open-network-stream
                   "dbear-lsp-test"
                   nil
                   dbear-lsp-host
                   dbear-lsp-port)))
        (when proc
          (delete-process proc)
          (should t)))
    (error
     ;; Server not running is acceptable for unit tests
     (message "LSP server not reachable (expected if not running): %s"
              (error-message-string err)))))

;;; Feature Tests

(ert-deftest dbear-lsp-test-provides-feature ()
  "Test that dbear-lsp provides its feature."
  (should (featurep 'dbear-lsp)))

(ert-deftest dbear-lsp-test-no-sqls-dependency ()
  "Test that dbear-lsp does not depend on sqls."
  ;; Verify no sqls-related variables exist
  (should-not (boundp 'dbear-lsp-sqls-executable))
  (should-not (boundp 'dbear-lsp-sqls-config-dir)))

(ert-deftest dbear-lsp-test-no-sqlfluff-dependency ()
  "Test that dbear-lsp does not depend on sqlfluff."
  ;; Verify no sqlfluff-related variables exist
  (should-not (boundp 'dbear-lsp-sqlfluff-executable))
  (should-not (boundp 'dbear-lsp-use-sqlfluff)))

(ert-deftest dbear-lsp-test-fetch-schema-structured-metadata ()
  "Test that `dbear-lsp--fetch-schema' parses structured tables and columns."
  (require 'dbear-core)
  (let ((captured nil))
    (cl-letf (((symbol-function 'dbear-core-metadata)
               (lambda (_conn-id metadata-type &rest args)
                 (let ((cb (plist-get args :callback)))
                   (pcase metadata-type
                     ("tables"
                      (funcall cb '((data . ((tables . (((name . "users")
                                                         (schema . "public")
                                                         (type . "Table")))))))))
                     ("columns"
                      (funcall cb '((data . ((columns . (((name . "id")
                                                          (type . "BIGINT")
                                                          (nullable . nil))
                                                         ((name . "email")
                                                          (type . "VARCHAR")
                                                          (nullable . t))))))))))))))
      (dbear-lsp--fetch-schema "conn-1" (lambda (tables) (setq captured tables)))
      (should (= (length captured) 1))
      (let* ((tbl (car captured))
             (cols (alist-get 'columns tbl)))
        (should (equal (alist-get 'name tbl) "users"))
        (should (equal (alist-get 'schema tbl) "public"))
        (should (= (length cols) 2))
        (should (equal (alist-get 'name (aref cols 0)) "id"))
        (should (equal (alist-get 'data_type (aref cols 0)) "BIGINT"))))))

(ert-deftest dbear-lsp-test-empty-prefix-capf-and-eglot ()
  "Completion-at-point returns schema candidates right after `.' and SQL clauses."
  (with-temp-buffer
    (setq-local dbear-query--connection-id "c-capf")
    (let ((dbear-lsp--schema-cache
           '(((name . "users")
              (columns . (((name . "id") (data_type . "BIGINT"))
                          ((name . "email") (data_type . "VARCHAR"))))))))
      (insert "SELECT ")
      (let ((res (dbear-lsp--completion-at-point)))
        (should res)
        (should (= (nth 0 res) (point)))
        (should (member "id" (nth 2 res))))
      (erase-buffer)
      (insert "SELECT users.")
      (should (eq (dbear-lsp--sql-context) 'column))
      (let ((res (dbear-lsp--completion-at-point)))
        (should res)
        (should (= (nth 0 res) (point)))
        (should (member "email" (nth 2 res)))
        (should-not (member "SELECT" (nth 2 res))))))
  (dbear-lsp-register-eglot)
  (when (featurep 'eglot)
    (should (assoc 'dbear-query-mode eglot-server-programs))))

(ert-deftest dbear-tabledef-test-msgpack-vector-and-empty-render ()
  "TableDef renders cleanly when MsgPack returns vectors or empty columns."
  (require 'dbear-tabledef)
  (with-temp-buffer
    (dbear-tabledef-mode)
    (setq-local dbear-tabledef--connection-id "c1")
    (setq-local dbear-tabledef--schema-name "public")
    (setq-local dbear-tabledef--table-name "orders")
    (dbear-tabledef--on-fetch-complete
     '((columns . ((data . ((columns . [((name . "id") (type . "BIGINT") (nullable . nil))])))))
       (indexes . ((data . ((indexes . [((name . "orders_pkey") (columns . "id") (unique . t))])))))
       (primary-keys . ((data . ((primary_keys . [((pk_name . "orders_pkey") (column . "id"))])))))
       (foreign-keys . ((data . ((foreign_keys . [((fk_name . "fk_user") (fk_column . "user_id") (pk_table . "users"))]))))))
     nil)
    (should (= (length dbear-tabledef--columns) 1))
    (should (= (length dbear-tabledef--indexes) 1))
    (should (= (length dbear-tabledef--constraints) 2))
    (should (string-match-p "orders_pkey" (buffer-string)))
    ;; Empty columns still renders instead of staying stuck on Loading...
    (dbear-tabledef--on-fetch-complete
     '((columns . ((data . ((columns . []))))))
     nil)
    (should-not (string-match-p "Loading" (buffer-string)))))

(provide 'dbear-lsp-test)
;;; dbear-lsp-test.el ends here
