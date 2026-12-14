;;; dbear-explain.el --- DBear Query Plan Visualization -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, sql, explain

;;; Commentary:
;;
;; This file implements query plan visualization for EXPLAIN output.
;; It parses EXPLAIN results from various databases and displays them
;; as an interactive tree view using magit-section.
;;
;; Supported databases:
;; - PostgreSQL (EXPLAIN and EXPLAIN ANALYZE)
;; - MySQL (EXPLAIN and EXPLAIN ANALYZE)
;; - SQLite (EXPLAIN QUERY PLAN)
;; - SQL Server / MSSQL (SET SHOWPLAN_TEXT ON text format)
;; - Oracle (DBMS_XPLAN.DISPLAY tabular format)
;; - Generic tabular EXPLAIN output

;;; Code:

(require 'cl-lib)
(require 'magit-section)
(require 'dbear-faces)
(require 'dbear-error)

;;; Customization

(defgroup dbear-explain nil
  "DBear query plan visualization settings."
  :group 'dbear
  :prefix "dbear-explain-")

(defcustom dbear-explain-show-costs t
  "Whether to show cost estimates in the plan tree."
  :type 'boolean
  :group 'dbear-explain)

(defcustom dbear-explain-show-timing t
  "Whether to show timing information (when available)."
  :type 'boolean
  :group 'dbear-explain)

(defcustom dbear-explain-highlight-expensive t
  "Whether to highlight expensive operations."
  :type 'boolean
  :group 'dbear-explain)

(defcustom dbear-explain-expensive-threshold 1000
  "Cost threshold above which operations are considered expensive."
  :type 'number
  :group 'dbear-explain)

;;; Faces

(defface dbear-explain-node-type
  '((t :inherit font-lock-function-name-face :weight bold))
  "Face for plan node types (e.g., Seq Scan, Index Scan)."
  :group 'dbear-explain)

(defface dbear-explain-relation
  '((t :inherit font-lock-type-face))
  "Face for relation/table names in plan."
  :group 'dbear-explain)

(defface dbear-explain-cost
  '((t :inherit font-lock-comment-face))
  "Face for cost estimates."
  :group 'dbear-explain)

(defface dbear-explain-expensive
  '((t :inherit error :weight bold))
  "Face for expensive operations."
  :group 'dbear-explain)

(defface dbear-explain-timing
  '((t :inherit font-lock-constant-face))
  "Face for timing information."
  :group 'dbear-explain)

(defface dbear-explain-rows
  '((t :inherit font-lock-number-face))
  "Face for row count estimates."
  :group 'dbear-explain)

(defface dbear-explain-filter
  '((t :inherit font-lock-string-face))
  "Face for filter conditions."
  :group 'dbear-explain)

(defface dbear-explain-index
  '((t :inherit font-lock-variable-name-face))
  "Face for index names."
  :group 'dbear-explain)

;;; Data Structures

(cl-defstruct (dbear-plan-node (:constructor dbear-plan-node-create))
  "A node in the query execution plan tree."
  (type nil :documentation "Node type (e.g., \\=`Seq Scan\\=', \\=`Hash Join\\=')")
  (relation nil :documentation "Table/relation name if applicable")
  (alias nil :documentation "Table alias if applicable")
  (index nil :documentation "Index name if applicable")
  (cost-startup nil :documentation "Startup cost estimate")
  (cost-total nil :documentation "Total cost estimate")
  (rows nil :documentation "Estimated row count")
  (width nil :documentation "Estimated row width")
  (actual-time-start nil :documentation "Actual startup time (ANALYZE)")
  (actual-time-total nil :documentation "Actual total time (ANALYZE)")
  (actual-rows nil :documentation "Actual row count (ANALYZE)")
  (actual-loops nil :documentation "Number of loops (ANALYZE)")
  (filter nil :documentation "Filter condition")
  (join-type nil :documentation "Join type if applicable")
  (sort-key nil :documentation "Sort key if applicable")
  (children nil :documentation "Child nodes")
  (extra nil :documentation "Additional properties as alist"))

;;; Mode Definition

(defvar dbear-explain-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map magit-section-mode-map)
    (define-key map (kbd "TAB") #'magit-section-toggle)
    (define-key map (kbd "RET") #'dbear-explain-show-details)
    (define-key map "g" #'dbear-explain-refresh)
    (define-key map "q" #'quit-window)
    (define-key map "c" #'dbear-explain-copy-plan)
    (define-key map "?" #'dbear-explain-help)
    (define-key map "b" #'dbear-explain-goto-source)
    (define-key map "H" #'dbear-explain-go-home)
    (define-key map "j" #'magit-section-forward)
    (define-key map "k" #'magit-section-backward)
    map)
  "Keymap for DBear explain mode.")

(define-derived-mode dbear-explain-mode magit-section-mode "DBear-Explain"
  "Major mode for viewing query execution plans.

\\{dbear-explain-mode-map}"
  :group 'dbear-explain
  (setq-local truncate-lines t)
  (setq-local buffer-read-only t)
  (setq-local mode-line-format '(:eval (dbear-explain--mode-line))))

;;; Variables

(defvar-local dbear-explain--sql nil
  "The SQL query being explained.")

(defvar-local dbear-explain--connection-id nil
  "Connection ID for this explain buffer.")

(defvar-local dbear-explain--driver nil
  "Database driver type.")

(defvar-local dbear-explain--raw-output nil
  "Raw EXPLAIN output for reference.")

(defvar-local dbear-explain--plan-tree nil
  "Parsed plan tree.")

(defvar-local dbear-explain--source-buffer nil
  "Buffer that originated this explain result.")

;;; Mode Line

(defun dbear-explain--mode-line ()
  "Generate mode-line for explain buffer."
  (let* ((conn-id (or dbear-explain--connection-id "?"))
         (driver (or dbear-explain--driver "?"))
         (sql dbear-explain--sql)
         (sql-summary (if (and sql (> (length sql) 40))
                          (concat (substring sql 0 40) "...")
                        (or sql ""))))
    (format " DBear-Explain  [%s]  %s  %s"
            (upcase driver) conn-id
            (propertize sql-summary 'face 'font-lock-comment-face))))

;;; Section Classes

(defclass dbear-explain-root-section (magit-section) ()
  "Section for the root of the explain plan.")

(defclass dbear-explain-node-section (magit-section)
  ((node :initarg :node :documentation "The plan node"))
  "Section for a plan node.")

(defclass dbear-explain-info-section (magit-section) ()
  "Section for additional plan information.")

;;; Public API

(defvar dbear-explain--buffer-counter 0
  "Counter for explain buffer names.")

(cl-defun dbear-explain-display (columns rows &key sql connection-id driver source-buffer)
  "Display EXPLAIN results with COLUMNS and ROWS.
SQL is the original query.
CONNECTION-ID is the connection used.
DRIVER is the database driver type.
SOURCE-BUFFER is the buffer that originated this explain request."
  (let* ((buf-name (format "*DBear Explain %d*"
                           (cl-incf dbear-explain--buffer-counter)))
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (dbear-explain-mode)
        ;; Store metadata
        (setq dbear-explain--sql sql)
        (setq dbear-explain--connection-id connection-id)
        (setq dbear-explain--driver (or driver "generic"))
        (setq dbear-explain--raw-output (list :columns columns :rows rows))
        (setq dbear-explain--source-buffer source-buffer)
        ;; Parse and render
        (setq dbear-explain--plan-tree
              (dbear-explain--parse-output columns rows driver))
        (dbear-explain--render)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)
    buf))

;;; Parsing

(defun dbear-explain--parse-output (columns rows driver)
  "Parse EXPLAIN output with COLUMNS and ROWS for DRIVER."
  (pcase driver
    ((or "postgresql" "postgres" "cockroachdb" "yugabytedb" "greenplum"
         "timescaledb" "redshift")
     (dbear-explain--parse-postgresql columns rows))
    ((or "mysql" "mariadb" "tidb")
     (dbear-explain--parse-mysql columns rows))
    ((or "sqlite" "libsql")
     (dbear-explain--parse-sqlite columns rows))
    ((pred (lambda (d) (string-match-p "mssql\\|sqlserver\\|sybase" (or d ""))))
     (dbear-explain--parse-mssql
      (mapconcat (lambda (row)
                   (if (listp row) (car row) (aref row 0)))
                 rows "\n")))
    ((pred (lambda (d) (string-match-p "oracle" (or d ""))))
     (dbear-explain--parse-oracle
      (mapconcat (lambda (row)
                   (if (listp row) (car row) (aref row 0)))
                 rows "\n")))
    (_
     (dbear-explain--parse-generic columns rows))))

(defun dbear-explain--parse-postgresql (_columns rows)
  "Parse PostgreSQL EXPLAIN output (auto-detecting FORMAT JSON or text)."
  (let* ((lines (mapcar (lambda (row)
                          (if (listp row) (car row) (aref row 0)))
                        rows))
         (joined (string-trim (mapconcat (lambda (l) (or l "")) lines "\n"))))
    (if (string-prefix-p "[" joined)
        (dbear-explain-parse-json joined)
      (dbear-explain--parse-postgresql-text lines))))

(defun dbear-explain--parse-postgresql-text (lines)
  "Parse PostgreSQL text-format EXPLAIN output from LINES."
  (let ((root nil)
        (stack nil)  ; Stack of (indent . node) pairs
        (_current-indent -1)
        (planning-time nil)
        (execution-time nil))
    (dolist (line lines)
      (when (and line (not (string-empty-p (string-trim line))))
        (let* ((indent (dbear-explain--count-leading-spaces line))
               (content (string-trim line))
               (node (dbear-explain--parse-pg-line content)))
          (cond
           (node
            ;; Pop stack until we find parent
            (while (and stack (>= (caar stack) indent))
              (pop stack))
            ;; Add as child to parent or set as root
            (if stack
                (let ((parent (cdar stack)))
                  (setf (dbear-plan-node-children parent)
                        (append (dbear-plan-node-children parent) (list node))))
              (setq root node))
            ;; Push current node
            (push (cons indent node) stack))
           ;; Info line: attach to the most recent node on the stack
           (stack
            (let ((current-node (cdar stack)))
              (cond
               ;; Filter line
               ((string-match "^Filter:\\s-*\\(.+\\)" content)
                (setf (dbear-plan-node-filter current-node)
                      (match-string 1 content)))
               ;; Sort key
               ((string-match "^Sort Key:\\s-*\\(.+\\)" content)
                (setf (dbear-plan-node-sort-key current-node)
                      (match-string 1 content)))
               ;; Planning Time (top-level metric)
               ((string-match "^Planning Time:\\s-*\\(.+\\)" content)
                (setq planning-time (match-string 1 content)))
               ;; Execution Time (top-level metric)
               ((string-match "^Execution Time:\\s-*\\(.+\\)" content)
                (setq execution-time (match-string 1 content)))
               ;; Rows Removed by Filter and other info -> store in extra
               ((string-match "^\\([A-Za-z][A-Za-z ]*\\):\\s-*\\(.+\\)" content)
                (push (cons (match-string 1 content)
                            (match-string 2 content))
                      (dbear-plan-node-extra current-node))))))))))
    ;; Attach planning/execution times to root node's extra
    (when root
      (when execution-time
        (push (cons "Execution Time" execution-time)
              (dbear-plan-node-extra root)))
      (when planning-time
        (push (cons "Planning Time" planning-time)
              (dbear-plan-node-extra root))))
    root))

(defun dbear-explain--count-leading-spaces (line)
  "Count leading spaces in LINE, treating `->' as indent marker."
  (if (string-match "^\\([ \t]*\\)\\(?:->\\([ \t]*\\)\\)?" line)
      (+ (length (match-string 1 line))
         (length (or (match-string 2 line) "")))
    0))

(defun dbear-explain--parse-pg-line (line)
  "Parse a single PostgreSQL EXPLAIN line."
  ;; Examples:
  ;; "Seq Scan on users  (cost=0.00..35.50 rows=2550 width=36)"
  ;; "->  Index Scan using users_pkey on users  (cost=0.29..8.30 rows=1 width=36)"
  ;; "      Filter: (age > 30)"
  (let ((trimmed (string-trim line)))
    (cond
     ;; Filter and info lines -- return nil; handled by the text parser
     ((string-match "^[A-Za-z][A-Za-z ]*:\\s-*.+" trimmed)
      nil)
     ;; Plan node line
     ((string-match
       (concat "^\\(?:->\\s-*\\)?"
               "\\([A-Za-z][A-Za-z0-9 ]*?\\)"  ; Node type (non-greedy)
               "\\(?:\\s-+using\\s-+\\([^ ()]+\\)\\)?"  ; Optional index
               "\\(?:\\s-+on\\s-+\\([^ ()]+\\)\\(?:\\s-+\\([^ ()]+\\)\\)?\\)?" ; Optional relation & alias
               "\\(?:\\s-*(cost=\\([0-9.]+\\)\\.\\.\\([0-9.]+\\)"
               "\\s-+rows=\\([0-9]+\\)"
               "\\s-+width=\\([0-9]+\\))\\)?"
               "\\(?:\\s-*(actual time=\\([0-9.]+\\)\\.\\.\\([0-9.]+\\)"
               "\\s-+rows=\\([0-9]+\\)"
               "\\s-+loops=\\([0-9]+\\))\\)?"
               "\\s-*$")
       trimmed)
      (dbear-plan-node-create
       :type (string-trim (match-string 1 trimmed))
       :index (match-string 2 trimmed)
       :relation (match-string 3 trimmed)
       :alias (match-string 4 trimmed)
       :cost-startup (when (match-string 5 trimmed)
                       (string-to-number (match-string 5 trimmed)))
       :cost-total (when (match-string 6 trimmed)
                     (string-to-number (match-string 6 trimmed)))
       :rows (when (match-string 7 trimmed)
               (string-to-number (match-string 7 trimmed)))
       :width (when (match-string 8 trimmed)
                (string-to-number (match-string 8 trimmed)))
       :actual-time-start (when (match-string 9 trimmed)
                            (string-to-number (match-string 9 trimmed)))
       :actual-time-total (when (match-string 10 trimmed)
                            (string-to-number (match-string 10 trimmed)))
       :actual-rows (when (match-string 11 trimmed)
                      (string-to-number (match-string 11 trimmed)))
       :actual-loops (when (match-string 12 trimmed)
                       (string-to-number (match-string 12 trimmed)))))
     (t nil))))

(defun dbear-explain--parse-mysql (columns rows)
  "Parse MySQL EXPLAIN output (auto-detecting FORMAT=JSON or tabular rows)."
  (let* ((first-cell (when (and rows (= (length columns) 1))
                       (let ((r (car rows)))
                         (if (listp r) (car r) (aref r 0)))))
         (trimmed (when (stringp first-cell) (string-trim first-cell))))
    (if (and trimmed (string-prefix-p "{" trimmed))
        (dbear-explain-parse-json trimmed)
      (let ((col-names (mapcar (lambda (c)
                                 (downcase (if (stringp c) c (alist-get 'name c))))
                               columns))
            (nodes nil))
        (dolist (row rows)
          (let* ((row-list (if (listp row) row (append row nil)))
                 (get-col (lambda (name)
                            (let ((idx (cl-position name col-names :test #'string=)))
                              (when idx (nth idx row-list)))))
                 (node (dbear-plan-node-create
                        :type (or (funcall get-col "select_type") "SIMPLE")
                        :relation (funcall get-col "table")
                        :index (funcall get-col "key")
                        :rows (let ((r (funcall get-col "rows")))
                                (when r (if (numberp r) r (string-to-number r))))
                        :extra (list
                                (cons 'id (funcall get-col "id"))
                                (cons 'access-type (funcall get-col "type"))
                                (cons 'possible-keys (funcall get-col "possible_keys"))
                                (cons 'key-len (funcall get-col "key_len"))
                                (cons 'ref (funcall get-col "ref"))
                                (cons 'filtered (funcall get-col "filtered"))
                                (cons 'extra (funcall get-col "extra"))))))
            (push node nodes)))
        ;; Return as a single root with children
        (if (= (length nodes) 1)
            (car nodes)
          (dbear-plan-node-create
           :type "Query Plan"
           :children (nreverse nodes)))))))

(defun dbear-explain--parse-sqlite (columns rows)
  "Parse SQLite EXPLAIN QUERY PLAN output."
  ;; SQLite EXPLAIN QUERY PLAN returns:
  ;; id, parent, notused, detail
  (let ((col-names (mapcar (lambda (c)
                             (downcase (if (stringp c) c (alist-get 'name c))))
                           columns))
        (nodes-by-id (make-hash-table :test 'equal))
        (ordered-nodes nil)
        (roots nil))
    ;; First pass: create all nodes
    (dolist (row rows)
      (let* ((row-list (if (listp row) row (append row nil)))
             (get-col (lambda (name)
                        (let ((idx (cl-position name col-names :test #'string=)))
                          (when idx (nth idx row-list)))))
             (id (funcall get-col "id"))
             (parent-id (funcall get-col "parent"))
             (detail (funcall get-col "detail"))
             (node (dbear-explain--parse-sqlite-detail detail)))
        (puthash id node nodes-by-id)
        (setf (dbear-plan-node-extra node)
              (list (cons 'id id) (cons 'parent-id parent-id)))
        (push node ordered-nodes)))
    ;; Second pass: build tree preserving row order
    (dolist (node (nreverse ordered-nodes))
      (let* ((id (alist-get 'id (dbear-plan-node-extra node)))
             (parent-id (alist-get 'parent-id (dbear-plan-node-extra node)))
             (parent (when (and parent-id (not (equal parent-id id))
                                (not (equal parent-id 0)))
                       (gethash parent-id nodes-by-id))))
        (if parent
            (setf (dbear-plan-node-children parent)
                  (append (dbear-plan-node-children parent) (list node)))
          (push node roots))))
    (setq roots (nreverse roots))
    (cond
     ((= (length roots) 1) (car roots))
     (roots (dbear-plan-node-create :type "Query Plan" :children roots))
     (t nil))))

(defun dbear-explain--parse-sqlite-detail (detail)
  "Parse SQLite EXPLAIN QUERY PLAN detail string."
  ;; Examples:
  ;; "SCAN users"
  ;; "SEARCH users USING INDEX idx_users_name (name=?)"
  ;; "USE TEMP B-TREE FOR ORDER BY"
  (cond
   ((string-match "^SCAN\\s-+\\([^ ]+\\)" detail)
    (dbear-plan-node-create
     :type "Table Scan"
     :relation (match-string 1 detail)))
   ((string-match "^SEARCH\\s-+\\([^ ]+\\)\\s-+USING\\s-+\\(?:COVERING\\s-+\\)?INDEX\\s-+\\([^ ]+\\)" detail)
    (dbear-plan-node-create
     :type "Index Search"
     :relation (match-string 1 detail)
     :index (match-string 2 detail)))
   ((string-match "^USE TEMP B-TREE FOR\\s-+\\(.+\\)" detail)
    (dbear-plan-node-create
     :type "Temp B-Tree"
     :extra (list (cons 'purpose (match-string 1 detail)))))
   (t
    (dbear-plan-node-create
     :type detail))))

(defun dbear-explain--parse-generic (_columns rows)
  "Parse generic EXPLAIN output as a simple list."
  (let ((nodes nil))
    (dolist (row rows)
      (let* ((row-list (if (listp row) row (append row nil)))
             (detail (mapconcat (lambda (v) (format "%s" (or v "")))
                                row-list " | ")))
        (push (dbear-plan-node-create :type detail) nodes)))
    (if (= (length nodes) 1)
        (car nodes)
      (dbear-plan-node-create
       :type "Query Plan"
       :children (nreverse nodes)))))

(defun dbear-explain--parse-mssql (output)
  "Parse SQL Server SHOWPLAN_TEXT output into plan nodes.
OUTPUT is the raw text with lines separated by newlines.
Each plan line starts with optional pipe/space chars followed by
|-- and the node description.  Tree depth is derived from the
prefix length before |--."
  (let ((lines (split-string output "\n" t))
        (nodes nil))
    (dolist (line lines)
      (when (string-match "^\\([ |]*\\)|--\\(.*\\)" line)
        (let* ((indent (length (match-string 1 line)))
               (content (match-string 2 line))
               (node-type (if (string-match "\\([A-Za-z][A-Za-z ]*[A-Za-z]\\)(" content)
                              (string-trim (match-string 1 content))
                            (string-trim content)))
               (details (if (string-match "(\\(.*\\))" content)
                            (match-string 1 content)
                          ""))
               (node (dbear-plan-node-create
                      :type node-type
                      :extra (list (cons 'details details)
                                   (cons 'indent indent)))))
          (push node nodes))))
    (let ((flat (nreverse nodes)))
      (if (null flat)
          (dbear-plan-node-create :type "Query Plan")
        (if (= (length flat) 1)
            (car flat)
          ;; Build tree from indentation: root is the first node; nodes at
          ;; greater indent become children of the nearest shallower ancestor.
          (let* ((root (car flat))
                 (stack (list (cons (alist-get 'indent
                                               (dbear-plan-node-extra root)
                                               0)
                                    root))))
            (dolist (node (cdr flat))
              (let ((node-indent (alist-get 'indent
                                            (dbear-plan-node-extra node)
                                            0)))
                ;; Pop until we find a node strictly shallower than current
                (while (and (cdr stack)
                            (>= (caar stack) node-indent))
                  (pop stack))
                ;; Attach as child of stack top
                (let ((parent (cdar stack)))
                  (setf (dbear-plan-node-children parent)
                        (append (dbear-plan-node-children parent) (list node))))
                (push (cons node-indent node) stack)))
            root))))))

(defun dbear-explain--parse-oracle (output)
  "Parse Oracle DBMS_XPLAN.DISPLAY tabular output into plan nodes.
OUTPUT is the raw text.  The function detects the header row containing
\"Id\" and \"Operation\", then parses subsequent data rows.  Leading spaces
in the Operation column encode tree depth (2 spaces per level)."
  (let ((lines (split-string output "\n" t))
        (nodes nil)
        (in-table nil)
        (finished nil))
    (dolist (line lines)
      (unless finished
        (cond
         ;; Detect table header
         ((string-match-p "| Id.*| Operation" line)
          (setq in-table t))
         ;; Data rows: may start with |* (predicate) or | (normal)
         ((and in-table
               (string-match
                "|\\(\\*\\)?\\s-*\\([0-9]+\\)\\s-*|\\s-*\\(.*?\\)\\s-*|\\s-*\\(.*?\\)\\s-*|\\s-*\\(.*?\\)\\s-*|\\s-*\\(.*?\\)\\s-*|\\s-*\\(.*?\\)\\s-*|\\s-*\\(.*?\\)\\s-*|"
                line))
          (let* ((predicate-p (and (match-string 1 line) t))
                 (id (string-to-number (match-string 2 line)))
                 (operation (match-string 3 line))
                 (name (string-trim (match-string 4 line)))
                 (rows (string-trim (match-string 5 line)))
                 (bytes (string-trim (match-string 6 line)))
                 (cost (string-trim (match-string 7 line)))
                 (time-str (string-trim (match-string 8 line)))
                 ;; Depth from leading spaces (2 spaces per level)
                 (depth (if (string-match "^\\( +\\)" operation)
                            (/ (length (match-string 1 operation)) 2)
                          0))
                 (op-name (string-trim operation))
                 (node (dbear-plan-node-create
                        :type op-name
                        :relation (unless (string-empty-p name) name)
                        :extra (delq nil
                                     (list
                                      (cons 'oracle-id id)
                                      (cons 'depth depth)
                                      (when predicate-p '(predicate . t))
                                      (unless (string-empty-p rows)
                                        (cons 'rows rows))
                                      (unless (string-empty-p bytes)
                                        (cons 'bytes bytes))
                                      (unless (string-empty-p cost)
                                        (cons 'cost cost))
                                      (unless (string-empty-p time-str)
                                        (cons 'time time-str)))))))
            (push node nodes)))
         ;; Separator line after data ends the table
         ((and in-table (string-match-p "^-" line) nodes)
          (setq in-table nil
                finished t)))))
    (let ((flat (nreverse nodes)))
      (if (null flat)
          (dbear-plan-node-create :type "Query Plan")
        (if (= (length flat) 1)
            (car flat)
          ;; Build tree using depth stored in extra
          (let* ((root (car flat))
                 (stack (list (cons (alist-get 'depth
                                               (dbear-plan-node-extra root)
                                               0)
                                    root))))
            (dolist (node (cdr flat))
              (let ((node-depth (alist-get 'depth
                                           (dbear-plan-node-extra node)
                                           0)))
                (while (and (cdr stack)
                            (>= (caar stack) node-depth))
                  (pop stack))
                (let ((parent (cdar stack)))
                  (setf (dbear-plan-node-children parent)
                        (append (dbear-plan-node-children parent) (list node))))
                (push (cons node-depth node) stack)))
            root))))))

;;; Rendering

(defun dbear-explain--render ()
  "Render the explain plan."
  (let ((inhibit-read-only t))
    (erase-buffer)
    ;; Header
    (insert (propertize "Query Execution Plan\n" 'face 'dbear-title))
    (insert (propertize (make-string 50 ?─) 'face 'dbear-info))
    (insert "\n\n")
    ;; SQL
    (when dbear-explain--sql
      (insert (propertize "SQL: " 'face 'bold))
      (insert (propertize
               (truncate-string-to-width
                (replace-regexp-in-string "[\n\r]+" " " dbear-explain--sql)
                70 nil nil "...")
               'face 'font-lock-string-face))
      (insert "\n\n"))
    ;; Plan tree
    (if dbear-explain--plan-tree
        (magit-insert-section (dbear-explain-root-section)
          (dbear-explain--render-node dbear-explain--plan-tree 0))
      (insert (propertize "No plan data available.\n" 'face 'dbear-info)))
    ;; Footer
    (insert "\n")
    (insert (propertize (make-string 50 ?─) 'face 'dbear-info))
    (insert "\n")
    (insert (propertize "[TAB]Toggle [RET]Details [j/k]Navigate [c]Copy [g]Refresh [b]Back [H]Home [q]Quit\n"
                        'face 'dbear-info))
    (goto-char (point-min))))

(defun dbear-explain--render-node (node depth)
  "Render plan NODE at DEPTH level."
  (when node
    (let* ((type (dbear-plan-node-type node))
           (relation (dbear-plan-node-relation node))
           (index (dbear-plan-node-index node))
           (cost (dbear-plan-node-cost-total node))
           (rows (dbear-plan-node-rows node))
           (actual-time (dbear-plan-node-actual-time-total node))
           (actual-rows (dbear-plan-node-actual-rows node))
           (expensive (and dbear-explain-highlight-expensive
                           cost
                           (> cost dbear-explain-expensive-threshold)))
           (indent (make-string (* depth 2) ?\s))
           (arrow (if (> depth 0) "→ " "")))
      (magit-insert-section (dbear-explain-node-section node)
        ;; Node type
        (insert indent arrow)
        (insert (propertize type
                            'face (if expensive
                                      'dbear-explain-expensive
                                    'dbear-explain-node-type)))
        ;; Relation/table
        (when relation
          (insert " on ")
          (insert (propertize relation 'face 'dbear-explain-relation)))
        ;; Index
        (when index
          (insert " using ")
          (insert (propertize index 'face 'dbear-explain-index)))
        ;; Cost
        (when (and dbear-explain-show-costs cost)
          (insert "  ")
          (insert (propertize (format "(cost=%.2f" cost)
                              'face (if expensive
                                        'dbear-explain-expensive
                                      'dbear-explain-cost)))
          (when rows
            (insert (propertize (format " rows=%d" rows)
                                'face 'dbear-explain-rows)))
          (insert (propertize ")" 'face 'dbear-explain-cost)))
        ;; Actual timing (ANALYZE)
        (when (and dbear-explain-show-timing actual-time)
          (insert "  ")
          (insert (propertize (format "[actual=%.3fms" actual-time)
                              'face 'dbear-explain-timing))
          (when actual-rows
            (insert (propertize (format " rows=%d" actual-rows)
                                'face 'dbear-explain-timing)))
          (insert (propertize "]" 'face 'dbear-explain-timing)))
        (insert "\n")
        ;; Filter condition
        (when (dbear-plan-node-filter node)
          (insert indent "  ")
          (insert (propertize "Filter: " 'face 'font-lock-keyword-face))
          (insert (propertize (dbear-plan-node-filter node) 'face 'font-lock-string-face))
          (insert "\n"))
        ;; Sort key
        (when (dbear-plan-node-sort-key node)
          (insert indent "  ")
          (insert (propertize "Sort Key: " 'face 'font-lock-keyword-face))
          (insert (propertize (dbear-plan-node-sort-key node) 'face 'font-lock-string-face))
          (insert "\n"))
        ;; Oracle metadata: rows / bytes / cost / time stored in extra alist
        (let ((oracle-rows  (alist-get 'rows  (dbear-plan-node-extra node)))
              (oracle-bytes (alist-get 'bytes (dbear-plan-node-extra node)))
              (oracle-cost  (alist-get 'cost  (dbear-plan-node-extra node)))
              (oracle-time  (alist-get 'time  (dbear-plan-node-extra node))))
          (when (or oracle-rows oracle-bytes oracle-cost oracle-time)
            (insert indent "  ")
            (when oracle-rows
              (insert (propertize (format "rows=%s " oracle-rows)
                                  'face 'dbear-explain-rows)))
            (when oracle-bytes
              (insert (propertize (format "bytes=%s " oracle-bytes)
                                  'face 'dbear-explain-cost)))
            (when oracle-cost
              (insert (propertize (format "cost=%s " oracle-cost)
                                  'face 'dbear-explain-cost)))
            (when oracle-time
              (insert (propertize (format "[%s]" oracle-time)
                                  'face 'dbear-explain-timing)))
            (insert "\n")))
        ;; Extra info (Rows Removed, Planning Time, Execution Time, etc.)
        ;; Skip internal Oracle/MSSQL tracking keys used for tree building
        (dolist (info (dbear-plan-node-extra node))
          (unless (memq (car info) '(oracle-id depth predicate rows bytes cost time
                                     details indent))
            (insert indent "  ")
            (insert (propertize (format "%s: " (car info)) 'face 'font-lock-keyword-face))
            (insert (propertize (format "%s" (cdr info)) 'face 'dbear-info))
            (insert "\n")))
        ;; Children
        (dolist (child (dbear-plan-node-children node))
          (dbear-explain--render-node child (1+ depth)))))))

;;; Commands

(defun dbear-explain-show-details ()
  "Show details for the current plan node."
  (interactive)
  (when-let* ((section (magit-current-section))
              (node (and (cl-typep section 'dbear-explain-node-section)
                         (oref section node))))
    (let ((buf (get-buffer-create "*DBear Plan Node Details*")))
      (with-current-buffer buf
        (let ((inhibit-read-only t))
          (erase-buffer)
          (insert (propertize "Plan Node Details\n\n" 'face 'dbear-title))
          (insert (format "Type: %s\n" (or (dbear-plan-node-type node) "N/A")))
          (when (dbear-plan-node-relation node)
            (insert (format "Relation: %s\n" (dbear-plan-node-relation node))))
          (when (dbear-plan-node-alias node)
            (insert (format "Alias: %s\n" (dbear-plan-node-alias node))))
          (when (dbear-plan-node-index node)
            (insert (format "Index: %s\n" (dbear-plan-node-index node))))
          (insert "\n")
          (insert (propertize "Cost Estimates:\n" 'face 'bold))
          (insert (format "  Startup Cost: %s\n"
                          (or (dbear-plan-node-cost-startup node) "N/A")))
          (insert (format "  Total Cost: %s\n"
                          (or (dbear-plan-node-cost-total node) "N/A")))
          (insert (format "  Estimated Rows: %s\n"
                          (or (dbear-plan-node-rows node) "N/A")))
          (insert (format "  Row Width: %s\n"
                          (or (dbear-plan-node-width node) "N/A")))
          (when (dbear-plan-node-actual-time-total node)
            (insert "\n")
            (insert (propertize "Actual (ANALYZE):\n" 'face 'bold))
            (insert (format "  Startup Time: %s ms\n"
                            (or (dbear-plan-node-actual-time-start node) "N/A")))
            (insert (format "  Total Time: %s ms\n"
                            (dbear-plan-node-actual-time-total node)))
            (insert (format "  Actual Rows: %s\n"
                            (or (dbear-plan-node-actual-rows node) "N/A")))
            (insert (format "  Loops: %s\n"
                            (or (dbear-plan-node-actual-loops node) "N/A"))))
          (when (dbear-plan-node-filter node)
            (insert "\n")
            (insert (propertize "Filter:\n" 'face 'bold))
            (insert (format "  %s\n" (dbear-plan-node-filter node))))
          (when (dbear-plan-node-extra node)
            (insert "\n")
            (insert (propertize "Additional Info:\n" 'face 'bold))
            (dolist (item (dbear-plan-node-extra node))
              (insert (format "  %s: %s\n" (car item) (cdr item)))))
          (goto-char (point-min)))
        (special-mode))
      (pop-to-buffer buf))))

(defun dbear-explain--strip-explain-prefix (sql)
  "Strip leading EXPLAIN [options] [ANALYZE] ... prefix from SQL to inspect inner query."
  (let ((s (string-trim (or sql "")))
        (case-fold-search t))
    (when (string-match "\\`EXPLAIN\\b\\s-*" s)
      (setq s (substring s (match-end 0)))
      ;; Optional parenthesized option list: EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) ...
      (when (string-prefix-p "(" s)
        (let ((depth 0)
              (i 0)
              (len (length s)))
          (while (< i len)
            (let ((ch (aref s i)))
              (cond
               ((= ch ?\() (setq depth (1+ depth)))
               ((= ch ?\))
                (setq depth (1- depth))
                (when (<= depth 0)
                  (setq s (string-trim-left (substring s (1+ i)))
                        i len)))))
            (setq i (1+ i)))))
      ;; Optional keyword flags: ANALYZE, VERBOSE, QUERY PLAN, FORMAT JSON/TEXT/XML/YAML, etc.
      (while (string-match
              "\\`\\(?:ANALYZE\\|ANALYSE\\|VERBOSE\\|QUERY\\s-+PLAN\\|EXTENDED\\|PARTITIONS\\|FORMAT\\s-*=?\\s-*[A-Za-z0-9_]+\\)\\b\\s-*"
              s)
        (setq s (substring s (match-end 0)))))
    s))

(defun dbear-explain-refresh ()
  "Re-run EXPLAIN and refresh the display.
Blocks refreshing EXPLAIN ANALYZE on non-read-only or state-mutating SQL and
enforces `dbear-safety-check-execution' before re-executing."
  (interactive)
  (unless (and dbear-explain--connection-id dbear-explain--sql)
    (user-error "No connection or SQL available for refresh"))
  (let* ((explain-sql (if (let ((case-fold-search t))
                            (string-match-p "\\`\\s-*EXPLAIN\\b" dbear-explain--sql))
                          dbear-explain--sql
                        (format "EXPLAIN %s" dbear-explain--sql)))
         (conn-id dbear-explain--connection-id)
         (driver dbear-explain--driver)
         (buf (current-buffer)))
    (require 'dbear-safety)
    (let* ((stripped (upcase (dbear-safety--strip-comments-and-strings explain-sql)))
           (has-analyze (string-match-p "\\bANALY[SZ]E\\b" stripped)))
      (when has-analyze
        (let ((inner-sql (dbear-explain--strip-explain-prefix stripped)))
          (unless (and (eq (dbear-safety-classify-sql explain-sql) 'read)
                       (eq (dbear-safety-classify-sql inner-sql) 'read))
            (user-error "Refusing to refresh EXPLAIN ANALYZE on non-read-only SQL (could repeat data mutations)"))
          (require 'dbear-result)
          (let ((bad-fn (dlet ((dbear-result--connection-id conn-id))
                          (dbear-result--watch-unsafe-call
                           (dbear-explain--strip-explain-prefix explain-sql)))))
            (when bad-fn
              (user-error "Refusing to refresh EXPLAIN ANALYZE: invokes non-allowlisted function `%s' (could mutate state)"
                          bad-fn))))))
    (dbear-safety-check-execution conn-id explain-sql)
    (message "Re-running EXPLAIN...")
    (require 'dbear-session)
    (dbear-session-execute
     conn-id explain-sql
     :buffer buf
     :callback (lambda (response)
                 (let* ((data (alist-get 'data response))
                        (qr (or (alist-get 'query_result data) data response))
                        (columns (alist-get 'columns qr))
                        (rows (alist-get 'rows qr)))
                   (when (buffer-live-p buf)
                     (with-current-buffer buf
                       (if (null rows)
                           (message "EXPLAIN refresh returned no plan rows; keeping previous plan")
                         (let ((parsed (dbear-explain--parse-output columns rows driver)))
                           (if (null parsed)
                               (message "Failed to parse refreshed EXPLAIN plan; keeping previous plan")
                             (setq dbear-explain--raw-output
                                   (list :columns columns :rows rows))
                             (setq dbear-explain--plan-tree parsed)
                             (dbear-explain--render)
                             (message "EXPLAIN refreshed"))))))))
     :error-callback (lambda (err)
                       (dbear-error-handle err "EXPLAIN refresh")))))

(defun dbear-explain-copy-plan ()
  "Copy the plan text to the kill ring."
  (interactive)
  (let ((text (buffer-substring-no-properties (point-min) (point-max))))
    (kill-new text)
    (message "Plan copied to kill ring")))

(defun dbear-explain-help ()
  "Show help for explain mode."
  (interactive)
  (with-help-window "*DBear Explain Help*"
    (princ "DBear Query Execution Plan Viewer\n\n")
    (princ "Navigation\n")
    (princ "  TAB          Toggle section expand/collapse\n")
    (princ "  RET          Show detailed node properties\n")
    (princ "  j            Next section\n")
    (princ "  k            Previous section\n\n")
    (princ "Actions\n")
    (princ "  g            Re-run EXPLAIN and refresh\n")
    (princ "  c            Copy plan text to kill ring\n")
    (princ "  b            Go back to source query buffer\n")
    (princ "  H            Go to DBear home screen\n\n")
    (princ "Other\n")
    (princ "  ?            Show this help\n")
    (princ "  q            Quit viewer\n")))

(defun dbear-explain-goto-source ()
  "Go back to the source query buffer."
  (interactive)
  (if (and dbear-explain--source-buffer
           (buffer-live-p dbear-explain--source-buffer))
      (progn
        (require 'dbear-layout)
        (dbear-layout-pop-to-buffer dbear-explain--source-buffer 'main dbear-explain--connection-id))
    (message "Source buffer no longer available")))

(defun dbear-explain-go-home ()
  "Navigate to DBear home screen."
  (interactive)
  (require 'dbear-home)
  (dbear-home))

;;; Integration with dbear-query

(defun dbear-explain--is-explain-result-p (sql)
  "Check if SQL is an EXPLAIN query."
  (string-match-p "^\\s-*EXPLAIN\\b" sql))

(defun dbear-explain-maybe-display (columns rows sql connection-id driver)
  "Display EXPLAIN results if SQL is an EXPLAIN query.
Returns non-nil if displayed as explain, nil otherwise."
  (when (dbear-explain--is-explain-result-p sql)
    (dbear-explain-display columns rows
                           :sql sql
                           :connection-id connection-id
                           :driver driver)
    t))

(defun dbear-explain--pg-json-node (obj)
  "Convert a PostgreSQL FORMAT JSON plan alist OBJ into a `dbear-plan-node'."
  (let* ((children-vec (alist-get 'Plans obj))
         (children (when children-vec
                     (mapcar #'dbear-explain--pg-json-node
                             (if (vectorp children-vec) (append children-vec nil) children-vec)))))
    (dbear-plan-node-create
     :type (or (alist-get 'Node\ Type obj) "Plan")
     :relation (alist-get 'Relation\ Name obj)
     :alias (alist-get 'Alias obj)
     :index (alist-get 'Index\ Name obj)
     :cost-startup (alist-get 'Startup\ Cost obj)
     :cost-total (alist-get 'Total\ Cost obj)
     :rows (alist-get 'Plan\ Rows obj)
     :width (alist-get 'Plan\ Width obj)
     :actual-time-start (alist-get 'Actual\ Startup\ Time obj)
     :actual-time-total (alist-get 'Actual\ Total\ Time obj)
     :actual-rows (alist-get 'Actual\ Rows obj)
     :actual-loops (alist-get 'Actual\ Loops obj)
     :filter (alist-get 'Filter obj)
     :children children)))

(defun dbear-explain--mysql-json-table (tbl)
  "Convert a MySQL EXPLAIN FORMAT=JSON `table' alist TBL to a `dbear-plan-node'."
  (let* ((cost-info (alist-get 'cost_info tbl))
         (cost-str (or (alist-get 'prefix_cost cost-info)
                       (alist-get 'read_cost cost-info)))
         (cost (when cost-str
                 (if (numberp cost-str) cost-str (string-to-number (format "%s" cost-str))))))
    (dbear-plan-node-create
     :type (format "MySQL %s" (or (alist-get 'access_type tbl) "SCAN"))
     :relation (alist-get 'table_name tbl)
     :index (alist-get 'key tbl)
     :cost-total cost
     :rows (alist-get 'rows_examined_per_scan tbl))))

(defun dbear-explain--mysql-json-block (qb)
  "Convert a MySQL EXPLAIN FORMAT=JSON `query_block' alist QB to a `dbear-plan-node'."
  (let* ((cost-info (alist-get 'cost_info qb))
         (qcost (alist-get 'query_cost cost-info))
         (cost (when qcost (if (numberp qcost) qcost (string-to-number (format "%s" qcost)))))
         (nested (alist-get 'nested_loop qb))
         (single-tbl (alist-get 'table qb))
         (children
          (cond
           (nested
            (mapcar (lambda (item)
                      (dbear-explain--mysql-json-table (or (alist-get 'table item) item)))
                    (if (vectorp nested) (append nested nil) nested)))
           (single-tbl
            (list (dbear-explain--mysql-json-table single-tbl)))
           (t nil))))
    (dbear-plan-node-create
     :type "Query Block"
     :cost-total cost
     :children children)))

(defun dbear-explain-parse-json (json-string)
  "Parse PostgreSQL or MySQL EXPLAIN FORMAT JSON string into a `dbear-plan-node'."
  (require 'json)
  (let* ((json-array-type 'list)
         (json-object-type 'alist)
         (parsed (json-read-from-string json-string))
         (top (if (and (listp parsed) (listp (car parsed)) (consp (caar parsed)))
                  (car parsed)
                parsed)))
    (cond
     ((alist-get 'query_block top)
      (dbear-explain--mysql-json-block (alist-get 'query_block top)))
     ((alist-get 'Plan top)
      (dbear-explain--pg-json-node (alist-get 'Plan top)))
     (t
      (dbear-explain--pg-json-node top)))))

(provide 'dbear-explain)
;;; dbear-explain.el ends here
