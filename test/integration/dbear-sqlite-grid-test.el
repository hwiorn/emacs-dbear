;;; dbear-sqlite-grid-test.el --- Real SQLite grid roundtrip -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-core)
(require 'dbear-result)
(require 'dbear-connect)

(defun dbear-sqlite-test--query (sql)
  "Run SQL on the private SQLite test connection."
  (alist-get 'query_result
             (alist-get 'data
                        (dbear-core-request
                         "query" `((connection_id . "grid-test") (sql . ,sql)
                                   (params . []) (fetch_size . 50) (timeout_ms . 10000))
                         :sync t))))

(defun dbear-sqlite-test--wait (predicate)
  "Wait for PREDICATE to become true, with a bounded deadline."
  (let ((deadline (+ (float-time) 15)))
    (while (and (not (funcall predicate)) (dbear-core-running-p) (< (float-time) deadline))
      (accept-process-output dbear-core--process 0.05))
    (should (funcall predicate))))

(ert-deftest dbear-sqlite-grid-roundtrip ()
  "Exercise INSERT export, binary data and edit identity across sorting."
  (skip-unless (getenv "DBEAR_CORE_BIN"))
  (should noninteractive)
  (should-not (dbear-core-running-p))
  (let* ((binary (expand-file-name (getenv "DBEAR_CORE_BIN")))
         (process-environment (copy-sequence process-environment))
         (dbear-core-auto-restart nil)
         (dbear-core--process nil)
         (dbear-core-request-timeout 30)
         (dir (make-temp-file "dbear-grid-" t))
         (file (expand-file-name "export.sql" dir))
         (db (expand-file-name "test.db" dir))
         (sql "SELECT * FROM sample ORDER BY id")
         buf)
    (unwind-protect
        (progn
          (setenv "HOME" dir)
          (setenv "DBEAR_WORKSPACE_FILE" (expand-file-name "workspace.duckdb" dir))
          (setenv "DBEAR_MSGPACK_CHUNK_ROWS" "2")
          (setq dbear-core--process
                (make-process :name "dbear-grid-test" :connection-type 'pipe
                              :coding 'binary :noquery t :stderr (get-buffer-create " *dbear-grid-log*")
                              :command (list binary "--lsp-host=127.0.0.1" "--lsp-port=0")
                              :filter #'dbear-core--process-filter
                              :sentinel #'dbear-core--process-sentinel))
          (should (equal "pong" (alist-get 'type (dbear-core-ping-sync))))
          (dbear-core-request "connect" `((id . "grid-test") (driver . "sqlite")
                                          (database . ,db)) :sync t)
          (dolist (table '("sample" "saved"))
            (dbear-sqlite-test--query
             (format "CREATE TABLE %s (id INTEGER PRIMARY KEY, label TEXT, payload BLOB)" table)))
          (dbear-sqlite-test--query
           "INSERT INTO sample VALUES (1, '', NULL), (2, '테스트', X'00FF'), (3, NULL, X'01')")
          (let ((qr (dbear-sqlite-test--query sql)))
            (setq buf (dbear-result-display
                       (alist-get 'columns qr) (alist-get 'rows qr)
                       :connection-id "grid-test" :sql sql :source-table "sample"
                       :binary-cells (alist-get 'binary_cells qr) :binary-cells-present t)))
          (with-current-buffer buf
            (dbear-sqlite-test--wait (lambda () dbear-result--primary-keys))
            (should (equal dbear-result--primary-keys '("id")))
            (cl-letf (((symbol-function 'dbear-connect-get-active)
                       (lambda (_) '((driver . "sqlite"))))
                      ((symbol-function 'read-file-name) (lambda (&rest _) file))
                      ((symbol-function 'yes-or-no-p) (lambda (&rest _) t)))
              (let ((dbear-result--source-table "saved"))
                (dbear-result-export-sql))
              (dolist (statement (with-temp-buffer
                                   (insert-file-contents file)
                                   (split-string (buffer-string) "\n" t)))
                (dbear-sqlite-test--query statement))
              (let ((restored (dbear-sqlite-test--query "SELECT * FROM saved ORDER BY id")))
                (should (equal (alist-get 'rows restored) dbear-result--rows))
                (should (equal (alist-get 'binary_cells restored) '((1 2) (2 2)))))
              (setq dbear-result--sort-state '(0 . descend))
              (dbear-result--apply-view)
              (dbear-result--render)
              (vtable-goto-object (car dbear-result--rows))
              (vtable-goto-column (1+ (dbear-result--row-number-offset)))
              (cl-letf (((symbol-function 'read-string) (lambda (&rest _) "서울's")))
                (dbear-result-edit-cell))
              (dbear-result-clear-sort)
              (dbear-result-submit-changes)
              (dbear-sqlite-test--wait
               (lambda () (not (or dbear-result--submitting dbear-result--refresh-token))))
              (should-not dbear-result--pending-edits)
              (should (equal (mapcar #'cadr (alist-get 'rows (dbear-sqlite-test--query sql)))
                             '("" "테스트" "서울's")))))
          (dbear-core-request "disconnect" '((connection_id . "grid-test")) :sync t))
      (when (buffer-live-p buf) (kill-buffer buf))
      (when (dbear-core-running-p) (dbear-core-stop))
      (delete-directory dir t))))

;;; dbear-sqlite-grid-test.el ends here
