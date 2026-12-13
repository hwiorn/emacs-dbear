;;; dbear-tabledef.el --- DBear Table Definition Viewer -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, tools

;;; Commentary:
;;
;; This file implements the table definition viewer for DBear.
;; It displays detailed information about table structure including
;; columns, indexes, constraints, and foreign keys.

;;; Code:

(require 'cl-lib)
(require 'vtable)
(require 'dbear-core)
(require 'dbear-async)
(require 'dbear-faces)
(require 'dbear-connect)

(declare-function dbear-query-open "dbear-query")
(declare-function dbear-query-execute-sql "dbear-query")

;;; Customization

(defgroup dbear-tabledef nil
  "DBear table definition viewer settings."
  :group 'dbear
  :prefix "dbear-tabledef-")

;;; Variables

(defvar-local dbear-tabledef--connection-id nil
  "Connection ID for this buffer.")

(defvar-local dbear-tabledef--schema-name nil
  "Schema name for the current table.")

(defvar-local dbear-tabledef--table-name nil
  "Table name being displayed.")

(defvar-local dbear-tabledef--columns nil
  "Column information for the table.")

(defvar-local dbear-tabledef--indexes nil
  "Index information for the table.")

(defvar-local dbear-tabledef--constraints nil
  "Constraint information for the table.")

(defvar-local dbear-tabledef--source-buffer nil
  "Buffer that originated this table definition view.")

;;; Mode Definition

(defvar dbear-tabledef-mode-map
  (let ((map (make-sparse-keymap)))
    (define-key map "n" #'forward-line)
    (define-key map "p" #'previous-line)
    (define-key map "j" #'forward-line)
    (define-key map "k" #'previous-line)
    (define-key map "V" #'dbear-tabledef-view-data)
    (define-key map "c" #'dbear-tabledef-open-query)
    (define-key map "g" #'dbear-tabledef-refresh)
    (define-key map "d" #'dbear-tabledef-show-ddl)
    (define-key map "q" #'quit-window)
    (define-key map "b" #'dbear-tabledef-goto-source)
    (define-key map "H" #'dbear-tabledef-go-home)
    (define-key map "?" #'dbear-tabledef-help)
    map)
  "Keymap for DBear table definition mode.")

(define-derived-mode dbear-tabledef-mode special-mode "DBear-TableDef"
  "Major mode for viewing table definitions.

\\{dbear-tabledef-mode-map}"
  :group 'dbear-tabledef
  (setq-local truncate-lines t)
  (setq-local buffer-read-only t)
  (setq-local mode-line-format
              '(:eval (dbear-tabledef--mode-line))))

(defun dbear-tabledef--mode-line ()
  "Generate mode-line for table definition buffer."
  (let* ((conn-id (or dbear-tabledef--connection-id "?"))
         (info (and (not (equal conn-id "?"))
                    (fboundp 'dbear-connect-get-active)
                    (dbear-connect-get-active conn-id)))
         (driver (or (alist-get 'driver info) "?"))
         (schema dbear-tabledef--schema-name)
         (table (or dbear-tabledef--table-name "?"))
         (col-count (length dbear-tabledef--columns))
         (idx-count (length dbear-tabledef--indexes))
         (con-count (length dbear-tabledef--constraints))
         (loading (if (and (boundp 'dbear-tabledef--pending-fetches)
                           (> dbear-tabledef--pending-fetches 0))
                      " [loading...]" "")))
    (format " DBear-TableDef  %s%s  [%s]  %d cols, %d idx, %d con%s"
            (if schema (format "%s." schema) "")
            table (upcase driver) col-count idx-count con-count loading)))

;;; Buffer Management

(defun dbear-tabledef--buffer-name (_conn-id schema table)
  "Generate buffer name for table definition.
_CONN-ID is kept for API consistency but unused in the buffer name."
  (format "*DBear Table: %s.%s*"
          (or schema "")
          table))

(defun dbear-tabledef-open (conn-id schema-name table-name &optional source-buffer)
  "Open table definition viewer for TABLE-NAME in SCHEMA-NAME.
Optional SOURCE-BUFFER is the buffer that originated this request."
  (let* ((buf-name (dbear-tabledef--buffer-name conn-id schema-name table-name))
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (dbear-tabledef-mode)
        (setq dbear-tabledef--connection-id conn-id)
        (setq dbear-tabledef--schema-name schema-name)
        (setq dbear-tabledef--table-name table-name)
        (setq dbear-tabledef--source-buffer source-buffer)
        ;; Initial render with loading state
        (dbear-tabledef--render-loading)
        ;; Fetch data
        (dbear-tabledef--fetch-data)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'main)
    buf))

;;; Data Fetching

(defvar-local dbear-tabledef--pending-fetches 0
  "Number of pending metadata fetches.")

(defun dbear-tabledef--fetch-data ()
  "Fetch table definition data using async barrier for coordination."
  (let* ((conn-id dbear-tabledef--connection-id)
         (schema dbear-tabledef--schema-name)
         (table dbear-tabledef--table-name)
         (barrier (dbear-async-barrier-create
                   :count 4
                   :buffer (current-buffer)
                   :timeout 30
                   :callback #'dbear-tabledef--on-fetch-complete)))
    (setq dbear-tabledef--pending-fetches 4)
    ;; Fetch columns
    (dbear-core-metadata
     conn-id "columns" :schema schema :table table
     :callback (dbear-async-barrier-cb barrier 'columns)
     :error-callback (dbear-async-barrier-err barrier 'columns))
    ;; Fetch indexes
    (dbear-core-metadata
     conn-id "indexes" :schema schema :table table
     :callback (dbear-async-barrier-cb barrier 'indexes)
     :error-callback (dbear-async-barrier-err barrier 'indexes))
    ;; Fetch primary keys
    (dbear-core-metadata
     conn-id "primary_keys" :schema schema :table table
     :callback (dbear-async-barrier-cb barrier 'primary-keys)
     :error-callback (dbear-async-barrier-err barrier 'primary-keys))
    ;; Fetch foreign keys
    (dbear-core-metadata
     conn-id "foreign_keys" :schema schema :table table
     :callback (dbear-async-barrier-cb barrier 'foreign-keys)
     :error-callback (dbear-async-barrier-err barrier 'foreign-keys))))

(defun dbear-tabledef--on-fetch-complete (results errors)
  "Process fetched RESULTS and report ERRORS from barrier."
  (dbear-async-barrier-report-errors errors "table-definition")
  ;; Process columns
  (when-let ((resp (alist-get 'columns results)))
    (let ((data (alist-get 'data resp)))
      (setq dbear-tabledef--columns (or (alist-get 'columns data) data))))
  ;; Process indexes
  (when-let ((resp (alist-get 'indexes results)))
    (setq dbear-tabledef--indexes (alist-get 'indexes (alist-get 'data resp))))
  ;; Process primary keys
  (when-let ((resp (alist-get 'primary-keys results)))
    (let* ((data (alist-get 'data resp))
           (pk-list (alist-get 'primary_keys data)))
      (when pk-list
        (let ((pk-name (alist-get 'pk_name (car pk-list)))
              (pk-columns (mapcar (lambda (pk) (alist-get 'column pk))
                                  pk-list)))
          (push `((name . ,(or pk-name "PRIMARY"))
                  (type . "PRIMARY KEY")
                  (columns . ,(string-join pk-columns ", ")))
                dbear-tabledef--constraints)))))
  ;; Process foreign keys
  (when-let ((resp (alist-get 'foreign-keys results)))
    (let* ((data (alist-get 'data resp))
           (fk-list (alist-get 'foreign_keys data))
           (fk-groups (make-hash-table :test 'equal)))
      (dolist (fk fk-list)
        (let ((fk-name (alist-get 'fk_name fk)))
          (push fk (gethash fk-name fk-groups))))
      (maphash
       (lambda (fk-name fks)
         (let ((ref-table (alist-get 'pk_table (car fks)))
               (columns (mapcar (lambda (fk) (alist-get 'fk_column fk))
                                fks)))
           (push `((name . ,fk-name)
                   (type . "FOREIGN KEY")
                   (columns . ,(string-join columns ", "))
                   (ref-table . ,ref-table))
                 dbear-tabledef--constraints)))
       fk-groups)))
  ;; Render
  (setq dbear-tabledef--pending-fetches 0)
  (dbear-tabledef--maybe-render))

(defun dbear-tabledef--maybe-render ()
  "Render if we have all the data we need."
  (when dbear-tabledef--columns
    (dbear-tabledef--render)))

;;; Rendering

(defun dbear-tabledef--render-loading ()
  "Render loading state."
  (let ((inhibit-read-only t))
    (erase-buffer)
    (insert (propertize (format "Table: %s\n"
                                (if dbear-tabledef--schema-name
                                    (format "%s.%s"
                                            dbear-tabledef--schema-name
                                            dbear-tabledef--table-name)
                                  dbear-tabledef--table-name))
                        'face 'dbear-title))
    (insert "\n")
    (insert (propertize "[Loading...]\n" 'face 'dbear-info))))

(defun dbear-tabledef--render ()
  "Render the table definition."
  (let ((inhibit-read-only t)
        (info (dbear-connect-get-active dbear-tabledef--connection-id)))
    (erase-buffer)
    ;; Header
    (insert (propertize (format "Table: %s\n"
                                (if dbear-tabledef--schema-name
                                    (format "%s.%s"
                                            dbear-tabledef--schema-name
                                            dbear-tabledef--table-name)
                                  dbear-tabledef--table-name))
                        'face 'dbear-title))
    (insert (format "Database: %s@%s\n"
                    (or (alist-get 'database info) "?")
                    (or (alist-get 'host info) "localhost")))
    (insert "\n")
    ;; Columns section
    (dbear-tabledef--render-columns)
    ;; Indexes section
    (when dbear-tabledef--indexes
      (insert "\n")
      (dbear-tabledef--render-indexes))
    ;; Constraints section
    (when dbear-tabledef--constraints
      (insert "\n")
      (dbear-tabledef--render-constraints))
    ;; Footer
    (insert "\n")
    (insert (propertize "[V]View Data [c]Query [d]DDL [g]Refresh [b]Back [H]Home [?]Help [q]Quit\n"
                        'face 'dbear-info))
    (goto-char (point-min))))

(defun dbear-tabledef--render-columns ()
  "Render the columns section."
  (insert (propertize (format "Columns (%d)\n"
                              (length dbear-tabledef--columns))
                      'face 'dbear-header))
  (insert "\n")
  (if (null dbear-tabledef--columns)
      (insert (propertize "  No column information available.\n" 'face 'dbear-info))
    ;; Compute dynamic column widths from data
    (let* ((col-data
            (mapcar
             (lambda (col)
               (list
                (or (alist-get 'name col) (alist-get 'column_name col) "?")
                (format "%s" (or (alist-get 'type col) (alist-get 'type_name col) "?"))
                (format "%s" (or (alist-get 'size col) (alist-get 'column_size col) ""))
                (if (alist-get 'nullable col) "YES" "NO")
                (format "%s" (or (alist-get 'default col) (alist-get 'default_value col) ""))
                (if (alist-get 'primary_key col) "✓" "")))
             dbear-tabledef--columns))
           (headers '("Name" "Type" "Size" "Nullable" "Default" "PK"))
           ;; Compute max width for each column (min 4, max 60)
           (widths (cl-loop for i from 0 below 6
                            collect (min 60 (max 4
                                                 (length (nth i headers))
                                                 (cl-loop for row in col-data
                                                          maximize (length (nth i row)))))))
           (fmt (mapconcat (lambda (w) (format "%%-%ds" w)) widths " "))
           (total-width (+ (apply #'+ widths) (* 5 1)))) ; 5 separators
      ;; Header
      (insert "  ")
      (insert (propertize (apply #'format fmt headers) 'face 'dbear-result-header))
      (insert "\n  ")
      (insert (make-string (min total-width 120) ?-))
      (insert "\n")
      ;; Rows
      (cl-loop for row in col-data
               do (let ((name (nth 0 row))
                        (type (nth 1 row))
                        (size (nth 2 row))
                        (nullable (nth 3 row))
                        (default (nth 4 row))
                        (pk (nth 5 row)))
                    (insert "  ")
                    (insert (format (format "%%-%ds " (nth 0 widths))
                                    (propertize (truncate-string-to-width name (nth 0 widths))
                                                'face 'dbear-column-name)))
                    (insert (format (format "%%-%ds " (nth 1 widths))
                                    (propertize (truncate-string-to-width type (nth 1 widths))
                                                'face 'dbear-column-type)))
                    (insert (format (format "%%-%ds " (nth 2 widths))
                                    (truncate-string-to-width size (nth 2 widths))))
                    (insert (format (format "%%-%ds " (nth 3 widths))
                                    (propertize nullable
                                                'face (if (string= nullable "NO")
                                                          'dbear-not-null
                                                        'dbear-nullable))))
                    (insert (format (format "%%-%ds " (nth 4 widths))
                                    (truncate-string-to-width default (nth 4 widths))))
                    (insert (format (format "%%-%ds" (nth 5 widths))
                                    (propertize pk 'face 'dbear-primary-key)))
                    (insert "\n"))))))

(defun dbear-tabledef--render-indexes ()
  "Render the indexes section."
  (insert (propertize (format "Indexes (%d)\n"
                              (length dbear-tabledef--indexes))
                      'face 'dbear-header))
  (insert "\n")
  (dolist (idx dbear-tabledef--indexes)
    (let ((name (or (alist-get 'name idx) "?"))
          (columns (alist-get 'columns idx))
          (unique (alist-get 'unique idx))
          (idx-type (alist-get 'type idx)))
      (insert (format "  %s %s (%s%s)\n"
                      dbear-icon-index
                      (propertize name 'face 'dbear-column-name)
                      (if unique "UNIQUE " "")
                      (or idx-type "INDEX")))
      (insert (format "    Columns: %s\n"
                      (cond
                       ((vectorp columns) (string-join (append columns nil) ", "))
                       ((listp columns) (string-join columns ", "))
                       (t (format "%s" (or columns "?")))))))))

(defun dbear-tabledef--render-constraints ()
  "Render the constraints section."
  (insert (propertize (format "Constraints (%d)\n"
                              (length dbear-tabledef--constraints))
                      'face 'dbear-header))
  (insert "\n")
  (dolist (con dbear-tabledef--constraints)
    (let ((name (or (alist-get 'name con) "?"))
          (type (or (alist-get 'type con) "?"))
          (columns (or (alist-get 'columns con) "?"))
          (ref-table (alist-get 'ref-table con)))
      (insert (format "  %s %s (%s)\n"
                      (cond
                       ((string= type "PRIMARY KEY") dbear-icon-primary-key)
                       ((string= type "FOREIGN KEY") dbear-icon-foreign-key)
                       (t "•"))
                      (propertize name 'face 'dbear-column-name)
                      type))
      (insert (format "    Columns: %s\n" columns))
      (when ref-table
        (insert (format "    References: %s\n"
                        (propertize ref-table 'face 'dbear-foreign-key)))))))

;;; Commands

(defun dbear-tabledef-view-data ()
  "View data for this table."
  (interactive)
  (require 'dbear-query)
  (require 'dbear-core)
  (let ((sql (if dbear-tabledef--schema-name
                 (format "SELECT * FROM %s.%s LIMIT 100"
                         (dbear-core-quote-identifier dbear-tabledef--schema-name)
                         (dbear-core-quote-identifier dbear-tabledef--table-name))
               (format "SELECT * FROM %s LIMIT 100"
                       (dbear-core-quote-identifier dbear-tabledef--table-name)))))
    (dbear-query-execute-sql dbear-tabledef--connection-id sql)))

(defun dbear-tabledef-open-query ()
  "Open a query editor for this connection."
  (interactive)
  (require 'dbear-query)
  (dbear-query-open dbear-tabledef--connection-id))

(defun dbear-tabledef-refresh ()
  "Refresh the table definition."
  (interactive)
  (setq dbear-tabledef--columns nil)
  (setq dbear-tabledef--indexes nil)
  (setq dbear-tabledef--constraints nil)
  (dbear-tabledef--render-loading)
  (dbear-tabledef--fetch-data))

(defun dbear-tabledef-show-ddl ()
  "Show the DDL (CREATE TABLE statement) for this table."
  (interactive)
  (let ((buf (get-buffer-create "*DBear DDL*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "CREATE TABLE Statement\n\n" 'face 'dbear-title))
        (insert (dbear-tabledef--generate-ddl))
        (sql-mode)
        (goto-char (point-min)))
      (view-mode 1))
    (pop-to-buffer buf)))

(defun dbear-tabledef--generate-ddl ()
  "Generate a CREATE TABLE statement from the current table definition."
  (require 'dbear-core)
  (let ((table-name (if dbear-tabledef--schema-name
                        (format "%s.%s"
                                (dbear-core-quote-identifier dbear-tabledef--schema-name)
                                (dbear-core-quote-identifier dbear-tabledef--table-name))
                      (dbear-core-quote-identifier dbear-tabledef--table-name))))
    (with-temp-buffer
      (insert (format "CREATE TABLE %s (\n" table-name))
      (let ((first t))
        (dolist (col dbear-tabledef--columns)
          (unless first (insert ",\n"))
          (setq first nil)
          (let ((name (or (alist-get 'name col)
                          (alist-get 'column_name col)))
                (type (or (alist-get 'type col)
                          (alist-get 'type_name col)))
                (size (alist-get 'size col))
                (nullable (alist-get 'nullable col))
                (default (alist-get 'default col))
                (pk (alist-get 'primary_key col)))
            (insert (format "    %s %s"
                            (dbear-core-quote-identifier name)
                            (if (and size (> size 0))
                                (format "%s(%d)" type size)
                              type)))
            (unless nullable
              (insert " NOT NULL"))
            (when default
              (insert (format " DEFAULT %s" default)))
            (when pk
              (insert " PRIMARY KEY")))))
      (insert "\n);\n")
      (buffer-string))))

(defun dbear-tabledef-goto-source ()
  "Go back to the source browser buffer."
  (interactive)
  (if (and dbear-tabledef--source-buffer
           (buffer-live-p dbear-tabledef--source-buffer))
      (progn
        (require 'dbear-layout)
        (dbear-layout-pop-to-buffer dbear-tabledef--source-buffer 'sidebar dbear-tabledef--connection-id))
    (message "Source buffer no longer available")))

(defun dbear-tabledef-go-home ()
  "Navigate to DBear home screen."
  (interactive)
  (require 'dbear-home)
  (dbear-home))

(defun dbear-tabledef-help ()
  "Show help for tabledef mode."
  (interactive)
  (let ((help-text "DBear Table Definition Viewer

NAVIGATION
  n, j      Next line
  p, k      Previous line

ACTIONS
  V         View table data (SELECT * LIMIT 100)
  c         Open query editor
  d         Show DDL (CREATE TABLE statement)
  g         Refresh
  b         Go back to browser
  H         Go to home screen
  q         Quit

OTHER
  ?         Show this help
"))
    (with-help-window "*DBear Tabledef Help*"
      (princ help-text))))

(provide 'dbear-tabledef)
;;; dbear-tabledef.el ends here
