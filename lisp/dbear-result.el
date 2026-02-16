;;; dbear-result.el --- DBear Query Result Viewer -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, tools

;;; Commentary:
;;
;; This file implements the query result viewer using vtable.el (Emacs 29+).
;; It provides a tabular display of query results with sorting, filtering,
;; and lazy loading support.

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'vtable)
(require 'dbear-faces)

;;; Customization

(defgroup dbear-result nil
  "DBear result viewer settings."
  :group 'dbear
  :prefix "dbear-result-")

(defcustom dbear-result-max-column-width 50
  "Maximum column width in result display."
  :type 'integer
  :group 'dbear-result)

(defcustom dbear-result-min-column-width 5
  "Minimum column width in result display."
  :type 'integer
  :group 'dbear-result)

(defcustom dbear-result-null-string "NULL"
  "String to display for NULL values."
  :type 'string
  :group 'dbear-result)

(defcustom dbear-result-truncate-string "..."
  "String to append to truncated values."
  :type 'string
  :group 'dbear-result)

(defcustom dbear-result-page-size 100
  "Number of rows to display per page."
  :type 'integer
  :group 'dbear-result)

(defcustom dbear-result-large-dataset-threshold 5000
  "Number of rows above which to use optimized rendering.
For datasets larger than this, sorting will be limited to current page."
  :type 'integer
  :group 'dbear-result)

(defcustom dbear-result-enable-virtual-scroll nil
  "Whether to enable virtual scrolling for large datasets.
When enabled, only visible rows are rendered."
  :type 'boolean
  :group 'dbear-result)

;;; Variables

(defvar-local dbear-result--columns nil
  "Column definitions for the current result.")

(defvar-local dbear-result--rows nil
  "All rows in the current result.")

(defvar-local dbear-result--all-rows nil
  "Unfiltered rows in the current result.")

(defvar-local dbear-result--sql nil
  "The SQL query that produced this result.")

(defvar-local dbear-result--connection-id nil
  "Connection ID for this result.")

(defvar-local dbear-result--current-page 0
  "Current page number (0-indexed).")

(defvar-local dbear-result--vtable nil
  "The vtable object for this buffer.")

(defvar-local dbear-result--has-more nil
  "Whether there are more rows available from the backend.")

(defvar-local dbear-result--loading nil
  "Whether we are currently loading more rows.")

(defvar-local dbear-result--total-available nil
  "Total number of rows available (if known).")

(defvar-local dbear-result--filter-query nil
  "Current local filter query for rows.")

(defvar-local dbear-result--sort-state nil
  "Current sort state as (COLUMN . DIRECTION).
COLUMN is a zero-based column index and DIRECTION is one of
`ascend' or `descend'.")

(defvar-local dbear-result--column-width-overrides nil
  "Hash table of per-column width overrides.")

(defvar-local dbear-result--selection-start nil
  "Selection start as (ROW . COL), or nil.")

(defvar-local dbear-result--selection-end nil
  "Selection end as (ROW . COL), or nil.")

(defvar-local dbear-result--source-buffer nil
  "Buffer that originated this result (query editor or browser).")

(defvar-local dbear-result--source-table nil
  "Table name that produced this result, or nil for ad-hoc queries.")

;;; Mode Definition

(defvar dbear-result-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map vtable-map)
    ;; Navigation
    (define-key map "n" #'dbear-result-next-row)
    (define-key map "p" #'dbear-result-previous-row)
    (define-key map "j" #'dbear-result-next-row)
    (define-key map "k" #'dbear-result-previous-row)
    (define-key map (kbd "C-n") #'dbear-result-next-row)
    (define-key map (kbd "C-p") #'dbear-result-previous-row)
    (define-key map "h" #'dbear-result-previous-column)
    (define-key map "l" #'dbear-result-next-column)
    (define-key map (kbd "TAB") #'dbear-result-next-column)
    (define-key map (kbd "<backtab>") #'dbear-result-previous-column)
    (define-key map (kbd "M-<left>") #'dbear-result-previous-column)
    (define-key map (kbd "M-<right>") #'dbear-result-next-column)
    ;; Pagination
    (define-key map ">" #'dbear-result-next-page)
    (define-key map "<" #'dbear-result-previous-page)
    (define-key map (kbd "M-n") #'dbear-result-next-page)
    (define-key map (kbd "M-p") #'dbear-result-previous-page)
    ;; Actions
    (define-key map (kbd "RET") #'dbear-result-view-cell)
    (define-key map (kbd "SPC") #'dbear-result-view-cell)
    (define-key map "c" #'dbear-result-copy-cell)
    (define-key map "C" #'dbear-result-copy-row)
    (define-key map "m" #'dbear-result-mark-selection-start)
    (define-key map "M" #'dbear-result-mark-selection-end)
    (define-key map "w" #'dbear-result-copy-selection)
    (define-key map "W" #'dbear-result-copy-selection-with-header)
    (define-key map "e" #'dbear-result-export)
    ;; Sorting
    (define-key map "s" #'dbear-result-sort-column)
    (define-key map "S" #'dbear-result-clear-sort)
    ;; Filtering
    (define-key map "/" #'dbear-result-set-filter)
    (define-key map "F" #'dbear-result-clear-filter)
    ;; Column sizing
    (define-key map "{" #'dbear-result-narrow-column)
    (define-key map "}" #'dbear-result-widen-column)
    (define-key map "," #'dbear-result-narrow-column)
    (define-key map "." #'dbear-result-widen-column)
    ;; Buffer
    (define-key map "g" #'dbear-result-refresh)
    (define-key map "b" #'dbear-result-goto-source)
    (define-key map "?" #'dbear-result-help)
    (define-key map "q" #'quit-window)
    ;; Lazy loading
    (define-key map "L" #'dbear-result-load-more)
    map)
  "Keymap for DBear result mode.")

(define-derived-mode dbear-result-mode special-mode "DBear-Result"
  "Major mode for viewing query results.

\\{dbear-result-mode-map}"
  :group 'dbear-result
  (setq-local truncate-lines t)
  (setq-local buffer-read-only t)
  (setq-local header-line-format ""))

;;; Result Display

(defvar dbear-result--buffer-counter 0
  "Counter for result buffer names.")

(cl-defun dbear-result-display (columns rows &key title sql connection-id has-more total-available target-buffer source-buffer source-table)
  "Display query results with COLUMNS and ROWS.
TITLE is the buffer title.
SQL is the query that produced the results.
CONNECTION-ID is the connection used.
HAS-MORE indicates if more rows are available from backend.
TOTAL-AVAILABLE is the total row count if known.
TARGET-BUFFER reuses an existing result buffer when non-nil.
SOURCE-BUFFER is the buffer that originated this result.
SOURCE-TABLE is the table name if viewing table data."
  (let* ((buf (if (and target-buffer (buffer-live-p target-buffer))
                  target-buffer
                (get-buffer-create
                 (format "*DBear Results %d*"
                         (cl-incf dbear-result--buffer-counter))))))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (dbear-result-mode)
        ;; Store metadata
        (setq dbear-result--columns columns)
        (setq dbear-result--all-rows (copy-sequence rows))
        (setq dbear-result--rows rows)
        (setq dbear-result--sql sql)
        (setq dbear-result--connection-id connection-id)
        (setq dbear-result--current-page 0)
        (setq dbear-result--has-more has-more)
        (setq dbear-result--total-available total-available)
        (setq dbear-result--filter-query nil)
        (setq dbear-result--sort-state nil)
        (setq dbear-result--column-width-overrides (make-hash-table :test #'eql))
        (setq dbear-result--selection-start nil)
        (setq dbear-result--selection-end nil)
        (setq dbear-result--loading nil)
        (setq dbear-result--source-buffer source-buffer)
        (setq dbear-result--source-table source-table)
        (dbear-result--apply-view)
        ;; Render
        (dbear-result--render title)))
    (pop-to-buffer buf)
    buf))

(defun dbear-result--capture-cursor ()
  "Capture current vtable object/column cursor." 
  (when-let ((vtable dbear-result--vtable))
    (list :object (vtable-current-object)
          :column (vtable-current-column))))

(defun dbear-result--restore-cursor (cursor)
  "Restore CURSOR captured by `dbear-result--capture-cursor'."
  (when (and cursor dbear-result--vtable)
    (let ((object (plist-get cursor :object))
          (column (or (plist-get cursor :column) 0)))
      (when object
        (vtable-goto-object object))
      (vtable-goto-column column))))

(defun dbear-result--snapshot-column-widths ()
  "Persist current vtable column widths into overrides." 
  (when (and dbear-result--vtable dbear-result--column-width-overrides)
    (clrhash dbear-result--column-width-overrides)
    (cl-loop for column in (vtable-columns dbear-result--vtable)
             for idx from 0
             for width = (vtable-column-width column)
             when width do (puthash idx width dbear-result--column-width-overrides))))

(defun dbear-result--column-name (idx)
  "Get display name for column at IDX."
  (let ((col (nth idx dbear-result--columns)))
    (if (stringp col) col (or (alist-get 'name col) (format "col%d" idx)))))

(defun dbear-result--column-type-name (idx)
  "Get type name for column at IDX, or nil."
  (let ((col (nth idx dbear-result--columns)))
    (when (listp col)
      (alist-get 'type_name col))))

(defun dbear-result--column-numeric-p (idx)
  "Return non-nil if column at IDX is numeric.
Checks `sql_type' (JDBC type codes) and `type_name' heuristics."
  (let ((col (nth idx dbear-result--columns)))
    (when (listp col)
      (let ((sql-type (alist-get 'sql_type col))
            (type-name (downcase (or (alist-get 'type_name col) ""))))
        (or
         ;; JDBC numeric type codes: NUMERIC(-5..8), FLOAT(6), REAL(7),
         ;; DOUBLE(8), DECIMAL(3), TINYINT(-6), SMALLINT(5), INTEGER(4),
         ;; BIGINT(-5)
         (and (numberp sql-type)
              (or (<= -7 sql-type 8)  ; covers all integer+float types
                  (= sql-type 3)))    ; DECIMAL
         ;; Fallback: type name pattern
         (string-match-p
          "\\`\\(tiny\\|small\\|medium\\|big\\)?int\\|integer\\|float\\|double\\|real\\|numeric\\|decimal\\|number\\|money\\|serial"
          type-name))))))

(defun dbear-result--current-position ()
  "Get current cell position as (ROW . COL), or nil."
  (when-let* ((vtable dbear-result--vtable)
              (obj (vtable-current-object))
              (col (vtable-current-column))
              (row (cl-position obj dbear-result--rows :test #'equal)))
    (cons row col)))

(defun dbear-result--selection-text ()
  "Return compact selection status text."
  (if (and dbear-result--selection-start dbear-result--selection-end)
      (format "%d,%d->%d,%d"
              (1+ (car dbear-result--selection-start))
              (1+ (cdr dbear-result--selection-start))
              (1+ (car dbear-result--selection-end))
              (1+ (cdr dbear-result--selection-end)))
    "-"))

(defun dbear-result--update-header-line ()
  "Update dynamic header line with current grid context." 
  (let* ((vtable dbear-result--vtable)
         (obj (and vtable (vtable-current-object)))
         (col-idx (or (and vtable (vtable-current-column)) 0))
         (row-idx (and obj (cl-position obj dbear-result--rows :test #'equal)))
         (col-name (dbear-result--column-name col-idx))
         (col-type (dbear-result--column-type-name col-idx))
         (col-display (if col-type
                          (format "%s(%s)" col-name col-type)
                        col-name))
         (sort-text (if dbear-result--sort-state
                        (format "%s %s"
                                (dbear-result--column-name (car dbear-result--sort-state))
                                (if (eq (cdr dbear-result--sort-state) 'ascend) "ASC" "DESC"))
                      "None"))
         (filter-text (or dbear-result--filter-query "-"))
         (selection-text (dbear-result--selection-text)))
    (setq header-line-format
          (format " Row:%s/%d  Col:%s  Sort:%s  Filter:%s  Sel:%s  [m/M]Mark [w/W]CopySel [?]Help"
                  (if row-idx (number-to-string (1+ row-idx)) "-")
                  (length dbear-result--rows)
                  col-display
                  sort-text
                  filter-text
                  selection-text))))

(defun dbear-result--row-value (row idx)
  "Get value from ROW at IDX for both list/vector rows." 
  (if (vectorp row) (aref row idx) (nth idx row)))

(defun dbear-result--row-matches-filter-p (row query)
  "Return non-nil if ROW matches QUERY." 
  (let ((q (downcase query)))
    (cl-loop for i from 0 below (length dbear-result--columns)
             thereis (string-match-p
                      (regexp-quote q)
                      (downcase (format "%s" (or (dbear-result--row-value row i) "")))))))

(defun dbear-result--apply-view ()
  "Apply local filter/sort to `dbear-result--all-rows'."
  (let ((rows (copy-sequence (or dbear-result--all-rows '()))))
    (when (and dbear-result--filter-query
               (> (length dbear-result--filter-query) 0))
      (setq rows
            (cl-remove-if-not
             (lambda (row)
               (dbear-result--row-matches-filter-p row dbear-result--filter-query))
             rows)))
    (when dbear-result--sort-state
      (let ((col-idx (car dbear-result--sort-state))
            (ascending (eq (cdr dbear-result--sort-state) 'ascend)))
        (setq rows
              (sort rows
                    (lambda (a b)
                      (let ((va (dbear-result--row-value a col-idx))
                            (vb (dbear-result--row-value b col-idx)))
                        (if ascending
                            (dbear-result--compare va vb)
                          (dbear-result--compare vb va))))))))
    (setq dbear-result--rows rows)
    (let* ((total-pages (max 1 (ceiling (/ (float (max 1 (length dbear-result--rows)))
                                           dbear-result-page-size))))
           (max-page (1- total-pages)))
      (when (> dbear-result--current-page max-page)
        (setq dbear-result--current-page max-page)))))

(defun dbear-result--render (&optional title)
  "Render the result table with optional TITLE."
  (let ((inhibit-read-only t)
        (cursor (dbear-result--capture-cursor))
         (row-count (length dbear-result--rows))
         (is-large (> (length dbear-result--rows) dbear-result-large-dataset-threshold)))
    (dbear-result--snapshot-column-widths)
    (erase-buffer)
    ;; Header
    (insert (propertize (or title "Query Results") 'face 'dbear-title))
    (insert "\n")
    ;; Info line
    (insert (format "Rows: %d" row-count))
    (when is-large
      (insert (propertize " (large dataset)" 'face 'warning)))
    (when dbear-result--sql
      (insert (format " | SQL: %s"
                      (truncate-string-to-width
                       (replace-regexp-in-string "[\n\r]+" " " dbear-result--sql)
                       60 nil nil "..."))))
    (insert "\n\n")
    ;; Table
    (if (null dbear-result--rows)
        (insert (propertize "No results.\n" 'face 'dbear-info))
      (dbear-result--insert-vtable))
    ;; Footer
    (insert "\n")
    (dbear-result--insert-pagination)
    (insert "\n")
    (insert (propertize "[n/p]Row [h/l,TAB]Col [SPC]View [c/C]Copy [m/M]Mark [w/W]CopySel [s/S]Sort [/]Filter [F]Clear [{/}]Width [L]More [e]Export [b]Source [q]Quit\n"
                        'face 'dbear-info))
    (goto-char (point-min))
    (dbear-result--restore-cursor cursor)
    (dbear-result--update-header-line)))

(defun dbear-result--insert-vtable ()
  "Insert the vtable for results."
  (let* ((columns (dbear-result--make-vtable-columns))
         (page-rows (dbear-result--get-page-rows)))
    (setq dbear-result--vtable
          (make-vtable
           :columns columns
           :objects page-rows
           :getter #'dbear-result--vtable-getter
           :formatter #'dbear-result--vtable-formatter
           :keymap dbear-result-mode-map
           :separator-width 1
           :divider-width 1
           :row-colors '(dbear-result-row-odd dbear-result-row-even)))))

(defun dbear-result--make-vtable-columns ()
  "Create vtable column definitions from result columns."
  (cl-loop for col in dbear-result--columns
           for idx from 0
           for width = (and dbear-result--column-width-overrides
                            (gethash idx dbear-result--column-width-overrides))
           for name = (if (stringp col) col (alist-get 'name col))
           for type-name = (when (listp col) (alist-get 'type_name col))
           for display-name = (if type-name
                                  (format "%s [%s]" name (upcase type-name))
                                name)
           for numeric = (dbear-result--column-numeric-p idx)
           for min-width = (if width
                               (min dbear-result-min-column-width width)
                             dbear-result-min-column-width)
           for max-width = (if width
                               (max dbear-result-max-column-width width)
                             dbear-result-max-column-width)
           collect (append (list :name display-name
                                 :min-width min-width
                                 :max-width max-width
                                 :align (if numeric 'right 'left))
                           (when width (list :width width)))))

(defun dbear-result--get-page-rows ()
  "Get rows for the current page."
  (let* ((start (* dbear-result--current-page dbear-result-page-size))
         (end (min (+ start dbear-result-page-size)
                   (length dbear-result--rows))))
    (cl-subseq dbear-result--rows start end)))

(defun dbear-result--vtable-getter (row column vtable)
  "Get value from ROW at COLUMN index for VTABLE."
  (if (listp row)
      (nth column row)
    (aref row column)))

(defun dbear-result--vtable-formatter (value column vtable)
  "Format VALUE at COLUMN for display in VTABLE."
  (cond
   ((null value)
    (propertize dbear-result-null-string 'face 'dbear-null-value))
   ((numberp value)
    (propertize (number-to-string value) 'face 'dbear-number-value))
   ((stringp value)
    (let ((display-value (replace-regexp-in-string "[\n\r\t]" " " value)))
      (if (> (length display-value) dbear-result-max-column-width)
          (concat (substring display-value 0 (- dbear-result-max-column-width 3))
                  dbear-result-truncate-string)
        display-value)))
   (t
    (format "%s" value))))

(defun dbear-result--insert-pagination ()
  "Insert pagination info."
  (let* ((total-rows (length dbear-result--rows))
         (total-pages (ceiling (/ (float total-rows) dbear-result-page-size)))
         (current-page (1+ dbear-result--current-page)))
    (when (> total-pages 1)
      (insert (format "Page %d/%d | " current-page total-pages))
      (when (> current-page 1)
        (insert "[<] Previous  "))
      (when (< current-page total-pages)
        (insert "[>] Next  ")))
    ;; Show lazy loading status
    (when dbear-result--has-more
      (if dbear-result--loading
          (insert (propertize "[Loading more...]" 'face 'dbear-info))
        (insert (propertize "[L] Load more rows" 'face 'dbear-info))))
    (when dbear-result--total-available
      (insert (format " (total: %d)" dbear-result--total-available)))))

;;; Navigation

(defun dbear-result-next-row ()
  "Move to the next row."
  (interactive)
  (forward-line 1)
  (dbear-result--update-header-line))

(defun dbear-result-previous-row ()
  "Move to the previous row."
  (interactive)
  (forward-line -1)
  (dbear-result--update-header-line))

(defun dbear-result-next-column ()
  "Move to the next column in the current row."
  (interactive)
  (when dbear-result--vtable
    (vtable-next-column)
    (dbear-result--update-header-line)))

(defun dbear-result-previous-column ()
  "Move to the previous column in the current row."
  (interactive)
  (when dbear-result--vtable
    (vtable-previous-column)
    (dbear-result--update-header-line)))

(defun dbear-result-next-page ()
  "Go to the next page of results."
  (interactive)
  (let ((total-pages (ceiling (/ (float (length dbear-result--rows))
                                 dbear-result-page-size))))
    (when (< (1+ dbear-result--current-page) total-pages)
      (cl-incf dbear-result--current-page)
      (dbear-result--render))))

(defun dbear-result-previous-page ()
  "Go to the previous page of results."
  (interactive)
  (when (> dbear-result--current-page 0)
    (cl-decf dbear-result--current-page)
    (dbear-result--render)))

;;; Cell Operations

(defun dbear-result--get-current-cell ()
  "Get the value of the current cell."
  (when-let* ((vtable dbear-result--vtable)
              (row-idx (vtable-current-object))
              (col-idx (vtable-current-column)))
    (dbear-result--vtable-getter row-idx col-idx vtable)))

(defun dbear-result--cell-selected-p ()
  "Return non-nil when point is on a valid result cell."
  (and dbear-result--vtable
       (vtable-current-object)
       (numberp (vtable-current-column))))

(defun dbear-result-view-cell ()
  "View the full content of the current cell."
  (interactive)
  (let ((value (dbear-result--get-current-cell)))
    (if (dbear-result--cell-selected-p)
        (let ((buf (get-buffer-create "*DBear Cell Value*")))
          (with-current-buffer buf
            (let ((inhibit-read-only t))
              (erase-buffer)
              (insert (propertize "Cell Value\n\n" 'face 'dbear-title))
              (if (null value)
                  (insert (propertize "NULL" 'face 'dbear-null-value))
                (let* ((raw (format "%s" value))
                       (trimmed (replace-regexp-in-string "\\`[ \t\n\r]+\\|[ \t\n\r]+\\'" "" raw)))
                  (if (and (> (length trimmed) 1)
                           (or (and (string-prefix-p "{" trimmed)
                                    (string-suffix-p "}" trimmed))
                               (and (string-prefix-p "[" trimmed)
                                    (string-suffix-p "]" trimmed))))
                      (condition-case nil
                          (let ((json-object-type 'alist)
                                (json-array-type 'list)
                                (json-key-type 'string))
                            (insert
                             (with-temp-buffer
                               (insert trimmed)
                               (goto-char (point-min))
                               (json-pretty-print (point-min) (point-max))
                               (buffer-string))))
                        (error
                         (insert raw)))
                    (insert raw))))
              (goto-char (point-min)))
            (special-mode)
            (local-set-key "q" #'quit-window))
          (pop-to-buffer buf))
      (message "No cell selected"))))

(defun dbear-result-copy-cell ()
  "Copy the current cell value to the kill ring."
  (interactive)
  (let ((value (dbear-result--get-current-cell)))
    (if (dbear-result--cell-selected-p)
        (progn
          (kill-new (format "%s" value))
          (message "Copied: %s" (truncate-string-to-width
                                 (format "%s" value) 50 nil nil "...")))
      (message "No cell selected"))))

(defun dbear-result-copy-row ()
  "Copy the current row to the kill ring (tab-separated)."
  (interactive)
  (when-let* ((vtable dbear-result--vtable)
              (row (vtable-current-object)))
    (let ((values (if (listp row)
                      row
                    (append row nil))))
      (kill-new (mapconcat (lambda (v) (format "%s" (or v "")))
                           values "\t"))
      (message "Row copied to kill ring"))))

(defun dbear-result-mark-selection-start ()
  "Mark selection start at current cell." 
  (interactive)
  (setq dbear-result--selection-start (dbear-result--current-position))
  (dbear-result--update-header-line)
  (if dbear-result--selection-start
      (message "Selection start: row %d, col %d"
               (1+ (car dbear-result--selection-start))
               (1+ (cdr dbear-result--selection-start)))
    (message "No cell selected")))

(defun dbear-result-mark-selection-end ()
  "Mark selection end at current cell." 
  (interactive)
  (setq dbear-result--selection-end (dbear-result--current-position))
  (dbear-result--update-header-line)
  (if dbear-result--selection-end
      (message "Selection end: row %d, col %d"
               (1+ (car dbear-result--selection-end))
               (1+ (cdr dbear-result--selection-end)))
    (message "No cell selected")))

(defun dbear-result--selection-bounds ()
  "Return normalized selection bounds as (R1 C1 R2 C2), or nil."
  (when (and dbear-result--selection-start dbear-result--selection-end)
    (let* ((r1 (car dbear-result--selection-start))
           (c1 (cdr dbear-result--selection-start))
           (r2 (car dbear-result--selection-end))
           (c2 (cdr dbear-result--selection-end)))
      (list (min r1 r2) (min c1 c2) (max r1 r2) (max c1 c2)))))

(defun dbear-result--range-tsv (bounds &optional include-header)
  "Build TSV string for BOUNDS.
BOUNDS is (R1 C1 R2 C2). If INCLUDE-HEADER is non-nil, prepend headers."
  (pcase-let ((`(,r1 ,c1 ,r2 ,c2) bounds))
    (let ((lines '()))
      (when include-header
        (push (mapconcat (lambda (col-idx)
                           (dbear-result--column-name col-idx))
                         (number-sequence c1 c2)
                         "\t")
              lines))
      (cl-loop for row-idx from r1 to r2 do
               (let ((row (nth row-idx dbear-result--rows)))
                 (push (mapconcat (lambda (col-idx)
                                    (format "%s" (or (dbear-result--row-value row col-idx) "")))
                                  (number-sequence c1 c2)
                                  "\t")
                       lines)))
      (mapconcat #'identity (nreverse lines) "\n"))))

(defun dbear-result-copy-selection ()
  "Copy selected cell range to kill ring as TSV."
  (interactive)
  (if-let ((bounds (dbear-result--selection-bounds)))
      (let ((text (dbear-result--range-tsv bounds nil)))
        (kill-new text)
        (message "Selection copied (%d bytes)" (length text)))
    (message "Selection is not complete. Set start with 'm' and end with 'M'.")))

(defun dbear-result-copy-selection-with-header ()
  "Copy selected cell range with header row as TSV."
  (interactive)
  (if-let ((bounds (dbear-result--selection-bounds)))
      (let ((text (dbear-result--range-tsv bounds t)))
        (kill-new text)
        (message "Selection+header copied (%d bytes)" (length text)))
    (message "Selection is not complete. Set start with 'm' and end with 'M'.")))

;;; Sorting

(defun dbear-result-sort-column ()
  "Toggle sorting by the current column.
Cycle order: ascending -> descending -> none."
  (interactive)
  (when-let* ((vtable dbear-result--vtable)
               (col-idx (vtable-current-column)))
    (setq dbear-result--sort-state
          (pcase dbear-result--sort-state
            (`(,existing-col . ascend)
             (if (= existing-col col-idx)
                 (cons col-idx 'descend)
               (cons col-idx 'ascend)))
            (`(,existing-col . descend)
             (if (= existing-col col-idx)
                 nil
               (cons col-idx 'ascend)))
            (_
             (cons col-idx 'ascend))))
    (setq dbear-result--current-page 0)
    (dbear-result--apply-view)
    (dbear-result--render)
    (if dbear-result--sort-state
        (message "Sort: %s %s"
                 (dbear-result--column-name (car dbear-result--sort-state))
                 (if (eq (cdr dbear-result--sort-state) 'ascend) "ASC" "DESC"))
      (message "Sort cleared"))))

(defun dbear-result-clear-sort ()
  "Clear local sort state."
  (interactive)
  (setq dbear-result--sort-state nil)
  (setq dbear-result--current-page 0)
  (dbear-result--apply-view)
  (dbear-result--render)
  (message "Sort cleared"))

(defun dbear-result--compare (a b)
  "Compare values A and B for sorting."
  (cond
   ((and (null a) (null b)) nil)
   ((null a) t)
   ((null b) nil)
   ((and (numberp a) (numberp b)) (< a b))
   (t (string< (format "%s" a) (format "%s" b)))))

;;; Filtering

(defun dbear-result-set-filter (query)
  "Set local row filter to QUERY.
Empty QUERY clears the filter."
  (interactive (list (read-string "Filter rows (empty=clear): "
                                  dbear-result--filter-query)))
  (setq dbear-result--filter-query
        (let ((trimmed (replace-regexp-in-string "\\`[ \t\n\r]+\\|[ \t\n\r]+\\'" "" query)))
          (unless (= (length trimmed) 0) trimmed)))
  (setq dbear-result--current-page 0)
  (dbear-result--apply-view)
  (dbear-result--render)
  (if dbear-result--filter-query
      (message "Filter applied: %s" dbear-result--filter-query)
    (message "Filter cleared")))

(defun dbear-result-clear-filter ()
  "Clear local row filter."
  (interactive)
  (setq dbear-result--filter-query nil)
  (setq dbear-result--current-page 0)
  (dbear-result--apply-view)
  (dbear-result--render)
  (message "Filter cleared"))

;;; Column Width

(defun dbear-result-widen-column (&optional n)
  "Widen current column by N characters."
  (interactive "p")
  (when dbear-result--vtable
    (vtable-widen-current-column (or n 1))
    (dbear-result--snapshot-column-widths)
    (dbear-result--update-header-line)))

(defun dbear-result-narrow-column (&optional n)
  "Narrow current column by N characters."
  (interactive "p")
  (when dbear-result--vtable
    (vtable-narrow-current-column (or n 1))
    (dbear-result--snapshot-column-widths)
    (dbear-result--update-header-line)))

;;; Export

(defun dbear-result-export ()
  "Export results to a file."
  (interactive)
  (let ((format (completing-read "Export format: " '("CSV" "TSV" "JSON") nil t)))
    (cond
     ((string= format "CSV") (dbear-result-export-csv))
     ((string= format "TSV") (dbear-result-export-tsv))
     ((string= format "JSON") (dbear-result-export-json)))))

(defun dbear-result-export-csv ()
  "Export results to CSV."
  (interactive)
  (let* ((file (read-file-name "Export to CSV: " nil nil nil "results.csv"))
         (row-count (length dbear-result--rows))
         (is-large (> row-count dbear-result-large-dataset-threshold))
         (progress-reporter (when is-large
                              (make-progress-reporter "Exporting CSV..." 0 row-count))))
    (with-temp-file file
      ;; Header
      (insert (mapconcat (lambda (c)
                           (dbear-result--csv-escape
                            (if (stringp c) c (alist-get 'name c))))
                         dbear-result--columns ","))
      (insert "\n")
      ;; Rows with progress for large datasets
      (cl-loop for row in dbear-result--rows
               for i from 0
               do (progn
                    (insert (mapconcat (lambda (v)
                                         (dbear-result--csv-escape (format "%s" (or v ""))))
                                       row ","))
                    (insert "\n")
                    (when (and progress-reporter (zerop (mod i 1000)))
                      (progress-reporter-update progress-reporter i)))))
    (when progress-reporter
      (progress-reporter-done progress-reporter))
    (message "Exported %d rows to %s" row-count file)))

(defun dbear-result--csv-escape (str)
  "Escape STR for CSV output."
  (if (string-match-p "[,\"\n\r]" str)
      (concat "\"" (replace-regexp-in-string "\"" "\"\"" str) "\"")
    str))

(defun dbear-result-export-tsv ()
  "Export results to TSV."
  (interactive)
  (let ((file (read-file-name "Export to TSV: " nil nil nil "results.tsv")))
    (with-temp-file file
      ;; Header
      (insert (mapconcat (lambda (c)
                           (if (stringp c) c (alist-get 'name c)))
                         dbear-result--columns "\t"))
      (insert "\n")
      ;; Rows
      (dolist (row dbear-result--rows)
        (insert (mapconcat (lambda (v) (format "%s" (or v "")))
                           row "\t"))
        (insert "\n")))
    (message "Exported to %s" file)))

(defun dbear-result-export-json ()
  "Export results to JSON."
  (interactive)
  (let* ((file (read-file-name "Export to JSON: " nil nil nil "results.json"))
         (row-count (length dbear-result--rows))
         (is-large (> row-count dbear-result-large-dataset-threshold))
         (progress-reporter (when is-large
                              (make-progress-reporter "Exporting JSON..." 0 row-count))))
    (with-temp-file file
      (insert "[\n")
      (cl-loop for row in dbear-result--rows
               for i from 0
               for first = t then nil
               do (progn
                    (unless first (insert ",\n"))
                    (insert "  {")
                    (let ((first-col t))
                      (cl-loop for col in dbear-result--columns
                               for val in row
                               do (progn
                                    (unless first-col (insert ", "))
                                    (setq first-col nil)
                                    (insert (format "%S: %s"
                                                    (if (stringp col) col (alist-get 'name col))
                                                    (json-encode val))))))
                    (insert "}")
                    (when (and progress-reporter (zerop (mod i 1000)))
                      (progress-reporter-update progress-reporter i))))
      (insert "\n]\n"))
    (when progress-reporter
      (progress-reporter-done progress-reporter))
    (message "Exported %d rows to %s" row-count file)))

;;; Lazy Loading

(defun dbear-result-load-more ()
  "Load more rows from the backend."
  (interactive)
  (cond
   ((not dbear-result--has-more)
    (message "No more rows available"))
   (dbear-result--loading
    (message "Already loading..."))
   ((not dbear-result--connection-id)
    (message "No connection available"))
   (t
    (setq dbear-result--loading t)
    (dbear-result--render)
    (require 'dbear-core)
    (dbear-core-fetch-more
     dbear-result--connection-id
     :fetch-size dbear-result-page-size
     :callback (lambda (response)
                 (let* ((data (alist-get 'data response))
                        (new-rows (alist-get 'rows data))
                        (has-more (alist-get 'has_more data)))
                   (when (buffer-live-p (current-buffer))
                     (with-current-buffer (current-buffer)
                        (setq dbear-result--all-rows
                              (append dbear-result--all-rows new-rows))
                        (setq dbear-result--has-more has-more)
                        (setq dbear-result--loading nil)
                        (dbear-result--apply-view)
                        (dbear-result--render)
                        (message "Loaded %d more rows (total: %d)"
                                 (length new-rows)
                                 (length dbear-result--all-rows)))))
     :error-callback (lambda (err)
                        (setq dbear-result--loading nil)
                        (dbear-result--render)
                        (message "Failed to load more rows: %s" err)))))))

(defun dbear-result-goto-source ()
  "Jump back to the source buffer (query editor or browser)."
  (interactive)
  (cond
   ((and dbear-result--source-buffer
         (buffer-live-p dbear-result--source-buffer))
    (pop-to-buffer dbear-result--source-buffer))
   (dbear-result--source-table
    (message "Source buffer no longer available (table: %s)"
             dbear-result--source-table))
   (t
    (message "No source buffer associated"))))

(defun dbear-result-help ()
  "Show result-grid keybindings." 
  (interactive)
  (with-help-window "*DBear Result Help*"
    (princ "DBear Result Grid\n\n")
    (princ "Navigation\n")
    (princ "  n/p, j/k         Row up/down\n")
    (princ "  h/l, TAB/S-TAB   Column left/right\n")
    (princ "  </>              Page prev/next\n\n")
    (princ "Grid Actions\n")
    (princ "  s                Sort toggle (ASC -> DESC -> none)\n")
    (princ "  S                Clear sort\n")
    (princ "  /                Set local filter\n")
    (princ "  F                Clear filter\n")
    (princ "  { }, , .         Narrow/widen current column\n\n")
    (princ "Data Actions\n")
    (princ "  SPC/RET          View full cell value\n")
    (princ "  c                Copy cell\n")
    (princ "  C                Copy row (TSV)\n")
    (princ "  m / M            Mark selection start/end\n")
    (princ "  w / W            Copy selection (TSV / +header)\n")
    (princ "  e                Export (CSV/TSV/JSON)\n")
    (princ "  L                Load more rows\n")
    (princ "  b                Go to source (query editor/browser)\n")
    (princ "  g                Refresh query\n")
    (princ "  q                Quit\n")))

;;; Refresh

(defun dbear-result-refresh ()
  "Re-execute the query and refresh results."
  (interactive)
  (when (and dbear-result--connection-id dbear-result--sql)
    (require 'dbear-query)
    (dbear-query-execute-sql dbear-result--connection-id dbear-result--sql)))

(provide 'dbear-result)
;;; dbear-result.el ends here
