;;; dbear-query.el --- DBear SQL Query Editor -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, sql

;;; Commentary:
;;
;; This file implements the SQL query editor for DBear.
;; It provides SQL syntax highlighting, query execution, and history.

;;; Code:

(require 'cl-lib)
(require 'sql)
(require 'ring)
(require 'transient)
(require 'dbear-core)
(require 'dbear-faces)
(require 'dbear-connect)
(require 'dbear-notify)
(require 'dbear-error)
(require 'dbear-session)
(require 'flymake)
(require 'xref)
(require 'eldoc)

(declare-function dbear-result-display "dbear-result")
(declare-function dbear-explain-display "dbear-explain")
(declare-function eglot-format-buffer "eglot")
(declare-function eglot-current-server "eglot")
(declare-function lsp-format-buffer "lsp-mode")
(declare-function lsp-workspaces "lsp-mode")
(declare-function dbear-lsp-maybe-enable "dbear-lsp")
(declare-function dbear-lsp-refresh-schema "dbear-lsp")
(declare-function dbear-browser-refresh "dbear-browser")
(declare-function dbear-session-request "dbear-session")
(declare-function dbear-tabledef-open "dbear-tabledef")

;;; Customization

(defgroup dbear-query nil
  "DBear SQL query editor settings."
  :group 'dbear
  :prefix "dbear-query-")

(defcustom dbear-query-history-size 100
  "Maximum number of queries to fetch from history."
  :type 'integer
  :group 'dbear-query)

(defcustom dbear-query-default-limit 1000
  "Default LIMIT for SELECT queries without explicit limit."
  :type 'integer
  :group 'dbear-query)

(defcustom dbear-query-confirm-large-results t
  "Whether to confirm before fetching large result sets."
  :type 'boolean
  :group 'dbear-query)

(defcustom dbear-query-confirm-destructive t
  "Whether to prompt before executing destructive SQL statements.
When non-nil, DROP, TRUNCATE, DELETE (without WHERE), and ALTER DROP
statements require user confirmation."
  :type 'boolean
  :group 'dbear-query)

(defcustom dbear-query-auto-save-interval 30
  "Interval in seconds between auto-saves of query buffers.
Set to nil to disable auto-save."
  :type '(choice (const :tag "Disabled" nil)
                 (integer :tag "Seconds"))
  :group 'dbear-query)

(defcustom dbear-query-auto-save-directory
  (expand-file-name "query-recovery" (expand-file-name ".dbear" "~"))
  "Directory for auto-saved query files."
  :type 'directory
  :group 'dbear-query)

;;; Variables

(defvar-local dbear-query--history-cache nil
  "Cached query history from backend.")

(defvar-local dbear-query--history-index 0
  "Current position in query history.")

(defvar-local dbear-query--history-stash nil
  "Stashed buffer content before history navigation.
Saved on first M-p so the user can return to their in-progress SQL.")

(defvar-local dbear-query--connection-id nil
  "Connection ID for this query buffer.")

(defvar-local dbear-query--result-buffer nil
  "Associated result buffer.")

(defvar-local dbear-query--executing nil
  "Non-nil when a query is being executed.")

(defvar-local dbear-query--start-time nil
  "Start time of the current query execution.")

(defvar-local dbear-query--progress-timer nil
  "Timer for updating query progress display.")

(defvar-local dbear-query--auto-save-timer nil
  "Timer for periodic auto-save.")

(defvar-local dbear-query--auto-save-file nil
  "Path to the auto-save file for this buffer.")

(defvar-local dbear-query--transaction-active nil
  "Non-nil when a transaction is active in this buffer.")

(defvar-local dbear-query--schema-font-lock-keywords nil
  "Dynamic font-lock keywords from schema cache.")

(defconst dbear-query--param-patterns
  '("\\$\\([0-9]+\\)" ":\\([a-zA-Z_][a-zA-Z0-9_]*\\)" "\\?")
  "Patterns for SQL parameters.")

(defconst dbear-query--dot-commands
  '(".tables"
    ".schema"
    ".help"
    ".databases"
    ".headers"
    ".mode"
    ".nullvalue"
    ".output"
    ".print"
    ".read"
    ".show"
    ".timeout")
  "SQLite shell dot-commands for completion hints.")

;;; Mode Definition

(defvar dbear-query-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map sql-mode-map)
    ;; Execution
    (define-key map (kbd "C-c C-c") #'dbear-query-execute)
    (define-key map (kbd "C-c C-x") #'dbear-query-execute-script)
    (define-key map (kbd "C-c C-e") #'dbear-query-explain)
    (define-key map (kbd "C-c C-a") #'dbear-query-explain-analyze)
    (define-key map (kbd "C-c C-r") #'dbear-query-execute-region)
    (define-key map (kbd "C-c C-g") #'dbear-query-cancel)
    (define-key map (kbd "C-c C-v") #'dbear-query-show-result)
    ;; History
    (define-key map (kbd "M-p") #'dbear-query-history-previous)
    (define-key map (kbd "M-n") #'dbear-query-history-next)
    ;; Buffer management
    (define-key map (kbd "C-c C-k") #'dbear-query-clear)
    (define-key map (kbd "C-c C-q") #'dbear-query-quit)
    ;; Formatting
    (define-key map (kbd "C-c C-f") #'dbear-query-format)
    ;; Auto-save
    (define-key map (kbd "C-c C-s") #'dbear-query--auto-save-now)
    ;; History search
    (define-key map (kbd "M-r") #'dbear-query-history-search)
    ;; Connection switching
    (define-key map (kbd "C-c s") #'dbear-query-switch-connection)
    ;; Transaction management
    (define-key map (kbd "C-c t b") #'dbear-query-begin-transaction)
    (define-key map (kbd "C-c t c") #'dbear-query-commit)
    (define-key map (kbd "C-c t r") #'dbear-query-rollback)
    (define-key map (kbd "C-c t a") #'dbear-query-toggle-autocommit)
    (define-key map (kbd "C-c t i") #'dbear-query-set-isolation-level)
    ;; Snippets, Bookmarks, Linting, Refactoring & Benchmark
    (define-key map (kbd "C-c C-t") #'dbear-query-insert-snippet)
    (define-key map (kbd "C-c b i") #'dbear-bookmark-insert)
    (define-key map (kbd "C-c b s") #'dbear-bookmark-save)
    (define-key map (kbd "C-c C-l") #'dbear-lint-buffer)
    (define-key map (kbd "C-c C-b") #'dbear-query-benchmark)
    (define-key map (kbd "C-c r c") #'dbear-refactor-extract-cte)
    (define-key map (kbd "C-c r u") #'dbear-refactor-uppercase-keywords)
    (define-key map (kbd "C-c r a") #'dbear-refactor-rename-alias)
    (define-key map (kbd "C-c r d") #'dbear-refactor-convert-dialect)
    (define-key map (kbd "C-c w n") #'dbear-layout-new-script)
    (define-key map (kbd "C-c w ]") #'dbear-layout-next-tab)
    (define-key map (kbd "C-c w [") #'dbear-layout-prev-tab)
    (define-key map (kbd "C-c w k") #'dbear-layout-close-tab)
    (define-key map (kbd "C-c w u") #'dbear-layout-reopen-closed-tab)
    (define-key map (kbd "C-c m") #'dbear-menu)
    ;; New query tab
    (define-key map (kbd "C-c n") #'dbear-query-new)
    ;; SELECT * expansion
    (define-key map (kbd "C-c *") #'dbear-query-expand-star)
    ;; Goto definition (overrides xref default)
    (define-key map (kbd "M-.") #'dbear-query-goto-definition)
    ;; SQL templates
    (define-key map (kbd "C-c i") #'dbear-query-templates)
    map)
  "Keymap for DBear query mode.")

(define-derived-mode dbear-query-mode sql-mode "DBear-SQL"
  "Major mode for editing SQL queries in DBear.

\\{dbear-query-mode-map}"
  :group 'dbear-query
  (setq-local comment-start "-- ")
  (setq-local comment-end "")
  (setq-local mode-line-format
              '(:eval (dbear-query--mode-line)))
  ;; Smart editing defaults
  (electric-pair-local-mode 1)
  (display-line-numbers-mode 1)
  ;; Set SQL dialect based on connection driver
  (when dbear-query--connection-id
    (dbear-query--set-sql-product))
  ;; Highlight parameter placeholders
  (font-lock-add-keywords nil
    '(("\\$[0-9]+" . 'dbear-completion-type)
      (":[a-zA-Z_][a-zA-Z0-9_]*" . 'dbear-completion-type)
      ("\\?" . 'dbear-completion-type))
    t)
  ;; Add completion support
  (add-hook 'completion-at-point-functions
            #'dbear-query--dot-command-completion-at-point nil t)
  (add-hook 'completion-at-point-functions
            #'dbear-query--completion-at-point nil t)
  ;; Auto-trigger completion after certain characters
  (add-hook 'post-self-insert-hook #'dbear-query--post-self-insert nil t)
  ;; Eldoc integration
  (add-hook 'eldoc-documentation-functions #'dbear-query--eldoc-function nil t)
  ;; Flymake backend for basic SQL validation
  (add-hook 'flymake-diagnostic-functions #'dbear-query--flymake-backend nil t)
  (flymake-mode 1)
  ;; Schema-aware font-lock (trigger after schema loads)
  (let ((buf (current-buffer)))
    (run-with-timer 3 nil
                    (lambda ()
                      (when (buffer-live-p buf)
                        (with-current-buffer buf
                          (dbear-query--update-schema-font-lock))))))
  ;; Clean up timers on buffer kill
  (add-hook 'kill-buffer-hook #'dbear-query--on-buffer-kill nil t)
  ;; Start auto-save
  (dbear-query--auto-save-start)
  ;; Enable SQL LSP (eglot/lsp-mode) and schema-aware completion fallback
  (when (require 'dbear-lsp nil t)
    (add-hook 'completion-at-point-functions #'dbear-lsp--completion-at-point nil t)
    (when (fboundp 'dbear-lsp-maybe-enable)
      (dbear-lsp-maybe-enable))))

(defun dbear-query--mode-line ()
  "Generate mode-line for query buffer."
  (let* ((conn-id (or dbear-query--connection-id "?"))
         (info (and (not (equal conn-id "?"))
                    (fboundp 'dbear-connect-get-active)
                    (dbear-connect-get-active conn-id)))
         (driver (or (alist-get 'driver info) "?"))
         (database (or (alist-get 'database info) "?"))
         (host (or (alist-get 'host info) "localhost"))
         (status (if dbear-query--executing
                     (propertize "⏳" 'face 'dbear-connecting)
                   (propertize "●" 'face 'dbear-connected)))
         (modified (if (buffer-modified-p) " [+]" ""))
         (elapsed (if (and dbear-query--executing dbear-query--start-time)
                      (format " (%.1fs)" (- (float-time) dbear-query--start-time))
                    "")))
    (format " DBear-SQL  %s %s@%s/%s%s%s"
            status (upcase driver) host database modified elapsed)))

;;; SQL Dialect Detection

(defun dbear-query--set-sql-product ()
  "Set `sql-mode' product based on connection driver."
  (when-let* ((info (ignore-errors
                     (dbear-connect-get-active dbear-query--connection-id))))
    (let ((driver (downcase (or (alist-get 'driver info) ""))))
      (ignore-errors
        (sql-set-product
         (cond
          ((string-match-p "postgres\\|cockroach\\|timescale\\|yugabyte" driver) 'postgres)
          ((string-match-p "mysql\\|maria\\|tidb\\|percona" driver) 'mysql)
          ((string-match-p "sqlite" driver) 'sqlite)
          ((string-match-p "mssql\\|sqlserver\\|sybase" driver) 'ms)
          ((string-match-p "oracle" driver) 'oracle)
          ((string-match-p "db2" driver) 'db2)
          (t 'ansi)))))))

;;; Schema-Aware Font-Lock

(defun dbear-query--update-schema-font-lock ()
  "Update font-lock keywords from LSP schema cache."
  (when (and (boundp 'dbear-lsp--schema-cache) dbear-lsp--schema-cache)
    ;; Remove old schema keywords
    (when dbear-query--schema-font-lock-keywords
      (font-lock-remove-keywords nil dbear-query--schema-font-lock-keywords))
    ;; Build new keywords
    (let ((table-names nil)
          (column-names nil))
      (dolist (table (if (vectorp dbear-lsp--schema-cache)
                         (append dbear-lsp--schema-cache nil)
                       dbear-lsp--schema-cache))
        (when-let* ((name (alist-get 'name table)))
          (push name table-names))
        (let ((cols (alist-get 'columns table)))
          (dolist (col (if (vectorp cols) (append cols nil) cols))
            (when-let* ((col-name (if (stringp col) col (alist-get 'name col))))
              (unless (member col-name column-names)
                (push col-name column-names))))))
      (when (or table-names column-names)
        (setq dbear-query--schema-font-lock-keywords
              (delq nil
                    (list
                     (when table-names
                       (list (regexp-opt table-names 'symbols) 0 ''dbear-table-name))
                     (when column-names
                       (list (regexp-opt column-names 'symbols) 0 ''dbear-column-name 'prepend)))))
        (font-lock-add-keywords nil dbear-query--schema-font-lock-keywords t)
        (font-lock-flush)))))

;;; Eldoc Integration

(defun dbear-query--eldoc-function (callback &rest _)
  "Eldoc function for DBear SQL editor.
Shows table columns when on a table name, column type when on a column name."
  (when (and (boundp 'dbear-lsp--schema-cache) dbear-lsp--schema-cache)
    (let ((symbol (thing-at-point 'symbol t)))
      (when symbol
        (let ((doc nil)
              (cache (if (vectorp dbear-lsp--schema-cache)
                         (append dbear-lsp--schema-cache nil)
                       dbear-lsp--schema-cache)))
          ;; Check if it's a table name
          (dolist (table cache)
            (when (equal (alist-get 'name table) symbol)
              (let* ((cols (let ((c (alist-get 'columns table)))
                             (if (vectorp c) (append c nil) c)))
                     (col-descs (mapcar
                                 (lambda (col)
                                   (let ((name (if (stringp col) col (alist-get 'name col)))
                                         (type (if (stringp col) "?" (or (alist-get 'data_type col) "?"))))
                                     (format "%s %s" name type)))
                                 (seq-take cols 8)))
                     (more (if (> (length cols) 8)
                               (format " +%d more" (- (length cols) 8))
                             "")))
                (setq doc (format "%s (%s%s)" symbol (string-join col-descs ", ") more)))))
          ;; Check if it's a column name (show table.column: type)
          (unless doc
            (dolist (table cache)
              (let ((cols (let ((c (alist-get 'columns table)))
                            (if (vectorp c) (append c nil) c))))
                (dolist (col cols)
                  (let ((col-name (if (stringp col) col (alist-get 'name col))))
                    (when (equal col-name symbol)
                      (let ((type (if (stringp col) "?" (or (alist-get 'data_type col) "?")))
                            (nullable (if (stringp col) nil (alist-get 'nullable col)))
                            (tname (alist-get 'name table)))
                        (setq doc (format "%s.%s: %s%s" tname symbol type
                                          (if nullable " (nullable)" " NOT NULL"))))))))))
          (when doc
            (funcall callback doc)))))))

;;; Auto-Trigger Completion

(defun dbear-query--post-self-insert ()
  "Auto-trigger completion after certain characters."
  (cond
   ;; After typing '.', trigger column completion
   ((eq last-command-event ?.)
    (let ((buf (current-buffer)))
      (run-with-idle-timer 0.1 nil
        (lambda ()
          (when (and (buffer-live-p buf)
                     (not (minibufferp)))
            (with-current-buffer buf
              (completion-at-point)))))))
   ;; After typing space following FROM/JOIN/INTO, trigger table completion
   ((eq last-command-event ?\s)
    (let ((case-fold-search t))
      (save-excursion
        (backward-char 1)
        (skip-chars-backward " \t")
        (when (looking-back "\\b\\(FROM\\|JOIN\\|INTO\\|UPDATE\\|TABLE\\)\\s-*" (line-beginning-position))
          (let ((buf (current-buffer)))
            (run-with-idle-timer 0.2 nil
              (lambda ()
                (when (and (buffer-live-p buf)
                           (not (minibufferp)))
                  (with-current-buffer buf
                    (completion-at-point))))))))))))

;;; Flymake Backend

(defun dbear-query--flymake-backend (report-fn &rest _)
  "Flymake backend for basic SQL validation."
  (let ((diagnostics nil)
        (source (current-buffer)))
    (save-excursion
      ;; Check for unclosed string literals
      (let ((state (parse-partial-sexp (point-min) (point-max))))
        (when (nth 3 state) ;; inside string
          (push (flymake-make-diagnostic source (nth 8 state) (point-max)
                                          :error "Unclosed string literal")
                diagnostics)))
      ;; Check for unbalanced parentheses
      (goto-char (point-min))
      (condition-case nil
          (while (< (point) (point-max))
            (forward-sexp))
        (scan-error
         (push (flymake-make-diagnostic source (point) (min (1+ (point)) (point-max))
                                         :error "Unbalanced parentheses")
               diagnostics)))
      ;; Check for unknown table names (if schema available)
      (when (and (boundp 'dbear-lsp--schema-cache) dbear-lsp--schema-cache)
        (goto-char (point-min))
        (let* ((cache (if (vectorp dbear-lsp--schema-cache)
                          (append dbear-lsp--schema-cache nil)
                        dbear-lsp--schema-cache))
               (known-tables (mapcar (lambda (tbl) (downcase (alist-get 'name tbl)))
                                     cache)))
          (while (re-search-forward "\\bFROM\\s-+\\([a-zA-Z_][a-zA-Z0-9_.]*\\)" nil t)
            (let ((table (downcase (match-string 1))))
              (unless (or (member table known-tables)
                          (string-match-p "\\." table)) ;; skip schema-qualified for now
                (push (flymake-make-diagnostic source
                                               (match-beginning 1) (match-end 1)
                                               :warning (format "Unknown table: %s" (match-string 1)))
                      diagnostics)))))))
      ;; Run static SQL anti-pattern lint checks (DataGrip-style)
      (when (require 'dbear-lint nil t)
        (let ((sql-text (buffer-substring-no-properties (point-min) (point-max))))
          (dolist (finding (dbear-lint-sql sql-text))
            (let ((sev (pcase (plist-get finding :severity)
                         ('error :error)
                         ('warning :warning)
                         (_ :note))))
              (push (flymake-make-diagnostic
                     source (point-min) (min (+ (point-min) 20) (point-max))
                     sev (format "[%s] %s" (plist-get finding :rule) (plist-get finding :message)))
                    diagnostics)))))
    (funcall report-fn diagnostics)))

;;; Goto Definition

(defun dbear-query-goto-definition ()
  "Jump to the definition of the table at point."
  (interactive)
  (let ((symbol (thing-at-point 'symbol t)))
    (if (and symbol
             (boundp 'dbear-lsp--schema-cache)
             dbear-lsp--schema-cache
             (cl-some (lambda (table) (equal (alist-get 'name table) symbol))
                      (if (vectorp dbear-lsp--schema-cache)
                          (append dbear-lsp--schema-cache nil)
                        dbear-lsp--schema-cache)))
        (progn
          (require 'dbear-tabledef)
          (let ((cache (if (vectorp dbear-lsp--schema-cache)
                           (append dbear-lsp--schema-cache nil)
                         dbear-lsp--schema-cache)))
            (dolist (table cache)
              (when (equal (alist-get 'name table) symbol)
                (dbear-tabledef-open dbear-query--connection-id
                                     (or (alist-get 'schema table) "public")
                                     symbol)))))
      (user-error "No table '%s' found in schema" (or symbol "")))))

;;; SELECT * Expansion

(defun dbear-query-expand-star ()
  "Expand SELECT * to explicit column list using schema cache."
  (interactive)
  (save-excursion
    (goto-char (point-min))
    (let ((case-fold-search t))
      (when (re-search-forward "SELECT\\s-+\\*\\s-+FROM\\s-+\\([a-zA-Z_][a-zA-Z0-9_.]*\\)" nil t)
        (let* ((table-name (match-string 1))
               (columns nil))
          (when (and (boundp 'dbear-lsp--schema-cache) dbear-lsp--schema-cache)
            (let ((cache (if (vectorp dbear-lsp--schema-cache)
                             (append dbear-lsp--schema-cache nil)
                           dbear-lsp--schema-cache)))
              (dolist (table cache)
                (when (equal (alist-get 'name table) table-name)
                  (let ((cols (alist-get 'columns table)))
                    (setq columns (mapcar (lambda (col)
                                            (if (stringp col) col (alist-get 'name col)))
                                          (if (vectorp cols) (append cols nil) cols))))))))
          (if columns
              (let ((col-str (string-join columns ",\n       ")))
                (goto-char (match-beginning 0))
                (delete-region (match-beginning 0) (match-end 0))
                (insert (format "SELECT %s\n  FROM %s" col-str table-name))
                (message "Expanded * to %d columns" (length columns)))
            (message "No schema info for table: %s" table-name)))))))

;;; Help

(defun dbear-query-help ()
  "Show help for DBear SQL query editor."
  (interactive)
  (let ((help-buf (get-buffer-create "*DBear Query Help*")))
    (with-current-buffer help-buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "DBear SQL Query Editor\n" 'face 'dbear-title)
                (propertize "━━━━━━━━━━━━━━━━━━━━━━\n\n" 'face 'dbear-subheader)

                (propertize "Query Execution\n" 'face 'dbear-header)
                "  C-c C-c    Execute query (or buffer)\n"
                "  C-c C-r    Execute selected region\n"
                "  C-c C-e    EXPLAIN query\n"
                "  C-c C-a    EXPLAIN ANALYZE query\n"
                "  C-c C-g    Cancel running query\n"
                "  C-c C-v    Show last result buffer\n\n"

                (propertize "History\n" 'face 'dbear-header)
                "  M-p        Previous history entry\n"
                "  M-n        Next history entry\n"
                "  M-r        Search history\n\n"

                (propertize "Editing\n" 'face 'dbear-header)
                "  C-c C-f    Format SQL\n"
                "  C-c *      Expand SELECT * to column list\n"
                "  C-c C-k    Clear buffer\n"
                "  C-c C-s    Save query to recovery file\n\n"

                (propertize "Navigation\n" 'face 'dbear-header)
                "  M-.        Jump to table definition (xref)\n"
                "  M-,        Return from table definition\n\n"

                (propertize "Connection & Buffer\n" 'face 'dbear-header)
                "  C-c s      Switch connection\n"
                "  C-c n      New query tab\n"
                "  C-c C-q    Quit editor\n\n"

                (propertize "Transactions\n" 'face 'dbear-header)
                "  C-c t b    BEGIN transaction\n"
                "  C-c t c    COMMIT transaction\n"
                "  C-c t r    ROLLBACK transaction\n\n"

                (propertize "IDE Features\n" 'face 'dbear-header)
                "  - Schema-aware highlighting of table/column names\n"
                "  - Parameter placeholder highlighting ($1, :name, ?)\n"
                "  - Eldoc: hover on table/column for type info\n"
                "  - Flymake: unclosed strings, unbalanced parens, unknown tables\n"
                "  - Auto-completion after '.' and after FROM/JOIN keywords\n"
                "  - SQL dialect detection from connection driver\n"
                "  - Electric pairs and line numbers enabled by default\n")
        (goto-char (point-min))
        (special-mode)))
    (pop-to-buffer help-buf)))

;;; Buffer Management

(defvar dbear-query--buffer-counter 0
  "Counter for generating unique buffer names.")

(defun dbear-query--generate-buffer-name (conn-id)
  "Generate a unique buffer name for connection CONN-ID."
  (let ((info (dbear-connect-get-active conn-id)))
    (cl-incf dbear-query--buffer-counter)
    (format "*DBear Query %d: %s*"
            dbear-query--buffer-counter
            (or (alist-get 'database info) conn-id))))

(defun dbear-query-open (conn-id &optional new-buffer)
  "Open a query editor for connection CONN-ID.
If NEW-BUFFER is non-nil, always create a new buffer."
  (interactive
   (list (completing-read "Connection: "
                          (dbear-connect-list-active)
                          nil t)))
  (let* ((existing (and (not new-buffer)
                        (dbear-query--find-buffer conn-id)))
         (buf (or existing
                  (generate-new-buffer (dbear-query--generate-buffer-name conn-id)))))
    (with-current-buffer buf
      (unless (eq major-mode 'dbear-query-mode)
        (dbear-query-mode))
      (setq dbear-query--connection-id conn-id)
      (dbear-query--apply-conn-tx-state conn-id)
      (setq header-line-format
            (dbear-query--header-line))
      (dbear-query--load-history))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'main)
    buf))

(defun dbear-query--find-buffer (conn-id)
  "Find an existing query buffer for CONN-ID."
  (cl-find-if (lambda (buf)
                (with-current-buffer buf
                  (and (eq major-mode 'dbear-query-mode)
                       (equal dbear-query--connection-id conn-id))))
              (buffer-list)))

(defun dbear-query--header-line ()
  "Generate the header line for the query buffer."
  (let* ((info (and (fboundp 'dbear-connect-get-active)
                    (dbear-connect-get-active dbear-query--connection-id)))
         (txn-indicator (if dbear-query--transaction-active
                            (concat " " (propertize "[TXN]" 'face 'warning))
                          ""))
         (ac-indicator (concat " " (propertize
                                    (if dbear-query--autocommit "[AC:ON]" "[AC:OFF]")
                                    'face (if dbear-query--autocommit 'shadow 'warning))))
         (iso-indicator (if (and dbear-query--isolation-level
                                 (not (equal dbear-query--isolation-level "READ COMMITTED")))
                            (concat " " (propertize (format "[%s]" dbear-query--isolation-level)
                                                    'face 'font-lock-keyword-face))
                          ""))
         (badges (concat txn-indicator ac-indicator iso-indicator)))
    (if dbear-query--executing
        (format " %s %s@%s/%s%s | [C-c C-g]Cancel%s"
                (propertize "⏳" 'face 'dbear-connecting)
                (or (alist-get 'user info) "?")
                (or (alist-get 'host info) "localhost")
                (or (alist-get 'database info) "?")
                badges
                (if dbear-query--start-time
                    (format " (%.1fs)" (- (float-time) dbear-query--start-time))
                  ""))
      (format " %s %s@%s/%s%s | [C-c C-c]Exec [C-c C-e]Explain [C-c C-v]Result [M-p/n/r]History [C-c s]Conn [C-c n]New [C-c C-q]Quit"
              (propertize "●" 'face 'dbear-connected)
              (or (alist-get 'user info) "?")
              (or (alist-get 'host info) "localhost")
              (or (alist-get 'database info) "?")
              badges))))

;;; Progress Indicator

(defun dbear-query--start-progress ()
  "Start the query progress indicator.
Shows elapsed time in the echo area every second."
  (dbear-query--stop-progress)
  (setq dbear-query--start-time (float-time))
  (let ((buf (current-buffer)))
    (setq dbear-query--progress-timer
          (run-with-timer 1 1
                          (lambda ()
                            (when (buffer-live-p buf)
                              (with-current-buffer buf
                                (when dbear-query--executing
                                  (let ((elapsed (- (float-time) dbear-query--start-time)))
                                    (message "Executing query... (%.1fs) [C-c C-g to cancel]"
                                             elapsed))))))))))

(defun dbear-query--stop-progress ()
  "Stop the query progress indicator."
  (when dbear-query--progress-timer
    (cancel-timer dbear-query--progress-timer)
    (setq dbear-query--progress-timer nil)))

(defvar dbear-query--conn-tx-state (make-hash-table :test #'equal)
  "Shared transaction state per connection ID: plist (:autocommit :active :pending).")

(defun dbear-query--get-conn-tx-state (conn-id)
  "Return shared transaction state plist for CONN-ID."
  (or (and conn-id (gethash conn-id dbear-query--conn-tx-state))
      (list :autocommit t :active nil :pending nil :uncertain nil)))

(defun dbear-query--timeout-error-p (err)
  "Return non-nil if ERR indicates a request timeout."
  (and (stringp err)
       (string-match-p "timed out\\|timeout" (downcase err))))

(defun dbear-query--sync-conn-tx-state (conn-id &rest updates)
  "Update shared transaction state for CONN-ID with UPDATES and sync all buffers."
  (when conn-id
    (let* ((cur (copy-sequence (dbear-query--get-conn-tx-state conn-id)))
           (ac (if (plist-member updates :autocommit) (plist-get updates :autocommit) (plist-get cur :autocommit)))
           (act (if (plist-member updates :active) (plist-get updates :active) (plist-get cur :active)))
           (pend (if (plist-member updates :pending) (plist-get updates :pending) (plist-get cur :pending)))
           (unc (if (plist-member updates :uncertain) (plist-get updates :uncertain) (plist-get cur :uncertain)))
           (next (list :autocommit ac :active act :pending pend :uncertain unc)))
      (puthash conn-id next dbear-query--conn-tx-state)
      (dolist (b (buffer-list))
        (when (buffer-live-p b)
          (with-current-buffer b
            (when (and (derived-mode-p 'dbear-query-mode)
                       (equal dbear-query--connection-id conn-id))
              (setq dbear-query--autocommit ac
                    dbear-query--transaction-active act
                    dbear-query--autocommit-pending pend)
              (when (fboundp 'dbear-query--header-line)
                (setq header-line-format (dbear-query--header-line))
                (force-mode-line-update)))))))))

(defun dbear-query--apply-conn-tx-state (conn-id)
  "Apply shared transaction state for CONN-ID to the current buffer."
  (let ((st (dbear-query--get-conn-tx-state conn-id)))
    (setq dbear-query--autocommit (plist-get st :autocommit)
          dbear-query--transaction-active (plist-get st :active)
          dbear-query--autocommit-pending (plist-get st :pending))))

(defun dbear-query--ensure-can-change-connection ()
  "Signal `user-error' if the current buffer is executing or has an active/pending/uncertain transaction."
  (when dbear-query--executing
    (user-error "Cannot switch connection while a query or script is executing — cancel (C-c C-g) first"))
  (let ((st (and dbear-query--connection-id
                 (dbear-query--get-conn-tx-state dbear-query--connection-id))))
    (when (or dbear-query--transaction-active
              dbear-query--autocommit-pending
              (plist-get st :uncertain))
      (user-error "Active, pending, or uncertain transaction on current connection — commit (C-c t c) or rollback (C-c t r) before switching"))))

(defun dbear-query--ensure-tx-ready (&optional conn-id)
  "Signal `user-error' if a manual transaction transition is pending, uncertain, or inactive.
When CONN-ID is provided, checks the shared per-connection transaction state."
  (let* ((cid (or conn-id (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)))
         (st (when cid (dbear-query--get-conn-tx-state cid)))
         (ac (if st (plist-get st :autocommit) dbear-query--autocommit))
         (act (if st (plist-get st :active) dbear-query--transaction-active))
         (pend (if st (plist-get st :pending) dbear-query--autocommit-pending))
         (unc (and st (plist-get st :uncertain))))
    (when unc
      (user-error "Transaction state on %s is uncertain after a timeout. Run ROLLBACK (C-c t r) or reconnect before executing queries" (or cid "connection")))
    (when (or pend (and (not ac) (not act)))
      (user-error "Manual transaction is not active or transition is pending. Wait for transaction command or enable autocommit first"))))

(defvar dbear-query--conn-busy-ops (make-hash-table :test #'equal)
  "Count of active batch/script/edit operations per connection ID.")

(defvar dbear-query--conn-batch-aborted (make-hash-table :test #'equal)
  "Non-nil when active script/edit batches on a connection must abort immediately.")

(defun dbear-query--conn-op-busy-p (conn-id)
  "Return non-nil if CONN-ID currently has an active batch/script/edit operation."
  (and conn-id (> (gethash conn-id dbear-query--conn-busy-ops 0) 0)))

(defun dbear-query--begin-conn-op (conn-id)
  "Increment active batch operation count for CONN-ID and clear abort flag."
  (when conn-id
    (remhash conn-id dbear-query--conn-batch-aborted)
    (puthash conn-id (1+ (gethash conn-id dbear-query--conn-busy-ops 0))
             dbear-query--conn-busy-ops)))

(defun dbear-query--abort-conn-ops (conn-id)
  "Mark active batches on CONN-ID as aborted so no further DML steps execute."
  (when conn-id
    (puthash conn-id t dbear-query--conn-batch-aborted)))

(defun dbear-query--conn-op-aborted-p (conn-id)
  "Return non-nil if batches on CONN-ID have been aborted."
  (and conn-id (gethash conn-id dbear-query--conn-batch-aborted)))

(defun dbear-query--end-conn-op (conn-id)
  "Decrement active batch operation count for CONN-ID."
  (when conn-id
    (let ((next (max 0 (1- (gethash conn-id dbear-query--conn-busy-ops 0)))))
      (if (zerop next)
          (remhash conn-id dbear-query--conn-busy-ops)
        (puthash conn-id next dbear-query--conn-busy-ops)))))

(defun dbear-query--conn-executing-p (conn-id)
  "Return non-nil if any query, script, or edit batch is executing on CONN-ID."
  (and conn-id
       (or (> (gethash conn-id dbear-query--conn-busy-ops 0) 0)
           (cl-some (lambda (b)
                      (and (buffer-live-p b)
                           (with-current-buffer b
                             (and (derived-mode-p 'dbear-query-mode)
                                  (equal dbear-query--connection-id conn-id)
                                  dbear-query--executing))))
                    (buffer-list)))))

(defun dbear-query--on-buffer-kill ()
  "Clean up timers and state when query buffer is killed."
  ;; Auto-rollback any active transaction when closing the last tab for this connection,
  ;; unless a transaction transition (e.g. COMMIT/ROLLBACK) is already in flight.
  (when dbear-query--connection-id
    (let* ((conn-id dbear-query--connection-id)
           (st (dbear-query--get-conn-tx-state conn-id))
           (active (if st (plist-get st :active) dbear-query--transaction-active))
           (pending (if st (plist-get st :pending) dbear-query--autocommit-pending))
           (this-buf (current-buffer))
           (other-tab-exists
            (cl-some (lambda (b)
                       (and (not (eq b this-buf))
                            (buffer-live-p b)
                            (with-current-buffer b
                              (and (derived-mode-p 'dbear-query-mode)
                                   (equal dbear-query--connection-id conn-id)))))
                     (buffer-list))))
      (when (and active (not pending) (not other-tab-exists))
        (dbear-query--abort-conn-ops conn-id)
        (dbear-query--sync-conn-tx-state conn-id :pending t)
        (ignore-errors
          (dbear-core-request "rollback_transaction"
            `((connection_id . ,conn-id))
            :callback (lambda (_)
                        (dbear-query--sync-conn-tx-state conn-id :autocommit t :active nil :pending nil :uncertain nil)
                        (message "DBear: Auto-rolled back transaction on buffer kill"))
            :error-callback (lambda (err)
                              ;; Never assume manual transaction is still active after a failed
                              ;; cleanup rollback; mark state uncertain so future writes are blocked.
                              (dbear-query--sync-conn-tx-state conn-id :active nil :pending nil :uncertain t)
                              (message "DBear: Failed to rollback transaction on buffer kill (%s): %s (state uncertain)"
                                       conn-id err)))))))
  (dbear-query--stop-progress)
  (setq dbear-query--executing nil)
  (dbear-query--auto-save-cleanup))

;;; Auto-Save

(defun dbear-query--auto-save-start ()
  "Start auto-save timer for current query buffer."
  (when dbear-query-auto-save-interval
    (dbear-query--auto-save-stop)
    (let ((dir dbear-query-auto-save-directory))
      (unless (file-directory-p dir)
        (make-directory dir t))
      (setq dbear-query--auto-save-file
            (expand-file-name
             (format "query-%s-%s.sql"
                     (or dbear-query--connection-id "unknown")
                     (format-time-string "%Y%m%d-%H%M%S"))
             dir))
      (let ((buf (current-buffer)))
        (setq dbear-query--auto-save-timer
              (run-with-timer
               dbear-query-auto-save-interval
               dbear-query-auto-save-interval
               (lambda ()
                 (when (buffer-live-p buf)
                   (dbear-query--auto-save buf)))))))))

(defun dbear-query--auto-save (buffer)
  "Auto-save BUFFER contents to recovery file."
  (with-current-buffer buffer
    (when (and dbear-query--auto-save-file
               (> (buffer-size) 0))
      (let ((content (buffer-substring-no-properties (point-min) (point-max))))
        (with-temp-file dbear-query--auto-save-file
          (insert content))))))

(defun dbear-query--auto-save-stop ()
  "Stop auto-save timer."
  (when dbear-query--auto-save-timer
    (cancel-timer dbear-query--auto-save-timer)
    (setq dbear-query--auto-save-timer nil)))

(defun dbear-query--auto-save-cleanup ()
  "Remove the auto-save file (called on clean buffer kill)."
  (dbear-query--auto-save-stop)
  (when (and dbear-query--auto-save-file
             (file-exists-p dbear-query--auto-save-file))
    (delete-file dbear-query--auto-save-file)))

(defun dbear-query--auto-save-now ()
  "Immediately auto-save the current query buffer and report."
  (interactive)
  (dbear-query--auto-save (current-buffer))
  (if dbear-query--auto-save-file
      (message "Query saved to %s" dbear-query--auto-save-file)
    (message "Auto-save not active (set dbear-query-auto-save-interval to enable)")))

;;; Query Cancellation

(defvar-local dbear-query--exec-gen 0
  "Monotonic generation counter for query execution/cancellation in this buffer.")

(defvar-local dbear-query--executing-connection-id nil
  "Connection ID that owns the currently executing query or script in this buffer.")

(defvar-local dbear-query--current-request-id nil
  "Backend request ID of the currently executing or queued query in this buffer.")

(defvar-local dbear-query--batch-aborted nil
  "Non-nil when the current buffer's multi-statement batch was cancelled.")

(defun dbear-query-cancel ()
  "Cancel only the currently executing or queued query in this buffer."
  (interactive)
  (unless dbear-query--executing
    (user-error "No query is executing"))
  (message "Cancelling query...")
  (let* ((buf (current-buffer))
         (conn-id (or dbear-query--executing-connection-id dbear-query--connection-id))
         (req-id dbear-query--current-request-id)
         ;; Capture current exec-gen WITHOUT bumping it so that if async cancel
         ;; fails, the original query's completion callback still clears UI state.
         (cancel-gen dbear-query--exec-gen))
    ;; Abort ONLY this buffer's multi-statement/script batch chain (never other tabs).
    (setq dbear-query--batch-aborted t)
    (if (not req-id)
        (progn
          (setq dbear-query--executing nil)
          (dbear-query--stop-progress)
          (force-mode-line-update)
          (message "Aborted local batch (no active backend request ID for this buffer)"))
      (condition-case err
          (dbear-core-cancel-query
           conn-id
           :target-request-id req-id
           :cancel-queued :false
           :callback (lambda (_)
                       (when (buffer-live-p buf)
                         (with-current-buffer buf
                           (when (= dbear-query--exec-gen cancel-gen)
                             (setq dbear-query--executing nil
                                   dbear-query--current-request-id nil)
                             (dbear-query--stop-progress)
                             (force-mode-line-update))))
                       (message "Query cancelled"))
           :error-callback (lambda (cerr)
                             (message "Failed to cancel query: %s" cerr)))
        (error
         (when (buffer-live-p buf)
           (with-current-buffer buf
             (when (= dbear-query--exec-gen cancel-gen)
               (setq dbear-query--executing nil
                     dbear-query--current-request-id nil)
               (dbear-query--stop-progress)
               (force-mode-line-update))))
         (message "Failed to cancel query: %s" err))))))

;;; SQL Statement Splitting

(defun dbear-query--mysql-backslash-dialect-p ()
  "Return non-nil if the active query buffer uses a backslash-escaping SQL dialect."
  (let ((drv (downcase (or (when (and (bound-and-true-p dbear-query--connection-id)
                                      (fboundp 'dbear-connect-get-active))
                             (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))
                           ""))))
    (and (not (string-match-p "oceanbase_oracle" drv))
         (string-match-p "\\(?:mysql\\|mariadb\\|tidb\\|starrocks\\|doris\\|oceanbase\\|singlestore\\|polardb\\|clickhouse\\|hive\\|spark\\|snowflake\\)" drv))))

(defun dbear-query--bracket-ident-dialect-p ()
  "Return non-nil if the active query buffer uses [bracket] quoted identifiers."
  (let ((drv (downcase (or (when (and (bound-and-true-p dbear-query--connection-id)
                                      (fboundp 'dbear-connect-get-active))
                             (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))
                           ""))))
    (string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\|sqlite\\|libsql\\)" drv)))

(defun dbear-query--nested-block-comment-dialect-p ()
  "Return non-nil if the active query buffer supports nested /* /* */ */ block comments."
  (let ((drv (downcase (or (when (and (bound-and-true-p dbear-query--connection-id)
                                      (fboundp 'dbear-connect-get-active))
                             (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))
                           ""))))
    (string-match-p
     "\\`\\(?:postgres\\|pg\\|cockroach\\|timescale\\|redshift\\|greenplum\\|yugabyte\\|duckdb\\|snowflake\\|mssql\\|sqlserver\\|sybase\\|sap_ase\\)"
     drv)))

(defun dbear-query--mysql-comment-dialect-p ()
  "Return non-nil if the active query buffer uses MySQL line-comment rules.
In MySQL-family dialects, `#' starts a line comment and `--' starts a line
comment only when followed by whitespace, a control character, or end-of-input."
  (let ((drv (downcase (or (when (and (bound-and-true-p dbear-query--connection-id)
                                      (fboundp 'dbear-connect-get-active))
                             (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))
                           ""))))
    (and (not (string-match-p "oceanbase_oracle" drv))
         (string-match-p
          "\\(?:mysql\\|mariadb\\|tidb\\|starrocks\\|doris\\|oceanbase\\|singlestore\\|polardb\\)"
          drv))))

(defun dbear-query--line-comment-start-p (sql i len mysql-cmt)
  "Return prefix length (1 or 2) if a line comment starts at index I in SQL."
  (let ((ch (aref sql i)))
    (cond
     ((and mysql-cmt (= ch ?#)) 1)
     ((and (= ch ?-) (< (1+ i) len) (= (aref sql (1+ i)) ?-))
      (if (or (not mysql-cmt)
              (>= (+ i 2) len)
              (<= (aref sql (+ i 2)) 32))
          2
        nil))
     (t nil))))

(defun dbear-query--ident-start-char-p (ch)
  "Return non-nil if CH can start an unquoted SQL identifier (ASCII or non-ASCII)."
  (or (and (>= ch ?a) (<= ch ?z))
      (and (>= ch ?A) (<= ch ?Z))
      (= ch ?_)
      (and (> ch 127)
           (let ((syn (char-syntax ch)))
             (or (= syn ?w) (= syn ?_))))))

(defun dbear-query--ident-char-p (ch)
  "Return non-nil if CH can appear inside an unquoted SQL identifier.
Supports ASCII letters, digits, `_', `$', and non-ASCII Unicode letters/digits."
  (or (dbear-query--ident-start-char-p ch)
      (and (>= ch ?0) (<= ch ?9))
      (= ch ?$)))

(defun dbear-query--last-token-before (sql target-idx)
  "Scan SQL forward up to TARGET-IDX, skipping strings and comments, and return
the last significant token kind before TARGET-IDX: `array', `open-or-comma', or `other'."
  (let ((i 0)
        (len (min target-idx (length sql)))
        (mysql-bs (dbear-query--mysql-backslash-dialect-p))
        (bracket-id (dbear-query--bracket-ident-dialect-p))
        (nested-block (dbear-query--nested-block-comment-dialect-p))
        (mysql-cmt (dbear-query--mysql-comment-dialect-p))
        (last-tok 'other))
    (while (< i len)
      (let ((ch (aref sql i))
            (next (when (< (1+ i) len) (aref sql (1+ i)))))
        (cond
         ;; Whitespace: preserve last-tok
         ((memq ch '(?\s ?\t ?\n ?\r))
          (setq i (1+ i)))
         ;; Line comment (-- or MySQL #): preserve last-tok
         ((dbear-query--line-comment-start-p sql i len mysql-cmt)
          (setq i (+ i (dbear-query--line-comment-start-p sql i len mysql-cmt)))
          (while (and (< i len) (/= (aref sql i) ?\n))
            (setq i (1+ i))))
         ;; Block comment /* ... */: preserve last-tok
         ((and (= ch ?/) (eql next ?*))
          (let ((depth 1))
            (setq i (+ i 2))
            (while (and (< i len) (> depth 0))
              (cond
               ((and nested-block (< (1+ i) len) (= (aref sql i) ?/) (= (aref sql (1+ i)) ?*))
                (setq depth (1+ depth) i (+ i 2)))
               ((and (< (1+ i) len) (= (aref sql i) ?*) (= (aref sql (1+ i)) ?/))
                (setq depth (1- depth) i (+ i 2)))
               (t (setq i (1+ i)))))))
         ;; PG escape string E'...'
         ((and (memq ch '(?E ?e))
               (eql next ?')
               (or (= i 0) (not (dbear-query--ident-char-p (aref sql (1- i))))))
          (setq i (+ i 2) last-tok 'other)
          (let ((done nil))
            (while (and (< i len) (not done))
              (cond
               ((and (= (aref sql i) ?\\) (< (1+ i) len)) (setq i (+ i 2)))
               ((= (aref sql i) ?')
                (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?'))
                    (setq i (+ i 2))
                  (setq i (1+ i) done t)))
               (t (setq i (1+ i)))))))
         ;; Single-quoted string
         ((= ch ?')
          (setq i (1+ i) last-tok 'other)
          (let ((done nil))
            (while (and (< i len) (not done))
              (cond
               ((and mysql-bs (= (aref sql i) ?\\) (< (1+ i) len)) (setq i (+ i 2)))
               ((= (aref sql i) ?')
                (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?'))
                    (setq i (+ i 2))
                  (setq i (1+ i) done t)))
               (t (setq i (1+ i)))))))
         ;; Double-quoted identifier
         ((= ch ?\")
          (setq i (1+ i) last-tok 'other)
          (let ((done nil))
            (while (and (< i len) (not done))
              (cond
               ((and mysql-bs (= (aref sql i) ?\\) (< (1+ i) len)) (setq i (+ i 2)))
               ((= (aref sql i) ?\")
                (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?\"))
                    (setq i (+ i 2))
                  (setq i (1+ i) done t)))
               (t (setq i (1+ i)))))))
         ;; Backtick identifier
         ((= ch ?`)
          (setq i (1+ i) last-tok 'other)
          (let ((done nil))
            (while (and (< i len) (not done))
              (if (= (aref sql i) ?`)
                  (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?`))
                      (setq i (+ i 2))
                    (setq i (1+ i) done t))
                (setq i (1+ i))))))
         ;; Bracket identifier on MSSQL/SQLite
         ((and bracket-id (= ch ?\[))
          (setq i (1+ i) last-tok 'other)
          (let ((done nil))
            (while (and (< i len) (not done))
              (if (= (aref sql i) ?\])
                  (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?\]))
                      (setq i (+ i 2))
                    (setq i (1+ i) done t))
                (setq i (1+ i))))))
         ;; PG dollar-quoted string
         ((and (= ch ?$) (dbear-query--dollar-quote-tag-at sql i))
          (let* ((tag (dbear-query--dollar-quote-tag-at sql i))
                 (close-pos (string-search tag sql (+ i (length tag)))))
            (setq last-tok 'other
                  i (if (and close-pos (< close-pos len))
                        (+ close-pos (length tag))
                      len))))
         ;; Opening delimiters / comma
         ((memq ch '(?\[ ?, ?\())
          (setq last-tok (if (= ch ?\[) 'lbracket 'open-or-comma) i (1+ i)))
         ;; Operators (distinct from comment-closing '/' because comments were skipped above)
         ((memq ch '(?+ ?- ?* ?/ ?% ?= ?< ?> ?| ?& ?^ ?~ ?! ?:))
          (setq last-tok 'operator i (1+ i)))
         ;; Identifier / keyword
         ((dbear-query--ident-start-char-p ch)
          (let ((start i))
            (setq i (1+ i))
            (while (and (< i len) (dbear-query--ident-char-p (aref sql i)))
              (setq i (1+ i)))
            (let ((up (upcase (substring sql start i))))
              (setq last-tok
                    (cond
                     ((string= up "ARRAY") 'array)
                     ((member up '("AND" "OR" "NOT" "CASE" "WHEN" "THEN" "ELSE" "IN" "IS" "LIKE" "ILIKE" "MOD" "DIV"))
                      'operator)
                     (t 'other))))))
         (t
          (setq last-tok 'other i (1+ i))))))
    last-tok))

(defun dbear-query--array-constructor-bracket-p (sql i &optional bracket-stack)
  "Return non-nil if `[' at index I in SQL opens an `ARRAY[...]' constructor.
Uses forward lexical scanning so string literals containing `--' or `/*' never
corrupt token detection, and handles nested multi-dimensional constructors."
  (let ((tok (dbear-query--last-token-before sql i)))
    (or (eq tok 'array)
        (and bracket-stack
             (null (caar bracket-stack))
             (memq tok '(lbracket open-or-comma))))))

(defun dbear-query--pg-slice-colon-p (sql i bracket-stack paren-depth)
  "Return non-nil if `:' at index I in SQL is a PostgreSQL array slice separator.
Uses forward lexical scanning (`dbear-query--last-token-before') so intervening
block/line comments like `xs[1 /* lower */ :n]' are ignored properly, and treats
only the first slice separator colon per subscript frame as a slice delimiter
(so `xs[1: :hi]' binds `:hi')."
  (when (and bracket-stack
             (caar bracket-stack)
             (= paren-depth (cdar bracket-stack)))
    (let ((tok (dbear-query--last-token-before sql i)))
      (not (memq tok '(operator open-or-comma))))))

(defun dbear-query--dollar-quote-tag-at (sql i)
  "Return PostgreSQL dollar-quote opening tag at index I in SQL, or nil.
Supports `$$' and `$tag$' including non-ASCII PostgreSQL identifier characters,
while rejecting `$' embedded inside an identifier (e.g. `foo$tag$bar')."
  (let ((len (length sql)))
    (when (and (< i len)
               (= (aref sql i) ?$)
               (or (= i 0)
                   (not (dbear-query--ident-char-p (aref sql (1- i))))))
      (cond
       ((and (< (1+ i) len) (= (aref sql (1+ i)) ?$))
        "$$")
       ((and (< (1+ i) len) (dbear-query--ident-start-char-p (aref sql (1+ i))))
        (let ((j (+ i 2)))
          (while (and (< j len)
                      (let ((c (aref sql j)))
                        (and (/= c ?$) (dbear-query--ident-char-p c))))
            (setq j (1+ j)))
          (when (and (< j len) (= (aref sql j) ?$))
            (substring sql i (1+ j)))))
       (t nil)))))

(defun dbear-query--oracle-q-quote-dialect-p ()
  "Return non-nil if the active query buffer uses Oracle `q'...'' quote literals."
  (let ((drv (downcase (or (when (and (bound-and-true-p dbear-query--connection-id)
                                      (fboundp 'dbear-connect-get-active))
                             (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))
                           ""))))
    (and (not (string-empty-p drv))
         (string-match-p "\\`oracle" drv))))

(defun dbear-query--oracle-q-quote-end (sql i)
  "If index I in SQL starts an Oracle `q'...'' or `nq'...'' literal, return end index.
Returns the index immediately after closing `<close-d>'', or `(length sql)' if
unterminated.  Returns nil if index I does not start an Oracle q-quote literal."
  (let ((len (length sql)))
    (when (and (< i len)
               (or (= i 0)
                   (not (dbear-query--ident-char-p (aref sql (1- i))))))
      (let ((plen
             (cond
              ((and (< (1+ i) len)
                    (memq (aref sql i) '(?Q ?q))
                    (= (aref sql (1+ i)) ?'))
               2)
              ((and (< (+ i 2) len)
                    (memq (aref sql i) '(?N ?n))
                    (memq (aref sql (1+ i)) '(?Q ?q))
                    (= (aref sql (+ i 2)) ?'))
               3)
              (t nil))))
        (when plen
          (let ((delim-pos (+ i plen)))
            (if (< (1+ delim-pos) len)
                (let* ((case-fold-search nil)
                       (open-d (aref sql delim-pos))
                       (close-d (pcase open-d
                                  (?\[ ?\])
                                  (?\( ?\))
                                  (?\{ ?\})
                                  (?< ?>)
                                  (_ open-d)))
                       (end-seq (string close-d ?'))
                       (close-pos (string-match (regexp-quote end-seq) sql (1+ delim-pos))))
                  (if close-pos (+ close-pos 2) len))
              len)))))))

(defun dbear-query--oracle-trigger-corr-p (name sql end-pos)
  "Return non-nil if :NAME ending at END-POS in SQL is an Oracle trigger correlation ref."
  (and (member (upcase name) '("NEW" "OLD" "PARENT"))
       (or (dbear-query--oracle-q-quote-dialect-p)
           (let ((case-fold-search t))
             (string-match-p "\\bCREATE\\b\\(?:[ \t\r\n]+OR[ \t\r\n]+REPLACE\\)?[ \t\r\n]+\\(?:EDITIONABLE[ \t\r\n]+\\|NONEDITIONABLE[ \t\r\n]+\\)?TRIGGER\\b" sql)))
       (let ((k end-pos)
             (len (length sql)))
         (while (and (< k len) (memq (aref sql k) '(?\s ?\t ?\n ?\r)))
           (setq k (1+ k)))
         (and (< k len) (= (aref sql k) ?.)))))

(defun dbear-query--strip-comments-to-spaces (str &optional nested-block mysql-cmt mysql-bs)
  "Replace SQL `--'/`#' line comments and `/* ... */' block comments in STR with spaces.
When NESTED-BLOCK is non-nil, supports nested `/* /* */ */' comments.
When MYSQL-CMT is non-nil, honors MySQL `-- ' whitespace rule and `#' line comments.
When MYSQL-BS is non-nil, honors backslash escapes inside quoted strings."
  (let ((len (length str))
        (i 0)
        (out nil)
        (in-line nil)
        (in-sq nil)
        (in-dq nil)
        (in-bq nil)
        (block-depth 0))
    (while (< i len)
      (let ((ch (aref str i))
            (next (and (< (1+ i) len) (aref str (1+ i)))))
        (cond
         (in-line
          (if (= ch ?\n)
              (progn (setq in-line nil) (push ?\n out))
            (push ?\s out))
          (setq i (1+ i)))
         ((> block-depth 0)
          (cond
           ((and nested-block (= ch ?/) (eql next ?*))
            (setq block-depth (1+ block-depth) i (+ i 2))
            (push ?\s out))
           ((and (= ch ?*) (eql next ?/))
            (setq block-depth (1- block-depth) i (+ i 2))
            (push ?\s out))
           (t
            (push ?\s out)
            (setq i (1+ i)))))
         (in-sq
          (push ch out)
          (cond
           ((and mysql-bs (= ch ?\\) (< (1+ i) len))
            (push next out) (setq i (+ i 2)))
           ((and (= ch ?') (eql next ?'))
            (push next out) (setq i (+ i 2)))
           ((= ch ?')
            (setq in-sq nil i (1+ i)))
           (t (setq i (1+ i)))))
         (in-dq
          (push ch out)
          (cond
           ((and mysql-bs (= ch ?\\) (< (1+ i) len))
            (push next out) (setq i (+ i 2)))
           ((and (= ch ?\") (eql next ?\"))
            (push next out) (setq i (+ i 2)))
           ((= ch ?\")
            (setq in-dq nil i (1+ i)))
           (t (setq i (1+ i)))))
         (in-bq
          (push ch out)
          (cond
           ((and (= ch ?`) (eql next ?`))
            (push next out) (setq i (+ i 2)))
           ((= ch ?`)
            (setq in-bq nil i (1+ i)))
           (t (setq i (1+ i)))))
         ((= ch ?')
          (setq in-sq t i (1+ i))
          (push ch out))
         ((= ch ?\")
          (setq in-dq t i (1+ i))
          (push ch out))
         ((= ch ?`)
          (setq in-bq t i (1+ i))
          (push ch out))
         ((dbear-query--line-comment-start-p str i len mysql-cmt)
          (let ((lc-len (dbear-query--line-comment-start-p str i len mysql-cmt)))
            (setq in-line t i (+ i lc-len))
            (push ?\s out)))
         ((and (= ch ?/) (eql next ?*))
          (setq block-depth 1 i (+ i 2))
          (push ?\s out))
         (t
          (push ch out)
          (setq i (1+ i))))))
    (apply #'string (nreverse out))))

(defun dbear-query--in-prepare-stmt-p (sql stmt-start pos)
  "Return non-nil if [STMT-START..POS) in SQL starts a `PREPARE' statement."
  (let* ((prefix (substring sql stmt-start pos))
         (cleaned (string-trim
                   (dbear-query--strip-comments-to-spaces
                    prefix
                    (dbear-query--nested-block-comment-dialect-p)
                    (dbear-query--mysql-comment-dialect-p)
                    (dbear-query--mysql-backslash-dialect-p))))
         (case-fold-search t))
    (string-match-p "\\`PREPARE\\b" cleaned)))

(defun dbear-query--oracle-slash-line-end (sql i len)
  "If index I in SQL is at start of a line containing only `/', return line end index."
  (when (or (= i 0) (= (aref sql (1- i)) ?\n))
    (let ((k i))
      (while (and (< k len) (memq (aref sql k) '(?\s ?\t)))
        (setq k (1+ k)))
      (when (and (< k len) (= (aref sql k) ?/))
        (setq k (1+ k))
        (while (and (< k len) (memq (aref sql k) '(?\s ?\t ?\r)))
          (setq k (1+ k)))
        (when (or (= k len) (= (aref sql k) ?\n))
          (if (< k len) (1+ k) k))))))

(defun dbear-query--splitter-ident-cont-p (c mysql-cmt)
  "Return non-nil if character C is a SQL identifier continuation char for the splitter."
  (or (dbear-query--ident-char-p c)
      (and (not mysql-cmt) (= c ?#))))

(defun dbear-query--split-statements (sql)
  "Split SQL into individual statements by semicolons.
Respects single-quoted strings, double-quoted identifiers,
line comments (-- / #), and block comments (/* */, nested when supported)."
  (let ((statements nil)
        (current (make-string 0 ?x))
        (in-single-quote nil)
        (in-escape-string nil)
        (in-double-quote nil)
        (in-backtick nil)
        (in-bracket nil)
        (dollar-tag nil)
        (in-line-comment nil)
        (block-comment-depth 0)
        (begin-depth 0)
        (case-depth 0)
        (pending-begins 0)
        (subprog-header nil)
        (block-ended nil)
        (mysql-bs (dbear-query--mysql-backslash-dialect-p))
        (bracket-id (dbear-query--bracket-ident-dialect-p))
        (nested-block (dbear-query--nested-block-comment-dialect-p))
        (mysql-cmt (dbear-query--mysql-comment-dialect-p))
        (oracle-q (dbear-query--oracle-q-quote-dialect-p))
        (i 0)
        (len (length sql)))
    (while (< i len)
      (let ((ch (aref sql i))
            (next-ch (and (< (1+ i) len) (aref sql (1+ i)))))
        (cond
         ;; Line comment mode
         (in-line-comment
          (setq current (concat current (string ch)))
          (when (= ch ?\n)
            (setq in-line-comment nil)))
         ;; Block comment mode (with optional nesting)
         ((> block-comment-depth 0)
          (cond
           ((and nested-block (= ch ?/) (eql next-ch ?*))
            (setq current (concat current "/*"))
            (cl-incf block-comment-depth)
            (cl-incf i))
           ((and (= ch ?*) (eql next-ch ?/))
            (setq current (concat current "*/"))
            (cl-decf block-comment-depth)
            (cl-incf i))
           (t
            (setq current (concat current (string ch))))))
         ;; Dollar-quoted string mode ($tag$...$tag$)
         (dollar-tag
          (let ((tag-len (length dollar-tag)))
            (if (and (<= (+ i tag-len) len)
                     (string= (substring sql i (+ i tag-len)) dollar-tag))
                (progn
                  (setq current (concat current dollar-tag)
                        dollar-tag nil
                        i (+ i tag-len -1)))
              (setq current (concat current (string ch))))))
         ;; Single quote mode (handle '' always, and \' in E'...' or backslash-escaping dialects)
         (in-single-quote
          (setq current (concat current (string ch)))
          (cond
           ((and (= ch ?\\) next-ch (or in-escape-string mysql-bs))
            (setq current (concat current (string next-ch)))
            (cl-incf i))
           ((= ch ?')
            (if (eql next-ch ?')
                (progn
                  (setq current (concat current "'"))
                  (cl-incf i))
              (setq in-single-quote nil
                    in-escape-string nil)))))
         ;; Double quote mode (handle "" always, and \" on backslash-escaping dialects)
         (in-double-quote
          (setq current (concat current (string ch)))
          (cond
           ((and (= ch ?\\) next-ch mysql-bs)
            (setq current (concat current (string next-ch)))
            (cl-incf i))
           ((= ch ?\")
            (if (eql next-ch ?\")
                (progn
                  (setq current (concat current "\""))
                  (cl-incf i))
              (setq in-double-quote nil)))))
         ;; Backtick identifier mode
         (in-backtick
          (setq current (concat current (string ch)))
          (when (= ch ?`)
            (if (eql next-ch ?`)
                (progn
                  (setq current (concat current "`"))
                  (cl-incf i))
              (setq in-backtick nil))))
         ;; Bracketed identifier mode ([...])
         (in-bracket
          (setq current (concat current (string ch)))
          (when (= ch ?\])
            (if (eql next-ch ?\])
                (progn
                  (setq current (concat current "]"))
                  (cl-incf i))
              (setq in-bracket nil))))
         ;; Normal mode
         (t
          (cond
           ;; Oracle standalone `/` line delimiter (only after empty/comment-only buffer or completed
           ;; PL/SQL block, never mid-statement so multiline division `SET x = 100\n/\n2' is never split)
           ((and oracle-q
                 (= begin-depth 0)
                 (= pending-begins 0)
                 (or block-ended
                     (string-empty-p
                      (string-trim
                       (dbear-query--strip-comments-to-spaces current nested-block mysql-cmt mysql-bs))))
                 (dbear-query--oracle-slash-line-end sql i len))
            (let ((line-end (dbear-query--oracle-slash-line-end sql i len))
                  (trimmed (string-trim current)))
              (when (and block-ended (not (string-empty-p trimmed)))
                (push trimmed statements))
              (setq current ""
                    begin-depth 0
                    case-depth 0
                    pending-begins 0
                    subprog-header nil
                    block-ended nil
                    i (1- line-end))))
           ;; Oracle q'<d>...<d>' / nq'<d>...<d>' alternative quote literal
           ((and oracle-q (dbear-query--oracle-q-quote-end sql i))
            (let ((end-pos (dbear-query--oracle-q-quote-end sql i)))
              (setq current (concat current (substring sql i end-pos))
                    i (1- end-pos))))
           ;; PostgreSQL E'...' / e'...' escape string literal
           ((and (memq ch '(?E ?e))
                 (eql next-ch ?')
                 (or (= i 0)
                     (not (string-match-p "[A-Za-z0-9_]" (char-to-string (aref sql (1- i)))))))
            (setq in-single-quote t
                  in-escape-string t
                  current (concat current (string ch) "'"))
            (cl-incf i))
           ((= ch ?')
            (setq in-single-quote t
                  in-escape-string nil)
            (setq current (concat current (string ch))))
           ((= ch ?\")
            (setq in-double-quote t)
            (setq current (concat current (string ch))))
           ((= ch ?`)
            (setq in-backtick t)
            (setq current (concat current (string ch))))
           ((and bracket-id (= ch ?\[))
            (setq in-bracket t)
            (setq current (concat current (string ch))))
           ((dbear-query--dollar-quote-tag-at sql i)
            (let ((tag (dbear-query--dollar-quote-tag-at sql i)))
              (setq dollar-tag tag
                    current (concat current tag)
                    i (+ i (length tag) -1))))
           ((dbear-query--line-comment-start-p sql i len mysql-cmt)
            (let ((clen (dbear-query--line-comment-start-p sql i len mysql-cmt)))
              (setq in-line-comment t)
              (setq current (concat current (substring sql i (+ i clen))))
              (setq i (+ i clen -1))))
           ((and (= ch ?/) (eql next-ch ?*))
            (setq block-comment-depth 1)
            (setq current (concat current "/*"))
            (cl-incf i))
           ((= ch ?\;)
            (when (and (> pending-begins 0) (= begin-depth 0) subprog-header)
              (setq subprog-header nil))
            (if (or (> begin-depth 0) (> pending-begins 0))
                (setq current (concat current ";"))
              (let ((trimmed (string-trim
                              (if (and oracle-q block-ended)
                                  (concat current ";")
                                current))))
                (unless (string-empty-p trimmed)
                  (push trimmed statements)))
              (setq current ""
                    case-depth 0
                    subprog-header nil
                    block-ended nil)))
           ((and (or (and (>= ch ?A) (<= ch ?Z))
                     (and (>= ch ?a) (<= ch ?z))
                     (= ch ?_))
                 (or (= i 0)
                     (not (dbear-query--splitter-ident-cont-p (aref sql (1- i)) mysql-cmt))))
            (let ((wstart i))
              (while (and (< i len)
                          (dbear-query--splitter-ident-cont-p (aref sql i) mysql-cmt))
                (cl-incf i))
              (let* ((word (substring sql wstart i))
                     (uword (upcase word)))
                (cond
                 ((and oracle-q
                       (string= uword "DECLARE")
                       (= begin-depth 0)
                       (= pending-begins 0)
                       (let* ((stripped (string-trim
                                         (dbear-query--strip-comments-to-spaces current nested-block mysql-cmt mysql-bs)))
                              (ucur (upcase stripped)))
                         (or (string-empty-p ucur)
                             (string-match-p "\\`<<" ucur)
                             (and (string-match-p "\\bCREATE\\b" ucur)
                                  (string-match-p "\\bTRIGGER\\b" ucur)))))
                  (setq pending-begins 1
                        subprog-header nil))
                 ((and (= begin-depth 0)
                       (member uword '("PROCEDURE" "FUNCTION"))
                       (or (> pending-begins 0)
                           (and oracle-q
                                (let ((ucur (upcase (dbear-query--strip-comments-to-spaces current nested-block mysql-cmt mysql-bs))))
                                  (and (string-match-p "\\bCREATE\\b" ucur)
                                       (not (string-match-p "\\bPACKAGE\\b" ucur)))))))
                  (setq subprog-header t))
                 ((and (= begin-depth 0)
                       subprog-header
                       (member uword '("IS" "AS")))
                  (setq subprog-header nil)
                  (let* ((k i)
                         (_ (let ((skipping t))
                              (while (and skipping (< k len))
                                (cond
                                 ((memq (aref sql k) '(?\s ?\t ?\n ?\r))
                                  (cl-incf k))
                                 ((and (< (1+ k) len) (= (aref sql k) ?-) (= (aref sql (1+ k)) ?-))
                                  (setq k (+ k 2))
                                  (while (and (< k len) (/= (aref sql k) ?\n)) (cl-incf k)))
                                 ((and mysql-cmt (= (aref sql k) ?#))
                                  (cl-incf k)
                                  (while (and (< k len) (/= (aref sql k) ?\n)) (cl-incf k)))
                                 ((and (< (1+ k) len) (= (aref sql k) ?/) (= (aref sql (1+ k)) ?*))
                                  (setq k (+ k 2))
                                  (let ((d 1))
                                    (while (and (< k len) (> d 0))
                                      (cond
                                       ((and nested-block (< (1+ k) len) (= (aref sql k) ?/) (= (aref sql (1+ k)) ?*))
                                        (cl-incf d) (setq k (+ k 2)))
                                       ((and (< (1+ k) len) (= (aref sql k) ?*) (= (aref sql (1+ k)) ?/))
                                        (cl-decf d) (setq k (+ k 2)))
                                       (t (cl-incf k))))))
                                 (t (setq skipping nil))))))
                         (next-kw (when (< k len)
                                    (let ((ks k))
                                      (while (and (< k len)
                                                  (dbear-query--splitter-ident-cont-p (aref sql k) mysql-cmt))
                                        (cl-incf k))
                                      (upcase (substring sql ks k))))))
                    (unless (member next-kw '("LANGUAGE" "EXTERNAL"))
                      (cl-incf pending-begins))))
                 ((string= uword "BEGIN")
                  (let* ((k i)
                         ;; Skip whitespace and SQL comments (-- / /* ... */)
                         (_ (let ((skipping t))
                              (while (and skipping (< k len))
                                (cond
                                 ((memq (aref sql k) '(?\s ?\t ?\n ?\r))
                                  (cl-incf k))
                                 ((and (< (1+ k) len) (= (aref sql k) ?-) (= (aref sql (1+ k)) ?-))
                                  (setq k (+ k 2))
                                  (while (and (< k len) (/= (aref sql k) ?\n)) (cl-incf k)))
                                 ((and mysql-cmt (= (aref sql k) ?#))
                                  (cl-incf k)
                                  (while (and (< k len) (/= (aref sql k) ?\n)) (cl-incf k)))
                                 ((and (< (1+ k) len) (= (aref sql k) ?/) (= (aref sql (1+ k)) ?*))
                                  (setq k (+ k 2))
                                  (let ((d 1))
                                    (while (and (< k len) (> d 0))
                                      (cond
                                       ((and (< (1+ k) len) (= (aref sql k) ?/) (= (aref sql (1+ k)) ?*))
                                        (cl-incf d) (setq k (+ k 2)))
                                       ((and (< (1+ k) len) (= (aref sql k) ?*) (= (aref sql (1+ k)) ?/))
                                        (cl-decf d) (setq k (+ k 2)))
                                       (t (cl-incf k))))))
                                 (t (setq skipping nil))))))
                         (next-is-semi (or (>= k len) (= (aref sql k) ?\;)))
                         (next-kw (when (< k len)
                                    (let ((ks k))
                                      (while (and (< k len)
                                                  (dbear-query--splitter-ident-cont-p (aref sql k) mysql-cmt))
                                        (cl-incf k))
                                      (upcase (substring sql ks k))))))
                    (when (and (not next-is-semi)
                               (not (member next-kw '("TRANSACTION" "WORK" "DEFERRED" "IMMEDIATE" "EXCLUSIVE" "ISOLATION" "READ" "DEFERRABLE" "NOT" "DISTRIBUTED" "TRAN")))
                               (or (> begin-depth 0)
                                   (> pending-begins 0)
                                   (let* ((stripped (string-trim
                                                     (dbear-query--strip-comments-to-spaces current nested-block mysql-cmt mysql-bs)))
                                          (ucur (upcase stripped)))
                                     (or (string-empty-p ucur)
                                         (string-match-p "\\`<<" ucur)
                                         (and (string-match-p "\\bCREATE\\b" ucur)
                                              (string-match-p "\\b\\(?:TRIGGER\\|PROCEDURE\\|FUNCTION\\|EVENT\\|PACKAGE\\|TYPE\\)\\b" ucur))))))
                      (when (and (= begin-depth 0) (> pending-begins 0))
                        (cl-decf pending-begins))
                      (cl-incf begin-depth))))
                 ((and (string= uword "CASE") (> begin-depth 0))
                  (cl-incf case-depth))
                 ((string= uword "END")
                  (let* ((k i)
                         ;; Skip whitespace and SQL comments (-- / /* ... */)
                         (_ (let ((skipping t))
                              (while (and skipping (< k len))
                                (cond
                                 ((memq (aref sql k) '(?\s ?\t ?\n ?\r))
                                  (cl-incf k))
                                 ((and (< (1+ k) len) (= (aref sql k) ?-) (= (aref sql (1+ k)) ?-))
                                  (setq k (+ k 2))
                                  (while (and (< k len) (/= (aref sql k) ?\n)) (cl-incf k)))
                                 ((and mysql-cmt (= (aref sql k) ?#))
                                  (cl-incf k)
                                  (while (and (< k len) (/= (aref sql k) ?\n)) (cl-incf k)))
                                 ((and (< (1+ k) len) (= (aref sql k) ?/) (= (aref sql (1+ k)) ?*))
                                  (setq k (+ k 2))
                                  (let ((d 1))
                                    (while (and (< k len) (> d 0))
                                      (cond
                                       ((and (< (1+ k) len) (= (aref sql k) ?/) (= (aref sql (1+ k)) ?*))
                                        (cl-incf d) (setq k (+ k 2)))
                                       ((and (< (1+ k) len) (= (aref sql k) ?*) (= (aref sql (1+ k)) ?/))
                                        (cl-decf d) (setq k (+ k 2)))
                                       (t (cl-incf k))))))
                                 (t (setq skipping nil))))))
                         (kw-end k)
                         (next-kw (when (< k len)
                                    (let ((ks k))
                                      (while (and (< kw-end len)
                                                  (dbear-query--splitter-ident-cont-p (aref sql kw-end) mysql-cmt))
                                        (cl-incf kw-end))
                                      (upcase (substring sql ks kw-end))))))
                    (cond
                     ((member next-kw '("IF" "LOOP" "WHILE" "REPEAT"))
                      ;; Consume compound END [/* comment */] <kw> atomically without closing BEGIN block
                      (setq word (substring sql wstart kw-end)
                            i kw-end))
                     ((string= next-kw "CASE")
                      ;; Consume END [/* comment */] CASE so the outer loop does not re-scan CASE
                      (when (> case-depth 0) (cl-decf case-depth))
                      (setq word (substring sql wstart kw-end)
                            i kw-end))
                     ((> case-depth 0)
                      (cl-decf case-depth))
                     ((> begin-depth 0)
                      (cl-decf begin-depth)
                      (when (and (= begin-depth 0) (= pending-begins 0))
                        (setq block-ended t)))))))
                (setq current (concat current word))
                (cl-decf i))))
           (t
            (setq current (concat current (string ch))))))))
      (cl-incf i))
    ;; Last statement (no trailing semicolon)
    (let ((trimmed (string-trim current)))
      (unless (string-empty-p trimmed)
        (push trimmed statements)))
    (nreverse statements)))

;;; Destructive SQL Detection

(defconst dbear-query--destructive-patterns
  '(("\\`\\s-*DROP\\b" . "DROP")
    ("\\`\\s-*TRUNCATE\\b" . "TRUNCATE")
    ("\\`\\s-*DELETE\\b\\(?:.*\\bWHERE\\b\\)" . nil)  ; DELETE with WHERE = safe
    ("\\`\\s-*DELETE\\b" . "DELETE (no WHERE clause)")
    ("\\`\\s-*ALTER\\b.*\\bDROP\\b" . "ALTER...DROP"))
  "Patterns to detect destructive SQL.
Each entry is (REGEXP . LABEL).  Patterns are tested in order;
a nil LABEL means the statement is safe (used to exempt DELETE+WHERE).")

(defun dbear-query--destructive-label (sql)
  "Return a warning label if SQL is destructive, or nil if safe.
Inspects the inner statement of EXPLAIN ANALYZE queries as well."
  (let* ((stripped (if (fboundp 'dbear-safety--strip-comments-and-strings)
                       (upcase (dbear-safety--strip-comments-and-strings sql))
                     (upcase sql)))
         (inner (and (fboundp 'dbear-safety--explain-analyze-inner-sql)
                     (dbear-safety--explain-analyze-inner-sql stripped)))
         (upper (or inner stripped))
         (label nil))
    (cl-loop for (pattern . lbl) in dbear-query--destructive-patterns
             when (string-match-p pattern upper)
             do (setq label lbl)
             and return nil)
    label))

(defun dbear-query--confirm-destructive (statements)
  "Check STATEMENTS for destructive SQL and prompt user.
Returns non-nil if execution should proceed."
  (if (not dbear-query-confirm-destructive)
      t
    (let ((warnings nil))
      (dolist (sql statements)
        (when-let* ((label (dbear-query--destructive-label sql)))
          (push (format "  %s: %s"
                        (propertize label 'face 'warning)
                        (truncate-string-to-width sql 60 nil nil "..."))
                warnings)))
      (if warnings
          (yes-or-no-p
           (format "Destructive SQL detected:\n%s\n\nExecute? "
                   (mapconcat #'identity (nreverse warnings) "\n")))
        t))))

;;; DDL Detection

(defconst dbear-query--ddl-patterns
  '("\\`\\s-*CREATE\\b" "\\`\\s-*ALTER\\b" "\\`\\s-*DROP\\b" "\\`\\s-*RENAME\\b" "\\`\\s-*TRUNCATE\\b")
  "Patterns that indicate DDL statements requiring schema refresh.")

(defun dbear-query--ddl-p (sql)
  "Return non-nil if SQL is a DDL statement."
  (let ((upper (upcase sql)))
    (cl-some (lambda (pat) (string-match-p pat upper)) dbear-query--ddl-patterns)))

(defvar dbear-query--ddl-executed-hook nil
  "Hook run after a DDL statement executes successfully.")

;;; Query Execution

(defun dbear-query--get-sql ()
  "Get the SQL to execute.
If region is active, return the region.
Otherwise, return the entire buffer content."
  (if (use-region-p)
      (buffer-substring-no-properties (region-beginning) (region-end))
    (buffer-substring-no-properties (point-min) (point-max))))

(defun dbear-query-show-result ()
  "Show the last result buffer associated with this query buffer."
  (interactive)
  (if (and dbear-query--result-buffer
           (buffer-live-p dbear-query--result-buffer))
      (progn
        (require 'dbear-layout)
        (dbear-layout-pop-to-buffer dbear-query--result-buffer 'bottom dbear-query--connection-id))
    (message "No result buffer yet. Execute a query first.")))

(defun dbear-query--dot-command-token (sql)
  "Return dot-command token from SQL, or nil." 
  (let* ((trimmed (string-trim sql))
         (command (car (split-string trimmed))))
    (when (and command (string-prefix-p "." command))
      command)))

(defun dbear-query--dot-command-p (sql)
  "Return non-nil if SQL starts with a known dot-command." 
  (let ((command (dbear-query--dot-command-token sql)))
    (and command (member command dbear-query--dot-commands))))

(defun dbear-query--sqlite-driver-p (driver)
  "Return non-nil if DRIVER is SQLite or compatible." 
  (let ((driver-name (downcase (or driver ""))))
    (or (string-match-p "sqlite" driver-name)
        (string-match-p "libsql" driver-name))))

(defun dbear-query--dot-command-sql (sql)
  "Return SQL for SQLite dot-command SQL, or nil when not mapped." 
  (let ((command (dbear-query--dot-command-token sql)))
    (pcase command
      (".tables" "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name;")
      (".schema" "SELECT sql FROM sqlite_master WHERE type IN ('table','view','index','trigger') ORDER BY name;")
      (".databases" "PRAGMA database_list;")
      (".timeout" "PRAGMA busy_timeout;")
      (_ nil))))

;;; SQL Parameters & Snippets (DBeaver-style)

(defvar-local dbear-query--param-values nil
  "Alist of last-used SQL parameter values `(NAME . VALUE)' in this buffer.")

(defconst dbear-query-snippets
  '(("CTE (WITH)" . "WITH cte AS (\n  SELECT *\n  FROM table_name\n  WHERE condition\n)\nSELECT * FROM cte;")
    ("SELECT TOP / LIMIT" . "SELECT *\nFROM table_name\nORDER BY id DESC\nLIMIT 100;")
    ("GROUP BY / HAVING" . "SELECT col, COUNT(*) AS cnt\nFROM table_name\nGROUP BY col\nHAVING COUNT(*) > 1\nORDER BY cnt DESC;")
    ("INNER JOIN" . "SELECT a.*, b.*\nFROM table_a a\nINNER JOIN table_b b ON a.id = b.a_id\nLIMIT 100;")
    ("WINDOW (ROW_NUMBER)" . "SELECT *,\n       ROW_NUMBER() OVER (PARTITION BY group_col ORDER BY sort_col DESC) AS rn\nFROM table_name;")
    ("INSERT INTO" . "INSERT INTO table_name (col1, col2)\nVALUES (:val1, :val2);")
    ("UPDATE WHERE" . "UPDATE table_name\nSET col1 = :new_val\nWHERE id = :id;"))
  "Built-in DBeaver-style SQL snippets for `dbear-query-insert-snippet'.")

(defun dbear-query-insert-snippet ()
  "Insert a built-in SQL snippet template at point."
  (interactive)
  (let* ((choice (completing-read "Insert SQL snippet: "
                                  (mapcar #'car dbear-query-snippets)
                                  nil t))
         (body (cdr (assoc choice dbear-query-snippets))))
    (when body
      (insert body))))

(defun dbear-query--extract-parameters (sql)
  "Return ordered unique list of `:name' and `${name}' parameter names in SQL.
Ignores parameters inside string literals, comments, dollar-quoted strings, and `::type' casts."
  (let ((i 0)
        (len (length sql))
        (in-quote nil)
        (in-escape-string nil)
        (in-double nil)
        (in-backtick nil)
        (in-bracket nil)
        (bracket-stack nil)
        (paren-depth 0)
        (in-line-comment nil)
        (block-comment-depth 0)
        (dollar-tag nil)
        (mysql-bs (dbear-query--mysql-backslash-dialect-p))
        (bracket-id (dbear-query--bracket-ident-dialect-p))
        (nested-block (dbear-query--nested-block-comment-dialect-p))
        (mysql-cmt (dbear-query--mysql-comment-dialect-p))
        (oracle-q (dbear-query--oracle-q-quote-dialect-p))
        (params nil))
    (while (< i len)
      (let ((ch (aref sql i))
            (next (when (< (1+ i) len) (aref sql (1+ i)))))
        (cond
         (in-line-comment
          (when (= ch ?\n) (setq in-line-comment nil))
          (setq i (1+ i)))
         ((> block-comment-depth 0)
          (cond
           ((and nested-block (= ch ?/) (eql next ?*))
            (setq block-comment-depth (1+ block-comment-depth) i (+ i 2)))
           ((and (= ch ?*) (eql next ?/))
            (setq block-comment-depth (1- block-comment-depth) i (+ i 2)))
           (t (setq i (1+ i)))))
         (dollar-tag
          (let ((tlen (length dollar-tag)))
            (if (and (= ch ?$) (<= (+ i tlen) len)
                     (string= (substring sql i (+ i tlen)) dollar-tag))
                (setq dollar-tag nil i (+ i tlen))
              (setq i (1+ i)))))
         (in-quote
          (cond
           ((and (= ch ?\\) next (or in-escape-string mysql-bs)) (setq i (+ i 2)))
           ((and (= ch ?') (eql next ?')) (setq i (+ i 2)))
           ((= ch ?') (setq in-quote nil in-escape-string nil i (1+ i)))
           (t (setq i (1+ i)))))
         (in-double
          (cond
           ((and (= ch ?\\) next mysql-bs) (setq i (+ i 2)))
           ((and (= ch ?\") (eql next ?\")) (setq i (+ i 2)))
           ((= ch ?\") (setq in-double nil i (1+ i)))
           (t (setq i (1+ i)))))
         (in-backtick
          (cond
           ((and (= ch ?`) (eql next ?`)) (setq i (+ i 2)))
           ((= ch ?`) (setq in-backtick nil i (1+ i)))
           (t (setq i (1+ i)))))
         (in-bracket
          (cond
           ((and (= ch ?\]) (eql next ?\])) (setq i (+ i 2)))
           ((= ch ?\]) (setq in-bracket nil i (1+ i)))
           (t (setq i (1+ i)))))
         ((and oracle-q (dbear-query--oracle-q-quote-end sql i))
          (setq i (dbear-query--oracle-q-quote-end sql i)))
         ((and (memq ch '(?E ?e))
               (eql next ?')
               (or (= i 0)
                   (not (string-match-p "[A-Za-z0-9_]" (char-to-string (aref sql (1- i)))))))
          (setq in-quote t in-escape-string t i (+ i 2)))
         ((= ch ?')
          (setq in-quote t in-escape-string nil i (1+ i)))
         ((= ch ?\")
          (setq in-double t i (1+ i)))
         ((= ch ?`)
          (setq in-backtick t i (1+ i)))
         ((and bracket-id (= ch ?\[))
          (setq in-bracket t i (1+ i)))
         ((and (not bracket-id) (= ch ?\[))
          (push (cons (not (dbear-query--array-constructor-bracket-p sql i bracket-stack)) paren-depth)
                bracket-stack)
          (setq i (1+ i)))
         ((and (not bracket-id) (= ch ?\]))
          (pop bracket-stack)
          (setq i (1+ i)))
         ((= ch ?\()
          (setq paren-depth (1+ paren-depth) i (1+ i)))
         ((= ch ?\))
          (setq paren-depth (max 0 (1- paren-depth)) i (1+ i)))
         ((dbear-query--line-comment-start-p sql i len mysql-cmt)
          (let ((clen (dbear-query--line-comment-start-p sql i len mysql-cmt)))
            (setq in-line-comment t i (+ i clen))))
         ((and (= ch ?/) (eql next ?*))
          (setq block-comment-depth 1 i (+ i 2)))
         ((and (= ch ?$)
               (not (eql next ?{))
               (dbear-query--dollar-quote-tag-at sql i))
          (let ((tag (dbear-query--dollar-quote-tag-at sql i)))
            (setq dollar-tag tag i (+ i (length tag)))))
         ;; PostgreSQL :: cast — skip both colons
         ((and (= ch ?:) (< (1+ i) len) (= (aref sql (1+ i)) ?:))
          (setq i (+ i 2)))
         ;; :param_name (skip PG array slices [..:..] at same paren depth as '[')
         ((and (= ch ?:)
               (not (dbear-query--pg-slice-colon-p sql i bracket-stack paren-depth))
               (or (= i 0)
                   (not (dbear-query--ident-char-p (aref sql (1- i)))))
               (< (1+ i) len)
               (string-match-p "[A-Za-z_]" (char-to-string (aref sql (1+ i)))))
          (let ((start (1+ i)))
            (setq i start)
            (while (and (< i len)
                        (string-match-p "[A-Za-z0-9_]" (char-to-string (aref sql i))))
              (setq i (1+ i)))
            (let ((name (substring sql start i)))
              (unless (or (dbear-query--oracle-trigger-corr-p name sql i)
                          (member name params))
                (push name params)))))
         ;; ${var_name}
         ((and (= ch ?$) (< (+ i 2) len) (= (aref sql (1+ i)) ?{))
          (let ((close (cl-position ?} sql :start (+ i 2))))
            (if close
                (let ((name (substring sql (+ i 2) close)))
                  (when (string-match-p "\\`[A-Za-z_][A-Za-z0-9_]*\\'" name)
                    (unless (member name params)
                      (push name params)))
                  (setq i (1+ close)))
              (setq i (1+ i)))))
         (t
          (setq i (1+ i))))))
    (nreverse params)))

(defun dbear-query--balanced-sql-quoted-literal-p (val &optional mysql-bs)
  "Return non-nil if VAL is a single complete, balanced SQL single-quoted literal.
When MYSQL-BS is non-nil, honors backslash escapes (`\\'', `\\\\', etc.)."
  (let ((len (length val)))
    (when (and (>= len 2) (= (aref val 0) ?') (= (aref val (1- len)) ?'))
      (let ((i 1)
            (closed-at nil))
        (while (and (< i len) (not closed-at))
          (let ((ch (aref val i)))
            (cond
             ((and mysql-bs (= ch ?\\) (< (1+ i) len))
              (setq i (+ i 2)))
             ((= ch ?')
              (if (and (< (1+ i) len) (= (aref val (1+ i)) ?'))
                  (setq i (+ i 2))
                (setq closed-at i
                      i (1+ i))))
             (t
              (setq i (1+ i))))))
        (eql closed-at (1- len))))))

(defun dbear-query--format-param-literal (raw)
  "Format RAW parameter string as an SQL literal unless numeric, NULL/BOOL, or quoted.
Preserves leading and trailing whitespace for general string values."
  (let ((val (or raw ""))
        (mysql-bs (dbear-query--mysql-backslash-dialect-p)))
    (cond
     ((string-empty-p val) "''")
     ((string-match-p "\\`\\(NULL\\|TRUE\\|FALSE\\)\\'" (upcase val))
      (upcase val))
     ;; Only treat canonical numbers (no leading zeros like "00123") as unquoted numeric literals.
     ;; Wrap negative literals in parens so `balance-:amount` with `-5` becomes `balance-(-5)` instead of `--5`.
     ((string-match-p "\\`-?\\(?:0\\|[1-9][0-9]*\\)\\(\\.[0-9]+\\)?\\'" val)
      (if (string-prefix-p "-" val)
          (format "(%s)" val)
        val))
     ((dbear-query--balanced-sql-quoted-literal-p val mysql-bs)
      val)
     (t
      (let ((driver (when (and (bound-and-true-p dbear-query--connection-id)
                               (fboundp 'dbear-connect-get-active))
                      (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))))
        (require 'dbear-result)
        (format "'%s'" (dbear-result--sql-escape val driver)))))))

(defun dbear-query--substitute-parameters (sql values)
  "Substitute `:name' and `${name}' in SQL using VALUES alist `(NAME . RAW)'.
Skips string literals, comments, dollar-quoted blocks, and PostgreSQL `::type' casts."
  (let ((i 0)
        (len (length sql))
        (in-quote nil)
        (in-escape-string nil)
        (in-double nil)
        (in-backtick nil)
        (in-bracket nil)
        (bracket-stack nil)
        (paren-depth 0)
        (in-line-comment nil)
        (block-comment-depth 0)
        (dollar-tag nil)
        (mysql-bs (dbear-query--mysql-backslash-dialect-p))
        (bracket-id (dbear-query--bracket-ident-dialect-p))
        (nested-block (dbear-query--nested-block-comment-dialect-p))
        (mysql-cmt (dbear-query--mysql-comment-dialect-p))
        (oracle-q (dbear-query--oracle-q-quote-dialect-p))
        (out nil))
    (while (< i len)
      (let ((ch (aref sql i))
            (next (when (< (1+ i) len) (aref sql (1+ i)))))
        (cond
         (in-line-comment
          (push (char-to-string ch) out)
          (when (= ch ?\n) (setq in-line-comment nil))
          (setq i (1+ i)))
         ((> block-comment-depth 0)
          (cond
           ((and nested-block (= ch ?/) (eql next ?*))
            (push "/*" out)
            (setq block-comment-depth (1+ block-comment-depth) i (+ i 2)))
           ((and (= ch ?*) (eql next ?/))
            (push "*/" out)
            (setq block-comment-depth (1- block-comment-depth) i (+ i 2)))
           (t
            (push (char-to-string ch) out)
            (setq i (1+ i)))))
         (dollar-tag
          (let ((tlen (length dollar-tag)))
            (if (and (= ch ?$) (<= (+ i tlen) len)
                     (string= (substring sql i (+ i tlen)) dollar-tag))
                (progn
                  (push dollar-tag out)
                  (setq dollar-tag nil i (+ i tlen)))
              (push (char-to-string ch) out)
              (setq i (1+ i)))))
         (in-quote
          (cond
           ((and (= ch ?\\) next (or in-escape-string mysql-bs))
            (push (concat "\\" (char-to-string next)) out)
            (setq i (+ i 2)))
           ((and (= ch ?') (eql next ?'))
            (push "''" out)
            (setq i (+ i 2)))
           ((= ch ?')
            (setq in-quote nil in-escape-string nil)
            (push "'" out)
            (setq i (1+ i)))
           (t
            (push (char-to-string ch) out)
            (setq i (1+ i)))))
         (in-double
          (cond
           ((and (= ch ?\\) next mysql-bs)
            (push (concat "\\" (char-to-string next)) out)
            (setq i (+ i 2)))
           ((and (= ch ?\") (eql next ?\"))
            (push "\"\"" out)
            (setq i (+ i 2)))
           ((= ch ?\")
            (setq in-double nil)
            (push "\"" out)
            (setq i (1+ i)))
           (t
            (push (char-to-string ch) out)
            (setq i (1+ i)))))
         (in-backtick
          (cond
           ((and (= ch ?`) (eql next ?`))
            (push "``" out)
            (setq i (+ i 2)))
           ((= ch ?`)
            (setq in-backtick nil)
            (push "`" out)
            (setq i (1+ i)))
           (t
            (push (char-to-string ch) out)
            (setq i (1+ i)))))
         (in-bracket
          (cond
           ((and (= ch ?\]) (eql next ?\]))
            (push "]]" out)
            (setq i (+ i 2)))
           ((= ch ?\])
            (setq in-bracket nil)
            (push "]" out)
            (setq i (1+ i)))
           (t
            (push (char-to-string ch) out)
            (setq i (1+ i)))))
         ((and oracle-q (dbear-query--oracle-q-quote-end sql i))
          (let ((end-pos (dbear-query--oracle-q-quote-end sql i)))
            (push (substring sql i end-pos) out)
            (setq i end-pos)))
         ((and (memq ch '(?E ?e))
               (eql next ?')
               (or (= i 0)
                   (not (string-match-p "[A-Za-z0-9_]" (char-to-string (aref sql (1- i)))))))
          (setq in-quote t in-escape-string t)
          (push (concat (char-to-string ch) "'") out)
          (setq i (+ i 2)))
         ((= ch ?')
          (setq in-quote t in-escape-string nil)
          (push "'" out)
          (setq i (1+ i)))
         ((= ch ?\")
          (setq in-double t)
          (push "\"" out)
          (setq i (1+ i)))
         ((= ch ?`)
          (setq in-backtick t)
          (push "`" out)
          (setq i (1+ i)))
         ((and bracket-id (= ch ?\[))
          (setq in-bracket t)
          (push "[" out)
          (setq i (1+ i)))
         ((and (not bracket-id) (= ch ?\[))
          (push (cons (not (dbear-query--array-constructor-bracket-p sql i bracket-stack)) paren-depth)
                bracket-stack)
          (push "[" out)
          (setq i (1+ i)))
         ((and (not bracket-id) (= ch ?\]))
          (pop bracket-stack)
          (push "]" out)
          (setq i (1+ i)))
         ((= ch ?\()
          (setq paren-depth (1+ paren-depth))
          (push "(" out)
          (setq i (1+ i)))
         ((= ch ?\))
          (setq paren-depth (max 0 (1- paren-depth)))
          (push ")" out)
          (setq i (1+ i)))
         ((dbear-query--line-comment-start-p sql i len mysql-cmt)
          (let ((clen (dbear-query--line-comment-start-p sql i len mysql-cmt)))
            (push (substring sql i (+ i clen)) out)
            (setq in-line-comment t i (+ i clen))))
         ((and (= ch ?/) (eql next ?*))
          (push "/*" out)
          (setq block-comment-depth 1 i (+ i 2)))
         ((and (= ch ?$)
               (not (eql next ?{))
               (dbear-query--dollar-quote-tag-at sql i))
          (let ((tag (dbear-query--dollar-quote-tag-at sql i)))
            (push tag out)
            (setq dollar-tag tag i (+ i (length tag)))))
         ((and (= ch ?:) (< (1+ i) len) (= (aref sql (1+ i)) ?:))
          (push "::" out)
          (setq i (+ i 2)))
         ((and (= ch ?:)
               (not (dbear-query--pg-slice-colon-p sql i bracket-stack paren-depth))
               (or (= i 0)
                   (not (dbear-query--ident-char-p (aref sql (1- i)))))
               (< (1+ i) len)
               (string-match-p "[A-Za-z_]" (char-to-string (aref sql (1+ i)))))
          (let ((start (1+ i)))
            (setq i start)
            (while (and (< i len)
                        (string-match-p "[A-Za-z0-9_]" (char-to-string (aref sql i))))
              (setq i (1+ i)))
            (let* ((name (substring sql start i))
                   (entry (and (not (dbear-query--oracle-trigger-corr-p name sql i))
                               (assoc name values))))
              (if entry
                  (push (dbear-query--format-param-literal (cdr entry)) out)
                (push (concat ":" name) out)))))
         ((and (= ch ?$) (< (+ i 2) len) (= (aref sql (1+ i)) ?{))
          (let ((close (cl-position ?} sql :start (+ i 2))))
            (if close
                (let* ((name (substring sql (+ i 2) close))
                       (entry (assoc name values)))
                  (if entry
                      (push (dbear-query--format-param-literal (cdr entry)) out)
                    (push (substring sql i (1+ close)) out))
                  (setq i (1+ close)))
              (push "$" out)
              (setq i (1+ i)))))
         (t
          (push (char-to-string ch) out)
          (setq i (1+ i))))))
    (apply #'concat (nreverse out))))

(defun dbear-query--resolve-parameters (sql)
  "If SQL contains `:param' or `${var}' placeholders, prompt and substitute."
  (let ((params (dbear-query--extract-parameters sql)))
    (if (null params)
        sql
      (let ((values nil))
        (dolist (p params)
          (let* ((prev (or (cdr (assoc p dbear-query--param-values)) ""))
                 (val (read-string (format "Parameter %s: " p) prev)))
            (push (cons p val) values)
            (setf (alist-get p dbear-query--param-values nil nil #'equal) val)))
        (dbear-query--substitute-parameters sql values)))))

(defun dbear-query--finish-script-ui (source-buf exec-gen)
  "Clear executing UI state on SOURCE-BUF if its generation still matches EXEC-GEN."
  (when (and source-buf (buffer-live-p source-buf))
    (with-current-buffer source-buf
      (when (or (null exec-gen) (= dbear-query--exec-gen exec-gen))
        (setq dbear-query--executing nil)
        (dbear-query--stop-progress)
        (force-mode-line-update)))))

(defun dbear-query--run-script-step (conn-id stmts idx result-buf &optional source-buf exec-gen)
  "Sequentially execute STMTS starting at IDX on CONN-ID, collecting into RESULT-BUF.
Aborts if the buffer/connection batch was aborted, exec-gen changed, or SOURCE-BUF was killed."
  (cond
   ((or (dbear-query--conn-op-aborted-p conn-id)
        (and source-buf (not (buffer-live-p source-buf)))
        (and source-buf
             (buffer-live-p source-buf)
             (with-current-buffer source-buf
               (or dbear-query--batch-aborted
                   (and exec-gen (/= dbear-query--exec-gen exec-gen))))))
    (dbear-query--end-conn-op conn-id)
    (dbear-query--finish-script-ui source-buf exec-gen)
    (message "Script aborted before statement %d/%d" (1+ idx) (length stmts)))
   ((>= idx (length stmts))
      (progn
        (dbear-query--end-conn-op conn-id)
        (dbear-query--finish-script-ui source-buf exec-gen)
        (when (buffer-live-p result-buf)
          (with-current-buffer result-buf
            (when (> (length dbear-result--resultsets) 0)
              (dbear-result-switch-resultset 0))
            (display-buffer result-buf))
          (message "Script complete: %d statement(s) executed" (length stmts)))))
   (t
    (let ((sql (nth idx stmts))
          (timeout-ms (* (or (and (boundp 'dbear-core-request-timeout) dbear-core-request-timeout) 60) 1000)))
      (condition-case err
          (progn
            (dbear-core-request "query"
              `((connection_id . ,conn-id) (sql . ,sql) (timeout_ms . ,timeout-ms))
              :callback (lambda (resp)
                          (let* ((data (or (alist-get 'data resp) resp))
                                 (qr (alist-get 'query_result data))
                                 (ur (alist-get 'update_result data))
                                 (is-update (and ur (not qr)))
                                 (src (or qr data))
                                 (cols (if is-update
                                           '(((name . "status") (type_name . "TEXT"))
                                             ((name . "affected_rows") (type_name . "INTEGER"))
                                             ((name . "execution_time_ms") (type_name . "INTEGER")))
                                         (or (alist-get 'columns src) '())))
                                 (affected (and is-update (or (alist-get 'affected_rows ur) 0)))
                                 (exec-ms (and is-update (or (alist-get 'execution_time_ms ur) 0)))
                                 (rows (if is-update
                                           (list (list "OK" affected exec-ms))
                                         (or (alist-get 'rows src) '())))
                                 (label (if is-update
                                            (format "Update %d (%d rows)" (1+ idx) affected)
                                          (format "Result %d" (1+ idx))))
                                 (cursor-id (and (not is-update) (alist-get 'cursor_id src)))
                                 (has-more (and (not is-update) (eq (alist-get 'has_more src) t)))
                                 (bin-cells (and (not is-update) (alist-get 'binary_cells src)))
                                 (bin-present (and (not is-update) (listp src) (assq 'binary_cells src) t)))
                            (if (not (buffer-live-p result-buf))
                                (progn
                                  (when (and has-more cursor-id (dbear-core-running-p))
                                    (ignore-errors
                                      (dbear-core-request "close_cursor"
                                                          `((connection_id . ,conn-id)
                                                            (cursor_id . ,cursor-id))
                                                          :callback #'ignore
                                                          :error-callback #'ignore
                                                          :timeout 5)))
                                  (dbear-query--end-conn-op conn-id)
                                  (dbear-query--finish-script-ui source-buf exec-gen)
                                  (message "Script aborted: result buffer was closed"))
                              (with-current-buffer result-buf
                                (dbear-result-register-resultset
                                 label
                                 (if (vectorp cols) (append cols nil) cols)
                                 (if (vectorp rows) (append rows nil) rows)
                                 cursor-id has-more bin-cells bin-present))
                              (dbear-query--run-script-step conn-id stmts (1+ idx) result-buf source-buf exec-gen))))
              :error-callback (lambda (err-msg)
                                (dbear-query--end-conn-op conn-id)
                                (dbear-query--finish-script-ui source-buf exec-gen)
                                (message "Script stopped at statement %d: %s" (1+ idx) err-msg)))
            (when (buffer-live-p source-buf)
              (with-current-buffer source-buf
                (setq dbear-query--current-request-id
                      (and (boundp 'dbear-core--last-request-id)
                           dbear-core--last-request-id)))))
        (error
         (dbear-query--end-conn-op conn-id)
         (dbear-query--finish-script-ui source-buf exec-gen)
         (signal (car err) (cdr err))))))))

(defun dbear-query-execute-script ()
  "Split current buffer into SQL statements and execute sequentially into result tabs."
  (interactive)
  (when dbear-query--executing
    (user-error "A query or script is already executing in this buffer — cancel (C-c C-g) first"))
  (let ((conn-id dbear-query--connection-id)
        (source-buf (current-buffer)))
    (dbear-query--ensure-tx-ready conn-id)
    (when (dbear-query--conn-op-busy-p conn-id)
      (user-error "Another operation is already running on connection %s" conn-id))
    (let* ((raw-sql (buffer-substring-no-properties (point-min) (point-max)))
           (resolved-sql (dbear-query--prompt-params
                          (dbear-query--resolve-parameters raw-sql)))
           (stmts (dbear-query--split-statements resolved-sql)))
      (unless stmts
        (user-error "No SQL statements in buffer"))
      (require 'dbear-safety)
      (dolist (stmt stmts)
        (dbear-safety-check-execution conn-id stmt))
      (unless (dbear-query--confirm-destructive stmts)
        (user-error "Execution cancelled"))
      (require 'dbear-result)
      (let ((result-buf (get-buffer-create (format "*DBear Result: %s*"
                                                   (or conn-id "script"))))
            (exec-gen (cl-incf dbear-query--exec-gen)))
        (setq dbear-query--executing t
              dbear-query--batch-aborted nil
              dbear-query--current-request-id nil
              dbear-query--executing-connection-id conn-id
              dbear-query--start-time (float-time))
        (force-mode-line-update)
        (dbear-query--start-progress)
        (with-current-buffer result-buf
          (dbear-result--release-open-cursors)
          (unless (derived-mode-p 'dbear-result-mode)
            (dbear-result-mode))
          (add-hook 'kill-buffer-hook #'dbear-result--release-open-cursors nil t)
          (setq dbear-result--resultsets nil
                dbear-result--active-resultset-index 0
                dbear-result--connection-id conn-id))
        (dbear-query--begin-conn-op conn-id)
        (message "Executing %d SQL statement(s) sequentially..." (length stmts))
        (condition-case err
            (dbear-query--run-script-step conn-id stmts 0 result-buf source-buf exec-gen)
          (error
           (dbear-query--end-conn-op conn-id)
           (dbear-query--finish-script-ui source-buf exec-gen)
           (signal (car err) (cdr err))))
        (length stmts)))))

(defun dbear-query-execute ()
  "Execute the current SQL query."
  (interactive)
  (let ((sql (string-trim (dbear-query--get-sql))))
    (when (string-empty-p sql)
      (user-error "No SQL to execute"))
    (setq sql (dbear-query--resolve-parameters sql))
    (dbear-query-execute-sql dbear-query--connection-id sql)))

(defun dbear-query-execute-region ()
  "Execute the SQL in the current region."
  (interactive)
  (unless (use-region-p)
    (user-error "No region selected"))
  (let ((sql (string-trim (buffer-substring-no-properties
                           (region-beginning) (region-end)))))
    (when (string-empty-p sql)
      (user-error "No SQL in region"))
    (setq sql (dbear-query--resolve-parameters sql))
    (dbear-query-execute-sql dbear-query--connection-id sql)))

;;;###autoload
(defun dbear-query-attach-connection (conn-id)
  "Attach active DBear connection CONN-ID to the current `.sql' buffer."
  (interactive
   (progn
     (require 'dbear-connect)
     (let ((active (dbear-connect-list-active)))
       (list (if active
                 (completing-read "Attach DBear connection: " active nil t)
               (read-string "Attach DBear connection ID: "))))))
  (dbear-query--ensure-can-change-connection)
  (setq-local dbear-query--connection-id conn-id)
  (unless (derived-mode-p 'dbear-query-mode)
    (dbear-query-mode))
  (setq-local dbear-query--connection-id conn-id)
  (dbear-query--apply-conn-tx-state conn-id)
  (when (fboundp 'dbear-query--header-line)
    (setq header-line-format (dbear-query--header-line)))
  (when (and (featurep 'dbear-lsp) (fboundp 'dbear-lsp-refresh-schema))
    (ignore-errors (dbear-lsp-refresh-schema)))
  (require 'dbear-layout)
  (dbear-layout-register-buffer (current-buffer) 'main conn-id)
  (message "Attached buffer %s to DBear connection %s" (buffer-name) conn-id))

(defun dbear-query-execute-sql (conn-id sql)
  "Execute SQL on connection CONN-ID and display results.
Supports multi-statement execution via semicolon splitting."
  (when dbear-query--executing
    (user-error "A query or script is already executing in this buffer — cancel (C-c C-g) first"))
  (dbear-query--ensure-tx-ready conn-id)
  (when (dbear-query--conn-op-busy-p conn-id)
    (user-error "Another operation is already running on connection %s" conn-id))
  (require 'dbear-safety)
  ;; Dynamically bind `dbear-query--connection-id' so SQL dialect helpers
  ;; (e.g. MSSQL [bracket] identifiers) use CONN-ID even when invoked from ERD/browser buffers.
  (let ((dbear-query--connection-id conn-id)
        (query-buf (current-buffer))
        (start-time (float-time)))
    (when (dbear-query--dot-command-p sql)
      (let* ((info (dbear-connect-get-active conn-id))
             (driver (alist-get 'driver info)))
        (when (dbear-query--sqlite-driver-p driver)
          (let ((mapped (dbear-query--dot-command-sql sql)))
            (if mapped
                (setq sql mapped)
              (let ((hint "SQLite dot-commands are shell-only. Use SELECT name FROM sqlite_master WHERE type='table'."))
                (dbear-error-query-failed sql hint)
                (dbear-notify-query-error sql hint)
                (user-error "%s" hint)))))))
    ;; Prompt for parameter values if SQL contains placeholders
    (setq sql (dbear-query--prompt-params sql))
    ;; Split into statements and enforce safety guard on EVERY statement
    (let ((statements (dbear-query--split-statements sql)))
      (unless statements
        (user-error "No SQL statements to execute"))
      (dolist (stmt statements)
        (dbear-safety-check-execution conn-id stmt))
      ;; Confirm destructive SQL
      (unless (dbear-query--confirm-destructive statements)
        (user-error "Execution cancelled"))
      ;; Update UI
      (cl-incf dbear-query--exec-gen)
      (setq dbear-query--executing t
            dbear-query--batch-aborted nil
            dbear-query--current-request-id nil)
      (setq dbear-query--executing-connection-id conn-id)
      (setq dbear-query--start-time start-time)
      (force-mode-line-update)
      (dbear-query--start-progress)
      (if (= (length statements) 1)
          ;; Single statement - execute directly
          (dbear-query--execute-single conn-id (car statements) query-buf start-time)
        ;; Multiple statements - execute sequentially
        (dbear-query--execute-multiple conn-id statements query-buf start-time)))))

(defun dbear-query--execute-single (conn-id sql query-buf start-time)
  "Execute a single SQL statement on CONN-ID.
QUERY-BUF is the source buffer, START-TIME the execution start."
  (message "Executing query...")
  (let ((timeout-ms (* (or (and (boundp 'dbear-core-request-timeout) dbear-core-request-timeout) 60) 1000))
        (exec-gen (if (buffer-live-p query-buf)
                      (buffer-local-value 'dbear-query--exec-gen query-buf)
                    0)))
    (condition-case err
        (progn
          (dbear-session-request
           "query"
           `((connection_id . ,conn-id) (sql . ,sql) (fetch_size . 1000) (timeout_ms . ,timeout-ms))
           :buffer query-buf
           :callback (lambda (response)
               (let ((duration (- (float-time) start-time)))
                 (when (buffer-live-p query-buf)
                   (with-current-buffer query-buf
                     (when (= dbear-query--exec-gen exec-gen)
                       (setq dbear-query--executing nil
                             dbear-query--current-request-id nil)
                       (dbear-query--stop-progress)
                       (force-mode-line-update))))
                 (dbear-query--handle-result conn-id sql response duration query-buf)
                 (let* ((is-err (equal (alist-get 'type response) "error"))
                        (rows (alist-get 'rows (alist-get 'data response)))
                        (row-cnt (if rows (length rows) 0)))
                   (when (require 'dbear-history nil t)
                     (ignore-errors
                       (dbear-history-record conn-id sql (* 1000.0 duration) row-cnt
                                             (if is-err 'error 'ok))))
                   (unless is-err
                     (dbear-query--add-to-history sql)
                     (when (dbear-query--ddl-p sql)
                       (when (fboundp 'dbear-lsp-refresh-schema)
                         (ignore-errors (dbear-lsp-refresh-schema)))
                       (run-hooks 'dbear-query--ddl-executed-hook))))))
   :error-callback (lambda (err)
                     (when (buffer-live-p query-buf)
                       (with-current-buffer query-buf
                         (when (= dbear-query--exec-gen exec-gen)
                           (setq dbear-query--executing nil)
                           (dbear-query--stop-progress)
                           (force-mode-line-update))))
                     (dbear-error-query-failed sql (format "%s" err))
                     (dbear-notify-query-error sql (format "%s" err))))
          (when (buffer-live-p query-buf)
            (with-current-buffer query-buf
              (setq dbear-query--current-request-id
                    (and (boundp 'dbear-core--last-request-id)
                         dbear-core--last-request-id)))))
      (error
       (when (buffer-live-p query-buf)
         (with-current-buffer query-buf
           (when (= dbear-query--exec-gen exec-gen)
             (setq dbear-query--executing nil
                   dbear-query--current-request-id nil)
             (dbear-query--stop-progress)
             (force-mode-line-update))))
       (signal (car err) (cdr err))))))

(defun dbear-query--select-p (sql)
  "Return non-nil if SQL is a SELECT (or similar result-returning) statement."
  (let ((upper (upcase (string-trim sql))))
    (or (string-match-p "\\`\\s-*SELECT\\b" upper)
        (string-match-p "\\`\\s-*WITH\\b" upper)
        (string-match-p "\\`\\s-*EXPLAIN\\b" upper)
        (string-match-p "\\`\\s-*SHOW\\b" upper)
        (string-match-p "\\`\\s-*DESCRIBE\\b" upper)
        (string-match-p "\\`\\s-*PRAGMA\\b" upper))))

(defun dbear-query--execute-multiple (conn-id statements query-buf start-time)
  "Execute multiple STATEMENTS sequentially on CONN-ID.
Accumulates results from all SELECT statements and shows them in
separate result buffers.  DML affected-row counts are summarized.
Stops on first error."
  (let ((total (length statements))
        (accum (list (cons 'result-index 0)
                     (cons 'result-sets 0)
                     (cons 'affected-rows 0)
                     (cons 'last-result-buf nil)
                     (cons 'dml-messages nil))))
    (dbear-query--begin-conn-op conn-id)
    (condition-case err
        (dbear-query--execute-chain conn-id statements 1 total query-buf start-time accum)
      (error
       (dbear-query--end-conn-op conn-id)
       (signal (car err) (cdr err))))))

(defun dbear-query--execute-chain (conn-id statements index total query-buf start-time accum)
  "Execute first of STATEMENTS (INDEX/TOTAL) on CONN-ID, then continue.
ACCUM is an alist tracking multi-result state across the chain."
  (let ((sql (car statements))
        (remaining (cdr statements)))
    (message "Executing statement %d/%d..." index total)
    (condition-case err
        (progn
          (dbear-session-request
           "query"
           `((connection_id . ,conn-id)
             (sql . ,sql)
             (fetch_size . 1000)
             (timeout_ms . ,(* (or (and (boundp 'dbear-core-request-timeout) dbear-core-request-timeout) 60) 1000)))
           :buffer query-buf
     :on-cancel (lambda () (dbear-query--end-conn-op conn-id))
     :callback (lambda (response)
                 ;; Process this statement's result
                 (let* ((data (alist-get 'data response))
                        (query-result (or (alist-get 'query_result data) data))
                        (update-result (alist-get 'update_result data))
                        (columns (alist-get 'columns query-result))
                        (rows (alist-get 'rows query-result))
                        (cursor-id (alist-get 'cursor_id query-result))
                        (affected-rows (or (and update-result (alist-get 'affected_rows update-result))
                                           (alist-get 'affected_rows data)))
                        (row-count (or affected-rows
                                       (alist-get 'row_count query-result)
                                       (and rows (length rows))
                                       0))
                        (has-more (alist-get 'has_more query-result)))
                   (when (vectorp columns)
                     (setq columns (append columns nil)))
                   (cond
                    ((vectorp rows)
                     (setq rows (append rows nil)))
                    ((and rows (not (listp rows)))
                     (setq rows nil)))
                   (cond
                    ;; SELECT-like result with columns and rows
                    ((and columns (listp rows))
                     (let ((ridx (1+ (alist-get 'result-index accum))))
                       (setf (alist-get 'result-index accum) ridx)
                       (setf (alist-get 'result-sets accum)
                             (1+ (alist-get 'result-sets accum)))
                       (require 'dbear-result)
                       (let* ((target (get-buffer-create
                                       (format "*DBear Results %d: %s*"
                                               ridx conn-id)))
                              (result-buf
                               (dbear-result-display
                                columns rows
                                :title (format "Results %d/%d (%d rows)"
                                               ridx total (length rows))
                                :target-buffer target
                                :sql sql
                                :connection-id conn-id
                                :cursor-id cursor-id
                                :has-more has-more
                                :binary-cells (alist-get 'binary_cells query-result)
                                :binary-cells-present (and (listp query-result)
                                                           (assq 'binary_cells query-result) t)
                                :source-buffer query-buf)))
                         (setf (alist-get 'last-result-buf accum) result-buf)
                         (when (and query-buf (buffer-live-p query-buf))
                           (with-current-buffer query-buf
                             (setq dbear-query--result-buffer result-buf))))))
                    ;; DML result (affected rows)
                    (row-count
                     (setf (alist-get 'affected-rows accum)
                           (+ (alist-get 'affected-rows accum) row-count))
                     (push (format "Statement %d: %d rows affected" index row-count)
                           (alist-get 'dml-messages accum))))
                   ;; Track history and DDL
                   (unless (equal (alist-get 'type response) "error")
                     (dbear-query--add-to-history sql)
                     (when (dbear-query--ddl-p sql)
                       (when (fboundp 'dbear-lsp-refresh-schema)
                         (ignore-errors (dbear-lsp-refresh-schema)))
                       (run-hooks 'dbear-query--ddl-executed-hook)))
                   (if (and remaining
                            (not (dbear-query--conn-op-aborted-p conn-id))
                            (or (null query-buf)
                                (and (buffer-live-p query-buf)
                                     (with-current-buffer query-buf
                                       (and dbear-query--executing
                                            (not dbear-query--batch-aborted))))))
                       ;; More statements to execute
                       (dbear-query--execute-chain
                        conn-id remaining (1+ index) total query-buf start-time accum)
                     ;; All done (or cancelled) - finalize
                     (dbear-query--end-conn-op conn-id)
                     (let ((duration (- (float-time) start-time)))
                       (when (buffer-live-p query-buf)
                         (with-current-buffer query-buf
                           (setq dbear-query--executing nil)
                           (dbear-query--stop-progress)
                           (force-mode-line-update)))
                       ;; Focus the last result buffer if any
                       (when-let* ((last-buf (alist-get 'last-result-buf accum)))
                         (when (buffer-live-p last-buf)
                           (pop-to-buffer last-buf)))
                       ;; Summary message
                       (message "Executed %d statements: %d rows affected, %d result sets (%.2fs)"
                                total
                                (alist-get 'affected-rows accum)
                                (alist-get 'result-sets accum)
                                duration)))))
     :error-callback (lambda (err)
                       (dbear-query--end-conn-op conn-id)
                       (when (buffer-live-p query-buf)
                         (with-current-buffer query-buf
                           (setq dbear-query--executing nil)
                           (dbear-query--stop-progress)
                           (force-mode-line-update)))
                       (dbear-error-query-failed
                        sql (format "Statement %d/%d failed: %s" index total err))
                       (dbear-notify-query-error sql (format "%s" err))))
          (when (buffer-live-p query-buf)
            (with-current-buffer query-buf
              (setq dbear-query--current-request-id
                    (and (boundp 'dbear-core--last-request-id)
                         dbear-core--last-request-id)))))
      (error
       (dbear-query--end-conn-op conn-id)
       (when (buffer-live-p query-buf)
         (with-current-buffer query-buf
           (setq dbear-query--executing nil
                 dbear-query--current-request-id nil)
           (dbear-query--stop-progress)
           (force-mode-line-update)))
       (signal (car err) (cdr err))))))

(defun dbear-query--handle-result (conn-id sql response &optional duration query-buf)
  "Handle query RESPONSE for SQL on CONN-ID.
DURATION is the query execution time in seconds."
  (let* ((data (alist-get 'data response))
         (query-result (or (alist-get 'query_result data) data))
         (update-result (alist-get 'update_result data))
         (columns (alist-get 'columns query-result))
         (rows (alist-get 'rows query-result))
         (cursor-id (alist-get 'cursor_id query-result))
         (affected-rows (or (and update-result (alist-get 'affected_rows update-result))
                            (alist-get 'affected_rows data)))
         (row-count (or affected-rows
                        (alist-get 'row_count query-result)
                        (and rows (length rows))))
         (has-more (alist-get 'has_more query-result))
         (duration (or duration 0)))
    (when (vectorp columns)
      (setq columns (append columns nil)))
    (cond
     ((vectorp rows)
      (setq rows (append rows nil)))
     ((and rows (not (listp rows)))
      (setq rows nil)))
    (cond
     ;; SELECT result
     ((and columns (listp rows))
      ;; Check if this is an EXPLAIN query - use special visualization
      (if (dbear-query--is-explain-p sql)
          (progn
            (require 'dbear-explain)
            (let* ((info (dbear-connect-get-active conn-id))
                   (driver (alist-get 'driver info)))
              (dbear-explain-display columns rows
                                     :sql sql
                                     :connection-id conn-id
                                     :driver driver
                                     :source-buffer query-buf))
            (dbear-notify-query-complete sql (length rows) duration))
        ;; Regular result display
        (require 'dbear-result)
        (let* ((bin-cells (alist-get 'binary_cells query-result))
               (bin-present (and (assq 'binary_cells query-result) t))
               (result-buf
                (dbear-result-display columns rows
                                      :title (format "Query Results (%d rows)" (length rows))
                                      :sql sql
                                      :connection-id conn-id
                                      :cursor-id cursor-id
                                      :has-more has-more
                                      :binary-cells bin-cells
                                      :binary-cells-present bin-present
                                      :source-buffer query-buf
                                      :target-buffer (and query-buf
                                                          (buffer-live-p query-buf)
                                                          (with-current-buffer query-buf
                                                            dbear-query--result-buffer)))))
          (when (and query-buf (buffer-live-p query-buf))
            (with-current-buffer query-buf
              (setq dbear-query--result-buffer result-buf)))
          (dbear-notify-query-complete sql (length rows) duration))))
     ;; UPDATE/INSERT/DELETE result
     (row-count
      (message "Query OK: %d rows affected" row-count)
      (dbear-notify-query-complete sql row-count duration))
     ;; Empty result
     (t
      (message "Query executed successfully (no results)")
      (dbear-notify-query-complete sql 0 duration)))))

(defun dbear-query--is-explain-p (sql)
  "Check if SQL is an EXPLAIN query."
  (string-match-p "^\\s-*EXPLAIN\\b" (upcase sql)))

(defun dbear-query-explain ()
  "Explain the current SQL query."
  (interactive)
  (let* ((sql (string-trim (dbear-query--get-sql)))
         (stmts (dbear-query--split-statements sql))
         (info (dbear-connect-get-active dbear-query--connection-id))
         (driver (or (alist-get 'driver info) ""))
         (explain-sql (pcase (downcase driver)
                        ((or "sqlite" "libsql")
                         (format "EXPLAIN QUERY PLAN %s" sql))
                        (_ (format "EXPLAIN %s" sql)))))
    (when (string-empty-p sql)
      (user-error "No SQL to explain"))
    (when (> (length stmts) 1)
      (user-error "EXPLAIN supports a single SQL statement (found %d); select one statement first" (length stmts)))
    (dbear-query-execute-sql dbear-query--connection-id explain-sql)))

(defun dbear-query-explain-analyze ()
  "Explain and analyze the current SQL query.
This actually executes the query to get real timing information."
  (interactive)
  (let* ((sql (string-trim (dbear-query--get-sql)))
         (stmts (dbear-query--split-statements sql))
         (info (dbear-connect-get-active dbear-query--connection-id))
         (driver (alist-get 'driver info))
         ;; Different databases have different EXPLAIN ANALYZE syntax
         (explain-sql (pcase driver
                        ((or "postgresql" "postgres" "cockroachdb" "yugabytedb"
                             "greenplum" "timescaledb")
                         (format "EXPLAIN ANALYZE %s" sql))
                        ((or "mysql" "mariadb" "tidb")
                         (format "EXPLAIN ANALYZE %s" sql))
                        ((or "sqlite" "libsql")
                         ;; SQLite doesn't have EXPLAIN ANALYZE, use EXPLAIN QUERY PLAN
                         (format "EXPLAIN QUERY PLAN %s" sql))
                        (_
                         ;; Default to EXPLAIN ANALYZE
                         (format "EXPLAIN ANALYZE %s" sql)))))
    (when (string-empty-p sql)
      (user-error "No SQL to explain"))
    (when (> (length stmts) 1)
      (user-error "EXPLAIN ANALYZE supports a single SQL statement (found %d); select one statement first" (length stmts)))
    (when (yes-or-no-p "EXPLAIN ANALYZE will execute the query. Continue? ")
      (dbear-query-execute-sql dbear-query--connection-id explain-sql))))

;;; History

(defun dbear-query--add-to-history (sql)
  "Add SQL to query history in backend."
  (let ((trimmed (string-trim sql)))
    (unless (string-empty-p trimmed)
      (when dbear-query--connection-id
        (dbear-core-add-to-history
         dbear-query--connection-id
         trimmed
         :error-callback (lambda (err)
                          (dbear-error-handle (format "Failed to save query to history: %s" err)
                                              "Saving query history" t)))))))

(defun dbear-query--load-history ()
  "Load query history from backend."
  (when dbear-query--connection-id
    (dbear-core-get-history
     :connection-id dbear-query--connection-id
     :limit dbear-query-history-size
     :callback (lambda (response)
                 (let ((data (alist-get 'data response)))
                   (setq dbear-query--history-cache
                         (mapcar (lambda (item)
                                   (alist-get 'sql item))
                                 (alist-get 'history data)))
                   (setq dbear-query--history-index 0)))
     :error-callback (lambda (err)
                      (dbear-error-handle (format "Failed to load history: %s" err)
                                          "Loading query history" t)))))

(defun dbear-query-history-previous ()
  "Insert the previous query from history.
On first invocation, stashes the current buffer content so
`dbear-query-history-next' can restore it."
  (interactive)
  (unless dbear-query--history-cache
    (dbear-query--load-history)
    (user-error "Loading history from backend..."))
  (when (null dbear-query--history-cache)
    (user-error "Query history is empty"))
  (let ((len (length dbear-query--history-cache)))
    (when (>= dbear-query--history-index len)
      (user-error "End of history"))
    ;; Stash current content on first navigation
    (when (zerop dbear-query--history-index)
      (setq dbear-query--history-stash
            (buffer-substring-no-properties (point-min) (point-max))))
    (erase-buffer)
    (insert (nth dbear-query--history-index dbear-query--history-cache))
    (cl-incf dbear-query--history-index)
    (message "History: %d/%d" dbear-query--history-index len)))

(defun dbear-query-history-next ()
  "Insert the next query from history.
When reaching the beginning, restores the stashed buffer content."
  (interactive)
  (unless dbear-query--history-cache
    (user-error "No history loaded"))
  (cond
   ((zerop dbear-query--history-index)
    (user-error "Beginning of history"))
   ((= dbear-query--history-index 1)
    (erase-buffer)
    ;; Restore stashed content
    (when dbear-query--history-stash
      (insert dbear-query--history-stash))
    (setq dbear-query--history-index 0)
    (setq dbear-query--history-stash nil)
    (message "Current query (restored)"))
   (t
    (cl-decf dbear-query--history-index)
    (erase-buffer)
    (insert (nth (1- dbear-query--history-index) dbear-query--history-cache))
    (message "History: %d/%d"
             dbear-query--history-index
             (length dbear-query--history-cache)))))

;;; Buffer Commands

(defun dbear-query-clear ()
  "Clear the query buffer."
  (interactive)
  (erase-buffer)
  (setq dbear-query--history-index 0)
  (setq dbear-query--history-stash nil))

(defun dbear-query-quit ()
  "Quit the query editor.
Prompts before closing if the buffer has unsaved SQL content."
  (interactive)
  (let ((has-content (> (buffer-size) 0)))
    (when (or (not has-content)
              (y-or-n-p "Discard SQL content and close? "))
      (when (and dbear-query--result-buffer
                 (buffer-live-p dbear-query--result-buffer)
                 (y-or-n-p "Also close result buffer? "))
        (kill-buffer dbear-query--result-buffer))
      (quit-window t))))

(defun dbear-query-format ()
  "Format the SQL in the buffer.
Uses LSP formatting when available, falls back to basic regex formatting."
  (interactive)
  (cond
   ;; Try eglot formatting
   ((and (featurep 'eglot)
         (fboundp 'eglot-current-server)
         (eglot-current-server))
    (eglot-format-buffer))
   ;; Try lsp-mode formatting
   ((and (featurep 'lsp-mode)
         (fboundp 'lsp-format-buffer)
         (fboundp 'lsp-workspaces)
         (lsp-workspaces))
    (lsp-format-buffer))
   ;; Fallback to basic formatting
   (t
    (let ((sql (buffer-substring-no-properties (point-min) (point-max))))
      (erase-buffer)
      (insert (dbear-query--format-sql sql))))))

(defun dbear-query--in-string-or-comment-p ()
  "Return non-nil if point is inside a string literal, identifier, or comment.
Also detects PostgreSQL dollar-quoted strings ($$...$$, $tag$...$tag$)."
  (let ((state (parse-partial-sexp (point-min) (point))))
    (or (nth 3 state)    ; inside string
        (nth 4 state)    ; inside comment
        (dbear-query--in-dollar-quote-p))))

(defun dbear-query--in-dollar-quote-p ()
  "Return non-nil if point is inside a PostgreSQL dollar-quoted string."
  (save-match-data
    (save-excursion
      (let ((pos (point))
            (count 0))
        (goto-char (point-min))
        (while (re-search-forward "\\$\\([A-Za-z_]*\\)\\$" pos t)
          (cl-incf count))
        ;; Odd count means we're inside an unclosed dollar-quote
        (cl-oddp count)))))

(defun dbear-query--format-sql (sql)
  "Basic SQL formatting for SQL string.
Skips keywords inside string literals, quoted identifiers, and comments."
  (let ((keywords '("SELECT" "FROM" "WHERE" "AND" "OR" "ORDER BY"
                    "GROUP BY" "HAVING" "LIMIT" "OFFSET" "JOIN"
                    "LEFT JOIN" "RIGHT JOIN" "INNER JOIN" "OUTER JOIN"
                    "ON" "AS" "INSERT INTO" "VALUES" "UPDATE" "SET"
                    "DELETE FROM" "CREATE TABLE" "ALTER TABLE" "DROP TABLE"))
        (clauses '("FROM" "WHERE" "AND" "OR" "ORDER BY" "GROUP BY"
                   "HAVING" "LIMIT" "JOIN" "LEFT JOIN" "RIGHT JOIN"
                   "INNER JOIN" "ON")))
    (with-temp-buffer
      (insert sql)
      ;; Use sql-mode syntax table for proper string/comment parsing
      ;; Only set syntax table, avoid full mode activation and hook side effects
      (set-syntax-table sql-mode-syntax-table)
      ;; Uppercase keywords (skip those inside strings/comments)
      (dolist (kw keywords)
        (goto-char (point-min))
        (while (re-search-forward
                (format "\\b%s\\b"
                        (replace-regexp-in-string
                         " " "\\\\s-+" (regexp-quote kw)))
                nil t)
          (unless (save-excursion
                    (goto-char (match-beginning 0))
                    (dbear-query--in-string-or-comment-p))
            (replace-match (upcase kw)))))
      ;; Add newlines before major clauses (skip those inside strings/comments)
      (dolist (clause clauses)
        (goto-char (point-min))
        (while (re-search-forward (format "\\s-+\\(%s\\)\\b" clause) nil t)
          (unless (save-excursion
                    (goto-char (match-beginning 1))
                    (dbear-query--in-string-or-comment-p))
            (replace-match (format "\n%s" (match-string 1))))))
      (buffer-string))))

;;; Completion

(defun dbear-query--dot-command-completion-at-point ()
  "Completion at point for SQLite dot-commands." 
  (let ((pos (point)))
    (save-excursion
      (back-to-indentation)
      (when (eq (char-after) ?.)
        (let* ((conn-id (and (boundp 'dbear-query--connection-id)
                             dbear-query--connection-id))
               (info (and conn-id (dbear-connect-get-active conn-id)))
               (driver (alist-get 'driver info)))
          (when (dbear-query--sqlite-driver-p driver)
            (let ((start (point)))
              (skip-chars-forward ".A-Za-z0-9_-" (line-end-position))
              (let ((end (point)))
                (when (and (<= start pos) (<= pos end))
                  (list start end dbear-query--dot-commands
                        :exclusive 'no
                        :exit-function #'dbear-query--dot-command-exit))))))))))

(defun dbear-query--dot-command-exit (command status)
  "Transform SQLite dot-command COMMAND on completion STATUS." 
  (when (eq status 'finished)
    (let* ((conn-id (and (boundp 'dbear-query--connection-id)
                         dbear-query--connection-id))
           (info (and conn-id (dbear-connect-get-active conn-id)))
           (driver (alist-get 'driver info))
           (mapped (and (dbear-query--sqlite-driver-p driver)
                        (dbear-query--dot-command-sql command))))
      (when mapped
        (save-excursion
          (back-to-indentation)
          (when (looking-at (regexp-quote command))
            (delete-region (line-beginning-position) (line-end-position))
            (insert mapped)))))))

(defun dbear-query--completion-at-point ()
  "Completion at point function for SQL."
  (let* ((bounds (bounds-of-thing-at-point 'symbol))
         (start (if bounds (car bounds) (point)))
         (end (if bounds (cdr bounds) (point))))
    (when (or bounds
              (save-excursion
                (skip-chars-backward " \t\n")
                (looking-back "\\b\\(?:SELECT\\|FROM\\|JOIN\\|WHERE\\|ON\\|AND\\|OR\\|BY\\|SET\\|INTO\\|UPDATE\\)\\b\\|,"
                              (max (point-min) (- (point) 24)) t)))
      (list start
            end
            (dbear-query--get-completions)
            :exclusive 'no))))

(defun dbear-query--get-completions ()
  "Get SQL keyword completion candidates.
Schema-aware completions (tables, columns) are provided by the Rust LSP
server via eglot when connected.  This function provides a keyword-only
fallback for use without LSP."
  '("SELECT" "FROM" "WHERE" "AND" "OR" "NOT" "IN" "LIKE" "BETWEEN"
    "IS" "NULL" "TRUE" "FALSE" "ORDER" "BY" "ASC" "DESC" "LIMIT"
    "OFFSET" "GROUP" "HAVING" "JOIN" "LEFT" "RIGHT" "INNER" "OUTER"
    "ON" "AS" "DISTINCT" "COUNT" "SUM" "AVG" "MIN" "MAX" "CASE"
    "WHEN" "THEN" "ELSE" "END" "INSERT" "INTO" "VALUES" "UPDATE"
    "SET" "DELETE" "CREATE" "TABLE" "ALTER" "DROP" "INDEX" "VIEW"
    "PRIMARY" "KEY" "FOREIGN" "REFERENCES" "UNIQUE" "NOT NULL"
    "DEFAULT" "AUTO_INCREMENT" "SERIAL"))

;;; Parameter Binding

(defun dbear-query--scan-param-occurrences (sql)
  "Scan SQL lexically (skipping strings, comments, and `::cast') for parameter tokens.
Returns list of (START END TOKEN) in source order."
  (let ((len (length sql))
        (i 0)
        (bracket-id (dbear-query--bracket-ident-dialect-p))
        (oracle-q (dbear-query--oracle-q-quote-dialect-p))
        (bracket-stack nil)
        (paren-depth 0)
        (stmt-start 0)
        (hits nil))
    (while (< i len)
      (let ((ch (aref sql i)))
        (cond
         ;; Oracle q'<d>...<d>' / nq'<d>...<d>' alternative quote literal
         ((and oracle-q (dbear-query--oracle-q-quote-end sql i))
          (setq i (dbear-query--oracle-q-quote-end sql i)))
         ;; PostgreSQL E'...' / e'...' escape string literal
         ((and (memq ch '(?E ?e))
               (< (1+ i) len)
               (= (aref sql (1+ i)) ?')
               (or (= i 0)
                   (not (string-match-p "[A-Za-z0-9_]" (char-to-string (aref sql (1- i)))))))
          (setq i (+ i 2))
          (let ((done nil))
            (while (and (< i len) (not done))
              (cond
               ((and (= (aref sql i) ?\\) (< (1+ i) len))
                (setq i (+ i 2)))
               ((= (aref sql i) ?')
                (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?'))
                    (setq i (+ i 2))
                  (setq i (1+ i)
                        done t)))
               (t
                (setq i (1+ i)))))))
         ;; Single-quoted string literal
         ((= ch ?')
          (setq i (1+ i))
          (let ((done nil)
                (mysql-bs (dbear-query--mysql-backslash-dialect-p)))
            (while (and (< i len) (not done))
              (cond
               ((and mysql-bs (= (aref sql i) ?\\) (< (1+ i) len))
                (setq i (+ i 2)))
               ((= (aref sql i) ?')
                (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?'))
                    (setq i (+ i 2))
                  (setq i (1+ i)
                        done t)))
               (t
                (setq i (1+ i)))))))
         ;; Double-quoted identifier / string
         ((= ch ?\")
          (setq i (1+ i))
          (let ((done nil)
                (mysql-bs (dbear-query--mysql-backslash-dialect-p)))
            (while (and (< i len) (not done))
              (cond
               ((and mysql-bs (= (aref sql i) ?\\) (< (1+ i) len))
                (setq i (+ i 2)))
               ((= (aref sql i) ?\")
                (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?\"))
                    (setq i (+ i 2))
                  (setq i (1+ i)
                        done t)))
               (t
                (setq i (1+ i)))))))
         ;; Backtick-quoted identifier
         ((= ch ?`)
          (setq i (1+ i))
          (let ((done nil))
            (while (and (< i len) (not done))
              (if (= (aref sql i) ?`)
                  (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?`))
                      (setq i (+ i 2))
                    (setq i (1+ i)
                          done t))
                (setq i (1+ i))))))
         ;; Bracket-quoted identifier ([...]) — only on dialects that use [...] for identifiers
         ((and bracket-id (= ch ?\[))
          (setq i (1+ i))
          (let ((done nil))
            (while (and (< i len) (not done))
              (if (= (aref sql i) ?\])
                  (if (and (< (1+ i) len) (= (aref sql (1+ i)) ?\]))
                      (setq i (+ i 2))
                    (setq i (1+ i)
                          done t))
                (setq i (1+ i))))))
         ;; PostgreSQL array subscript/slice vs ARRAY[...] constructor brackets
         ((and (not bracket-id) (= ch ?\[))
          (push (cons (not (dbear-query--array-constructor-bracket-p sql i bracket-stack)) paren-depth)
                bracket-stack)
          (setq i (1+ i)))
         ((and (not bracket-id) (= ch ?\]))
          (pop bracket-stack)
          (setq i (1+ i)))
         ((= ch ?\()
          (setq paren-depth (1+ paren-depth) i (1+ i)))
         ((= ch ?\))
          (setq paren-depth (max 0 (1- paren-depth)) i (1+ i)))
         ;; Line comment (-- or MySQL #)
         ((dbear-query--line-comment-start-p sql i len (dbear-query--mysql-comment-dialect-p))
          (setq i (+ i (dbear-query--line-comment-start-p sql i len (dbear-query--mysql-comment-dialect-p))))
          (while (and (< i len) (/= (aref sql i) ?\n))
            (setq i (1+ i))))
         ;; Block comment /* ... */ (nested when dialect supports it)
         ((and (= ch ?/) (< (1+ i) len) (= (aref sql (1+ i)) ?*))
          (let ((depth 1)
                (nested (dbear-query--nested-block-comment-dialect-p)))
            (setq i (+ i 2))
            (while (and (< i len) (> depth 0))
              (cond
               ((and nested (< (1+ i) len) (= (aref sql i) ?/) (= (aref sql (1+ i)) ?*))
                (setq depth (1+ depth) i (+ i 2)))
               ((and (< (1+ i) len) (= (aref sql i) ?*) (= (aref sql (1+ i)) ?/))
                (setq depth (1- depth) i (+ i 2)))
               (t (setq i (1+ i)))))))
         ;; PostgreSQL :: cast
         ((and (= ch ?:) (< (1+ i) len) (= (aref sql (1+ i)) ?:))
          (setq i (+ i 2)))
         ;; Named :param (skip PostgreSQL array slices like xs[:n] at same paren depth as '[')
         ((and (= ch ?:)
               (not (dbear-query--pg-slice-colon-p sql i bracket-stack paren-depth))
               (< (1+ i) len)
               (or (= i 0)
                   (let ((prev (aref sql (1- i))))
                     (and (not (= prev ?:))
                          (not (dbear-query--ident-char-p prev)))))
               (let ((c2 (aref sql (1+ i))))
                 (or (and (>= c2 ?a) (<= c2 ?z))
                     (and (>= c2 ?A) (<= c2 ?Z))
                     (= c2 ?_))))
          (let ((start i))
            (setq i (1+ i))
            (while (and (< i len)
                        (let ((c (aref sql i)))
                          (or (and (>= c ?a) (<= c ?z))
                              (and (>= c ?A) (<= c ?Z))
                              (and (>= c ?0) (<= c ?9))
                              (= c ?_))))
              (setq i (1+ i)))
            (let ((name (substring sql (1+ start) i)))
              (unless (dbear-query--oracle-trigger-corr-p name sql i)
                (push (list start i (substring sql start i)) hits)))))
         ;; PostgreSQL dollar-quoted string ($tag$...$tag$ or $$...$$)
         ((= ch ?$)
          (let ((tag (dbear-query--dollar-quote-tag-at sql i)))
            (if tag
                ;; Matched opening $tag$ — skip until closing $tag$
                (let ((close-pos (string-search tag sql (+ i (length tag)))))
                  (setq i (if close-pos (+ close-pos (length tag)) len)))
              ;; Otherwise check positional $1..$N (reject identifier-embedded foo$1 / 가격$1 and PREPARE $1)
              (if (and (< (1+ i) len)
                       (>= (aref sql (1+ i)) ?0) (<= (aref sql (1+ i)) ?9)
                       (or (= i 0)
                           (not (dbear-query--ident-char-p (aref sql (1- i)))))
                       (not (dbear-query--in-prepare-stmt-p sql stmt-start i)))
                  (let ((start i))
                    (setq i (1+ i))
                    (while (and (< i len) (>= (aref sql i) ?0) (<= (aref sql i) ?9))
                      (setq i (1+ i)))
                    (push (list start i (substring sql start i)) hits))
                (setq i (1+ i))))))
         ;; Positional ? (skip PostgreSQL JSONB operators ?|, ?&, and standalone ? on PG dialects)
         ((= ch ??)
          (let* ((drv (downcase (or (when (and (bound-and-true-p dbear-query--connection-id)
                                               (fboundp 'dbear-connect-get-active))
                                      (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))
                                    "")))
                 (is-pg (string-match-p "\\`\\(?:postgresql\\|postgres\\|cockroachdb\\|timescaledb\\|redshift\\|greenplum\\)" drv))
                 (prefix (substring sql 0 i))
                 (prev-nonws (save-match-data
                               (when (string-match "\\([^ \t\n\r]\\)\\s-*\\'" prefix)
                                 (aref (match-string 1 prefix) 0))))
                 (prev-word (save-match-data
                              (when (string-match "\\([A-Za-z_][A-Za-z0-9_]*\\)\\s-*\\'" prefix)
                                (upcase (match-string 1 prefix)))))
                 (sql-kw-before-p
                  (member prev-word
                          '("SELECT" "DISTINCT" "LIMIT" "OFFSET" "WHERE" "AND" "OR" "NOT"
                            "IN" "LIKE" "ILIKE" "SIMILAR" "TO" "BETWEEN" "IS" "VALUES"
                            "SET" "CASE" "WHEN" "THEN" "ELSE" "HAVING" "ON" "FROM"
                            "INTO" "AS" "BY" "RETURNING" "USING" "FETCH" "FIRST" "NEXT"))))
            (if (and is-pg
                     (or (and (> i 0) (= (aref sql (1- i)) ?@))
                         (and (< (1+ i) len) (memq (aref sql (1+ i)) '(?| ?&)))
                         ;; Standalone PG JSONB ? operator has a non-keyword operand on LHS
                         (and prev-nonws
                              (not sql-kw-before-p)
                              (or (memq prev-nonws '(?\) ?\] ?\" ?'))
                                  (and (>= prev-nonws ?a) (<= prev-nonws ?z))
                                  (and (>= prev-nonws ?A) (<= prev-nonws ?Z))
                                  (and (>= prev-nonws ?0) (<= prev-nonws ?9))
                                  (= prev-nonws ?_)))))
                (setq i (if (and (< (1+ i) len) (memq (aref sql (1+ i)) '(?| ?&)))
                            (+ i 2)
                          (1+ i)))
              (push (list i (1+ i) "?") hits)
              (setq i (1+ i)))))
         ((= ch ?\;)
          (setq stmt-start (1+ i)
                i (1+ i)))
         (t (setq i (1+ i))))))
    (nreverse hits)))

(defun dbear-query--detect-params (sql)
  "Detect parameter placeholders in SQL (skipping strings, comments, and `::cast').
Each positional `?' is returned as a distinct entry."
  (let ((hits (dbear-query--scan-param-occurrences sql))
        (params nil)
        (q-idx 0))
    (dolist (h hits)
      (let ((tok (nth 2 h)))
        (if (equal tok "?")
            (progn
              (setq q-idx (1+ q-idx))
              (push (cons (format "?#%d" q-idx) nil) params))
          (unless (assoc tok params)
            (push (cons tok nil) params)))))
    (nreverse params)))

(defun dbear-query--substitute-params (sql params)
  "Substitute PARAMS into SQL lexically, binding each `?' position independently."
  (let ((hits (dbear-query--scan-param-occurrences sql))
        (q-idx 0)
        (out nil)
        (pos 0))
    (dolist (h hits)
      (let* ((start (nth 0 h))
             (end (nth 1 h))
             (tok (nth 2 h))
             (key (if (equal tok "?")
                      (progn (setq q-idx (1+ q-idx)) (format "?#%d" q-idx))
                    tok))
             (entry (or (assoc key params)
                        (and (equal tok "?") (assoc "?" params)))))
        (push (substring sql pos start) out)
        (push (if entry (dbear-query--quote-value (cdr entry)) tok) out)
        (setq pos end)))
    (push (substring sql pos) out)
    (apply #'concat (nreverse out))))

(defun dbear-query--quote-value (value)
  "Quote VALUE for SQL insertion using active dialect escaping rules."
  (if (or (null value) (equal value "NULL"))
      "NULL"
    (let ((driver (when (and (bound-and-true-p dbear-query--connection-id)
                             (fboundp 'dbear-connect-get-active))
                    (alist-get 'driver (dbear-connect-get-active dbear-query--connection-id)))))
      (require 'dbear-result)
      (format "'%s'" (dbear-result--sql-escape value driver)))))

(defun dbear-query--prompt-params (sql)
  "If SQL contains parameters, prompt user for values and return substituted SQL.
If no parameters found, return SQL unchanged."
  (let ((params (dbear-query--detect-params sql)))
    (if (null params)
        sql
      (dolist (param params)
        (let ((value (read-string (format "Value for %s: " (car param)))))
          (setcdr param value)))
      (dbear-query--substitute-params sql params))))

;;; History Search

(defun dbear-query-history-search ()
  "Search query history with completion."
  (interactive)
  (unless dbear-query--history-cache
    (user-error "No query history loaded"))
  (let* ((entries (mapcar (lambda (sql)
                            (let* ((single-line (replace-regexp-in-string
                                                 "[\n\r\t]+" " " sql))
                                   (truncated (if (> (length single-line) 120)
                                                  (concat (substring single-line 0 117) "...")
                                                single-line)))
                              (cons truncated sql)))
                          dbear-query--history-cache))
         (selection (completing-read "History: " entries nil t)))
    (when-let* ((sql (cdr (assoc selection entries))))
      ;; Stash current content before replacing
      (setq dbear-query--history-stash
            (buffer-substring-no-properties (point-min) (point-max)))
      (setq dbear-query--history-index 0)
      (erase-buffer)
      (insert sql))))

;;; Connection Switching

(defun dbear-query-switch-connection ()
  "Switch this query buffer to a different database connection."
  (interactive)
  (dbear-query--ensure-can-change-connection)
  (let ((connections (dbear-connect-list-active)))
    (if (null connections)
        (user-error "No active connections")
      (let ((new-conn (completing-read "Switch to connection: " connections nil t))
            (buf (current-buffer)))
        (setq dbear-query--connection-id new-conn)
        (dbear-query--apply-conn-tx-state new-conn)
        (setq header-line-format (dbear-query--header-line))
        (force-mode-line-update)
        (setq dbear-query--history-cache nil)
        (dbear-query--load-history)
        ;; Re-sync LSP schema for new connection
        (when (fboundp 'dbear-lsp-refresh-schema)
          (ignore-errors (dbear-lsp-refresh-schema)))
        ;; Refresh schema-based font-lock
        (run-with-timer 1 nil
          (lambda ()
            (when (buffer-live-p buf)
              (with-current-buffer buf
                (dbear-query--update-schema-font-lock)))))
        (message "Switched to connection: %s" new-conn)))))

;;; Transaction Management

(defvar-local dbear-query--autocommit t
  "Non-nil when auto-commit is enabled for this query buffer.")

(defvar-local dbear-query--isolation-level "READ COMMITTED"
  "Active SQL transaction isolation level for this query buffer.")

(defvar-local dbear-query--autocommit-pending nil
  "Non-nil while transitioning to manual transaction mode or re-opening a transaction.")

(defun dbear-query-toggle-autocommit ()
  "Toggle auto-commit mode for the current query buffer.
State transitions only complete after the underlying transaction RPC succeeds."
  (interactive)
  (let* ((conn-id dbear-query--connection-id)
         (st (dbear-query--get-conn-tx-state conn-id)))
    (when (plist-get st :uncertain)
      (user-error "Transaction state on %s is uncertain after a timeout. Run ROLLBACK (C-c t r) or reconnect first" (or conn-id "connection")))
    (when (or dbear-query--autocommit-pending (plist-get st :pending))
      (user-error "Transaction state transition already in progress"))
    (if dbear-query--autocommit
        (if dbear-query--transaction-active
            (progn
              (dbear-query--sync-conn-tx-state conn-id :autocommit nil :pending nil)
              (message "Auto-commit OFF (manual transaction mode)"))
          (dbear-query-begin-transaction
           (lambda ()
             (dbear-query--sync-conn-tx-state conn-id :autocommit nil :active t :pending nil :uncertain nil)
             (message "Auto-commit OFF (manual transaction mode)"))
           (lambda (err)
             (if (dbear-query--timeout-error-p err)
                 (dbear-query--sync-conn-tx-state conn-id :pending nil :uncertain t)
               (dbear-query--sync-conn-tx-state conn-id :autocommit t :active nil :pending nil :uncertain nil)))))
      (if dbear-query--transaction-active
          (dbear-query-commit
           (lambda ()
             (dbear-query--sync-conn-tx-state conn-id :autocommit t :active nil :pending nil :uncertain nil)
             (message "Auto-commit ON"))
           (lambda (err)
             (if (dbear-query--timeout-error-p err)
                 (dbear-query--sync-conn-tx-state conn-id :active nil :pending nil :uncertain t)
               (dbear-query--sync-conn-tx-state conn-id :autocommit nil :active t :pending nil)))
           t)
        (dbear-query--sync-conn-tx-state conn-id :autocommit t :active nil :pending nil :uncertain nil)
        (message "Auto-commit ON")))))

(defun dbear-query-set-isolation-level (level)
  "Set SQL transaction isolation LEVEL for the current session."
  (interactive
   (list (completing-read
          "Transaction isolation level: "
          '("READ UNCOMMITTED" "READ COMMITTED" "REPEATABLE READ" "SERIALIZABLE")
          nil t nil nil dbear-query--isolation-level)))
  (let ((sql (format "SET TRANSACTION ISOLATION LEVEL %s" level)))
    (setq dbear-query--isolation-level level)
    (when (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
      (dbear-session-request "query"
        `((connection_id . ,dbear-query--connection-id) (sql . ,sql))
        :buffer (current-buffer)
        :callback (lambda (_) (message "Isolation level set to %s" level))
        :error-callback (lambda (err) (message "Set isolation failed: %s" err))))
    sql))

(defun dbear-query--send-tx-request (req-conn-id method callback error-callback &optional uncertain-on-sync-error)
  "Send transaction RPC METHOD for REQ-CONN-ID, guarding synchronous send errors.
On synchronous error, clears `:pending' (and sets `:uncertain' when
UNCERTAIN-ON-SYNC-ERROR is non-nil) and invokes ERROR-CALLBACK."
  (condition-case err
      (dbear-core-request method
                          `((connection_id . ,req-conn-id))
                          :callback callback
                          :error-callback error-callback)
    (error
     (let ((prev-uncertain (plist-get (dbear-query--get-conn-tx-state req-conn-id) :uncertain)))
       (dbear-query--sync-conn-tx-state req-conn-id
                                        :pending nil
                                        :uncertain (or uncertain-on-sync-error prev-uncertain)))
     (when error-callback
       (funcall error-callback (error-message-string err))))))

(defun dbear-query-begin-transaction (&optional on-success on-error)
  "Start a transaction on the current connection.
Optional ON-SUCCESS is called after BEGIN succeeds; ON-ERROR is called with ERR on failure."
  (interactive)
  (let* ((req-conn-id dbear-query--connection-id)
         (st (dbear-query--get-conn-tx-state req-conn-id)))
    (when (plist-get st :uncertain)
      (user-error "Transaction state on %s is uncertain after a timeout. Run ROLLBACK (C-c t r) or reconnect first" (or req-conn-id "connection")))
    (when (plist-get st :pending)
      (user-error "Transaction transition already in progress on %s" req-conn-id))
    (when dbear-query--transaction-active
      (user-error "Transaction already active"))
    (when (dbear-query--conn-executing-p req-conn-id)
      (user-error "Cannot start transaction while a query is executing on %s" req-conn-id))
    (dbear-query--sync-conn-tx-state req-conn-id :pending t)
    (dbear-query--send-tx-request
     req-conn-id "begin_transaction"
     (lambda (_)
       (dbear-query--sync-conn-tx-state req-conn-id :active t :pending nil :uncertain nil)
       (if on-success
           (funcall on-success)
         (message "Transaction started")))
     (lambda (err)
       (if (dbear-query--timeout-error-p err)
           (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain t)
         (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain nil))
       (when on-error
         (funcall on-error err))
       (message "BEGIN failed: %s" err)))))

(defun dbear-query-commit (&optional on-success on-error skip-reopen)
  "Commit the current transaction.
Optional ON-SUCCESS/ON-ERROR callbacks run on completion.
When SKIP-REOPEN is non-nil, do not automatically start a new transaction."
  (interactive)
  (let ((req-conn-id dbear-query--connection-id))
    (when (plist-get (dbear-query--get-conn-tx-state req-conn-id) :pending)
      (user-error "Transaction transition already in progress on %s" req-conn-id))
    (unless dbear-query--transaction-active
      (user-error "No active transaction"))
    (when (dbear-query--conn-executing-p req-conn-id)
      (user-error "Cannot COMMIT while a query is executing on %s" req-conn-id))
    (dbear-query--sync-conn-tx-state req-conn-id :pending t)
    (dbear-query--send-tx-request
     req-conn-id "commit_transaction"
     (lambda (_)
       (let* ((ac (plist-get (dbear-query--get-conn-tx-state req-conn-id) :autocommit))
              (any-tab-open
               (cl-some (lambda (b)
                          (and (buffer-live-p b)
                               (with-current-buffer b
                                 (and (derived-mode-p 'dbear-query-mode)
                                      (equal dbear-query--connection-id req-conn-id)))))
                        (buffer-list))))
         (if (and (not ac) (not skip-reopen) any-tab-open)
             (progn
               (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending t)
               (message "Transaction committed")
               (dbear-query--send-tx-request
                req-conn-id "begin_transaction"
                (lambda (_)
                  (dbear-query--sync-conn-tx-state req-conn-id :active t :pending nil)
                  (when on-success (funcall on-success)))
                (lambda (err)
                  (if (dbear-query--timeout-error-p err)
                      (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain t)
                    (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain nil))
                  (when on-error (funcall on-error err))
                  (message "Re-BEGIN after COMMIT failed: %s" err))
                t))
           (dbear-query--sync-conn-tx-state req-conn-id
                                            :autocommit (if any-tab-open ac t)
                                            :active nil :pending nil :uncertain nil)
           (if on-success
               (funcall on-success)
             (message "Transaction committed")))))
     (lambda (err)
       (if (dbear-query--timeout-error-p err)
           (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain t)
         (dbear-query--sync-conn-tx-state req-conn-id :pending nil))
       (when on-error (funcall on-error err))
       (message "COMMIT failed: %s" err))
     t)))

(defun dbear-query-rollback (&optional on-success on-error skip-reopen)
  "Rollback the current transaction (or recover from an uncertain timed-out transaction).
Optional ON-SUCCESS/ON-ERROR callbacks run on completion.
When SKIP-REOPEN is non-nil, do not automatically start a new transaction."
  (interactive)
  (let* ((req-conn-id dbear-query--connection-id)
         (st (dbear-query--get-conn-tx-state req-conn-id)))
    (when (plist-get st :pending)
      (user-error "Transaction transition already in progress on %s" req-conn-id))
    (unless (or dbear-query--transaction-active (plist-get st :uncertain))
      (user-error "No active transaction"))
    (when (dbear-query--conn-executing-p req-conn-id)
      (user-error "Cannot ROLLBACK while a query is executing on %s" req-conn-id))
    (dbear-query--sync-conn-tx-state req-conn-id :pending t)
    (dbear-query--send-tx-request
     req-conn-id "rollback_transaction"
     (lambda (_)
       (let ((ac (plist-get (dbear-query--get-conn-tx-state req-conn-id) :autocommit)))
         (if (and (not ac) (not skip-reopen))
             (progn
               (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending t :uncertain nil)
               (message "Transaction rolled back")
               (dbear-query--send-tx-request
                req-conn-id "begin_transaction"
                (lambda (_)
                  (dbear-query--sync-conn-tx-state req-conn-id :active t :pending nil :uncertain nil)
                  (when on-success (funcall on-success)))
                (lambda (err)
                  (if (dbear-query--timeout-error-p err)
                      (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain t)
                    (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain nil))
                  (when on-error (funcall on-error err))
                  (message "Re-BEGIN after ROLLBACK failed: %s" err))
                t))
           (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain nil)
           (if on-success
               (funcall on-success)
             (message "Transaction rolled back")))))
     (lambda (err)
       (if (dbear-query--timeout-error-p err)
           (dbear-query--sync-conn-tx-state req-conn-id :active nil :pending nil :uncertain t)
         (dbear-query--sync-conn-tx-state req-conn-id :pending nil))
       (when on-error (funcall on-error err))
       (message "ROLLBACK failed: %s" err))
     t)))

;;; New Query Tab

(defun dbear-query-new ()
  "Open a new query editor tab for the current connection."
  (interactive)
  (let ((conn-id dbear-query--connection-id)
        (buf (dbear-query-open dbear-query--connection-id t)))
    (when (and buf (buffer-live-p buf))
      (with-current-buffer buf
        (dbear-query--apply-conn-tx-state conn-id)
        (when (fboundp 'dbear-query--header-line)
          (setq header-line-format (dbear-query--header-line))
          (force-mode-line-update))))
    buf))

;;; Connection Loss Awareness

(defun dbear-query--on-core-stopped ()
  "Reset all shared transaction state and query buffers when dbear-core stops."
  (clrhash dbear-query--conn-tx-state)
  (clrhash dbear-query--conn-busy-ops)
  (clrhash dbear-query--conn-batch-aborted)
  (dolist (buf (buffer-list))
    (when (buffer-live-p buf)
      (with-current-buffer buf
        (when (derived-mode-p 'dbear-query-mode)
          (setq dbear-query--autocommit t
                dbear-query--transaction-active nil
                dbear-query--autocommit-pending nil)
          (when (fboundp 'dbear-query--header-line)
            (setq header-line-format (dbear-query--header-line))
            (force-mode-line-update)))))))

(add-hook 'dbear-connect--connection-removed-hook #'dbear-query--on-connection-lost)
(add-hook 'dbear-core-stopped-hook #'dbear-query--on-core-stopped)

(defun dbear-query--on-connection-lost (conn-id)
  "Handle connection loss or manual disconnect for CONN-ID."
  (remhash conn-id dbear-query--conn-tx-state)
  (remhash conn-id dbear-query--conn-busy-ops)
  (remhash conn-id dbear-query--conn-batch-aborted)
  (dolist (buf (buffer-list))
    (with-current-buffer buf
      (when (and (eq major-mode 'dbear-query-mode)
                 (equal dbear-query--connection-id conn-id))
        (setq dbear-query--autocommit t
              dbear-query--transaction-active nil
              dbear-query--autocommit-pending nil)
        (setq header-line-format
              (format " %s Connection lost: %s"
                      (propertize "✕" 'face 'dbear-disconnected)
                      conn-id))
        (force-mode-line-update)
        (message "DBear: Connection %s lost" conn-id)))))

(add-hook 'dbear-connect--connection-lost-hook #'dbear-query--on-connection-lost)

;;; DDL Post-Execution Hooks

(defun dbear-query--refresh-browsers-on-ddl ()
  "Refresh all browser buffers after DDL execution."
  (dolist (buf (buffer-list))
    (with-current-buffer buf
      (when (eq major-mode 'dbear-browser-mode)
        (ignore-errors (dbear-browser-refresh))))))

(add-hook 'dbear-query--ddl-executed-hook #'dbear-query--refresh-browsers-on-ddl)

;;; Recovery

;;;###autoload
(defun dbear-query-recover ()
  "Recover auto-saved query files."
  (interactive)
  (let ((dir dbear-query-auto-save-directory))
    (if (and (file-directory-p dir)
             (directory-files dir nil "\\.sql$"))
        (let* ((files (directory-files dir t "\\.sql$"))
               (selection (completing-read "Recover query: "
                                           (mapcar #'file-name-nondirectory files)
                                           nil t)))
          (when selection
            (let ((path (expand-file-name selection dir))
                  (buf (generate-new-buffer "*DBear Recovered Query*")))
              (with-current-buffer buf
                (insert-file-contents path)
                (dbear-query-mode))
              (pop-to-buffer buf)
              (message "Recovered query from %s" selection))))
      (message "No recovery files found in %s" dir))))

;;; SQL Templates

(transient-define-prefix dbear-query-templates ()
  "Insert SQL templates."
  ["DML"
   ("s" "SELECT" dbear-query--tpl-select)
   ("i" "INSERT" dbear-query--tpl-insert)
   ("u" "UPDATE" dbear-query--tpl-update)
   ("d" "DELETE" dbear-query--tpl-delete)]
  ["DDL"
   ("c" "CREATE TABLE" dbear-query--tpl-create-table)
   ("a" "ALTER TABLE" dbear-query--tpl-alter-table)
   ("x" "CREATE INDEX" dbear-query--tpl-create-index)]
  ["Joins & CTEs"
   ("j" "JOIN" dbear-query--tpl-join)
   ("w" "WITH (CTE)" dbear-query--tpl-cte)])

(defun dbear-query--tpl-insert-and-position (text target)
  "Insert TEXT and position cursor at TARGET."
  (let ((start (point)))
    (insert text)
    (goto-char start)
    (when (search-forward target nil t)
      (replace-match "" t t))))

(transient-define-suffix dbear-query--tpl-select ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "SELECT _\nFROM table_name\nWHERE condition\nORDER BY 1\nLIMIT 100;" "_"))

(transient-define-suffix dbear-query--tpl-insert ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "INSERT INTO table_name (col1, col2)\nVALUES ('val1', 'val2');" "table_name"))

(transient-define-suffix dbear-query--tpl-update ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "UPDATE table_name\nSET col1 = 'value'\nWHERE condition;" "table_name"))

(transient-define-suffix dbear-query--tpl-delete ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "DELETE FROM table_name\nWHERE condition;" "table_name"))

(transient-define-suffix dbear-query--tpl-create-table ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "CREATE TABLE table_name (\n  id SERIAL PRIMARY KEY,\n  name VARCHAR(255) NOT NULL,\n  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP\n);" "table_name"))

(transient-define-suffix dbear-query--tpl-alter-table ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "ALTER TABLE table_name\n  ADD COLUMN col_name VARCHAR(255);" "table_name"))

(transient-define-suffix dbear-query--tpl-create-index ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "CREATE INDEX idx_name\n  ON table_name (column1);" "idx_name"))

(transient-define-suffix dbear-query--tpl-join ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "SELECT a.*, b.*\nFROM table_a a\n  INNER JOIN table_b b ON a.id = b.a_id\nWHERE a.condition = 'value';" "table_a"))

(transient-define-suffix dbear-query--tpl-cte ()
  :transient nil (interactive)
  (dbear-query--tpl-insert-and-position
   "WITH cte_name AS (\n  SELECT col1\n  FROM table_name\n  WHERE condition\n)\nSELECT * FROM cte_name;" "cte_name"))

;;; Query Benchmark (min / median / p95 / max latency)

(defun dbear-query--compute-benchmark-stats (samples-ms)
  "Compute `:runs', `:min', `:median', `:p95', `:max', `:avg' from SAMPLES-MS."
  (when (null samples-ms)
    (user-error "No benchmark samples collected"))
  (let* ((sorted (sort (mapcar #'float samples-ms) #'<))
         (n (length sorted))
         (mid (/ n 2))
         (median (if (cl-oddp n)
                     (nth mid sorted)
                   (/ (+ (nth (1- mid) sorted) (nth mid sorted)) 2.0)))
         (p95-idx (min (1- n) (max 0 (1- (ceiling (* 0.95 n))))))
         (sum (apply #'+ sorted)))
    (list :runs n
          :min (car sorted)
          :median median
          :p95 (nth p95-idx sorted)
          :max (car (last sorted))
          :avg (/ sum (float n)))))

;;;###autoload
(defun dbear-query-benchmark (&optional iterations)
  "Benchmark the current SQL query over ITERATIONS runs (default 5)."
  (interactive "p")
  (let ((runs (if (and iterations (> iterations 1)) iterations 5))
        (sql (string-trim (dbear-query--get-sql)))
        (conn-id dbear-query--connection-id))
    (when (string-empty-p sql)
      (user-error "No SQL to benchmark"))
    (unless conn-id
      (user-error "No active DBear connection in this buffer"))
    (dbear-query--ensure-tx-ready conn-id)
    (when (dbear-query--conn-op-busy-p conn-id)
      (user-error "Another operation is already running on connection %s" conn-id))
    (require 'dbear-safety)
    (require 'dbear-result)
    (let ((stmts (dbear-query--split-statements sql)))
      (unless stmts
        (user-error "No SQL statements to benchmark"))
      (dolist (stmt stmts)
        (let ((kind (dbear-safety-classify-sql stmt)))
          (unless (eq kind 'read)
            (user-error "Refusing to benchmark non-read-only SQL (%s): repeated execution would mutate data"
                        kind)))
        (let ((bad-fn (dlet ((dbear-result--connection-id conn-id))
                        (dbear-result--watch-unsafe-call stmt))))
          (when bad-fn
            (user-error "Refusing to benchmark SQL invoking non-allowlisted function `%s' (could mutate state)"
                        bad-fn)))
        (dbear-safety-check-execution conn-id stmt)))
    (dbear-query--begin-conn-op conn-id)
    (let ((samples nil)
          (run-next nil))
      (setq run-next
            (lambda (remaining)
              (cond
               ((dbear-query--conn-op-aborted-p conn-id)
                (dbear-query--end-conn-op conn-id)
                (message "Benchmark aborted (%d/%d runs completed)" (length samples) runs))
               ((<= remaining 0)
                (dbear-query--end-conn-op conn-id)
                (let ((st (dbear-query--compute-benchmark-stats (nreverse samples))))
                  (message "Benchmark (%d runs): min=%.1fms median=%.1fms p95=%.1fms max=%.1fms avg=%.1fms"
                           (plist-get st :runs) (plist-get st :min)
                           (plist-get st :median) (plist-get st :p95)
                           (plist-get st :max) (plist-get st :avg))))
               (t
                (let ((t0 (float-time)))
                  (condition-case err
                      (dbear-core-query
                       conn-id sql
                       :callback (lambda (resp)
                                   (let* ((data (alist-get 'data resp))
                                          (qr (or (alist-get 'query_result data) data))
                                          (cid (alist-get 'cursor_id qr))
                                          (hm (eq (alist-get 'has_more qr) t)))
                                     (when (and hm cid (dbear-core-running-p))
                                       (ignore-errors
                                         (dbear-core-request "close_cursor"
                                                             `((connection_id . ,conn-id)
                                                               (cursor_id . ,cid))
                                                             :callback #'ignore
                                                             :error-callback #'ignore
                                                             :timeout 5))))
                                   (push (* 1000.0 (- (float-time) t0)) samples)
                                   (funcall run-next (1- remaining)))
                       :error-callback (lambda (err)
                                         (dbear-query--end-conn-op conn-id)
                                         (message "Benchmark aborted: %s" err)))
                    (error
                     (dbear-query--end-conn-op conn-id)
                     (signal (car err) (cdr err)))))))))
      (message "Benchmarking query (%d runs)..." runs)
      (funcall run-next runs))))

(provide 'dbear-query)
;;; dbear-query.el ends here
