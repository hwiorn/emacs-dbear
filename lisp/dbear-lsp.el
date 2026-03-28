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
  (when-let ((conn-id (and (boundp 'dbear-query--connection-id)
                           dbear-query--connection-id)))
    (and (fboundp 'dbear-connect-get-active)
         (dbear-connect-get-active conn-id))))

(defun dbear-lsp--fetch-schema (conn-id callback)
  "Fetch schema information from database for CONN-ID.
Calls CALLBACK with list of tables with columns when done."
  (require 'dbear-core)
  (require 'dbear-async)
  ;; First, get list of tables
  (dbear-core-metadata
   conn-id "tables"
   :callback
   (lambda (response)
     (let* ((data (alist-get 'data response))
            (rows (and data (alist-get 'rows data))))
       (if (null rows)
           (funcall callback '())
         ;; Create barrier for N parallel column fetches
         (let ((barrier (dbear-async-barrier-create
                         :count (length rows)
                         :timeout 30
                         :callback
                         (lambda (results errors)
                           (dbear-async-barrier-report-errors errors "schema-fetch")
                           (funcall callback (mapcar #'cdr results))))))
           (dolist (row rows)
             (let ((table-name (nth 2 row))
                   (schema-name (nth 1 row)))
               (let ((key (format "%s.%s" schema-name table-name)))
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
                             (col-rows (and col-data (alist-get 'rows col-data)))
                             (columns
                              (mapcar
                               (lambda (col-row)
                                 (list
                                  (cons 'name (nth 3 col-row))
                                  (cons 'data_type (nth 5 col-row))
                                  (cons 'nullable
                                        (equal (nth 10 col-row) "YES"))))
                               (or col-rows '())))
                             (table-info
                              (list (cons 'name tbl)
                                    (cons 'schema sch)
                                    (cons 'columns (vconcat columns)))))
                        (funcall cb table-info))))
                  :error-callback
                  (dbear-async-barrier-err barrier key))))))))))
   :error-callback
   (lambda (err)
     (message "Failed to fetch tables: %s" err)
     (funcall callback '()))))

(defun dbear-lsp--send-set-schema (uri tables)
  "Send schema information to LSP server via custom dbear/setSchema method.
URI is the document URI, TABLES is a list of table info."
  (cond
   ((and (featurep 'eglot)
         (eglot-current-server))
    (jsonrpc-async-request
     (eglot-current-server)
     :dbear/setSchema
     (list :uri uri
           :tables (vconcat tables))
     :success-fn (lambda (_result)
                   (message "Schema synced to LSP server"))
     :error-fn (lambda (error)
                 (message "Failed to sync schema: %s" error))))
   ((and (featurep 'lsp-mode)
         (fboundp 'lsp-request-async)
         (lsp-workspaces))
    (lsp-request-async
     "dbear/setSchema"
     (list :uri uri :tables (vconcat tables))
     (lambda (_result)
       (message "Schema synced to LSP server"))
     :error-handler (lambda (error)
                      (message "Failed to sync schema: %s" error))
     :mode 'detached))))

(defun dbear-lsp-sync-schema ()
  "Sync current connection's schema to LSP server."
  (interactive)
  (let ((server-running (or (and (featurep 'eglot) (eglot-current-server))
                            (and (featurep 'lsp-mode) (lsp-workspaces)))))
    (if (not server-running)
        (message "LSP server not running")
      (if-let* ((conn-id (and (boundp 'dbear-query--connection-id)
                              dbear-query--connection-id))
                (uri (format "file://%s" (or (buffer-file-name (current-buffer))
                                              (concat "untitled-" (buffer-name))))))
          (progn
            (message "Fetching schema for connection %s..." conn-id)
            (dbear-lsp--fetch-schema
             conn-id
             (lambda (tables)
               (message "Fetched %d tables, syncing to LSP..." (length tables))
               (setq dbear-lsp--schema-cache tables)
               (dbear-lsp--send-set-schema uri tables)
               (setq dbear-lsp--schema-synced t)
               (message "Schema synced successfully"))))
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
  (when (featurep 'eglot)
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

(defun dbear-lsp--completion-at-point ()
  "Completion-at-point function for DBear query buffers.
Fallback when eglot is not available."
  (let ((bounds (bounds-of-thing-at-point 'symbol)))
    (when bounds
      (let ((prefix (buffer-substring-no-properties (car bounds) (cdr bounds))))
        (list (car bounds)
              (cdr bounds)
              (dbear-lsp--get-completions prefix)
              :exclusive 'no
              :company-docsig #'dbear-lsp--completion-docsig)))))

(defvar dbear-lsp--sql-keywords
  '("SELECT" "FROM" "WHERE" "JOIN" "LEFT" "RIGHT" "INNER" "OUTER"
    "GROUP" "BY" "ORDER" "HAVING" "LIMIT" "OFFSET" "INSERT" "UPDATE"
    "DELETE" "CREATE" "DROP" "ALTER" "TABLE" "INDEX" "VIEW")
  "Base SQL keywords used in completion fallback.")

(defun dbear-lsp--get-completions (prefix)
  "Get completion candidates for PREFIX.
Falls back to SQL keywords and cached schema when LSP is unavailable.
When PREFIX is non-nil, filters candidates to those starting with PREFIX
(case-insensitive)."
  (let ((candidates (copy-sequence dbear-lsp--sql-keywords)))
    ;; Add schema-based completions if available
    (when dbear-lsp--schema-cache
      (dolist (table dbear-lsp--schema-cache)
        (let ((table-name (alist-get 'name table)))
          (when table-name
            (push table-name candidates))
          ;; Add column names
          (let ((columns (alist-get 'columns table)))
            (when columns
              (mapc (lambda (col)
                      (let ((col-name (alist-get 'name col)))
                        (when col-name
                          (push col-name candidates))))
                    (if (vectorp columns)
                        (append columns nil)
                      columns)))))))
    ;; Filter by prefix
    (if (and prefix (not (string-empty-p prefix)))
        (cl-remove-if-not
         (lambda (c) (string-prefix-p (upcase prefix) (upcase c)))
         candidates)
      candidates)))

(defun dbear-lsp--completion-docsig (_candidate)
  "Return documentation signature for CANDIDATE.
Hover information is provided by the Rust LSP server when eglot is active.
This fallback returns nil as keyword-only completions have no docs."
  nil)

;;; Public API

;;;###autoload
(defun dbear-lsp-start ()
  "Start LSP server connection for current query buffer."
  (interactive)
  (unless dbear-lsp-enabled
    (user-error "DBear LSP is disabled"))
  (unless (derived-mode-p 'dbear-query-mode)
    (user-error "Not in a DBear query buffer"))
  (cond
   ((dbear-lsp--lsp-mode-available-p)
    (dbear-lsp-register-lsp-mode)
    (lsp-deferred)
    (when (and dbear-lsp-auto-sync-schema
               (not dbear-lsp--schema-synced))
      (run-with-idle-timer 1.0 nil #'dbear-lsp-sync-schema)))
   ((featurep 'eglot)
    (dbear-lsp-register-eglot)
    (eglot-ensure)
    (when (and dbear-lsp-auto-sync-schema
               (not dbear-lsp--schema-synced))
      (run-with-idle-timer 1.0 nil #'dbear-lsp-sync-schema)))
   (t
    (add-hook 'completion-at-point-functions
              #'dbear-lsp--completion-at-point nil t)
    (message "LSP client not available. Using basic completion fallback."))))

;;;###autoload
(defun dbear-lsp-stop ()
  "Stop LSP server for current buffer."
  (interactive)
  (when (featurep 'eglot)
    (when-let ((server (eglot-current-server)))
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
