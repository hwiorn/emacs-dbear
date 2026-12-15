;;; dbear-lsp.el --- LSP integration for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Authors

;; This file is part of DBear.

;;; Commentary:

;; LSP integration for SQL and other query languages in DBear.
;; Connects to the Rust backend LSP server (dbear-core) via TCP on port 9257.
;; Provides schema-aware completion, diagnostics, and hover information.

;;; Code:

(require 'cl-lib)
(require 'eglot nil t)
(require 'lsp-mode nil t)
(require 'json)

(declare-function dbear-query--update-schema-font-lock "dbear-query")
(declare-function dbear-core-metadata "dbear-core")
(declare-function dbear-async-barrier-create "dbear-core")
(declare-function dbear-async-barrier-report-errors "dbear-core")
(declare-function dbear-async-barrier-cb "dbear-core")
(declare-function dbear-async-barrier-err "dbear-core")
(declare-function lsp-deferred "lsp-mode")
(declare-function lsp-tcp-connection "lsp-mode")
(declare-function make-lsp-client "lsp-mode")
(declare-function lsp-register-client "lsp-mode")
(declare-function lsp-workspaces "lsp-mode")

(defgroup dbear-lsp nil
  "LSP integration for DBear."
  :group 'dbear
  :prefix "dbear-lsp-")

(defcustom dbear-lsp-enabled t
  "Whether to enable LSP support in DBear query buffers."
  :type 'boolean
  :group 'dbear-lsp)

(defcustom dbear-lsp-host "127.0.0.1"
  "Host address for the Rust LSP server."
  :type 'string
  :group 'dbear-lsp)

(defcustom dbear-lsp-port 9257
  "Port for the Rust LSP server."
  :type 'integer
  :group 'dbear-lsp)

(defcustom dbear-lsp-enable-diagnostics t
  "Whether to enable SQL diagnostics (syntax validation)."
  :type 'boolean
  :group 'dbear-lsp)

(defcustom dbear-lsp-auto-sync-schema t
  "Whether to automatically sync schema info to LSP server on connection."
  :type 'boolean
  :group 'dbear-lsp)

;;; Schema Management

(defvar-local dbear-lsp--schema-synced nil
  "Whether schema has been synced for this buffer.")

(defvar-local dbear-lsp--schema-cache nil
  "Cached schema tables for this buffer.
A list of table info alists, each with keys `name', `schema', and `columns'.
Set by `dbear-lsp-sync-schema' when schema data arrives.")

(defun dbear-lsp--get-connection-info ()
  "Get connection info for current query buffer."
  (when-let* ((conn-id (and (boundp 'dbear-query--connection-id)
                             dbear-query--connection-id)))
    (and (fboundp 'dbear-connect-get-active)
         (dbear-connect-get-active conn-id))))

(defun dbear-lsp--fetch-schema (conn-id callback &optional error-callback)
  "Fetch schema information from database for CONN-ID.
Calls CALLBACK with list of tables with columns when all metadata succeeds.
If ERROR-CALLBACK is non-nil and table or column metadata fails, calls
ERROR-CALLBACK instead of CALLBACK."
  (require 'dbear-core)
  (require 'dbear-async)
  ;; First, get list of tables
  (dbear-core-metadata
   conn-id "tables"
   :callback
   (lambda (response)
     (let* ((data (alist-get 'data response))
            (structured-tables (and data (alist-get 'tables data)))
            (legacy-rows (and data (alist-get 'rows data)))
            (table-entries
             (cond
              (structured-tables
               (mapcar (lambda (tbl)
                         (cons (alist-get 'schema tbl) (alist-get 'name tbl)))
                       (if (vectorp structured-tables)
                           (append structured-tables nil)
                         structured-tables)))
              (legacy-rows
               (mapcar (lambda (row)
                         (cons (nth 1 row) (nth 2 row)))
                       legacy-rows))
              (t nil))))
       (if (null table-entries)
           (funcall callback '())
         ;; Create barrier for N parallel column fetches
         (let ((barrier (dbear-async-barrier-create
                         :count (length table-entries)
                         :timeout 30
                         :callback
                         (lambda (results errors)
                           (dbear-async-barrier-report-errors errors "schema-fetch")
                           (if (and errors error-callback)
                               (funcall error-callback errors)
                             (funcall callback (mapcar #'cdr results)))))))
           (dolist (entry table-entries)
             (let ((schema-name (car entry))
                   (table-name (cdr entry)))
               (let ((key (format "%s.%s" (or schema-name "") table-name)))
                 (dbear-core-metadata
                  conn-id "columns"
                  :schema schema-name
                  :table table-name
                  :callback
                  (let ((tbl table-name)
                        (sch schema-name)
                        (cb (dbear-async-barrier-cb barrier key)))
                    (lambda (col-response)
                      (let* ((col-data (alist-get 'data col-response))
                             (structured-cols (and col-data (alist-get 'columns col-data)))
                             (legacy-col-rows (and col-data (alist-get 'rows col-data)))
                             (columns
                              (cond
                               (structured-cols
                                (mapcar
                                 (lambda (col)
                                   (list
                                    (cons 'name (alist-get 'name col))
                                    (cons 'data_type (or (alist-get 'type col)
                                                         (alist-get 'data_type col)))
                                    (cons 'nullable (if (eq (alist-get 'nullable col) t) t :false))
                                    (cons 'is_primary_key (if (or (eq (alist-get 'primary_key col) t)
                                                                  (eq (alist-get 'is_primary_key col) t))
                                                              t :false))
                                    (cons 'is_foreign_key (if (or (eq (alist-get 'foreign_key col) t)
                                                                  (eq (alist-get 'is_foreign_key col) t))
                                                              t :false))
                                    (cons 'comment (alist-get 'comment col))))
                                 (if (vectorp structured-cols)
                                     (append structured-cols nil)
                                   structured-cols)))
                               (legacy-col-rows
                                (mapcar
                                 (lambda (col-row)
                                   (list
                                    (cons 'name (nth 3 col-row))
                                    (cons 'data_type (nth 5 col-row))
                                    (cons 'nullable
                                          (equal (nth 10 col-row) "YES"))))
                                 legacy-col-rows))
                               (t '())))
                             (table-info
                              (list (cons 'name tbl)
                                    (cons 'schema sch)
                                    (cons 'columns (vconcat columns)))))
                        (funcall cb table-info))))
                  :error-callback
                  (dbear-async-barrier-err barrier key)))))))))
   :error-callback
   (lambda (err)
     (message "Failed to fetch tables: %s" err)
     (if error-callback
         (funcall error-callback err)
       (funcall callback '())))))

(defvar-local dbear-lsp--sync-gen 0
  "Monotonic generation counter for schema sync requests in this buffer.")

(defun dbear-lsp--send-set-schema (uri tables &optional driver-id on-success)
  "Send schema information to LSP server via custom dbear/setSchema method.
URI is the document URI, TABLES is a list of table info, optional DRIVER-ID
sets the SQL dialect for URI, and optional ON-SUCCESS runs only after the
server acknowledges the request."
  (let ((payload (append (list :uri uri :tables (vconcat tables))
                         (when (and driver-id (not (string-empty-p driver-id)))
                           (list :driver_id driver-id)))))
    (cond
     ((and (featurep 'eglot)
           (eglot-current-server))
      (jsonrpc-async-request
       (eglot-current-server)
       :dbear/setSchema
       payload
       :success-fn (lambda (_result)
                     (when on-success (funcall on-success))
                     (message "Schema synced to LSP server"))
       :error-fn (lambda (error)
                   (message "Failed to sync schema: %s" error))))
     ((and (featurep 'lsp-mode)
           (fboundp 'lsp-request-async)
           (lsp-workspaces))
      (lsp-request-async
       "dbear/setSchema"
       payload
       (lambda (_result)
         (when on-success (funcall on-success))
         (message "Schema synced to LSP server"))
       :error-handler (lambda (error)
                        (message "Failed to sync schema: %s" error))
       :mode 'detached)))))

(defun dbear-lsp--buffer-uri ()
  "Return the canonical LSP document URI for the current buffer.
Uses Eglot/lsp-mode URI encoders when active so spaces and non-ASCII paths match
the server's normalized `Url' keys."
  (cond
   ((and (featurep 'eglot) (fboundp 'eglot-path-to-uri) (buffer-file-name))
    (eglot-path-to-uri (buffer-file-name)))
   ((and (featurep 'lsp-mode) (fboundp 'lsp--buffer-uri) (buffer-file-name))
    (lsp--buffer-uri))
   (t
    (let ((path (or (buffer-file-name (current-buffer))
                    (concat "/untitled-" (buffer-name)))))
      (require 'url-util)
      (concat "file://"
              (mapconcat (lambda (seg) (url-hexify-string seg))
                         (split-string path "/")
                         "/"))))))

(defun dbear-lsp-sync-schema ()
  "Sync current connection's schema and SQL dialect to LSP server."
  (interactive)
  (let ((server-running (or (and (featurep 'eglot) (eglot-current-server))
                            (and (featurep 'lsp-mode) (lsp-workspaces)))))
    (if (not server-running)
        (message "LSP server not running")
      (if-let* ((conn-id (and (boundp 'dbear-query--connection-id)
                              dbear-query--connection-id))
                (uri (dbear-lsp--buffer-uri)))
          (let* ((buf (current-buffer))
                 (gen (cl-incf dbear-lsp--sync-gen))
                 (driver-id (when (fboundp 'dbear-connect-get-active)
                              (alist-get 'driver (dbear-connect-get-active conn-id)))))
            ;; Immediately invalidate previous connection's schema and switch dialect
            (setq dbear-lsp--schema-cache nil
                  dbear-lsp--schema-synced nil)
            (dbear-lsp--send-set-schema uri '() driver-id)
            (message "Fetching schema for connection %s..." conn-id)
            (dbear-lsp--fetch-schema
             conn-id
             (lambda (tables)
               (when (buffer-live-p buf)
                 (with-current-buffer buf
                   (when (and (= dbear-lsp--sync-gen gen)
                              (equal dbear-query--connection-id conn-id))
                     (message "Fetched %d tables, syncing to LSP..." (length tables))
                     (setq dbear-lsp--schema-cache tables)
                     ;; Refresh schema-aware font-lock in query buffers
                     (when (fboundp 'dbear-query--update-schema-font-lock)
                       (dbear-query--update-schema-font-lock))
                     (dbear-lsp--send-set-schema
                      uri tables driver-id
                      (lambda ()
                        (when (buffer-live-p buf)
                          (with-current-buffer buf
                            (when (and (= dbear-lsp--sync-gen gen)
                                       (equal dbear-query--connection-id conn-id))
                              (setq dbear-lsp--schema-synced t))))))
                     (message "Schema sync sent (%d tables)" (length tables))))))
             (lambda (err)
               (when (buffer-live-p buf)
                 (with-current-buffer buf
                   (when (= dbear-lsp--sync-gen gen)
                     (setq dbear-lsp--schema-synced nil)
                     (message "Schema fetch incomplete/failed for %s (%s); LSP schema not marked synced"
                              conn-id err)))))))
        (message "No active connection for this buffer")))))

;;; Eglot Integration

(defun dbear-lsp--eglot-contact (_interactive)
  "Return eglot contact for DBear LSP server (TCP connection)."
  (cons dbear-lsp-host dbear-lsp-port))

(defun dbear-lsp--lsp-mode-available-p ()
  "Return non-nil when lsp-mode is available."
  (and (featurep 'lsp-mode)
       (fboundp 'lsp-deferred)
       (fboundp 'lsp-register-client)))

(defun dbear-lsp--lsp-mode-active-p ()
  "Return non-nil when lsp-mode has an active workspace."
  (and (featurep 'lsp-mode)
       (fboundp 'lsp-workspaces)
       (lsp-workspaces)))

(defun dbear-lsp-register-eglot ()
  "Register DBear with eglot for TCP connection to Rust LSP server."
  (when (require 'eglot nil t)
    (add-to-list 'eglot-server-programs
                 '(dbear-query-mode . dbear-lsp--eglot-contact))))

(defun dbear-lsp-register-lsp-mode ()
  "Register DBear with lsp-mode for TCP connection to Rust LSP server."
  (when (dbear-lsp--lsp-mode-available-p)
    (let ((existing (cond
                     ((and (boundp 'lsp-clients) (hash-table-p lsp-clients))
                      (gethash 'dbear-lsp lsp-clients))
                     ((and (boundp 'lsp-clients) (sequencep lsp-clients)
                           (fboundp 'lsp--client-server-id))
                      (cl-find 'dbear-lsp lsp-clients
                               :key #'lsp--client-server-id))
                     (t nil))))
      (unless existing
        (lsp-register-client
         (make-lsp-client
          :new-connection (lsp-tcp-connection
                           (lambda () (cons dbear-lsp-host dbear-lsp-port)))
          :major-modes '(dbear-query-mode)
          :server-id 'dbear-lsp
          :priority 1))))))

;;; Completion-at-point Fallback

(defvar dbear-lsp--sql-keywords
  '("SELECT" "FROM" "WHERE" "JOIN" "LEFT" "RIGHT" "INNER" "OUTER"
    "GROUP" "BY" "ORDER" "HAVING" "LIMIT" "OFFSET" "INSERT" "UPDATE"
    "DELETE" "CREATE" "DROP" "ALTER" "TABLE" "INDEX" "VIEW"
    "DISTINCT" "AS" "ON" "UNION" "ALL" "INTERSECT" "EXCEPT"
    "WITH" "RECURSIVE" "VALUES" "INTO" "SET" "RETURNING")
  "Base SQL keywords used in completion fallback.")

(defconst dbear-lsp--sql-functions
  '("COUNT" "SUM" "AVG" "MIN" "MAX" "COALESCE" "NULLIF" "CAST"
    "CONCAT" "SUBSTRING" "TRIM" "UPPER" "LOWER" "LENGTH" "REPLACE"
    "NOW" "CURRENT_TIMESTAMP" "CURRENT_DATE" "EXTRACT" "DATE_TRUNC"
    "ROW_NUMBER" "RANK" "DENSE_RANK" "LEAD" "LAG" "FIRST_VALUE" "LAST_VALUE"
    "OVER" "PARTITION" "ARRAY_AGG" "STRING_AGG" "JSON_AGG"
    "ABS" "CEIL" "FLOOR" "ROUND" "MOD" "POWER" "SQRT"
    "CASE" "WHEN" "THEN" "ELSE" "END"
    "EXISTS" "IN" "BETWEEN" "LIKE" "ILIKE" "SIMILAR" "IS" "NOT" "NULL"
    "TRUE" "FALSE" "AND" "OR")
  "Common SQL functions and operators.")

(defun dbear-lsp--sql-context ()
  "Determine the SQL context at point.
Returns one of: table, column, keyword, function, alias."
  (save-excursion
    (let ((case-fold-search t))
      (skip-chars-backward "a-zA-Z0-9_.")
      (let ((prefix-start (point)))
        (cond
         ;; After table. -> column completion
         ((and (> prefix-start (point-min))
               (eq (char-before prefix-start) ?.))
          'column)
         ;; After FROM/JOIN/INTO/UPDATE/TABLE -> table completion
         ((save-excursion
            (skip-chars-backward " \t\n")
            (looking-back "\\b\\(FROM\\|JOIN\\|INTO\\|UPDATE\\|TABLE\\|INNER\\s-+JOIN\\|LEFT\\s-+JOIN\\|RIGHT\\s-+JOIN\\|CROSS\\s-+JOIN\\|FULL\\s-+JOIN\\)\\s-*"
                          (max (point-min) (- (point) 50))))
          'table)
         ;; After SELECT/WHERE/AND/OR/ON/SET/HAVING/GROUP BY/ORDER BY -> column or keyword
         ((save-excursion
            (skip-chars-backward " \t\n,")
            (looking-back "\\b\\(SELECT\\|WHERE\\|AND\\|OR\\|ON\\|SET\\|HAVING\\|ORDER\\s-+BY\\|GROUP\\s-+BY\\)\\s-*"
                          (max (point-min) (- (point) 50))))
          'column-or-keyword)
         ;; Default: keyword
         (t 'keyword))))))

(defun dbear-lsp--get-completions (&optional prefix)
  "Get completions for PREFIX with context awareness."
  (let ((context (dbear-lsp--sql-context))
        (candidates nil))
    (pcase context
      ('table
       ;; Only table names
       (when dbear-lsp--schema-cache
         (dolist (table dbear-lsp--schema-cache)
           (let ((name (alist-get 'name table)))
             (when name
               (push (propertize name 'dbear-kind 'table
                                 'dbear-detail (format "(%d cols)"
                                                       (length (alist-get 'columns table))))
                     candidates))))))
      ('column
       ;; Columns of the table before the dot
       (let* ((table-name (save-excursion
                            (skip-chars-backward "a-zA-Z0-9_.")
                            (when (looking-at "\\([a-zA-Z_][a-zA-Z0-9_]*\\)\\.")
                              (match-string 1)))))
         (when (and table-name dbear-lsp--schema-cache)
           (dolist (table dbear-lsp--schema-cache)
             (when (equal (alist-get 'name table) table-name)
               (let ((cols (alist-get 'columns table)))
                 (dolist (col (if (vectorp cols) (append cols nil) cols))
                   (let* ((col-name (if (stringp col) col (alist-get 'name col)))
                          (col-type (if (stringp col) nil (alist-get 'data_type col)))
                          (nullable (if (stringp col) nil (alist-get 'nullable col))))
                     (when col-name
                       (push (propertize col-name
                                         'dbear-kind 'column
                                         'dbear-detail (or col-type "")
                                         'dbear-nullable nullable)
                             candidates))))))))))
      ('column-or-keyword
       ;; Both columns (all tables) and keywords
       (when dbear-lsp--schema-cache
         (dolist (table dbear-lsp--schema-cache)
           (let ((cols (alist-get 'columns table)))
             (dolist (col (if (vectorp cols) (append cols nil) cols))
               (let ((col-name (if (stringp col) col (alist-get 'name col)))
                     (col-type (if (stringp col) nil (alist-get 'data_type col))))
                 (when col-name
                   (push (propertize col-name
                                     'dbear-kind 'column
                                     'dbear-detail (or col-type ""))
                         candidates)))))))
       (dolist (kw dbear-lsp--sql-keywords)
         (push (propertize kw 'dbear-kind 'keyword) candidates))
       (dolist (fn dbear-lsp--sql-functions)
         (push (propertize fn 'dbear-kind 'function) candidates)))
      (_
       ;; Keywords + functions + tables
       (dolist (kw dbear-lsp--sql-keywords)
         (push (propertize kw 'dbear-kind 'keyword) candidates))
       (dolist (fn dbear-lsp--sql-functions)
         (push (propertize fn 'dbear-kind 'function) candidates))
       (when dbear-lsp--schema-cache
         (dolist (table dbear-lsp--schema-cache)
           (let ((name (alist-get 'name table)))
             (when name
               (push (propertize name 'dbear-kind 'table) candidates)))))))
    ;; Filter by prefix
    (when prefix
      (setq candidates
            (cl-remove-if-not
             (lambda (c) (string-prefix-p prefix c t))
             candidates)))
    ;; Deduplicate
    (delete-dups candidates)))

(defun dbear-lsp--completion-annotation (candidate)
  "Return annotation for completion CANDIDATE."
  (let ((kind (get-text-property 0 'dbear-kind candidate))
        (detail (get-text-property 0 'dbear-detail candidate)))
    (pcase kind
      ('table (propertize (if detail (format " [table %s]" detail) " [table]")
                          'face 'dbear-completion-table))
      ('column (propertize (if (and detail (not (string-empty-p detail)))
                               (format " : %s" detail)
                             " [col]")
                           'face 'dbear-completion-column))
      ('keyword (propertize " [SQL]" 'face 'dbear-completion-keyword))
      ('function (propertize " [fn]" 'face 'dbear-completion-type))
      (_ nil))))

(defun dbear-lsp--completion-kind (candidate)
  "Return company-kind for CANDIDATE."
  (pcase (get-text-property 0 'dbear-kind candidate)
    ('table 'class)
    ('column 'field)
    ('keyword 'keyword)
    ('function 'function)
    (_ 'text)))

(defun dbear-lsp--completion-docsig (candidate)
  "Return documentation signature for CANDIDATE."
  (let ((kind (get-text-property 0 'dbear-kind candidate)))
    (pcase kind
      ('table
       (when dbear-lsp--schema-cache
         (let ((found nil))
           (dolist (table dbear-lsp--schema-cache)
             (when (equal (alist-get 'name table) candidate)
               (setq found table)))
           (when found
             (let* ((cols (alist-get 'columns found))
                    (cols-list (if (vectorp cols) (append cols nil) cols))
                    (col-descs (mapcar
                                (lambda (col)
                                  (format "%s %s"
                                          (if (stringp col) col (alist-get 'name col))
                                          (if (stringp col) "?" (or (alist-get 'data_type col) "?"))))
                                (seq-take cols-list 6))))
               (string-join col-descs ", "))))))
      ('column
       (let ((nullable (get-text-property 0 'dbear-nullable candidate))
             (detail (get-text-property 0 'dbear-detail candidate)))
         (format "%s%s" (or detail "")
                 (if nullable " nullable" " NOT NULL"))))
      (_ nil))))

(defun dbear-lsp--completion-at-point ()
  "Completion-at-point function for DBear SQL with context awareness.
Supports both partial identifiers and empty prefixes right after `.' or SQL clauses."
  (let* ((bounds (bounds-of-thing-at-point 'symbol))
         (after-dot (save-excursion
                      (when bounds (goto-char (car bounds)))
                      (eq (char-before) ?.)))
         (after-clause (and (not bounds)
                            (save-excursion
                              (skip-chars-backward " \t\n")
                              (looking-back
                               "\\b\\(?:SELECT\\|FROM\\|JOIN\\|WHERE\\|ON\\|AND\\|OR\\|BY\\|SET\\|INTO\\|UPDATE\\|TABLE\\)\\b\\|,"
                               (max (point-min) (- (point) 24)) t)))))
    (when (or bounds after-dot after-clause)
      (let* ((start (if bounds (car bounds) (point)))
             (end (if bounds (cdr bounds) (point)))
             (prefix (if bounds (buffer-substring-no-properties start end) ""))
             (cands (dbear-lsp--get-completions prefix)))
        (when cands
          (list start
                end
                cands
                :exclusive 'no
                :annotation-function #'dbear-lsp--completion-annotation
                :company-kind #'dbear-lsp--completion-kind
                :company-docsig #'dbear-lsp--completion-docsig))))))

;;; Public API

;;;###autoload
(defun dbear-lsp--maybe-auto-sync ()
  "Trigger schema sync for the current buffer when LSP becomes ready."
  (when (and (derived-mode-p 'dbear-query-mode)
             dbear-lsp-auto-sync-schema
             (not dbear-lsp--schema-synced)
             (bound-and-true-p dbear-query--connection-id)
             (or (and (featurep 'eglot) (eglot-current-server))
                 (and (featurep 'lsp-mode) (lsp-workspaces))))
    (dbear-lsp-sync-schema)))

(defun dbear-lsp-start ()
  "Start LSP server connection for current query buffer."
  (interactive)
  (unless dbear-lsp-enabled
    (user-error "DBear LSP is disabled"))
  (unless (derived-mode-p 'dbear-query-mode)
    (user-error "Not in a DBear query buffer"))
  (let ((buf (current-buffer)))
    (cond
     ((dbear-lsp--lsp-mode-available-p)
      (dbear-lsp-register-lsp-mode)
      (add-hook 'lsp-after-open-hook #'dbear-lsp--maybe-auto-sync nil t)
      (lsp-deferred)
      (when (and dbear-lsp-auto-sync-schema
                 (not dbear-lsp--schema-synced))
        (run-with-idle-timer
         1.0 nil
         (lambda ()
           (when (buffer-live-p buf)
             (with-current-buffer buf
               (dbear-lsp--maybe-auto-sync)))))))
     ((require 'eglot nil t)
      (dbear-lsp-register-eglot)
      (add-hook 'completion-at-point-functions
                #'dbear-lsp--completion-at-point nil t)
      (add-hook 'eglot-managed-mode-hook #'dbear-lsp--maybe-auto-sync nil t)
      (condition-case err
          (eglot-ensure)
        (error
         (message "DBear LSP (eglot): %s — using schema completion fallback"
                  (error-message-string err))))
      (when (and dbear-lsp-auto-sync-schema
                 (not dbear-lsp--schema-synced))
        (run-with-idle-timer
         1.0 nil
         (lambda ()
           (when (buffer-live-p buf)
             (with-current-buffer buf
               (dbear-lsp--maybe-auto-sync)))))))
     (t
      (add-hook 'completion-at-point-functions
                #'dbear-lsp--completion-at-point nil t)
      (message "LSP client not available. Using basic completion fallback.")))))

;;;###autoload
(defun dbear-lsp-stop ()
  "Stop LSP server for current buffer."
  (interactive)
  (when (featurep 'eglot)
    (when-let* ((server (eglot-current-server)))
      (eglot-shutdown server)))
  (when (and (featurep 'lsp-mode)
             (fboundp 'lsp-disconnect))
    (lsp-disconnect))
  (remove-hook 'completion-at-point-functions
               #'dbear-lsp--completion-at-point t))

;;;###autoload
(defun dbear-lsp-restart ()
  "Restart LSP server for current buffer."
  (interactive)
  (dbear-lsp-stop)
  (dbear-lsp-start))

(defun dbear-lsp-check-server ()
  "Check if Rust LSP server is reachable."
  (interactive)
  (condition-case err
      (let ((proc (open-network-stream
                   "dbear-lsp-check"
                   nil
                   dbear-lsp-host
                   dbear-lsp-port)))
        (if proc
            (progn
              (delete-process proc)
              (message "DBear LSP server is reachable at %s:%d"
                       dbear-lsp-host dbear-lsp-port))
          (message "Cannot connect to DBear LSP server at %s:%d"
                   dbear-lsp-host dbear-lsp-port)))
    (error
     (message "Cannot connect to DBear LSP server: %s" (error-message-string err)))))

;;;###autoload
(defun dbear-lsp-refresh-schema ()
  "Refresh schema information by re-syncing with database."
  (interactive)
  (setq dbear-lsp--schema-synced nil)
  (dbear-lsp-sync-schema))

;;; Mode Hook

(defun dbear-lsp--query-mode-hook ()
  "Hook to run when entering dbear-query-mode."
  (when (and dbear-lsp-enabled
             (boundp 'dbear-query--connection-id)
             dbear-query--connection-id)
    (dbear-lsp-start)))

;;;###autoload
(defun dbear-lsp-maybe-enable ()
  "Enable LSP if conditions are met.
Called from `dbear-query-mode' hook."
  (when dbear-lsp-enabled
    (run-with-idle-timer 0.5 nil #'dbear-lsp--delayed-start (current-buffer))))

(defun dbear-lsp--delayed-start (buffer)
  "Start LSP in BUFFER after a short delay."
  (when (buffer-live-p buffer)
    (with-current-buffer buffer
      (when (and (derived-mode-p 'dbear-query-mode)
                 (boundp 'dbear-query--connection-id)
                 dbear-query--connection-id)
        (dbear-lsp-start)))))

;;;###autoload
(defun dbear-lsp-setup ()
  "Setup DBear LSP integration."
  (dbear-lsp-register-lsp-mode)
  (dbear-lsp-register-eglot)
  (add-hook 'dbear-query-mode-hook #'dbear-lsp--query-mode-hook))

(provide 'dbear-lsp)
;;; dbear-lsp.el ends here
