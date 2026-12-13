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
  "Parse CSV TEXT into `(:headers (...) :rows ((...) ...))'."
  (let* ((raw-lines (split-string (replace-regexp-in-string "\r\n?" "\n" text) "\n" t))
         (parsed (mapcar (lambda (l) (dbear-tools--parse-csv-line l delimiter)) raw-lines)))
    (list :headers (car parsed)
          :rows (cdr parsed))))

(defun dbear-tools--sql-literal (val)
  "Format VAL as an SQL literal."
  (cond
   ((or (null val) (eq val :null)) "NULL")
   ((eq val t) "TRUE")
   ((eq val :json-false) "FALSE")
   ((numberp val) (number-to-string val))
   ((and (stringp val) (string-empty-p val)) "NULL")
   ((and (stringp val) (string-match-p "\\`-?[0-9]+\\(\\.[0-9]+\\)?\\'" val)) val)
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

(defun dbear-tools--generate-row-sync-sql (table headers pk-col row-diff)
  "Generate INSERT/UPDATE/DELETE SQL statements to sync TABLE from ROW-DIFF."
  (let* ((pk-idx (cl-position pk-col headers :test #'equal))
         (qtable (dbear-tools--quote-ident table))
         (qpk (dbear-tools--quote-ident pk-col))
         (stmts nil))
    (dolist (r (plist-get row-diff :inserted))
      (push (car (dbear-tools--build-insert-statements table headers (list r))) stmts))
    (dolist (u (plist-get row-diff :updated))
      (let* ((from (plist-get u :from))
             (to (plist-get u :to))
             (pk (plist-get u :pk))
             (sets
              (cl-loop for col in headers
                       for old-v in from
                       for new-v in to
                       unless (equal old-v new-v)
                       collect (format "%s = %s"
                                       (dbear-tools--quote-ident col)
                                       (dbear-tools--sql-literal new-v)))))
        (when sets
          (push (format "UPDATE %s SET %s WHERE %s = %s;"
                        qtable (mapconcat #'identity sets ", ")
                        qpk (dbear-tools--sql-literal pk))
                stmts))))
    (dolist (r (plist-get row-diff :deleted))
      (push (format "DELETE FROM %s WHERE %s = %s;"
                    qtable qpk (dbear-tools--sql-literal (nth pk-idx r)))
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

(provide 'dbear-tools)
;;; dbear-tools.el ends here
