;;; dbear-lsp.el --- LSP integration for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Authors

;; This file is part of DBear.

;;; Commentary:

;; LSP integration for SQL and other query languages in DBear.
;; Supports sqls for SQL databases (PostgreSQL, MySQL, SQLite, etc.)
;; and can be extended for other query languages.

;;; Code:

(require 'cl-lib)
(require 'eglot nil t)

(defgroup dbear-lsp nil
  "LSP integration for DBear."
  :group 'dbear
  :prefix "dbear-lsp-")

(defcustom dbear-lsp-enabled t
  "Whether to enable LSP support in DBear query buffers."
  :type 'boolean
  :group 'dbear-lsp)

(defcustom dbear-lsp-sqls-executable "sqls"
  "Path to sqls executable."
  :type 'string
  :group 'dbear-lsp)

(defcustom dbear-lsp-config-dir
  (expand-file-name "dbear-lsp" (or (getenv "XDG_CONFIG_HOME") "~/.config"))
  "Directory for LSP configuration files."
  :type 'directory
  :group 'dbear-lsp)

;;; LSP Server Registry

(defvar dbear-lsp--server-registry
  '((sql . ((drivers . ("postgresql" "mysql" "sqlite" "mariadb" "h2" "duckdb"
                        "cockroachdb" "yugabytedb" "tidb" "greenplum"))
            (server . sqls)
            (command . dbear-lsp--sqls-command)))
    (tsql . ((drivers . ("mssql" "sqlserver" "sybase"))
             (server . sql-language-server)
             (command . ("sql-language-server" "up" "--method" "stdio"))))
    (elasticsearch . ((drivers . ("elasticsearch" "opensearch"))
                      (server . none)
                      (command . nil))))
  "Registry mapping query language categories to LSP servers.")

;;; sqls Configuration

(defun dbear-lsp--sqls-command ()
  "Return sqls command with config file if available."
  (let ((config-file (dbear-lsp--get-sqls-config-file)))
    (if (and config-file (file-exists-p config-file))
        (list dbear-lsp-sqls-executable "-config" config-file)
      (list dbear-lsp-sqls-executable))))

