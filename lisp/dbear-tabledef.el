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
    (define-key map "A" #'dbear-tabledef-add-column)
    (define-key map "D" #'dbear-tabledef-drop-column)
    (define-key map "R" #'dbear-tabledef-rename-column)
    (define-key map "I" #'dbear-tabledef-create-index)
    (define-key map "X" #'dbear-tabledef-drop-index)
    (define-key map "C" #'dbear-tabledef-set-comment)
    (define-key map "M" #'dbear-tabledef-codegen)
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

(defun dbear-tabledef--buffer-name (conn-id schema table)
  "Generate buffer name for table definition scoped to CONN-ID."
  (let ((name (if (and schema (not (string-empty-p schema)))
                  (format "%s.%s" schema table)
                table)))
    (if (and conn-id (not (string-empty-p (format "%s" conn-id))))
        (format "*DBear Table: %s [%s]*" name conn-id)
      (format "*DBear Table: %s*" name))))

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
    (dbear-layout-pop-to-buffer buf 'main conn-id)
    buf))

(defun dbear-tabledef--to-list (seq)
  "Normalize MsgPack sequence SEQ (vector or list) to a proper list."
  (cond
   ((vectorp seq) (append seq nil))
   ((listp seq) seq)
   (t nil)))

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
  (setq dbear-tabledef--columns nil
        dbear-tabledef--indexes nil
        dbear-tabledef--constraints nil)
  ;; Process columns
  (when-let* ((resp (alist-get 'columns results)))
    (let* ((data (alist-get 'data resp))
           (raw-cols (or (alist-get 'columns data)
                         (and (or (vectorp data) (and (listp data) (not (consp (car-safe data)))))
                              data))))
      (setq dbear-tabledef--columns (dbear-tabledef--to-list raw-cols))))
  ;; Process indexes
  (when-let* ((resp (alist-get 'indexes results)))
    (setq dbear-tabledef--indexes
          (dbear-tabledef--to-list (alist-get 'indexes (alist-get 'data resp)))))
  ;; Process primary keys
  (when-let* ((resp (alist-get 'primary-keys results)))
    (let* ((data (alist-get 'data resp))
           (pk-list (dbear-tabledef--to-list (alist-get 'primary_keys data))))
      (when pk-list
        (let ((pk-name (alist-get 'pk_name (car pk-list)))
              (pk-columns (delq nil (mapcar (lambda (pk) (alist-get 'column pk))
                                            pk-list))))
          (when pk-columns
            (push `((name . ,(or pk-name "PRIMARY"))
                    (type . "PRIMARY KEY")
                    (columns . ,(string-join pk-columns ", "))
                    (columns-list . ,pk-columns))
                  dbear-tabledef--constraints))))))
  ;; Process foreign keys
  (when-let* ((resp (alist-get 'foreign-keys results)))
    (let* ((data (alist-get 'data resp))
           (fk-list (dbear-tabledef--to-list (alist-get 'foreign_keys data)))
           (fk-groups (make-hash-table :test 'equal)))
      (dolist (fk fk-list)
        (let ((fk-name (or (alist-get 'fk_name fk) "FOREIGN_KEY")))
          (push fk (gethash fk-name fk-groups))))
      (maphash
       (lambda (fk-name fks)
         (let* ((ordered-fks (nreverse fks))
                (ref-table (alist-get 'pk_table (car ordered-fks)))
                (columns (delq nil (mapcar (lambda (fk) (alist-get 'fk_column fk))
                                           ordered-fks))))
           (push `((name . ,fk-name)
                   (type . "FOREIGN KEY")
                   (columns . ,(string-join columns ", "))
                   (ref-table . ,ref-table))
                 dbear-tabledef--constraints)))
       fk-groups)))
  ;; Render unconditionally once barrier finishes (even if table has 0 columns)
  (setq dbear-tabledef--pending-fetches 0)
  (dbear-tabledef--maybe-render))

(defun dbear-tabledef--maybe-render ()
  "Render table definition once pending fetches have completed."
  (when (<= dbear-tabledef--pending-fetches 0)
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
                (if (dbear-tabledef--bool-p (alist-get 'nullable col)) "YES" "NO")
                (format "%s" (or (alist-get 'default col) (alist-get 'default_value col) ""))
                (if (dbear-tabledef--bool-p (alist-get 'primary_key col)) "✓" "")))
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
          (unique (dbear-tabledef--bool-p (alist-get 'unique idx)))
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

(defun dbear-tabledef--bool-p (val)
  "Return non-nil when VAL is truthy and not MessagePack `:false'."
  (and val (not (eq val :false))))

(defun dbear-tabledef--connection-driver ()
  "Return the driver string for the current tabledef connection, or nil."
  (when (and dbear-tabledef--connection-id (fboundp 'dbear-connect-get-active))
    (alist-get 'driver (dbear-connect-get-active dbear-tabledef--connection-id))))

(defun dbear-tabledef-view-data ()
  "View data for this table."
  (interactive)
  (require 'dbear-query)
  (require 'dbear-core)
  (let* ((driver (dbear-tabledef--connection-driver))
         (d (downcase (or driver "")))
         (target (if dbear-tabledef--schema-name
                     (format "%s.%s"
                             (dbear-core-quote-identifier dbear-tabledef--schema-name driver)
                             (dbear-core-quote-identifier dbear-tabledef--table-name driver))
                   (dbear-core-quote-identifier dbear-tabledef--table-name driver)))
         (sql (cond
               ((string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" d)
                (format "SELECT TOP 100 * FROM %s" target))
               ((string-match-p "\\`oracle" d)
                (format "SELECT * FROM %s FETCH FIRST 100 ROWS ONLY" target))
               (t
                (format "SELECT * FROM %s LIMIT 100" target)))))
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
  (let ((ddl (dbear-tabledef--generate-ddl))
        (buf (get-buffer-create "*DBear DDL*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "CREATE TABLE Statement\n\n" 'face 'dbear-title))
        (insert ddl)
        (sql-mode)
        (goto-char (point-min)))
      (view-mode 1))
    (pop-to-buffer buf)))

(defun dbear-tabledef--generate-ddl ()
  "Generate a CREATE TABLE statement from the current table definition."
  (require 'dbear-core)
  (let* ((driver (dbear-tabledef--connection-driver))
         (table-name (if dbear-tabledef--schema-name
                         (format "%s.%s"
                                 (dbear-core-quote-identifier dbear-tabledef--schema-name driver)
                                 (dbear-core-quote-identifier dbear-tabledef--table-name driver))
                       (dbear-core-quote-identifier dbear-tabledef--table-name driver)))
         (cols dbear-tabledef--columns)
         (constraints dbear-tabledef--constraints)
         (has-inline-pk nil))
    (with-temp-buffer
      (insert (format "CREATE TABLE %s (\n" table-name))
      (let ((first t))
        (dolist (col cols)
          (unless first (insert ",\n"))
          (setq first nil)
          (let ((name (or (alist-get 'name col)
                          (alist-get 'column_name col)))
                (type (or (alist-get 'type col)
                          (alist-get 'type_name col)))
                (size (alist-get 'size col))
                (nullable (dbear-tabledef--bool-p (alist-get 'nullable col)))
                (default (alist-get 'default col))
                (pk (dbear-tabledef--bool-p (alist-get 'primary_key col))))
            (insert (format "    %s %s"
                            (dbear-core-quote-identifier name driver)
                            (if (and size (> size 0))
                                (format "%s(%d)" type size)
                              type)))
            (unless nullable
              (insert " NOT NULL"))
            (when default
              (insert (format " DEFAULT %s" default)))
            (when pk
              (setq has-inline-pk t)
              (insert " PRIMARY KEY"))))
        (unless has-inline-pk
          (when-let* ((pk-con (cl-find-if (lambda (c) (equal (alist-get 'type c) "PRIMARY KEY"))
                                          constraints)))
            (let ((pk-cols (or (alist-get 'columns-list pk-con)
                               (when-let* ((s (alist-get 'columns pk-con)))
                                 (split-string s "," t "[ \t]+")))))
              (when pk-cols
                (insert (format ",\n    PRIMARY KEY (%s)"
                                (mapconcat (lambda (c) (dbear-core-quote-identifier c driver))
                                           pk-cols ", "))))))))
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

;;; Table Designer (ALTER TABLE / INDEX / COMMENT) & Schema Properties

(defun dbear-tabledef--qualified-name (&optional schema table driver)
  "Return dialect-quoted table name for SCHEMA and TABLE."
  (require 'dbear-core)
  (let ((s (or schema dbear-tabledef--schema-name))
        (tname (or table dbear-tabledef--table-name))
        (drv (or driver (dbear-tabledef--connection-driver))))
    (if (and s (not (string-empty-p s)))
        (format "%s.%s"
                (dbear-core-quote-identifier s drv)
                (dbear-core-quote-identifier tname drv))
      (dbear-core-quote-identifier tname drv))))

(defun dbear-tabledef--build-add-column-sql (table col-name col-type &optional nullable default-val driver)
  "Build ALTER TABLE ADD COLUMN statement."
  (require 'dbear-core)
  (let* ((drv (or driver (dbear-tabledef--connection-driver)))
         (d (downcase (or drv "")))
         (add-kw (if (string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\|oracle\\)" d)
                     "ADD"
                   "ADD COLUMN")))
    (format "ALTER TABLE %s %s %s %s%s%s;"
            table
            add-kw
            (dbear-core-quote-identifier col-name drv)
            col-type
            (if nullable "" " NOT NULL")
            (if (and default-val (not (string-empty-p default-val)))
                (format " DEFAULT %s" default-val)
              ""))))

(defun dbear-tabledef--build-create-index-sql (table index-name columns &optional unique driver)
  "Build CREATE [UNIQUE] INDEX statement."
  (require 'dbear-core)
  (let ((drv (or driver (dbear-tabledef--connection-driver))))
    (format "CREATE %sINDEX %s ON %s (%s);"
            (if unique "UNIQUE " "")
            (dbear-core-quote-identifier index-name drv)
            table
            (mapconcat (lambda (c) (dbear-core-quote-identifier c drv)) columns ", "))))

(defun dbear-tabledef-add-column (col-name col-type nullable default-val)
  "Add a new column to the current table."
  (interactive
   (list (read-string "New column name: ")
         (read-string "Data type (e.g. VARCHAR(255), BIGINT): " "TEXT")
         (y-or-n-p "Nullable? ")
         (read-string "Default expression (optional): ")))
  (let ((sql (dbear-tabledef--build-add-column-sql
              (dbear-tabledef--qualified-name) col-name col-type nullable default-val)))
    (when (yes-or-no-p (format "Execute: %s ? " sql))
      (require 'dbear-query)
      (dbear-query-execute-sql dbear-tabledef--connection-id sql))))

(defun dbear-tabledef-drop-column (col-name)
  "Drop column COL-NAME from the current table."
  (interactive
   (list (completing-read "Drop column: "
                          (mapcar (lambda (c) (alist-get 'name c)) dbear-tabledef--columns)
                          nil t)))
  (require 'dbear-core)
  (let* ((driver (dbear-tabledef--connection-driver))
         (sql (format "ALTER TABLE %s DROP COLUMN %s;"
                      (dbear-tabledef--qualified-name nil nil driver)
                      (dbear-core-quote-identifier col-name driver))))
    (when (yes-or-no-p (format "Execute: %s ? " sql))
      (require 'dbear-query)
      (dbear-query-execute-sql dbear-tabledef--connection-id sql))))

(defun dbear-tabledef-rename-column (old-name new-name)
  "Rename column OLD-NAME to NEW-NAME on the current table."
  (interactive
   (let ((old (completing-read "Column to rename: "
                               (mapcar (lambda (c) (alist-get 'name c)) dbear-tabledef--columns)
                               nil t)))
     (list old (read-string (format "Rename %s to: " old)))))
  (require 'dbear-core)
  (let* ((driver (dbear-tabledef--connection-driver))
         (d (downcase (or driver "")))
         (sql (if (string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" d)
                  (let* ((q-part (lambda (s) (format "[%s]" (replace-regexp-in-string "]" "]]" s t t))))
                         (obj (if dbear-tabledef--schema-name
                                  (format "%s.%s.%s"
                                          (funcall q-part dbear-tabledef--schema-name)
                                          (funcall q-part dbear-tabledef--table-name)
                                          (funcall q-part old-name))
                                (format "%s.%s"
                                        (funcall q-part dbear-tabledef--table-name)
                                        (funcall q-part old-name))))
                         (esc-obj (replace-regexp-in-string "'" "''" obj t t))
                         (esc-new (replace-regexp-in-string "'" "''" new-name t t)))
                    (format "EXEC sp_rename '%s', '%s', 'COLUMN';" esc-obj esc-new))
                (format "ALTER TABLE %s RENAME COLUMN %s TO %s;"
                        (dbear-tabledef--qualified-name nil nil driver)
                        (dbear-core-quote-identifier old-name driver)
                        (dbear-core-quote-identifier new-name driver)))))
    (when (yes-or-no-p (format "Execute: %s ? " sql))
      (require 'dbear-query)
      (dbear-query-execute-sql dbear-tabledef--connection-id sql))))

(defun dbear-tabledef-create-index (index-name cols-str unique)
  "Create an index on the current table."
  (interactive
   (list (read-string "Index name: " (format "idx_%s_" (or dbear-tabledef--table-name "tbl")))
         (read-string "Columns (comma-separated): ")
         (y-or-n-p "Unique index? ")))
  (let* ((cols (split-string cols-str "," t "[ \t]+"))
         (sql (dbear-tabledef--build-create-index-sql
               (dbear-tabledef--qualified-name) index-name cols unique)))
    (when (yes-or-no-p (format "Execute: %s ? " sql))
      (require 'dbear-query)
      (dbear-query-execute-sql dbear-tabledef--connection-id sql))))

(defun dbear-tabledef-drop-index (index-name)
  "Drop INDEX-NAME using dialect-appropriate syntax."
  (interactive
   (list (read-string "Index name to drop: ")))
  (require 'dbear-core)
  (let* ((driver (dbear-tabledef--connection-driver))
         (d (downcase (or driver "")))
         (q-idx (dbear-core-quote-identifier index-name driver))
         (q-tbl (if dbear-tabledef--schema-name
                    (format "%s.%s"
                            (dbear-core-quote-identifier dbear-tabledef--schema-name driver)
                            (dbear-core-quote-identifier dbear-tabledef--table-name driver))
                  (dbear-core-quote-identifier dbear-tabledef--table-name driver)))
         (sql (cond
               ((string-match-p "\\`\\(?:mysql\\|mariadb\\|starrocks\\|tidb\\|mssql\\|sqlserver\\|sybase\\|sap_ase\\)" d)
                (format "DROP INDEX %s ON %s;" q-idx q-tbl))
               (dbear-tabledef--schema-name
                (format "DROP INDEX %s.%s;"
                        (dbear-core-quote-identifier dbear-tabledef--schema-name driver)
                        q-idx))
               (t
                (format "DROP INDEX %s;" q-idx)))))
    (when (yes-or-no-p (format "Execute: %s ? " sql))
      (require 'dbear-query)
      (dbear-query-execute-sql dbear-tabledef--connection-id sql))))

(defun dbear-tabledef-set-comment (comment)
  "Set table COMMENT property on the current table."
  (interactive "sTable comment: ")
  (let ((sql (format "COMMENT ON TABLE %s IS '%s';"
                     (dbear-tabledef--qualified-name)
                     (replace-regexp-in-string "'" "''" comment))))
    (when (yes-or-no-p (format "Execute: %s ? " sql))
      (require 'dbear-query)
      (dbear-query-execute-sql dbear-tabledef--connection-id sql))))

(defun dbear-tabledef-codegen (lang)
  "Generate typed model code in LANG for the current table."
  (interactive
   (list (intern (completing-read "Target language: "
                                  '("rust" "go" "typescript" "python" "java") nil t))))
  (require 'dbear-codegen)
  (dbear-codegen-from-table dbear-tabledef--connection-id
                            dbear-tabledef--table-name
                            lang
                            dbear-tabledef--schema-name))

;;; Schema Properties Viewer & Modifier

(defun dbear-schema-properties-sql (driver schema-name)
  "Return SQL inspecting properties (owner, charset, collation, comment) of SCHEMA-NAME."
  (let ((d (downcase (or driver "")))
        (qs (replace-regexp-in-string "'" "''" (or schema-name ""))))
    (cond
     ((string-match-p "postgres\\|timescale\\|cockroach" d)
      (format "SELECT n.nspname AS schema_name, pg_get_userbyid(n.nspowner) AS owner, obj_description(n.oid, 'pg_namespace') AS comment, n.nspacl AS privileges FROM pg_namespace n WHERE n.nspname = '%s';" qs))
     ((string-match-p "mysql\\|mariadb" d)
      (format "SELECT SCHEMA_NAME, DEFAULT_CHARACTER_SET_NAME AS charset, DEFAULT_COLLATION_NAME AS collation FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = '%s';" qs))
     ((string-match-p "mssql\\|sqlserver" d)
      (format "SELECT s.name AS schema_name, u.name AS owner FROM sys.schemas s JOIN sys.sysusers u ON u.uid = s.principal_id WHERE s.name = '%s';" qs))
     (t
      (format "SELECT '%s' AS schema_name;" qs)))))

(defun dbear-schema-alter-sql (driver schema-name action value)
  "Build ALTER SCHEMA SQL for DRIVER, SCHEMA-NAME, ACTION (`rename'|`owner'|`comment'|`charset'), VALUE."
  (require 'dbear-tools)
  (let ((d (downcase (or driver "")))
        (qs (dbear-tools--quote-ident schema-name))
        (qv (replace-regexp-in-string "'" "''" (or value ""))))
    (pcase action
      ('rename
       (format "ALTER SCHEMA %s RENAME TO %s;" qs (dbear-tools--quote-ident value)))
      ('owner
       (if (string-match-p "mssql\\|sqlserver" d)
           (format "ALTER AUTHORIZATION ON SCHEMA::%s TO %s;" qs (dbear-tools--quote-ident value))
         (format "ALTER SCHEMA %s OWNER TO %s;" qs (dbear-tools--quote-ident value))))
      ('comment
       (format "COMMENT ON SCHEMA %s IS '%s';" qs qv))
      ('charset
       (format "ALTER SCHEMA %s DEFAULT CHARACTER SET %s;" qs value))
      (_ (user-error "Unsupported schema property action: %s" action)))))

;;;###autoload
(defun dbear-schema-properties (conn-id driver schema-name)
  "Inspect properties of SCHEMA-NAME on CONN-ID."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (completing-read "Driver: " '("postgresql" "mysql" "mariadb" "mssql") nil nil)
         (read-string "Schema name: " "public")))
  (require 'dbear-query)
  (dbear-query-execute-sql conn-id (dbear-schema-properties-sql driver schema-name)))

;;;###autoload
(defun dbear-schema-alter (conn-id driver schema-name action value)
  "Modify a property of SCHEMA-NAME (rename, owner, comment, charset) on CONN-ID."
  (interactive
   (let* ((cid (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
                   (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
                   (read-string "Connection ID: ")))
          (drv (completing-read "Driver: " '("postgresql" "mysql" "mariadb" "mssql") nil nil))
          (sch (read-string "Schema name: " "public"))
          (act (intern (completing-read "Property to modify: " '("rename" "owner" "comment" "charset") nil t)))
          (val (read-string (format "New %s value: " act))))
     (list cid drv sch act val)))
  (let ((sql (dbear-schema-alter-sql driver schema-name action value)))
    (when (yes-or-no-p (format "Execute: %s ? " sql))
      (require 'dbear-query)
      (dbear-query-execute-sql conn-id sql))))

(provide 'dbear-tabledef)
;;; dbear-tabledef.el ends here
