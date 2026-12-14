;;; dbear-tools.el --- DBeaver Productivity Tools (Search, Diff, Import, Mock) -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, diff, import

;; This file is part of DBear.

;;; Commentary:
;;
;; High-value DBeaver-class productivity utilities for DBear:
;; 1. Global DB Object Search (`dbear-search-objects')
;; 2. Schema Diff & ALTER TABLE Migration Draft (`dbear-tools--diff-schemas',
;;    `dbear-tools--generate-migration-sql', `dbear-schema-diff')
;; 3. CSV / JSON Data Import (`dbear-tools--parse-csv', `dbear-import-csv',
;;    `dbear-import-json')
;; 4. DBeaver `data-sources.json' Connection Importer (`dbear-import-dbeaver-connections')
;; 5. Mock Data SQL Generator (`dbear-generate-mock-sql')

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'subr-x)

(declare-function dbear-core-metadata "dbear-core")
(declare-function dbear-core-quote-identifier "dbear-core" (ident &optional driver))
(declare-function dbear-query-execute-sql "dbear-query" (conn-id sql))
(declare-function dbear-tabledef-open "dbear-tabledef" (conn-id schema table))
(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))
(declare-function dbear-async-barrier-create "dbear-async")
(declare-function dbear-async-barrier-cb "dbear-async" (barrier key))
(declare-function dbear-async-barrier-err "dbear-async" (barrier key))

;;; 1. Schema Diff & Migration SQL Generator

(defun dbear-tools--diff-schemas (source-schema target-schema)
  "Compare SOURCE-SCHEMA (desired) against TARGET-SCHEMA (current).
Each schema is an alist of `(TABLE-NAME . COLUMNS)' where each column is a plist
`(:name NAME :type TYPE :nullable BOOL)'.
Returns a plist with `:added-tables', `:removed-tables', `:modified-tables'."
  (let ((added-tables nil)
        (removed-tables nil)
        (modified-tables nil))
    (dolist (entry source-schema)
      (let* ((tname (car entry))
             (scols (cdr entry))
             (tentry (assoc tname target-schema)))
        (if (null tentry)
            (push entry added-tables)
          (let ((tcols (cdr tentry))
                (added-cols nil)
                (removed-cols nil)
                (changed-cols nil))
            (dolist (sc scols)
              (let* ((cname (plist-get sc :name))
                     (tc (cl-find-if (lambda (c) (equal (plist-get c :name) cname)) tcols)))
                (cond
                 ((null tc)
                  (push sc added-cols))
                 ((or (not (equal (upcase (or (plist-get sc :type) ""))
                                  (upcase (or (plist-get tc :type) ""))))
                      (not (eq (and (plist-get sc :nullable) t)
                               (and (plist-get tc :nullable) t))))
                  (push (list :name cname :from tc :to sc) changed-cols)))))
            (dolist (tc tcols)
              (let ((cname (plist-get tc :name)))
                (unless (cl-find-if (lambda (c) (equal (plist-get c :name) cname)) scols)
                  (push tc removed-cols))))
            (when (or added-cols removed-cols changed-cols)
              (push (list :table tname
                          :added-columns (nreverse added-cols)
                          :removed-columns (nreverse removed-cols)
                          :changed-columns (nreverse changed-cols))
                    modified-tables))))))
    (dolist (entry target-schema)
      (unless (assoc (car entry) source-schema)
        (push (car entry) removed-tables)))
    (list :added-tables (nreverse added-tables)
          :removed-tables (nreverse removed-tables)
          :modified-tables (nreverse modified-tables))))

(defun dbear-tools--quote-ident (name)
  "Safely double-quote SQL identifier NAME."
  (format "\"%s\"" (replace-regexp-in-string "\"" "\"\"" (format "%s" name))))

(defun dbear-tools--generate-migration-sql (diff)
  "Generate SQL migration DDL draft from DIFF (`dbear-tools--diff-schemas')."
  (let ((stmts nil))
    (dolist (tbl (plist-get diff :added-tables))
      (let* ((tname (dbear-tools--quote-ident (car tbl)))
             (col-defs (mapconcat
                        (lambda (c)
                          (format "  %s %s%s"
                                  (dbear-tools--quote-ident (plist-get c :name))
                                  (or (plist-get c :type) "TEXT")
                                  (if (plist-get c :nullable) "" " NOT NULL")))
                        (cdr tbl) ",\n")))
        (push (format "CREATE TABLE %s (\n%s\n);" tname col-defs) stmts)))
    (dolist (mod (plist-get diff :modified-tables))
      (let ((tname (dbear-tools--quote-ident (plist-get mod :table))))
        (dolist (c (plist-get mod :added-columns))
          (push (format "ALTER TABLE %s ADD COLUMN %s %s%s;"
                        tname
                        (dbear-tools--quote-ident (plist-get c :name))
                        (or (plist-get c :type) "TEXT")
                        (if (plist-get c :nullable) "" " NOT NULL"))
                stmts))
        (dolist (chg (plist-get mod :changed-columns))
          (let ((to (plist-get chg :to)))
            (push (format "ALTER TABLE %s ALTER COLUMN %s TYPE %s;"
                          tname
                          (dbear-tools--quote-ident (plist-get chg :name))
                          (or (plist-get to :type) "TEXT"))
                  stmts)))
        (dolist (c (plist-get mod :removed-columns))
          (push (format "-- Review before running:\nALTER TABLE %s DROP COLUMN %s;"
                        tname
                        (dbear-tools--quote-ident (plist-get c :name)))
                stmts))))
    (dolist (tname (plist-get diff :removed-tables))
      (push (format "-- Review before running:\nDROP TABLE %s;"
                    (dbear-tools--quote-ident tname))
            stmts))
    (if stmts
        (mapconcat #'identity (nreverse stmts) "\n\n")
      "-- Schemas are identical; no migration statements needed.")))

;;; 2. CSV & JSON Data Importer

(defun dbear-tools--parse-csv-line (line &optional delimiter)
  "Parse a single RFC-4180 CSV LINE using DELIMITER (default ?,)."
  (let ((delim (or delimiter ?,))
        (i 0)
        (len (length line))
        (fields nil)
        (cur nil)
        (in-quote nil))
    (while (< i len)
      (let ((ch (aref line i)))
        (cond
         ((and in-quote (= ch ?\"))
          (if (and (< (1+ i) len) (= (aref line (1+ i)) ?\"))
              (progn (push ?\" cur) (setq i (+ i 2)))
            (setq in-quote nil i (1+ i))))
         (in-quote
          (push ch cur)
          (setq i (1+ i)))
         ((= ch ?\")
          (setq in-quote t i (1+ i)))
         ((= ch delim)
          (push (apply #'string (nreverse cur)) fields)
          (setq cur nil i (1+ i)))
         (t
          (push ch cur)
          (setq i (1+ i))))))
    (push (apply #'string (nreverse cur)) fields)
    (nreverse fields)))

(defun dbear-tools--parse-csv (text &optional delimiter)
  "Parse RFC-4180 CSV TEXT (including quoted multi-line fields) into
`(:headers (...) :rows ((...) ...))'.
Unquoted empty fields parse as nil (SQL NULL); quoted empty fields parse as \"\"."
  (let* ((delim (or delimiter ?,))
         (norm (replace-regexp-in-string "\r\n?" "\n" (or text "")))
         (len (length norm))
         (i 0)
         (records nil)
         (fields nil)
         (cur nil)
         (in-quote nil)
         (was-quoted nil))
    (while (< i len)
      (let ((ch (aref norm i)))
        (cond
         (in-quote
          (cond
           ((and (= ch ?\") (< (1+ i) len) (= (aref norm (1+ i)) ?\"))
            (push ?\" cur)
            (setq i (+ i 2)))
           ((= ch ?\")
            (setq in-quote nil i (1+ i)))
           (t
            (push ch cur)
            (setq i (1+ i)))))
         ((= ch ?\")
          (setq in-quote t was-quoted t i (1+ i)))
         ((= ch delim)
          (let ((val (if (and (null cur) (not was-quoted)) nil (apply #'string (nreverse cur)))))
            (push val fields))
          (setq cur nil was-quoted nil i (1+ i)))
         ((= ch ?\n)
          (let ((val (if (and (null cur) (not was-quoted)) nil (apply #'string (nreverse cur)))))
            (push val fields))
          (push (nreverse fields) records)
          (setq fields nil cur nil was-quoted nil i (1+ i)))
         (t
          (push ch cur)
          (setq i (1+ i))))))
    (when (or cur fields was-quoted)
      (let ((val (if (and (null cur) (not was-quoted)) nil (apply #'string (nreverse cur)))))
        (push val fields))
      (push (nreverse fields) records))
    (let ((parsed (nreverse records)))
      (list :headers (mapcar (lambda (h) (or h "")) (car parsed))
            :rows (cdr parsed)))))

(defun dbear-tools--sql-literal (val)
  "Format VAL as an SQL literal, preserving string types (never coercing \"\" or numeric strings)."
  (cond
   ((or (null val) (eq val :null)) "NULL")
   ((eq val t) "TRUE")
   ((eq val :json-false) "FALSE")
   ((numberp val) (number-to-string val))
   (t (format "'%s'" (replace-regexp-in-string "'" "''" (format "%s" val))))))

(defun dbear-tools--build-insert-statements (table headers rows)
  "Build SQL INSERT statements for TABLE with HEADERS and ROWS."
  (let ((qtable (dbear-tools--quote-ident table))
        (qcols (mapconcat #'dbear-tools--quote-ident headers ", ")))
    (mapcar (lambda (row)
              (format "INSERT INTO %s (%s) VALUES (%s);"
                      qtable qcols
                      (mapconcat #'dbear-tools--sql-literal row ", ")))
            rows)))

;;;###autoload
(defun dbear-import-csv (file table &optional conn-id)
  "Import CSV FILE into TABLE by generating previewable SQL INSERT statements."
  (interactive
   (list (read-file-name "CSV file to import: " nil nil t)
         (read-string "Target table name: ")
         (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)))
  (let* ((text (with-temp-buffer (insert-file-contents file) (buffer-string)))
         (parsed (dbear-tools--parse-csv text))
         (stmts (dbear-tools--build-insert-statements
                 table (plist-get parsed :headers) (plist-get parsed :rows)))
         (sql (concat "BEGIN;\n" (mapconcat #'identity stmts "\n") "\nCOMMIT;\n"))
         (buf (get-buffer-create (format "*DBear Import: %s*" table))))
    (with-current-buffer buf
      (erase-buffer)
      (insert sql)
      (sql-mode))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'main conn-id)
    (message "Generated %d INSERT statements for %s (review and execute)" (length stmts) table)))

;;;###autoload
(defun dbear-import-json (file table &optional conn-id)
  "Import JSON array FILE into TABLE by generating SQL INSERT statements."
  (interactive
   (list (read-file-name "JSON file to import: " nil nil t)
         (read-string "Target table name: ")
         (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)))
  (let* ((json-object-type 'alist)
         (json-array-type 'list)
         (json-key-type 'string)
         (records (json-read-file file))
         (headers (delete-dups (cl-loop for rec in records append (mapcar #'car rec))))
         (rows (mapcar (lambda (rec)
                         (mapcar (lambda (h) (cdr (assoc h rec))) headers))
                       records))
         (stmts (dbear-tools--build-insert-statements table headers rows))
         (sql (concat "BEGIN;\n" (mapconcat #'identity stmts "\n") "\nCOMMIT;\n"))
         (buf (get-buffer-create (format "*DBear Import: %s*" table))))
    (with-current-buffer buf
      (erase-buffer)
      (insert sql)
      (sql-mode))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'main conn-id)
    (message "Generated %d INSERT statements from JSON for %s" (length stmts) table)))

;;; 3. DBeaver `data-sources.json' Importer

(defun dbear-tools--parse-dbeaver-datasources (json-string)
  "Parse DBeaver `data-sources.json' JSON-STRING into DBear connection alists."
  (let* ((json-object-type 'alist)
         (json-array-type 'list)
         (json-key-type 'string)
         (root (json-read-from-string json-string))
         (conns (cdr (assoc "connections" root)))
         (result nil))
    (dolist (pair conns)
      (let* ((id (car pair))
             (entry (cdr pair))
             (cfg (cdr (assoc "configuration" entry)))
             (provider (or (cdr (assoc "provider" entry)) ""))
             (driver (or (cdr (assoc "driver" entry)) provider))
             (name (or (cdr (assoc "name" entry)) id))
             (folder (cdr (assoc "folder" entry)))
             (host (or (cdr (assoc "host" cfg)) "localhost"))
             (port-raw (cdr (assoc "port" cfg)))
             (port (cond ((integerp port-raw) port-raw)
                         ((and (stringp port-raw) (not (string-empty-p port-raw)))
                          (string-to-number port-raw))
                         (t nil)))
             (database (or (cdr (assoc "database" cfg)) ""))
             (user (or (cdr (assoc "user" cfg)) ""))
             (url (cdr (assoc "url" cfg)))
             (env (cond
                   ((and folder (string-match-p "prod" (downcase folder))) 'prod)
                   ((and folder (string-match-p "stag" (downcase folder))) 'staging)
                   (t 'dev))))
        (push `((id . ,id)
                (name . ,name)
                (provider . ,provider)
                (driver . ,driver)
                (host . ,host)
                (port . ,port)
                (database . ,database)
                (user . ,user)
                (url . ,url)
                (environment . ,env))
              result)))
    (nreverse result)))

;;;###autoload
(defun dbear-import-dbeaver-connections (&optional file)
  "Read DBeaver `data-sources.json' FILE and preview discovered connections."
  (interactive
   (let* ((default-path (expand-file-name
                         "~/.local/share/DBeaverData/workspace6/General/.dbeaver/data-sources.json"))
          (chosen (read-file-name "DBeaver data-sources.json: "
                                  (file-name-directory default-path)
                                  default-path t
                                  (when (file-exists-p default-path)
                                    (file-name-nondirectory default-path)))))
     (list chosen)))
  (let* ((raw (with-temp-buffer (insert-file-contents file) (buffer-string)))
         (conns (dbear-tools--parse-dbeaver-datasources raw))
         (buf (get-buffer-create "*DBear: DBeaver Import*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "Discovered %d DBeaver connections from %s\n\n" (length conns) file))
        (dolist (c conns)
          (insert (format "- %-24s | driver=%-18s | %s:%s/%s (env=%s)\n"
                          (alist-get 'name c)
                          (alist-get 'driver c)
                          (alist-get 'host c)
                          (or (alist-get 'port c) "-")
                          (alist-get 'database c)
                          (alist-get 'environment c)))))
      (special-mode))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'main)
    conns))

;;; 4. Mock Data Generator

(defun dbear-tools--mock-value-for-column (col idx)
  "Generate deterministic realistic mock value for column plist COL at row IDX."
  (let* ((name (downcase (or (plist-get col :name) "")))
         (dtype (upcase (or (plist-get col :type) "VARCHAR"))))
    (cond
     ((string-match-p "email" name) (format "user%d@example.com" idx))
     ((string-match-p "uuid" dtype) (format "00000000-0000-4000-8000-%012d" idx))
     ((string-match-p "BOOL" dtype) (if (zerop (mod idx 2)) t :json-false))
     ((string-match-p "INT\\|SERIAL\\|BIGINT\\|SMALLINT" dtype) idx)
     ((string-match-p "DEC\\|NUM\\|FLOAT\\|DOUBLE\\|REAL" dtype) (* idx 10.5))
     ((string-match-p "TIMESTAMP\\|DATETIME" dtype)
      (format "2026-01-%02d 12:00:00" (1+ (mod (1- idx) 28))))
     ((string-match-p "DATE" dtype)
      (format "2026-01-%02d" (1+ (mod (1- idx) 28))))
     (t (format "%s_%d" (if (string-empty-p name) "val" name) idx)))))

(defun dbear-tools--generate-mock-sql (table columns count)
  "Generate COUNT realistic SQL INSERT statements for TABLE with COLUMNS."
  (let* ((headers (mapcar (lambda (c) (plist-get c :name)) columns))
         (rows (cl-loop for i from 1 to count
                        collect (mapcar (lambda (c) (dbear-tools--mock-value-for-column c i))
                                        columns))))
    (mapconcat #'identity (dbear-tools--build-insert-statements table headers rows) "\n")))

;;; 5. Global DB Object Search

;;;###autoload
(defun dbear-search-objects (conn-id)
  "Fuzzy-search all tables on CONN-ID and jump to Table Definition or Data."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID to search: "))))
  (require 'dbear-core)
  (dbear-core-metadata
   conn-id "tables"
   :callback
   (lambda (resp)
     (let* ((tables (alist-get 'tables (alist-get 'data resp)))
            (tbl-list (if (vectorp tables) (append tables nil) tables))
            (candidates
             (mapcar (lambda (tbl)
                       (let ((sch (alist-get 'schema tbl))
                             (nm (alist-get 'name tbl)))
                         (cons (if (and sch (not (string-empty-p sch)))
                                   (format "%s.%s" sch nm)
                                 nm)
                               tbl)))
                     tbl-list)))
       (if (null candidates)
           (message "No tables found on %s" conn-id)
         (let* ((choice (completing-read (format "Jump to object [%s]: " conn-id)
                                         (mapcar #'car candidates) nil t))
                (tbl (cdr (assoc choice candidates)))
                (action (completing-read (format "Action for %s: " choice)
                                         '("View Data" "Table Definition" "Copy Name") nil t)))
           (pcase action
             ("View Data"
              (require 'dbear-query)
              (dbear-query-execute-sql
               conn-id
               (format "SELECT * FROM %s LIMIT 100" (dbear-tools--quote-ident (alist-get 'name tbl)))))
             ("Table Definition"
              (require 'dbear-tabledef)
              (dbear-tabledef-open conn-id (alist-get 'schema tbl) (alist-get 'name tbl)))
             ("Copy Name"
              (kill-new choice)
              (message "Copied %s" choice)))))))
   :error-callback (lambda (err) (message "Object search failed: %s" err))))

;;; 6. Row-Level Data Diff & Sync SQL Generator

(defun dbear-tools--diff-rows (headers pk-col source-rows target-rows)
  "Compare SOURCE-ROWS (desired) vs TARGET-ROWS (current) keyed by PK-COL.
HEADERS is the list of column names; PK-COL is the primary-key column name.
Returns plist with `:inserted', `:deleted', and `:updated' entries."
  (let* ((pk-idx (or (cl-position pk-col headers :test #'equal)
                     (user-error "Primary key column %s not found in headers" pk-col)))
         (src-map (make-hash-table :test 'equal))
         (tgt-map (make-hash-table :test 'equal))
         (inserted nil)
         (deleted nil)
         (updated nil))
    (dolist (r source-rows)
      (puthash (nth pk-idx r) r src-map))
    (dolist (r target-rows)
      (puthash (nth pk-idx r) r tgt-map))
    (dolist (r source-rows)
      (let* ((pk (nth pk-idx r))
             (tr (gethash pk tgt-map)))
        (cond
         ((null tr) (push r inserted))
         ((not (equal r tr)) (push (list :pk pk :from tr :to r) updated)))))
    (dolist (r target-rows)
      (let ((pk (nth pk-idx r)))
        (unless (gethash pk src-map)
          (push r deleted))))
    (list :inserted (nreverse inserted)
          :deleted (nreverse deleted)
          :updated (nreverse updated))))

(defun dbear-tools--generate-row-sync-sql (table headers pk-col row-diff &optional col-types)
  "Generate INSERT/UPDATE/DELETE SQL statements to sync TABLE from ROW-DIFF.
When COL-TYPES is provided, preserves binary/BLOB columns as hex literals X'...'."
  (let* ((pk-idx (cl-position pk-col headers :test #'equal))
         (pk-type (and pk-idx col-types (nth pk-idx col-types)))
         (qtable (dbear-tools--quote-ident table))
         (qpk (dbear-tools--quote-ident pk-col))
         (col-str (mapconcat #'dbear-tools--quote-ident headers ", "))
         (stmts nil))
    (dolist (r (plist-get row-diff :inserted))
      (let ((vals (cl-loop for v in r
                           for idx from 0
                           for ct = (and col-types (nth idx col-types))
                           collect (dbear-tools--sql-literal-for-col v ct))))
        (push (format "INSERT INTO %s (%s) VALUES (%s);"
                      qtable col-str (mapconcat #'identity vals ", "))
              stmts)))
    (dolist (u (plist-get row-diff :updated))
      (let* ((from (plist-get u :from))
             (to (plist-get u :to))
             (pk (plist-get u :pk))
             (sets
              (cl-loop for col in headers
                       for old-v in from
                       for new-v in to
                       for idx from 0
                       for ct = (and col-types (nth idx col-types))
                       unless (equal old-v new-v)
                       collect (format "%s = %s"
                                       (dbear-tools--quote-ident col)
                                       (dbear-tools--sql-literal-for-col new-v ct)))))
        (when sets
          (push (format "UPDATE %s SET %s WHERE %s = %s;"
                        qtable (mapconcat #'identity sets ", ")
                        qpk (dbear-tools--sql-literal-for-col pk pk-type))
                stmts))))
    (dolist (r (plist-get row-diff :deleted))
      (push (format "DELETE FROM %s WHERE %s = %s;"
                    qtable qpk (dbear-tools--sql-literal-for-col (nth pk-idx r) pk-type))
            stmts))
    (if stmts
        (mapconcat #'identity (nreverse stmts) "\n")
      "-- Tables have identical data; no sync statements needed.")))

;;; 7. Full Schema DDL Exporter

(defun dbear-tools--export-schema-ddl (schema-def)
  "Generate complete CREATE TABLE DDL script from SCHEMA-DEF.
SCHEMA-DEF is a list of plists:
`(:name TABLE :columns ((:name C :type T :nullable B :pk B) ...)
  :foreign-keys ((:name FK :column C :ref-table RT :ref-column RC) ...))'."
  (mapconcat
   (lambda (tbl)
     (let* ((tname (dbear-tools--quote-ident (plist-get tbl :name)))
            (cols (plist-get tbl :columns))
            (fks (plist-get tbl :foreign-keys))
            (pks (cl-loop for c in cols when (plist-get c :pk) collect (plist-get c :name)))
            (lines
             (append
              (mapcar (lambda (c)
                        (format "  %s %s%s"
                                (dbear-tools--quote-ident (plist-get c :name))
                                (or (plist-get c :type) "TEXT")
                                (if (plist-get c :nullable) "" " NOT NULL")))
                      cols)
              (when pks
                (list (format "  PRIMARY KEY (%s)"
                              (mapconcat #'dbear-tools--quote-ident pks ", "))))
              (mapcar (lambda (fk)
                        (format "  CONSTRAINT %s FOREIGN KEY (%s) REFERENCES %s (%s)"
                                (dbear-tools--quote-ident (plist-get fk :name))
                                (dbear-tools--quote-ident (plist-get fk :column))
                                (dbear-tools--quote-ident (plist-get fk :ref-table))
                                (dbear-tools--quote-ident (plist-get fk :ref-column))))
                      fks))))
       (format "CREATE TABLE %s (\n%s\n);" tname (mapconcat #'identity lines ",\n"))))
   schema-def "\n\n"))

;;;###autoload
(defun dbear-generate-mock-sql (conn-id table count &optional schema)
  "Fetch TABLE columns from CONN-ID and generate COUNT mock INSERT rows."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (read-string "Table name: ")
         (read-number "Number of mock rows: " 10)
         (let ((s (read-string "Schema (optional): ")))
           (unless (string-empty-p s) s))))
  (require 'dbear-core)
  (dbear-core-metadata
   conn-id "columns"
   :schema schema
   :table table
   :callback
   (lambda (resp)
     (let* ((raw-cols (alist-get 'columns (alist-get 'data resp)))
            (col-list (if (vectorp raw-cols) (append raw-cols nil) raw-cols))
            (cols (mapcar (lambda (c)
                            (list :name (alist-get 'name c)
                                  :type (or (alist-get 'type c) "VARCHAR")))
                          col-list))
            (sql (dbear-tools--generate-mock-sql table cols count))
            (buf (get-buffer-create (format "*DBear Mock: %s*" table))))
       (with-current-buffer buf
         (erase-buffer)
         (insert sql "\n")
         (sql-mode)
         (goto-char (point-min)))
       (require 'dbear-layout)
       (dbear-layout-pop-to-buffer buf 'main conn-id)
       (message "Generated %d mock INSERT rows for %s" count table)))
   :error-callback (lambda (err) (message "Mock data metadata fetch failed: %s" err))))

;;;###autoload
(defun dbear-export-schema-ddl (conn-id &optional schema)
  "Fetch tables/columns/PK/FK from CONN-ID and open a complete DDL dump buffer."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (let ((s (read-string "Schema (optional): ")))
           (unless (string-empty-p s) s))))
  (require 'dbear-core)
  (require 'dbear-async)
  (dbear-core-metadata
   conn-id "tables"
   :schema schema
   :callback
   (lambda (resp)
     (let* ((raw-tbls (alist-get 'tables (alist-get 'data resp)))
            (tables (if (vectorp raw-tbls) (append raw-tbls nil) raw-tbls)))
       (if (null tables)
           (message "No tables found for DDL export")
         (let ((barrier
                (dbear-async-barrier-create
                 :count (* 3 (length tables))
                 :timeout 30
                 :callback
                 (lambda (results _errors)
                   (let* ((schema-def
                           (mapcar
                            (lambda (tbl)
                              (let* ((tn (alist-get 'name tbl))
                                     (c-raw (alist-get 'columns (alist-get 'data (alist-get (cons tn 'cols) results nil nil #'equal))))
                                     (p-raw (alist-get 'primary_keys (alist-get 'data (alist-get (cons tn 'pks) results nil nil #'equal))))
                                     (f-raw (alist-get 'foreign_keys (alist-get 'data (alist-get (cons tn 'fks) results nil nil #'equal))))
                                     (pk-names (mapcar (lambda (p) (alist-get 'column p))
                                                       (if (vectorp p-raw) (append p-raw nil) p-raw)))
                                     (cols (mapcar (lambda (c)
                                                     (let ((cn (alist-get 'name c)))
                                                       (list :name cn
                                                             :type (or (alist-get 'type c) "TEXT")
                                                             :nullable (alist-get 'nullable c)
                                                             :pk (and (member cn pk-names) t))))
                                                   (if (vectorp c-raw) (append c-raw nil) c-raw)))
                                     (fks (mapcar (lambda (f)
                                                    (list :name (or (alist-get 'fk_name f) "fk")
                                                          :column (alist-get 'fk_column f)
                                                          :ref-table (alist-get 'pk_table f)
                                                          :ref-column (alist-get 'pk_column f)))
                                                  (if (vectorp f-raw) (append f-raw nil) f-raw))))
                                (list :name tn :columns cols :foreign-keys fks)))
                            tables))
                          (ddl (dbear-tools--export-schema-ddl schema-def))
                          (buf (get-buffer-create (format "*DBear DDL: %s*" (or schema conn-id)))))
                     (with-current-buffer buf
                       (erase-buffer)
                       (insert ddl "\n")
                       (sql-mode)
                       (goto-char (point-min)))
                     (require 'dbear-layout)
                     (dbear-layout-pop-to-buffer buf 'main conn-id)
                     (message "Exported DDL for %d tables" (length tables)))))))
           (dolist (tbl tables)
             (let ((tn (alist-get 'name tbl))
                   (ts (or schema (alist-get 'schema tbl))))
               (dbear-core-metadata conn-id "columns" :schema ts :table tn
                                    :callback (dbear-async-barrier-cb barrier (cons tn 'cols))
                                    :error-callback (dbear-async-barrier-err barrier (cons tn 'cols)))
               (dbear-core-metadata conn-id "primary_keys" :schema ts :table tn
                                    :callback (dbear-async-barrier-cb barrier (cons tn 'pks))
                                    :error-callback (dbear-async-barrier-err barrier (cons tn 'pks)))
               (dbear-core-metadata conn-id "foreign_keys" :schema ts :table tn
                                    :callback (dbear-async-barrier-cb barrier (cons tn 'fks))
                                    :error-callback (dbear-async-barrier-err barrier (cons tn 'fks)))))))))
   :error-callback (lambda (err) (message "DDL export failed: %s" err))))

;;; 8. Flyway / Goose Migration File Generator

(defun dbear-tools--migration-filename (style description &optional timestamp)
  "Build a migration filename for STYLE (`flyway' or `goose') and DESCRIPTION."
  (let* ((ts (or timestamp (format-time-string "%Y%m%d%H%M%S")))
         (slug (downcase (replace-regexp-in-string "[^A-Za-z0-9]+" "_" (string-trim description)))))
    (pcase style
      ('goose (format "%s_%s.sql" ts slug))
      (_ (format "V%s__%s.sql" ts slug)))))

(defun dbear-tools--format-migration-file (style up-sql &optional down-sql)
  "Wrap UP-SQL and DOWN-SQL into a STYLE (`flyway'|`goose') migration."
  (pcase style
    ('goose
     (concat "-- +goose Up\n"
             (string-trim (or up-sql "")) "\n\n"
             "-- +goose Down\n"
             (string-trim (or down-sql "-- Add rollback SQL here")) "\n"))
    (_
     (concat "-- Flyway migration generated by DBear\n"
             (string-trim (or up-sql "")) "\n"))))

;;;###autoload
(defun dbear-generate-migration-file (dir style description)
  "Create a new Flyway or Goose timestamped migration file in DIR."
  (interactive
   (list (read-directory-name "Migrations directory: ")
         (intern (completing-read "Migration style: " '("flyway" "goose") nil t))
         (read-string "Migration description (e.g. add users bio): ")))
  (let* ((fname (dbear-tools--migration-filename style description))
         (full (expand-file-name fname dir))
         (body (if (use-region-p)
                   (buffer-substring-no-properties (region-beginning) (region-end))
                 "-- Write migration SQL here\n")))
    (make-directory dir t)
    (with-temp-file full
      (insert (dbear-tools--format-migration-file style body)))
    (find-file full)
    (message "Created migration file: %s" full)))

;;; 9. Object Reference Finder ("Find Usages"), Favorites & ~/.ssh/config Parser

(defun dbear-tools-find-usages-sql (driver table)
  "Return SQL query finding views/FK constraints referencing TABLE for DRIVER."
  (let ((d (downcase (or driver "")))
        (qt (replace-regexp-in-string "'" "''" table)))
    (cond
     ((string-match-p "postgres\\|timescale\\|cockroach" d)
      (format "SELECT 'FOREIGN KEY' AS ref_type, tc.table_schema, tc.table_name, tc.constraint_name AS object_name FROM information_schema.table_constraints tc JOIN information_schema.constraint_column_usage ccu ON tc.constraint_name = ccu.constraint_name WHERE tc.constraint_type = 'FOREIGN KEY' AND ccu.table_name = '%s' UNION ALL SELECT 'VIEW', table_schema, table_name, table_name FROM information_schema.views WHERE view_definition ILIKE '%%%s%%';" qt qt))
     ((string-match-p "mysql\\|mariadb" d)
      (format "SELECT 'FOREIGN KEY' AS ref_type, TABLE_SCHEMA, TABLE_NAME, CONSTRAINT_NAME FROM information_schema.KEY_COLUMN_USAGE WHERE REFERENCED_TABLE_NAME = '%s';" qt))
     ((string-match-p "mssql\\|sqlserver" d)
      (format "SELECT OBJECT_NAME(referencing_id) AS referencing_object FROM sys.sql_expression_dependencies WHERE referenced_entity_name = '%s';" qt))
     (t
      (format "SELECT name, type FROM sqlite_master WHERE sql LIKE '%%%s%%';" qt)))))

;;;###autoload
(defun dbear-find-usages (conn-id driver table)
  "Find foreign keys and views referencing TABLE on CONN-ID."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (completing-read "Database driver: " '("postgresql" "mysql" "mariadb" "mssql" "sqlite") nil nil)
         (read-string "Table name to find usages: ")))
  (require 'dbear-query)
  (dbear-query-execute-sql conn-id (dbear-tools-find-usages-sql driver table)))

(defcustom dbear-favorites-file (expand-file-name "~/.dbear/favorites.eld")
  "Path to persistent pinned favorite tables per connection."
  :type 'file
  :group 'dbear)

(defun dbear-favorites--load ()
  "Load favorites alist `((CONN-ID . (TABLE ...)))' from disk."
  (if (file-exists-p dbear-favorites-file)
      (with-temp-buffer
        (insert-file-contents dbear-favorites-file)
        (if (zerop (buffer-size)) nil (read (current-buffer))))
    nil))

(defun dbear-favorites--save (data)
  "Persist favorites DATA alist to `dbear-favorites-file'."
  (make-directory (file-name-directory dbear-favorites-file) t)
  (with-temp-file dbear-favorites-file
    (prin1 data (current-buffer))
    (insert "\n")))

(defun dbear-favorites-list (conn-id)
  "Return pinned favorite table names for CONN-ID."
  (cdr (assoc conn-id (dbear-favorites--load))))

(defun dbear-favorites-toggle (conn-id table)
  "Toggle TABLE as a pinned favorite for CONN-ID. Return t if pinned."
  (let* ((data (dbear-favorites--load))
         (cur (cdr (assoc conn-id data)))
         (pinned nil))
    (if (member table cur)
        (setq cur (delete table cur) pinned nil)
      (setq cur (cons table cur) pinned t))
    (setf (alist-get conn-id data nil nil #'equal) cur)
    (dbear-favorites--save data)
    pinned))

(defun dbear-tools--parse-ssh-config (content)
  "Parse OpenSSH config CONTENT into a list of host alists.
Each entry has `alias', `host', `port', `user', `identity-file', `proxy-jump'."
  (let ((hosts nil)
        (cur nil))
    (dolist (raw-line (split-string (or content "") "\n"))
      (let ((line (string-trim (replace-regexp-in-string "#.*" "" raw-line))))
        (when (not (string-empty-p line))
          (when (string-match "\\`\\([A-Za-z]+\\)[ \t=]+\\(.+\\)\\'" line)
            (let ((key (downcase (match-string 1 line)))
                  (val (string-trim (match-string 2 line))))
              (cond
               ((equal key "host")
                (when cur (push cur hosts))
                (setq cur (unless (string-match-p "[*?]" val)
                            `((alias . ,val) (host . ,val) (port . 22)))))
               ((and cur (equal key "hostname"))
                (setf (alist-get 'host cur) val))
               ((and cur (equal key "port"))
                (setf (alist-get 'port cur) (string-to-number val)))
               ((and cur (equal key "user"))
                (setf (alist-get 'user cur) val))
               ((and cur (equal key "identityfile"))
                (setf (alist-get 'identity-file cur) val))
               ((and cur (equal key "proxyjump"))
                (setf (alist-get 'proxy-jump cur) val))))))))
    (when cur (push cur hosts))
    (nreverse hosts)))

;;;###autoload
(defun dbear-ssh-config-hosts (&optional file)
  "Read `~/.ssh/config' (or FILE) and display parsed SSH hosts for tunnel setup."
  (interactive)
  (let* ((path (or file (expand-file-name "~/.ssh/config")))
         (hosts (if (file-exists-p path)
                    (dbear-tools--parse-ssh-config
                     (with-temp-buffer (insert-file-contents path) (buffer-string)))
                  nil)))
    (if (null hosts)
        (message "No SSH hosts found in %s" path)
      (let* ((names (mapcar (lambda (h) (alist-get 'alias h)) hosts))
             (choice (completing-read "Select SSH config host: " names nil t))
             (entry (cl-find-if (lambda (h) (equal (alist-get 'alias h) choice)) hosts)))
        (kill-new (format "%s@%s:%s"
                          (or (alist-get 'user entry) user-login-name)
                          (alist-get 'host entry)
                          (or (alist-get 'port entry) 22)))
        (message "SSH host %s (%s:%s) copied for tunnel setup"
                 choice (alist-get 'host entry) (or (alist-get 'port entry) 22))
        entry))))

;;;###autoload
(defun dbear-favorite-toggle (conn-id table)
  "Interactively pin or unpin TABLE as a favorite for CONN-ID."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (read-string "Table name to pin/unpin: ")))
  (let ((pinned (dbear-favorites-toggle conn-id table)))
    (message "%s %s for connection %s"
             (if pinned "Pinned favorite" "Unpinned favorite")
             table conn-id)
    pinned))

(defun dbear-tools--fetch-schema-alist (conn-id schema callback &optional error-callback)
  "Fetch `((TABLE . COLS) ...)' schema alist for CONN-ID and pass to CALLBACK.
On metadata failure, invokes ERROR-CALLBACK (or reports error) instead of
passing an empty schema."
  (require 'dbear-core)
  (require 'dbear-async)
  (dbear-core-metadata
   conn-id "tables"
   :schema schema
   :callback
   (lambda (resp)
     (let* ((raw-tbls (alist-get 'tables (alist-get 'data resp)))
            (tables (if (vectorp raw-tbls) (append raw-tbls nil) raw-tbls)))
       (if (null tables)
           (funcall callback nil)
         (let ((barrier
                (dbear-async-barrier-create
                 :count (length tables)
                 :timeout 30
                 :callback
                 (lambda (results errors)
                   (if (and errors (> (length errors) 0))
                       (let ((msg (format "Schema column metadata fetch failed for %d table(s) on %s"
                                          (length errors) conn-id)))
                         (if error-callback
                             (funcall error-callback msg)
                           (message "DBear: %s" msg)))
                     (funcall callback
                              (mapcar
                               (lambda (tbl)
                                 (let* ((tn (alist-get 'name tbl))
                                        (ts (or schema (alist-get 'schema tbl)))
                                        (qual-name (if (and ts (not (string-empty-p ts)))
                                                       (format "%s.%s" ts tn)
                                                     tn))
                                        (c-raw (alist-get 'columns (alist-get 'data (alist-get tn results nil nil #'equal))))
                                        (cols (mapcar (lambda (c)
                                                        (list :name (alist-get 'name c)
                                                              :type (or (alist-get 'type c) "TEXT")
                                                              :nullable (alist-get 'nullable c)))
                                                      (if (vectorp c-raw) (append c-raw nil) c-raw))))
                                   (cons qual-name cols)))
                               tables)))))))
           (dolist (tbl tables)
             (let ((tn (alist-get 'name tbl))
                   (ts (or schema (alist-get 'schema tbl))))
               (dbear-core-metadata conn-id "columns" :schema ts :table tn
                                    :callback (dbear-async-barrier-cb barrier tn)
                                    :error-callback (dbear-async-barrier-err barrier tn))))))))
   :error-callback (lambda (err)
                     (let ((msg (format "Schema metadata fetch failed on %s: %s" conn-id err)))
                       (if error-callback
                           (funcall error-callback msg)
                         (message "DBear: %s" msg))))))

;;;###autoload
(defun dbear-schema-diff (source-conn target-conn &optional source-schema target-schema)
  "Compare SOURCE-CONN against TARGET-CONN and open migration DDL draft."
  (interactive
   (list (read-string "Source (desired) connection ID: ")
         (read-string "Target (current) connection ID: ")
         (let ((s (read-string "Source schema (optional): "))) (unless (string-empty-p s) s))
         (let ((s (read-string "Target schema (optional): "))) (unless (string-empty-p s) s))))
  (dbear-tools--fetch-schema-alist
   source-conn source-schema
   (lambda (src-alist)
     (dbear-tools--fetch-schema-alist
      target-conn target-schema
      (lambda (tgt-alist)
        (let* ((diff (dbear-tools--diff-schemas src-alist tgt-alist))
               (sql (dbear-tools--generate-migration-sql diff))
               (buf (get-buffer-create (format "*DBear Schema Diff: %s -> %s*" source-conn target-conn))))
          (with-current-buffer buf
            (erase-buffer)
            (insert (format "-- Schema Diff: %s (desired) -> %s (target)\n\n" source-conn target-conn))
            (insert sql "\n")
            (sql-mode)
            (goto-char (point-min)))
          (require 'dbear-layout)
          (dbear-layout-pop-to-buffer buf 'main target-conn)))
      (lambda (err)
        (message "Schema diff aborted (target fetch failed): %s" err))))
   (lambda (err)
     (message "Schema diff aborted (source fetch failed): %s" err))))

;;; 10. Cross-Connection Data Transfer & Live Row-Level Data Diff

(declare-function dbear-core-query "dbear-core")

(defun dbear-tools--binary-type-p (col-type)
  "Return non-nil if COL-TYPE represents a binary/BLOB SQL column."
  (and (stringp col-type)
       (let ((case-fold-search t))
         (string-match-p "BLOB\\|BYTEA\\|BINARY\\|RAW\\|IMAGE" col-type))))

(defun dbear-tools--sql-literal-for-col (val col-type)
  "Format VAL as an SQL literal, emitting hex binary literal X'...' for BLOB columns."
  (if (and (dbear-tools--binary-type-p col-type)
           (stringp val)
           (string-match "\\`0x\\([0-9a-fA-F]*\\)\\'" val)
           (zerop (% (length (match-string 1 val)) 2)))
      (format "X'%s'" (match-string 1 val))
    (dbear-tools--sql-literal val)))

(defun dbear-tools--build-transfer-sql (target-table columns rows)
  "Build transactional batch INSERT SQL transferring ROWS to TARGET-TABLE.
Preserves binary/BLOB columns as SQL hex literals X'...' instead of text strings."
  (let* ((col-list (if (vectorp columns) (append columns nil) columns))
         (headers (mapcar (lambda (c) (or (alist-get 'name c) (format "%s" c))) col-list))
         (col-types (mapcar (lambda (c) (when (listp c) (or (alist-get 'type c) (alist-get 'type_name c)))) col-list))
         (col-str (mapconcat #'dbear-tools--quote-ident headers ", "))
         (tbl-str (dbear-tools--quote-ident target-table))
         (row-list (mapcar (lambda (r) (if (vectorp r) (append r nil) r))
                           (if (vectorp rows) (append rows nil) rows)))
         (stmts (mapcar (lambda (row)
                          (let ((vals (cl-loop for v in row
                                               for ct in col-types
                                               collect (dbear-tools--sql-literal-for-col v ct))))
                            (format "INSERT INTO %s (%s) VALUES (%s);"
                                    tbl-str col-str (mapconcat #'identity vals ", "))))
                        row-list)))
    (concat "BEGIN;\n"
            (if stmts (concat (mapconcat #'identity stmts "\n") "\n") "")
            "COMMIT;\n")))

;;;###autoload
(defun dbear-transfer-table (source-conn source-table target-conn target-table &optional limit)
  "Transfer rows from SOURCE-CONN/SOURCE-TABLE to TARGET-CONN/TARGET-TABLE."
  (interactive
   (list (read-string "Source connection ID: ")
         (read-string "Source table: ")
         (read-string "Target connection ID: ")
         (read-string "Target table: ")
         (read-number "Max rows to transfer: " 1000)))
  (require 'dbear-core)
  (let* ((max-rows (max 1 (or limit 1000)))
         (sql (format "SELECT * FROM %s LIMIT %d"
                      (dbear-tools--quote-ident source-table)
                      max-rows)))
    (dbear-core-query
     source-conn sql
     :fetch-size max-rows
     :callback
     (lambda (resp)
       (let* ((data (alist-get 'data resp))
              (qr (or (alist-get 'query_result data) data))
              (cols (alist-get 'columns qr))
              (rows (let ((r (alist-get 'rows qr)))
                      (if (vectorp r) (append r nil) r)))
              (cursor-id (alist-get 'cursor_id qr))
              (has-more (eq (alist-get 'has_more qr) t)))
         (cl-labels
             ((finish (all-rows)
                (let* ((transfer-sql (dbear-tools--build-transfer-sql target-table cols all-rows))
                       (buf (get-buffer-create
                             (format "*DBear Transfer: %s -> %s*" source-table target-table))))
                  (with-current-buffer buf
                    (erase-buffer)
                    (insert (format "-- Transfer %d rows: %s.%s -> %s.%s\n"
                                    (length all-rows) source-conn source-table target-conn target-table))
                    (insert transfer-sql)
                    (sql-mode)
                    (goto-char (point-min)))
                  (require 'dbear-layout)
                  (dbear-layout-pop-to-buffer buf 'main target-conn)
                  (message "Prepared transfer SQL (%d rows) for %s.%s"
                           (length all-rows) target-conn target-table)))
              (fetch-rest (acc cur)
                (if (or (>= (length acc) max-rows) (null cur))
                    (finish (seq-take acc max-rows))
                  (dbear-core-fetch-more
                   source-conn
                   :cursor-id cur
                   :fetch-size (- max-rows (length acc))
                   :callback (lambda (more-resp)
                               (let* ((md (alist-get 'data more-resp))
                                      (mr (let ((r (alist-get 'rows md)))
                                            (if (vectorp r) (append r nil) r)))
                                      (more (eq (alist-get 'has_more md) t))
                                      (next-acc (append acc mr)))
                                 (if (and more mr (< (length next-acc) max-rows))
                                     (fetch-rest next-acc cur)
                                   (finish (seq-take next-acc max-rows)))))
                   :error-callback (lambda (err)
                                     (message "Transfer pagination failed: %s" err))))))
           (if (and has-more cursor-id (< (length rows) max-rows))
               (fetch-rest rows cursor-id)
             (finish rows)))))
     :error-callback (lambda (err) (message "Transfer read failed: %s" err)))))

;;;###autoload
(defun dbear-data-diff (source-conn target-conn table pk-col &optional limit)
  "Compare rows of TABLE between SOURCE-CONN and TARGET-CONN keyed by PK-COL."
  (interactive
   (list (read-string "Source (desired) connection ID: ")
         (read-string "Target (current) connection ID: ")
         (read-string "Table name: ")
         (read-string "Primary key column: " "id")
         (read-number "Max rows per side: " 1000)))
  (require 'dbear-core)
  (let* ((max-rows (max 1 (or limit 1000)))
         (sql (format "SELECT * FROM %s ORDER BY %s LIMIT %d"
                      (dbear-tools--quote-ident table)
                      (dbear-tools--quote-ident pk-col)
                      max-rows)))
    (dbear-core-query
     source-conn sql
     :fetch-size max-rows
     :callback
     (lambda (src-resp)
       (let* ((sdata (alist-get 'data src-resp))
              (sqr (or (alist-get 'query_result sdata) sdata))
              (scols (alist-get 'columns sqr))
              (headers (mapcar (lambda (c) (or (alist-get 'name c) (format "%s" c)))
                               (if (vectorp scols) (append scols nil) scols)))
              (srows (mapcar (lambda (r) (if (vectorp r) (append r nil) r))
                             (let ((raw (alist-get 'rows sqr)))
                               (if (vectorp raw) (append raw nil) raw))))
              (s-truncated (>= (length srows) max-rows)))
         (dbear-core-query
          target-conn sql
          :fetch-size max-rows
          :callback
          (lambda (tgt-resp)
            (let* ((tdata (alist-get 'data tgt-resp))
                   (tqr (or (alist-get 'query_result tdata) tdata))
                   (tcols (alist-get 'columns tqr))
                   (theaders (mapcar (lambda (c) (or (alist-get 'name c) (format "%s" c)))
                                     (if (vectorp tcols) (append tcols nil) tcols)))
                   (trows-raw (mapcar (lambda (r) (if (vectorp r) (append r nil) r))
                                      (let ((raw (alist-get 'rows tqr)))
                                        (if (vectorp raw) (append raw nil) raw))))
                   (t-truncated (>= (length trows-raw) max-rows))
                   ;; Align target columns by column name to match source headers
                   (col-map (mapcar (lambda (h) (cl-position h theaders :test #'equal)) headers))
                   (trows (mapcar (lambda (r)
                                    (mapcar (lambda (pos) (when pos (nth pos r))) col-map))
                                  trows-raw))
                   (pk-idx (cl-position pk-col headers :test #'equal))
                   (dup-check
                    (lambda (rows side)
                      (let ((seen (make-hash-table :test #'equal)))
                        (dolist (r rows)
                          (let ((k (and pk-idx (nth pk-idx r))))
                            (when (gethash k seen)
                              (user-error "Duplicate primary key '%s' in %s rows; cannot diff safely" k side))
                            (puthash k t seen))))))
                   (_ (funcall dup-check srows "source"))
                   (_ (funcall dup-check trows "target"))
                   (raw-diff (dbear-tools--diff-rows headers pk-col srows trows))
                   ;; When either side hit LIMIT, omit DELETEs to avoid deleting uncompared tail rows
                   (diff (if (or s-truncated t-truncated)
                             (list :inserted (plist-get raw-diff :inserted)
                                   :updated (plist-get raw-diff :updated)
                                   :deleted nil)
                           raw-diff))
                   (col-types (mapcar (lambda (c) (when (listp c) (or (alist-get 'type c) (alist-get 'type_name c))))
                                      (if (vectorp scols) (append scols nil) scols)))
                   (sync-sql (dbear-tools--generate-row-sync-sql table headers pk-col diff col-types))
                   (buf (get-buffer-create
                         (format "*DBear Data Diff: %s*" table))))
              (with-current-buffer buf
                (erase-buffer)
                (insert (format "-- Data Diff (%s): +%d inserted, ~%d updated, -%d deleted%s\n\n"
                                table
                                (length (plist-get diff :inserted))
                                (length (plist-get diff :updated))
                                (length (plist-get diff :deleted))
                                (if (or s-truncated t-truncated)
                                    " (DELETE omitted: LIMIT reached)" "")))
                (insert sync-sql "\n")
                (sql-mode)
                (goto-char (point-min)))
              (require 'dbear-layout)
              (dbear-layout-pop-to-buffer buf 'main target-conn)))
          :error-callback (lambda (err) (message "Data diff target read failed: %s" err)))))
     :error-callback (lambda (err) (message "Data diff source read failed: %s" err)))))

(provide 'dbear-tools)
;;; dbear-tools.el ends here