(defun dbear-lsp--get-sqls-config-file ()
  "Get sqls config file path for current connection."
  (when-let ((conn-id (and (boundp 'dbear-query--connection-id)
                           dbear-query--connection-id)))
    (expand-file-name (format "sqls-%s.yml" conn-id) dbear-lsp-config-dir)))

(defun dbear-lsp--driver-to-sqls-driver (driver)
  "Convert DBear DRIVER to sqls driver name."
  (pcase driver
    ("postgresql" "postgresql")
    ((or "mysql" "mariadb" "tidb") "mysql")
    ((or "sqlite" "duckdb") "sqlite3")
    ("mssql" "mssql")
    ("h2" "h2")
    ("cockroachdb" "postgresql")
    ("yugabytedb" "postgresql")
    ("greenplum" "postgresql")
    (_ "postgresql")))

(defun dbear-lsp--generate-sqls-config (conn-info)
  "Generate sqls config YAML from CONN-INFO."
  (let* ((driver (alist-get 'driver conn-info))
         (host (or (alist-get 'host conn-info) "localhost"))
         (port (or (alist-get 'port conn-info) 5432))
         (database (or (alist-get 'database conn-info) ""))
         (user (or (alist-get 'user conn-info) ""))
         (sqls-driver (dbear-lsp--driver-to-sqls-driver driver)))
    (format "lowercaseKeywords: false
connections:
  - alias: %s
    driver: %s
    proto: tcp
    host: %s
    port: %d
    user: %s
    dbName: %s
"
            (or (alist-get 'name conn-info) "default")
            sqls-driver
            host
            port
            user
            database)))

(defun dbear-lsp-setup-sqls-config (conn-id conn-info)
  "Setup sqls config file for CONN-ID with CONN-INFO."
  (unless (file-directory-p dbear-lsp-config-dir)
    (make-directory dbear-lsp-config-dir t))
  (let ((config-file (expand-file-name (format "sqls-%s.yml" conn-id)
                                       dbear-lsp-config-dir))
        (config-content (dbear-lsp--generate-sqls-config conn-info)))
    (with-temp-file config-file
      (insert config-content))
    config-file))

;;; LSP Server Selection

(defun dbear-lsp--get-server-for-driver (driver)
  "Return LSP server info for DRIVER."
  (cl-loop for (category . info) in dbear-lsp--server-registry
           when (member driver (alist-get 'drivers info))
           return info))

(defun dbear-lsp--get-command-for-driver (driver)
  "Return LSP server command for DRIVER."
  (when-let ((info (dbear-lsp--get-server-for-driver driver)))
    (let ((cmd (alist-get 'command info)))
      (if (functionp cmd)
          (funcall cmd)
        cmd))))

;;; Eglot Integration

(defun dbear-lsp--eglot-server-programs-entry ()
  "Return eglot server programs entry for dbear-query-mode."
  (cons 'dbear-query-mode #'dbear-lsp--eglot-contact))

(defun dbear-lsp--eglot-contact (_interactive)
  "Return eglot contact for current buffer."
  (if-let* ((conn-id (and (boundp 'dbear-query--connection-id)
                          dbear-query--connection-id))
            (conn-info (and (fboundp 'dbear-connect-get-active)
                            (dbear-connect-get-active conn-id)))
            (driver (alist-get 'driver conn-info))
            (command (dbear-lsp--get-command-for-driver driver)))
      command
    (list dbear-lsp-sqls-executable)))

(defun dbear-lsp-register-eglot ()
  "Register DBear with eglot."
  (when (featurep 'eglot)
    (add-to-list 'eglot-server-programs
                 (dbear-lsp--eglot-server-programs-entry))))

;;; Public API

;;;###autoload
(defun dbear-lsp-start ()
  "Start LSP server for current query buffer."
  (interactive)
  (unless dbear-lsp-enabled
    (user-error "DBear LSP is disabled"))
  (unless (derived-mode-p 'dbear-query-mode)
    (user-error "Not in a DBear query buffer"))
  (if (featurep 'eglot)
      (progn
        (dbear-lsp-register-eglot)
        (when-let* ((conn-id (and (boundp 'dbear-query--connection-id)
                                  dbear-query--connection-id))
                    (conn-info (and (fboundp 'dbear-connect-get-active)
                                    (dbear-connect-get-active conn-id))))
          (dbear-lsp-setup-sqls-config conn-id conn-info))
        (eglot-ensure))
    (message "eglot not available. Install eglot for LSP support.")))

;;;###autoload
(defun dbear-lsp-stop ()
  "Stop LSP server for current buffer."
  (interactive)
  (when (featurep 'eglot)
    (eglot-shutdown (eglot-current-server))))

;;;###autoload
(defun dbear-lsp-restart ()
  "Restart LSP server for current buffer."
  (interactive)
  (dbear-lsp-stop)
  (dbear-lsp-start))

(defun dbear-lsp-check-server ()
  "Check if sqls is available."
  (interactive)
  (if (executable-find dbear-lsp-sqls-executable)
      (message "sqls found: %s" (executable-find dbear-lsp-sqls-executable))
    (message "sqls not found. Install with: go install github.com/sqls-server/sqls@latest")))

;;; Mode Hook

(defun dbear-lsp--query-mode-hook ()
  "Hook to run when entering dbear-query-mode."
  (when (and dbear-lsp-enabled
             (featurep 'eglot)
             (boundp 'dbear-query--connection-id)
             dbear-query--connection-id)
    (dbear-lsp-start)))

;;;###autoload
(defun dbear-lsp-maybe-enable ()
  "Enable LSP if conditions are met.
Called from `dbear-query-mode' hook."
  (when (and dbear-lsp-enabled
             (executable-find dbear-lsp-sqls-executable))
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
  (dbear-lsp-register-eglot)
  (add-hook 'dbear-query-mode-hook #'dbear-lsp--query-mode-hook))

(provide 'dbear-lsp)
;;; dbear-lsp.el ends here
