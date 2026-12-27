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
(require 'dbear-error)

(declare-function dbear-query-execute-sql "dbear-query")
(declare-function dbear-home "dbear-home")
(declare-function dbear-core-quote-identifier "dbear-core")
(declare-function dbear-core-fetch-more "dbear-core")
(declare-function dbear-core-request "dbear-core")
(declare-function dbear-core-metadata "dbear-core")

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
  "Deprecated: use `dbear-result-auto-load-enabled' instead.
This variable is kept for backward compatibility and controls
whether auto-loading triggers when scrolling near the bottom."
  :type 'boolean
  :set (lambda (sym val)
         (set-default sym val)
         (when (boundp 'dbear-result-auto-load-enabled)
           (setq dbear-result-auto-load-enabled val)))
  :group 'dbear-result)

(defcustom dbear-result-grid-style 'horizontal
  "Grid line style for the result table.
`none'       - No grid lines or row colors.
`minimal'    - Alternating row background colors only.
`horizontal' - Alternating colors with horizontal lines between rows.
`full'       - Horizontal lines and vertical column dividers."
  :type '(choice (const :tag "None" none)
                 (const :tag "Minimal (alternating colors)" minimal)
                 (const :tag "Horizontal lines" horizontal)
                 (const :tag "Full grid" full))
  :group 'dbear-result)

(defcustom dbear-result-grid-line-style 'line
  "Line style for grid lines.
Only effective when `dbear-result-grid-style' is `horizontal' or `full'.
`line'   - Solid line.
`dashed' - Dashed line.
`dotted' - Dotted line."
  :type '(choice (const :tag "Solid line" line)
                 (const :tag "Dashed line" dashed)
                 (const :tag "Dotted line" dotted))
  :group 'dbear-result)

(defcustom dbear-result-show-row-numbers t
  "Whether to show row numbers as the first column.
Like DataGrip/DBeaver, adds a read-only row number column."
  :type 'boolean
  :group 'dbear-result)

(defcustom dbear-result-auto-load-enabled t
  "Whether to automatically load more rows when scrolling near the bottom.
When enabled, reaching the last few rows triggers automatic data fetching
if more rows are available from the backend."
  :type 'boolean
  :group 'dbear-result)

(defcustom dbear-result-auto-load-remaining-lines 5
  "Trigger auto-load when this many lines remain below point.
Only effective when `dbear-result-auto-load-enabled' is non-nil."
  :type 'integer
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

(defvar-local dbear-result--resultsets nil
  "List of resultset plists (`:label', `:columns', `:rows') for multi-result tabs.")

(defvar-local dbear-result--active-resultset-index 0
  "Zero-based index of the currently displayed resultset.")

(defvar-local dbear-result--loading nil
  "Identity of the current fetch-more request, or nil when idle.")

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

(defvar-local dbear-result--auto-load-timer nil
  "Debounce timer for auto-load scroll checks.")

(defvar-local dbear-result--row-index-cache nil
  "Map displayed row objects by identity to zero-based positions across pages.")

;;; Execution statistics

(defvar-local dbear-result--duration nil
  "Query execution duration in seconds.")

(defvar-local dbear-result--affected-rows nil
  "Number of affected rows (for DML operations).")

;;; Edit-in-place state

(defvar-local dbear-result--pending-edits nil
  "List of pending edits.
Each entry is (row-index column-name old-value new-value row-snapshot).")

(defvar-local dbear-result--edit-mode nil
  "Non-nil when edit mode is active.")

(defvar-local dbear-result--primary-keys nil
  "List of primary key column names for the current table.")

;;; Grid Line Helpers

(defun dbear-result--grid-line-color ()
  "Return grid line color appropriate for current background mode."
  (if (eq (frame-parameter nil 'background-mode) 'dark)
      "gray40"
    "gray80"))

(defun dbear-result--grid-divider-color ()
  "Return column divider color appropriate for current background mode."
  (if (eq (frame-parameter nil 'background-mode) 'dark)
      "gray35"
    "gray75"))

(defun dbear-result--make-row-faces ()
  "Build row face list for vtable based on `dbear-result-grid-style'.
Returns a list of face specs suitable for vtable :row-colors."
  (pcase dbear-result-grid-style
    ('none nil)
    ('minimal '(dbear-result-row-odd dbear-result-row-even))
    ((or 'horizontal 'full)
     (let ((ul-spec `(:color ,(dbear-result--grid-line-color)
                      :style ,dbear-result-grid-line-style)))
       (list `(:inherit dbear-result-row-odd :underline ,ul-spec)
             `(:inherit dbear-result-row-even :underline ,ul-spec))))))

(defun dbear-result--remove-column-dividers ()
  "Remove column divider overlays from current buffer."
  (dolist (ov (overlays-in (point-min) (point-max)))
    (when (overlay-get ov 'dbear-grid)
      (delete-overlay ov))))

(defun dbear-result--add-column-dividers ()
  "Add vertical column divider characters in full grid mode.
Walks through vtable rows and replaces divider spaces with │ characters."
  (when (and (eq dbear-result-grid-style 'full)
             dbear-result--vtable)
    (save-excursion
      (goto-char (point-min))
      (let* ((columns (vtable-columns dbear-result--vtable))
             (col-widths (mapcar (lambda (col)
                                  (or (vtable-column-width col)
                                      dbear-result-min-column-width))
                                columns))
             (divider-color (dbear-result--grid-divider-color))
             (divider-char (propertize "│" 'face
                                       `(:foreground ,divider-color))))
        ;; Walk all lines in the buffer
        (while (not (eobp))
          (when (get-text-property (point) 'vtable)
            (let ((line-start (line-beginning-position))
                  (line-end (line-end-position))
                  (col-offset 0))
              ;; For each column boundary (skip last column)
              (cl-loop for w in (butlast col-widths)
                       do (setq col-offset (+ col-offset w))
                       (let ((div-pos (+ line-start col-offset)))
                         (when (and (< div-pos line-end)
                                    (char-after div-pos)
                                    (= (char-after div-pos) ?\s))
                           (let ((ov (make-overlay div-pos (1+ div-pos))))
                             (overlay-put ov 'display divider-char)
                             (overlay-put ov 'dbear-grid t))))
                       ;; Account for divider-width (1 space)
                       (cl-incf col-offset 1))))
          (forward-line 1))))))

;;; Auto-Load Helpers

(defun dbear-result--check-auto-load ()
  "Check if we should auto-load more rows based on scroll position.
Triggers load when on the last page and near the bottom of the buffer."
  (when (and (derived-mode-p 'dbear-result-mode)
             dbear-result-auto-load-enabled
             dbear-result--has-more
             (not dbear-result--loading)
             dbear-result--connection-id)
    (let* ((total-pages (max 1 (ceiling (/ (float (max 1 (length dbear-result--rows)))
                                           dbear-result-page-size))))
           (on-last-page (>= dbear-result--current-page (1- total-pages)))
           (remaining (count-lines (point) (point-max))))
      (when (and on-last-page
                 (<= remaining dbear-result-auto-load-remaining-lines))
        (dbear-result-load-more)))))

(defun dbear-result--scroll-handler (_window _start)
  "Handle scroll events for auto-loading.
Debounced with idle timer to avoid excessive calls."
  (when (derived-mode-p 'dbear-result-mode)
    (when dbear-result--auto-load-timer
      (cancel-timer dbear-result--auto-load-timer))
    (setq dbear-result--auto-load-timer
          (run-with-idle-timer
           0.2 nil
           (lambda (buf)
             (when (buffer-live-p buf)
               (with-current-buffer buf
                 (dbear-result--check-auto-load))))
           (current-buffer)))))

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
    (define-key map "x" #'dbear-result-export)
    ;; Edit in-place & Staging
    (define-key map "e" #'dbear-result-edit-cell)
    (define-key map "E" #'dbear-result-toggle-edit-mode)
    (define-key map (kbd "C-c C-c") #'dbear-result-submit-changes)
    (define-key map (kbd "C-c C-k") #'dbear-result-discard-changes)
    (define-key map "i" #'dbear-result-insert-row)
    (define-key map (kbd "C-c i") #'dbear-result-stage-insert-row)
    (define-key map (kbd "C-c d") #'dbear-result-stage-delete-row)
    (define-key map (kbd "C-c p") #'dbear-result-preview-pending-sql)
    (define-key map (kbd "C-c b") #'dbear-result-inspect-blob)
    (define-key map "[" #'dbear-result-prev-resultset)
    (define-key map "]" #'dbear-result-next-resultset)
    (define-key map (kbd "M-d") #'dbear-result-delete-row)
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
    ;; Copy-as (DBeaver/DataGrip style)
    (define-key map "I" #'dbear-result-copy-as-insert)
    (define-key map "V" #'dbear-result-copy-as-csv)
    (define-key map "K" #'dbear-result-copy-as-markdown)
    (define-key map "=" #'dbear-result-column-stats)
    (define-key map "*" #'dbear-result-filter-by-cell)
    (define-key map "a" #'dbear-result-insert-row)
    (define-key map "G" #'dbear-result-follow-fk)
    (define-key map "T" #'dbear-result-toggle-watch)
    (define-key map "P" #'dbear-result-toggle-masking)
    (define-key map "z" #'dbear-result-chart)
    (define-key map "X" #'dbear-result-pivot)
    (define-key map "J" #'dbear-result-view-json)
    (define-key map "v" #'dbear-result-view-record-vertical)
    (define-key map "Y" #'dbear-result-copy-as-tsv)
    (define-key map "Q" #'dbear-result-preview-edits)
    (define-key map "u" #'dbear-result-undo-edit)
    (define-key map "m" #'dbear-menu)
    ;; Grid style
    (define-key map "G" #'dbear-result-cycle-grid-style)
    (define-key map "|" #'dbear-result-cycle-grid-line-style)
    ;; Navigation
    (define-key map "H" #'dbear-result-go-home)
    map)
  "Keymap for DBear result mode.")

(define-derived-mode dbear-result-mode special-mode "DBear-Result"
  "Major mode for viewing query results.

\\{dbear-result-mode-map}"
  :group 'dbear-result
  (setq-local truncate-lines t)
  (setq-local buffer-read-only t)
  (setq-local header-line-format "")
  (setq-local mode-line-format
              '(:eval (dbear-result--mode-line)))
  ;; Auto-load hooks for infinite scroll
  (add-hook 'window-scroll-functions #'dbear-result--scroll-handler nil t)
  (add-hook 'post-command-hook #'dbear-result--check-auto-load nil t))

(defun dbear-result--mode-line ()
  "Generate mode-line for result buffer."
  (let* ((row-count (length dbear-result--rows))
         (col-count (length dbear-result--columns))
         (conn-id (or dbear-result--connection-id "?"))
         (loading (if dbear-result--loading " [loading...]" ""))
         (has-more (if dbear-result--has-more "+" ""))
         (duration-str (if dbear-result--duration
                           (format " (%.1fs)" dbear-result--duration)
                         "")))
    (format " DBear-Result  %d rows%s x %d cols  [%s]%s%s"
            row-count has-more col-count conn-id loading duration-str)))

;;; Result Display

(defvar dbear-result--buffer-counter 0
  "Counter for result buffer names.")

(defvar-local dbear-result--cursor-id nil
  "Backend cursor ID associated with this result buffer.")

(defvar-local dbear-result--refresh-token nil
  "Identity of the latest outstanding refresh in this result buffer.")

(defvar-local dbear-result--generation 0
  "Monotonic query generation counter for this result buffer.")

(defun dbear-result--release-open-cursors ()
  "Best-effort close any open backend JDBC cursors owned by this result buffer."
  (when (and dbear-result--connection-id
             (fboundp 'dbear-core-running-p)
             (dbear-core-running-p))
    (let ((conn-id dbear-result--connection-id)
          (cids nil))
      (when (and dbear-result--has-more dbear-result--cursor-id)
        (push dbear-result--cursor-id cids))
      (dolist (rs dbear-result--resultsets)
        (let ((cid (plist-get rs :cursor-id)))
          (when (and (plist-get rs :has-more) cid (not (member cid cids)))
            (push cid cids))))
      (dolist (cid cids)
        (ignore-errors
          (dbear-core-request "close_cursor"
                              `((connection_id . ,conn-id)
                                (cursor_id . ,cid))
                              :callback #'ignore
                              :error-callback #'ignore
                              :timeout 5))))))

(defun dbear-result--has-unsaved-changes-p ()
  "Return non-nil if there are unsaved cell edits, inserts, or deletes."
  (or dbear-result--pending-edits
      dbear-result--pending-inserts
      dbear-result--pending-deletes))

(defvar-local dbear-result--table-type nil
  "Table type metadata for `dbear-result--source-table' (e.g. \"PartitionedTable\").")

(defvar-local dbear-result--stale-after-partial-submit nil
  "Non-nil when a batch submit partially mutated the database before failing.
Requires refreshing the result buffer before any further edits or deletes.")

(defvar-local dbear-result--has-binary-cell-meta nil
  "Non-nil when backend supplied cell-level `binary_cells' metadata for this buffer.")

(defun dbear-result--tag-binary-cells (rows binary-cells)
  "Mark cells listed in BINARY-CELLS (`((row col) ...)') with text property `dbear-binary'."
  (when (and rows binary-cells)
    (let ((cell-list (if (vectorp binary-cells) (append binary-cells nil) binary-cells))
          (row-vec (if (vectorp rows) rows (vconcat rows))))
      (dolist (pair cell-list)
        (let* ((coords (if (vectorp pair) (append pair nil) pair))
               (r-idx (car coords))
               (c-idx (cadr coords)))
          (when (and (integerp r-idx) (integerp c-idx)
                     (>= r-idx 0) (< r-idx (length row-vec)))
            (let ((row (aref row-vec r-idx)))
              (cond
               ((and (vectorp row) (>= c-idx 0) (< c-idx (length row)))
                (let ((val (aref row c-idx)))
                  (when (stringp val)
                    (aset row c-idx (propertize val 'dbear-binary t)))))
               ((and (listp row) (>= c-idx 0) (< c-idx (length row)))
                (let ((cell (nthcdr c-idx row)))
                  (when (stringp (car cell))
                    (setcar cell (propertize (car cell) 'dbear-binary t))))))))))))
  rows)

(cl-defun dbear-result-display (columns rows &key title sql connection-id cursor-id has-more total-available target-buffer source-buffer source-table table-type binary-cells binary-cells-present duration affected-rows preserve-watch-timer)
  "Display query results with COLUMNS and ROWS.
TITLE is the buffer title.
SQL is the query that produced the results.
CONNECTION-ID is the connection used.
HAS-MORE indicates if more rows are available from backend.
TOTAL-AVAILABLE is the total row count if known.
TARGET-BUFFER reuses an existing result buffer when non-nil.
SOURCE-BUFFER is the buffer that originated this result.
SOURCE-TABLE is the table name if viewing table data."
  (let* ((reuse-target (and target-buffer
                            (buffer-live-p target-buffer)
                            (not (with-current-buffer target-buffer
                                   (dbear-result--has-unsaved-changes-p)))))
         (buf (if reuse-target
                  target-buffer
                (when (and target-buffer (buffer-live-p target-buffer))
                  (message "DBear: Preserving unsaved changes in %s; opening new result buffer"
                           (buffer-name target-buffer)))
                (get-buffer-create
                 (format "*DBear Results %d*"
                         (cl-incf dbear-result--buffer-counter))))))
    (with-current-buffer buf
      (dbear-result--release-open-cursors)
      (let ((saved-watch-timer (and preserve-watch-timer
                                    (boundp 'dbear-result--watch-timer)
                                    (timerp dbear-result--watch-timer)
                                    dbear-result--watch-timer))
            (saved-watch-interval (and preserve-watch-timer
                                       (bound-and-true-p dbear-result--watch-interval))))
        (when (and (not preserve-watch-timer)
                   (boundp 'dbear-result--watch-timer)
                   (timerp dbear-result--watch-timer))
          (cancel-timer dbear-result--watch-timer)
          (setq dbear-result--watch-timer nil))
        (let ((inhibit-read-only t)
              (prev-gen (or dbear-result--generation 0)))
          (erase-buffer)
          (dbear-result-mode)
          (when saved-watch-timer
            (setq dbear-result--watch-timer saved-watch-timer
                  dbear-result--watch-interval saved-watch-interval)
            (when (fboundp 'dbear-result--stop-watch)
              (add-hook 'kill-buffer-hook #'dbear-result--stop-watch nil t)))
          (add-hook 'kill-buffer-hook #'dbear-result--release-open-cursors nil t)
        ;; Store metadata
        (when (or binary-cells binary-cells-present)
          (dbear-result--tag-binary-cells rows binary-cells))
        (setq dbear-result--has-binary-cell-meta (and (or binary-cells binary-cells-present) t))
        (setq dbear-result--stale-after-partial-submit nil)
        (setq dbear-result--columns columns)
        (setq dbear-result--all-rows (copy-sequence rows))
        (setq dbear-result--rows rows)
        (setq dbear-result--row-index-cache nil)
        (setq dbear-result--sql sql)
        (setq dbear-result--table-type table-type)
        (setq dbear-result--connection-id connection-id)
        (setq dbear-result--cursor-id cursor-id)
        (setq dbear-result--generation (1+ prev-gen))
        (setq dbear-result--current-page 0)
        (setq dbear-result--has-more (eq has-more t))
        (setq dbear-result--total-available total-available)
        (setq dbear-result--filter-query nil)
        (setq dbear-result--cell-filter nil)
        (setq dbear-result--sort-state nil)
        (setq dbear-result--column-width-overrides (make-hash-table :test #'eql))
        (setq dbear-result--selection-start nil)
        (setq dbear-result--selection-end nil)
        (setq dbear-result--loading nil)
        (setq dbear-result--source-buffer source-buffer)
        (setq dbear-result--source-table source-table)
        (setq dbear-result--duration duration)
        (setq dbear-result--affected-rows affected-rows)
        ;; Auto-detect primary keys when viewing table data
        (when (and source-table connection-id)
          (dbear-result--fetch-primary-keys connection-id source-table))
        (dbear-result--apply-view)
        ;; Render
        (dbear-result--render title))))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)
    buf))

(defun dbear-result--unquote-ident (ident)
  "Strip surrounding SQL quotes from IDENT if present."
  (if (and (stringp ident) (>= (length ident) 2))
      (let ((first (aref ident 0))
            (last (aref ident (1- (length ident)))))
        (cond
         ((and (= first ?\") (= last ?\"))
          (replace-regexp-in-string "\"\"" "\"" (substring ident 1 -1)))
         ((and (= first ?`) (= last ?`))
          (replace-regexp-in-string "``" "`" (substring ident 1 -1)))
         ((and (= first ?\[) (= last ?\]))
          (replace-regexp-in-string "\\]\\]" "]" (substring ident 1 -1) t t))
         (t ident)))
    ident))

(defun dbear-result--split-catalog-schema-table (table-name)
  "Split TABLE-NAME into (CATALOG SCHEMA TABLE), stripping SQL quotes from each part.
Uses quote-aware dot splitting so dots inside quoted identifiers are preserved."
  (if (stringp table-name)
      (let* ((parts (dbear-result--split-qualified-name table-name))
             (n (length parts)))
        (cond
         ((>= n 3)
          (list (dbear-result--unquote-ident (nth (- n 3) parts))
                (dbear-result--unquote-ident (nth (- n 2) parts))
                (dbear-result--unquote-ident (nth (- n 1) parts))))
         ((= n 2)
          (list nil
                (dbear-result--unquote-ident (nth 0 parts))
                (dbear-result--unquote-ident (nth 1 parts))))
         (t
          (list nil nil (dbear-result--unquote-ident (or (car parts) table-name))))))
    (list nil nil table-name)))

(defun dbear-result--split-schema-table (table-name)
  "Split TABLE-NAME into (SCHEMA . TABLE), stripping SQL quotes from each part.
Uses quote-aware dot splitting so dots inside quoted identifiers are preserved."
  (let ((parts (dbear-result--split-catalog-schema-table table-name)))
    (cons (nth 1 parts) (nth 2 parts))))

(defun dbear-result--active-driver ()
  "Return the driver ID string for the current result buffer's connection, or nil."
  (when (and dbear-result--connection-id (fboundp 'dbear-connect-get-active))
    (alist-get 'driver (dbear-connect-get-active dbear-result--connection-id))))

(defun dbear-result--split-qualified-name (name &optional strict)
  "Split SQL qualified NAME on dots outside quoted identifiers.
Respects double-quoted \"...\", backtick `...`, and bracketed [...] segments
including doubled escape quotes.  With STRICT, reject incomplete components
or unclosed quotes instead of silently rewriting the requested target."
  (let ((len (length name))
        (i 0)
        (start 0)
        (quote-char nil)
        (parts nil))
    (while (< i len)
      (let ((ch (aref name i)))
        (cond
         (quote-char
          (let ((end-ch (if (= quote-char ?\[) ?\] quote-char)))
            (if (= ch end-ch)
                (if (and (< (1+ i) len) (= (aref name (1+ i)) end-ch))
                    (setq i (1+ i))
                  (setq quote-char nil)))))
         ((memq ch '(?\" ?` ?\[))
          (setq quote-char ch))
         ((= ch ?.)
          (let ((seg (substring name start i)))
            (unless (string-empty-p seg)
              (push seg parts)))
          (setq start (1+ i)))))
      (setq i (1+ i)))
    (let ((tail (substring name start len)))
      (unless (string-empty-p tail)
        (push tail parts)))
    (setq parts (nreverse parts))
    (when (and strict
               (or quote-char (null parts)
                   (not (equal name (string-join parts ".")))
                   (seq-some (lambda (part)
                               (string-blank-p (dbear-result--unquote-ident part)))
                             parts)))
      (user-error "A complete target table name is required for SQL export"))
    parts))

(defun dbear-result--quote-column (col)
  "Always SQL-quote raw column name COL using the active connection's dialect.
Unlike `dbear-result--quote-ident', never treats outer quote characters as
already-quoted, because raw JDBC metadata column names may legitimately
contain literal quote characters (e.g. a column named '\"id\"')."
  (let ((s (format "%s" col))
        (driver (dbear-result--active-driver)))
    (dbear-core-quote-identifier s driver)))

(defun dbear-result--quote-ident (ident)
  "Quote SQL identifier IDENT using the active connection's dialect rules.
Always quotes unquoted identifiers so SQL reserved words (e.g. `order',
`group', `user') are never emitted bare."
  (cond
   ((or (null ident) (string-empty-p ident) (equal ident "<table>")) ident)
   ((and (>= (length ident) 2)
         (let ((first (aref ident 0))
               (last (aref ident (1- (length ident)))))
           (or (and (= first ?\") (= last ?\"))
               (and (= first ?`) (= last ?`))
               (and (= first ?\[) (= last ?\])))))
    ident)
   (t (require 'dbear-core)
      (dbear-core-quote-identifier ident (dbear-result--active-driver)))))

(defun dbear-result--quote-table-name (table)
  "Quote each dot-separated component of TABLE consistently for DML."
  (if (or (null table) (equal table "<table>"))
      table
    (mapconcat #'dbear-result--quote-ident
               (dbear-result--split-qualified-name table)
               ".")))

(defun dbear-result--metadata-primary-keys (data)
  "Read a complete key from structured or legacy JDBC metadata DATA.
Dropping one unreadable column could broaden an UPDATE or DELETE."
  (let* ((structured (alist-get 'primary_keys data))
         (entries (or structured (alist-get 'rows data)))
         (names
          (when (or (vectorp entries) (proper-list-p entries))
            (mapcar (lambda (entry)
                      (if structured
                          (and (proper-list-p entry)
                               (or (alist-get 'column entry)
                                   (alist-get 'column_name entry)))
                        (and (or (vectorp entry) (proper-list-p entry))
                             (> (length entry) 3)
                             (elt entry 3))))
                    entries))))
    (when (cl-every (lambda (name)
                      (and (stringp name) (not (string-blank-p name))))
                    names)
      names)))

(defun dbear-result--fetch-primary-keys (conn-id table-name)
  "Fetch primary keys for TABLE-NAME and set `dbear-result--primary-keys'."
  (let* ((buf (current-buffer))
         (generation dbear-result--generation)
         (parts (dbear-result--split-catalog-schema-table table-name))
         (driver (downcase (or (dbear-result--active-driver) "")))
         (catalog-direct (and (not (string-match-p "oceanbase_oracle" driver))
                              (string-match-p
                               "\\(?:mysql\\|mariadb\\|starrocks\\|tidb\\|doris\\|oceanbase\\|polardb\\|clickhouse\\|singlestore\\)"
                               driver)))
         (catalog (if (and catalog-direct (null (nth 0 parts)) (nth 1 parts))
                      (nth 1 parts)
                    (nth 0 parts)))
         (schema (if (and catalog-direct (null (nth 0 parts)) (nth 1 parts))
                     nil
                   (nth 1 parts)))
         (tbl (nth 2 parts)))
    (dbear-core-metadata
     conn-id "primary_keys"
     :catalog catalog
     :schema schema
     :table tbl
     :callback
     (lambda (response)
       (when (buffer-live-p buf)
         (with-current-buffer buf
           (when (and (= generation dbear-result--generation)
                      (equal dbear-result--connection-id conn-id)
                      (equal (dbear-result--table-name) table-name))
             (setq dbear-result--primary-keys
                   (dbear-result--metadata-primary-keys (alist-get 'data response)))
             (when dbear-result--primary-keys
               (message "DBear: Primary keys detected: %s"
                        (string-join dbear-result--primary-keys ", ")))))))
     :error-callback
     (lambda (_err)
       (when (buffer-live-p buf)
         (with-current-buffer buf
           (when (and (= generation dbear-result--generation)
                      (equal dbear-result--connection-id conn-id)
                      (equal (dbear-result--table-name) table-name))
             (setq dbear-result--primary-keys nil)
             (message "DBear: Primary key lookup failed; updates and deletes unavailable"))))))))

(defun dbear-result--capture-cursor ()
  "Capture current vtable object/column cursor."
  (when-let* ((vtable dbear-result--vtable))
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
  "Get current cell position as (ROW . COL) in data coordinates, or nil."
  (when-let* ((vtable dbear-result--vtable)
              (obj (vtable-current-object))
              (raw-col (vtable-current-column))
              (data-col (dbear-result--data-column-index raw-col))
              (row (dbear-result--row-index obj)))
    (when (and row (>= data-col 0))
      (cons row data-col))))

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
         (raw-col (or (and vtable (vtable-current-column)) 0))
         (data-col (dbear-result--data-column-index raw-col))
         (row-idx (and obj (dbear-result--row-index obj)))
         ;; When on row-number column, show "#" instead of data column name
         (on-rownum (and dbear-result-show-row-numbers (= raw-col 0)))
         (col-name (if on-rownum "#" (dbear-result--column-name data-col)))
         (col-type (unless on-rownum (dbear-result--column-type-name data-col)))
         (col-display (if col-type
                          (format "%s(%s)" col-name col-type)
                        col-name))
         (sort-text (if dbear-result--sort-state
                        (format "%s %s"
                                (dbear-result--column-name (car dbear-result--sort-state))
                                (if (eq (cdr dbear-result--sort-state) 'ascend) "ASC" "DESC"))
                      "None"))
         (filter-text (or dbear-result--filter-query "-"))
         (selection-text (dbear-result--selection-text))
         (col-count (length dbear-result--columns))
         (duration-str (if dbear-result--duration
                           (format "  Time:%.1fs" dbear-result--duration)
                         "")))
    (setq header-line-format
          (format " Row:%s/%d  Col:%s [%d cols]  Sort:%s  Filter:%s  Sel:%s  Grid:%s(%s)%s  [?]Help"
                  (if row-idx (number-to-string (1+ row-idx)) "-")
                  (length dbear-result--rows)
                  col-display
                  col-count
                  sort-text
                  filter-text
                  selection-text
                  dbear-result-grid-style
                  (dbear-result--grid-line-style-name)
                  duration-str))))

(defun dbear-result--grid-line-style-name ()
  "Return display name for current grid line style."
  (pcase dbear-result-grid-line-style
    ('line "solid")
    ('dashed "dashed")
    ('dotted "dotted")
    (_ "solid")))

(defun dbear-result--index-page (page-rows)
  "Index PAGE-ROWS in display order without sorting or visiting other pages."
  (let ((index (make-hash-table :test 'eq :size (max 1 (length page-rows)))))
    (cl-loop for row in page-rows
             for i from (* dbear-result--current-page dbear-result-page-size)
             do (puthash row i index))
    (setq dbear-result--row-index-cache index)))

(defun dbear-result--row-index (row)
  "Return the global view index of ROW, or nil if it is not displayed."
  (and row dbear-result--row-index-cache
       (gethash row dbear-result--row-index-cache)))

(defun dbear-result--row-value (row idx)
  "Get value from ROW at IDX for both list/vector rows."
  (if (vectorp row) (aref row idx) (nth idx row)))

(defvar-local dbear-result--cell-filter nil
  "Exact cell filter as (COL-IDX . VALUE), or nil.")

(defun dbear-result--cell-value-equal-p (a b)
  "Return non-nil if cell values A and B are equal, distinguishing NULL and BLOB from strings."
  (let ((a-null (or (null a) (eq a :null)))
        (b-null (or (null b) (eq b :null)))
        (a-bin (and (stringp a) (get-text-property 0 'dbear-binary a) t))
        (b-bin (and (stringp b) (get-text-property 0 'dbear-binary b) t)))
    (cond
     ((and a-null b-null) t)
     ((or a-null b-null) nil)
     ((not (eq a-bin b-bin)) nil)
     (t (equal (format "%s" a) (format "%s" b))))))

(defun dbear-result--row-matches-filter-p (row query)
  "Return non-nil if a declared cell in ROW contains lowercased QUERY."
  (let ((vector-row (vectorp row)))
    (cl-loop for i from 0 below (length dbear-result--columns)
             while (if vector-row (< i (length row)) row)
             for value = (if vector-row (aref row i) (pop row))
             thereis (and value
                          (string-search query
                                         (downcase (if (stringp value) value
                                                     (format "%s" value))))))))

(defun dbear-result--apply-view ()
  "Apply local filter/sort to `dbear-result--all-rows'.
For large datasets (above `dbear-result-large-dataset-threshold'),
sorting is deferred to page level for performance."
  (let ((rows (copy-sequence (or dbear-result--all-rows '())))
        (is-large nil))
    ;; Apply exact cell filter (column-scoped)
    (when dbear-result--cell-filter
      (let ((col-idx (car dbear-result--cell-filter))
            (target (cdr dbear-result--cell-filter)))
        (setq rows
              (cl-remove-if-not
               (lambda (row)
                 (dbear-result--cell-value-equal-p
                  (dbear-result--row-value row col-idx)
                  target))
               rows))))
    ;; Apply free-text substring filter
    (when (and dbear-result--filter-query
               (> (length dbear-result--filter-query) 0))
      (let ((query (downcase dbear-result--filter-query)))
        (setq rows
              (cl-remove-if-not
               (lambda (row) (dbear-result--row-matches-filter-p row query))
               rows))))
    (setq is-large (> (length rows) dbear-result-large-dataset-threshold))
    ;; Apply sort — full sort for normal datasets, skip for large (deferred to page)
    (when (and dbear-result--sort-state (not is-large))
      (setq rows (dbear-result--sort-rows rows)))
    (setq dbear-result--rows rows)
    (setq dbear-result--row-index-cache nil)
    (let* ((total-pages (max 1 (ceiling (/ (float (max 1 (length dbear-result--rows)))
                                           dbear-result-page-size))))
           (max-page (1- total-pages)))
      (when (> dbear-result--current-page max-page)
        (setq dbear-result--current-page max-page)))))

(defconst dbear-result--numeric-string-regexp
  "\\`[ \t]*[+-]?\\(?:[0-9]+\\(?:\\.[0-9]*\\)?\\|\\.[0-9]+\\)\\(?:[eE][+-]?[0-9]+\\)?[ \t]*\\'"
  "Regexp matching finite numeric literals delivered as strings from JDBC.")

(defun dbear-result--parse-decimal (v)
  "Parse V (number or numeric string) into exact decimal representation (SIGN MAG DIGITS).
SIGN is -1, 0, or 1; MAG is order of magnitude; DIGITS is normalized significant
digit string with no leading or trailing zeros.  Returns nil if not numeric."
  (let ((s (cond
            ((numberp v) (number-to-string v))
            ((stringp v) (string-trim v))
            (t nil))))
    (when (and s (string-match
                  "\\`\\([+-]\\)?\\(?:\\([0-9]+\\)\\(?:\\.\\([0-9]*\\)\\)?\\|\\.\\([0-9]+\\)\\)\\(?:[eE]\\([+-]?[0-9]+\\)\\)?\\'"
                  s))
      (let* ((sign-str (match-string 1 s))
             (int-part (or (match-string 2 s) ""))
             (frac-part (or (match-string 3 s) (match-string 4 s) ""))
             (exp-str (match-string 5 s))
             (exp (- (if exp-str (string-to-number exp-str) 0)
                     (length frac-part)))
             (raw-digits (concat int-part frac-part))
             (no-lead (if (string-match "\\`0+" raw-digits)
                          (substring raw-digits (match-end 0))
                        raw-digits)))
        (if (string-empty-p no-lead)
            (list 0 0 "")
          (let* ((lead-len (length no-lead))
                 (no-trail (if (string-match "0+\\'" no-lead)
                               (substring no-lead 0 (match-beginning 0))
                             no-lead))
                 (stripped-zeros (- lead-len (length no-trail)))
                 (norm-exp (+ exp stripped-zeros))
                 (mag (+ (length no-trail) norm-exp))
                 (sign (if (equal sign-str "-") -1 1)))
            (list sign mag no-trail)))))))

(defun dbear-result--decimal-less-p (a b)
  "Return non-nil if exact decimal A is strictly less than exact decimal B.
Preserves full precision for arbitrary-length NUMERIC/DECIMAL/BIGINT strings."
  (let ((da (dbear-result--parse-decimal a))
        (db (dbear-result--parse-decimal b)))
    (when (and da db)
      (pcase-let ((`(,sa ,ma ,ga) da)
                  (`(,sb ,mb ,gb) db))
        (cond
         ((/= sa sb) (< sa sb))
         ((= sa 0) nil)
         ((/= ma mb) (if (> sa 0) (< ma mb) (> ma mb)))
         ((string= ga gb) nil)
         (t (if (> sa 0) (string< ga gb) (string< gb ga))))))))

(defun dbear-result--numeric-value (v)
  "Return non-nil if V is a number or valid finite decimal string."
  (dbear-result--parse-decimal v))

(defun dbear-result--column-sort-numeric-p (rows col-idx)
  "Return non-nil if column COL-IDX in ROWS should be sorted numerically."
  (let* ((col (nth col-idx dbear-result--columns))
         (type-name (when (listp col) (alist-get 'type col)))
         (type-numeric (and (stringp type-name)
                            (string-match-p
                             "\\b\\(INT\\|INTEGER\\|BIGINT\\|SMALLINT\\|TINYINT\\|NUMERIC\\|DECIMAL\\|FLOAT\\|DOUBLE\\|REAL\\|NUMBER\\|SERIAL\\|MONEY\\)\\b"
                             (upcase type-name))))
         (saw-non-null nil)
         (all-numeric t))
    (if type-numeric
        t
      (cl-loop for row in rows
               while all-numeric
               do (let ((v (dbear-result--row-value row col-idx)))
                    (unless (or (null v) (eq v :null))
                      (setq saw-non-null t)
                      (unless (dbear-result--numeric-value v)
                        (setq all-numeric nil)))))
      (and saw-non-null all-numeric))))

(defun dbear-result--sort-rows (rows)
  "Sort ROWS by current sort state."
  (let ((col-idx (car dbear-result--sort-state))
        (ascending (eq (cdr dbear-result--sort-state) 'ascend))
        (numeric-col (dbear-result--column-sort-numeric-p rows (car dbear-result--sort-state))))
    (sort rows
          (lambda (a b)
            (let ((va (dbear-result--row-value a col-idx))
                  (vb (dbear-result--row-value b col-idx)))
              (if ascending
                  (dbear-result--compare va vb numeric-col)
                (dbear-result--compare vb va numeric-col)))))))

(defun dbear-result--render (&optional title)
  "Render the result table with optional TITLE."
  (let ((inhibit-read-only t)
        (cursor (dbear-result--capture-cursor))
         (row-count (length dbear-result--rows))
         (is-large (> (length dbear-result--rows) dbear-result-large-dataset-threshold)))
    (dbear-result--snapshot-column-widths)
    (dbear-result--remove-column-dividers)
    (erase-buffer)
    ;; Header
    (insert (propertize (or title "Query Results") 'face 'dbear-title))
    (insert "\n")
    ;; Info line
    (insert (format "Rows: %d | Columns: %d" row-count (length dbear-result--columns)))
    (when is-large
      (insert (propertize " (large dataset — sort is page-scoped)" 'face 'warning)))
    (when dbear-result--sql
      (insert (format " | SQL: %s"
                      (truncate-string-to-width
                       (replace-regexp-in-string "[\n\r]+" " " dbear-result--sql)
                       60 nil nil "..."))))
    (insert "\n\n")
    ;; Table
    (if (null dbear-result--rows)
        (progn
          (setq dbear-result--vtable nil
                dbear-result--row-index-cache nil)
          (insert (propertize "No results.\n" 'face 'dbear-info)))
      (dbear-result--insert-vtable))
    ;; Footer
    (insert "\n")
    (dbear-result--insert-pagination)
    (insert "\n")
    (insert (propertize (format "[n/p]Row [h/l,TAB]Col [SPC]View [c/C]Copy [s/S]Sort [/]Filter [G]Grid:%s [|]Line:%s [L]More%s [e]Edit [x]Export [?]Help [q]Quit\n"
                                dbear-result-grid-style
                                (dbear-result--grid-line-style-name)
                                (if dbear-result-auto-load-enabled "(auto)" ""))
                        'face 'dbear-info))
    (goto-char (point-min))
    (dbear-result--restore-cursor cursor)
    (dbear-result--update-header-line)))

(defun dbear-result--insert-vtable ()
  "Insert the vtable for results.
Applies grid style settings for row faces and column dividers."
  (let* ((columns (dbear-result--make-vtable-columns))
         (page-rows (dbear-result--get-page-rows))
         (row-faces (dbear-result--make-row-faces)))
    (dbear-result--index-page page-rows)
    (setq dbear-result--vtable
          (make-vtable
           :columns columns
           :objects page-rows
           :getter #'dbear-result--vtable-getter
           :formatter #'dbear-result--vtable-formatter
           :keymap dbear-result-mode-map
           :separator-width 1
           :divider-width 1
           :row-colors row-faces))
    ;; Add column dividers for full grid mode
    (when (eq dbear-result-grid-style 'full)
      (dbear-result--add-column-dividers))))

(defun dbear-result--row-number-offset ()
  "Return 1 if row numbers are shown (extra column 0), else 0."
  (if dbear-result-show-row-numbers 1 0))

(defun dbear-result--data-column-index (vtable-col)
  "Convert VTABLE-COL index to data column index (accounting for row number)."
  (- vtable-col (dbear-result--row-number-offset)))

(defun dbear-result--make-vtable-columns ()
  "Create vtable column definitions from result columns."
  (let ((data-cols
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
                                  (when width (list :width width))))))
    (if dbear-result-show-row-numbers
        (cons (list :name "#" :min-width 3 :max-width 8 :align 'right)
              data-cols)
      data-cols)))

(defun dbear-result--current-view-rows (&optional start end)
  "Return displayed rows from START (inclusive) to END (exclusive).
Defaults to the full view.  Sort complete intersecting pages before
slicing so a selection has exactly the same order as an export."
  (let* ((rows dbear-result--rows)
         (total (length rows))
         (from (or start 0))
         (to (min (or end total) total)))
    (cond
     ((>= from to) nil)
     ((or (not dbear-result--sort-state)
          (<= total dbear-result-large-dataset-threshold))
      (if (or start end) (cl-subseq rows from to) rows))
     (t
      (let* ((size (max 1 dbear-result-page-size))
             (base (- from (% from size)))
             (cursor (nthcdr base rows))
             (chunks nil))
        (while (< base to)
          ;; Sort a fresh list spine; preserve row identity and source order.
          (let* ((page (cl-loop repeat size while cursor collect (pop cursor)))
                 (sorted (dbear-result--sort-rows page))
                 (limit (min (+ base size) total)))
            (push (if (and (<= from base) (>= to limit))
                      sorted
                    (cl-subseq sorted (max 0 (- from base)) (- (min limit to) base)))
                  chunks))
          (setq base (+ base size)))
        (apply #'nconc (nreverse chunks)))))))

(defun dbear-result--get-page-rows ()
  "Return the rows displayed on the current page."
  (let ((start (* dbear-result--current-page dbear-result-page-size)))
    (dbear-result--current-view-rows start (+ start dbear-result-page-size))))

(defun dbear-result--view-row (index)
  "Return the row at zero-based display INDEX, or nil if absent."
  (car (dbear-result--current-view-rows index (1+ index))))

(defun dbear-result--vtable-getter (row column _vtable)
  "Get value from ROW at COLUMN index for VTABLE.
When row numbers are enabled, column 0 returns the 1-based row number."
  (if (and dbear-result-show-row-numbers (= column 0))
      ;; Row number: use cached row index for O(1) lookup
      (let ((idx (dbear-result--row-index row)))
        (if idx (1+ idx) "?"))
    ;; Data column
    (let ((data-col (dbear-result--data-column-index column)))
      (if (listp row)
          (nth data-col row)
        (aref row data-col)))))

(defun dbear-result--vtable-formatter (value column _vtable)
  "Format VALUE at COLUMN for display in VTABLE."
  (when (and dbear-result--masking-enabled
             (not (and dbear-result-show-row-numbers (= column 0))))
    (let* ((data-col (dbear-result--data-column-index column))
           (col-name (dbear-result--column-name data-col)))
      (setq value (dbear-result--mask-value col-name value))))
  (cond
   ;; Row number column
   ((and dbear-result-show-row-numbers (= column 0))
    (propertize (format "%s" value) 'face 'dbear-result-row-number))
   ;; NULL value — visually distinct
   ((null value)
    (propertize dbear-result-null-string 'face 'dbear-null-value-bg))
   ((numberp value)
    (propertize (number-to-string value) 'face 'dbear-number-value))
   ((stringp value)
    (let ((display-value (replace-regexp-in-string "[\n\r\t]" " " value)))
      (propertize (if (> (length display-value) dbear-result-max-column-width)
                      (concat (substring display-value 0 (- dbear-result-max-column-width 3))
                              dbear-result-truncate-string)
                    display-value)
                  'face 'dbear-string-value)))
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
  "Go to the next page of results.
If on the last page and more rows are available, auto-loads them first."
  (interactive)
  (let ((total-pages (ceiling (/ (float (length dbear-result--rows))
                                 dbear-result-page-size))))
    (cond
     ;; Normal case: advance to next page
     ((< (1+ dbear-result--current-page) total-pages)
      (cl-incf dbear-result--current-page)
      (dbear-result--render))
     ;; Last page with more data available: auto-load
     ((and dbear-result--has-more
           (not dbear-result--loading)
           dbear-result--connection-id)
      (message "Loading more rows...")
      (dbear-result-load-more t))
     (t
      (message "Last page")))))

(defun dbear-result-previous-page ()
  "Go to the previous page of results."
  (interactive)
  (when (> dbear-result--current-page 0)
    (cl-decf dbear-result--current-page)
    (dbear-result--render)))

;;; Cell Operations

(defun dbear-result--get-current-cell ()
  "Get the value of the current data cell (skipping row-number column)."
  (when-let* ((vtable dbear-result--vtable)
              (row (vtable-current-object))
              (raw-col (vtable-current-column))
              (data-col (dbear-result--data-column-index raw-col)))
    (when (>= data-col 0)
      (dbear-result--row-value row data-col))))

(defun dbear-result--cell-selected-p ()
  "Return non-nil when point is on a valid result cell."
  (and dbear-result--vtable
       (vtable-current-object)
       (numberp (vtable-current-column))))

(defun dbear-result-view-cell ()
  "View the full content of the current cell.
Detects JSON, XML, and binary data for appropriate rendering."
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
                  (cond
                   ;; Binary data — hex dump
                   ((and (stringp value)
                         (string-match-p "[[:nonascii:]]\\|[\x00-\x08\x0e-\x1f]" value))
                    (insert (format "Binary data (%d bytes)\n\n" (length value)))
                    (insert "Hex dump:\n")
                    (let ((i 0) (len (length value)))
                      (while (< i len)
                        (let ((end (min (+ i 16) len)))
                          (insert (format "%08x  " i))
                          (cl-loop for j from i below end
                                   do (insert (format "%02x " (aref value j))))
                          (when (< (- end i) 16)
                            (insert (make-string (* 3 (- 16 (- end i))) ?\s)))
                          (insert " |")
                          (cl-loop for j from i below end
                                   do (let ((ch (aref value j)))
                                        (insert (if (<= 32 ch 126)
                                                    (char-to-string ch)
                                                  "."))))
                          (insert "|\n")
                          (setq i end)))))
                   ;; JSON detection
                   ((and (> (length trimmed) 1)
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
                       (insert raw))))
                   ;; XML detection
                   ((and (stringp value)
                         (string-match-p "\\`\\s-*<" trimmed))
                    (insert value)
                    (when (fboundp 'nxml-mode)
                      (nxml-mode)
                      (indent-region (point-min) (point-max))))
                   ;; Normal text
                   (t
                    (insert raw)))))
              (goto-char (point-min)))
            (unless (derived-mode-p 'nxml-mode)
              (special-mode)))
          (require 'dbear-layout)
          (dbear-layout-pop-to-buffer buf 'bottom dbear-result--connection-id))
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
      (kill-new (mapconcat (lambda (v)
                             (dbear-result--tsv-escape
                              (if (or (null v) (eq v :null)) "" (format "%s" v))))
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
    (let ((columns (number-sequence c1 c2))
          (rows (dbear-result--current-view-rows r1 (1+ r2)))
          lines)
      (when include-header
        (push (mapconcat (lambda (col-idx)
                           (dbear-result--tsv-escape
                            (format "%s" (or (dbear-result--column-name col-idx) ""))))
                         columns "\t")
              lines))
      (dolist (row rows)
        (push (mapconcat (lambda (col-idx)
                           (let ((v (dbear-result--row-value row col-idx)))
                             (dbear-result--tsv-escape
                              (if (or (null v) (eq v :null)) "" (format "%s" v)))))
                         columns "\t")
              lines))
      (mapconcat #'identity (nreverse lines) "\n"))))

(defun dbear-result-copy-selection ()
  "Copy selected cell range to kill ring as TSV."
  (interactive)
  (if-let* ((bounds (dbear-result--selection-bounds)))
      (let ((text (dbear-result--range-tsv bounds nil)))
        (kill-new text)
        (message "Selection copied (%d bytes)" (length text)))
    (message "Selection is not complete. Set start with 'm' and end with 'M'.")))

(defun dbear-result-copy-selection-with-header ()
  "Copy selected cell range with header row as TSV."
  (interactive)
  (if-let* ((bounds (dbear-result--selection-bounds)))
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
               (raw-col (vtable-current-column))
               (col-idx (dbear-result--data-column-index raw-col)))
    ;; Don't sort by row-number column
    (when (and dbear-result-show-row-numbers (= raw-col 0))
      (user-error "Cannot sort by row number column"))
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
        (let ((is-large (> (length dbear-result--rows) dbear-result-large-dataset-threshold)))
          (message "Sort: %s %s%s"
                   (dbear-result--column-name (car dbear-result--sort-state))
                   (if (eq (cdr dbear-result--sort-state) 'ascend) "ASC" "DESC")
                   (if is-large " (page-only, large dataset)" "")))
      (message "Sort cleared"))))

(defun dbear-result-clear-sort ()
  "Clear local sort state."
  (interactive)
  (setq dbear-result--sort-state nil)
  (setq dbear-result--current-page 0)
  (dbear-result--apply-view)
  (dbear-result--render)
  (message "Sort cleared"))

(defun dbear-result--compare (a b &optional numeric-col)
  "Compare values A and B for sorting.
When NUMERIC-COL is non-nil, compares numeric strings by numeric value."
  (let ((a-null (or (null a) (eq a :null)))
        (b-null (or (null b) (eq b :null))))
    (cond
     ((and a-null b-null) nil)
     (a-null t)
     (b-null nil)
     ((and (numberp a) (numberp b)) (< a b))
     ((and numeric-col
           (dbear-result--numeric-value a)
           (dbear-result--numeric-value b))
      (dbear-result--decimal-less-p a b))
     (t (string< (format "%s" a) (format "%s" b))))))

;;; Filtering

(defun dbear-result-set-filter (query)
  "Set local row filter to QUERY.
Empty QUERY clears the filter."
  (interactive (list (read-string "Filter rows (empty=clear): "
                                  dbear-result--filter-query)))
  (setq dbear-result--cell-filter nil)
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
  (setq dbear-result--cell-filter nil)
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

(defun dbear-result--export-rows ()
  "Return the rows to export, respecting filter/sort state.
When a filter or sort is active, ask the user which rows to export."
  (when (and dbear-result--has-more
             (not (yes-or-no-p
                   (format "More rows remain on the server. Export from %d loaded rows only? "
                           (length dbear-result--all-rows)))))
    (user-error "Partial export cancelled"))
  (if (or dbear-result--filter-query dbear-result--cell-filter dbear-result--sort-state)
      (let* ((all-label (if dbear-result--has-more
                            "All loaded rows (original, partial)"
                          "All rows (original)"))
             (choice (completing-read
                      "Export: "
                      (list "Current view (filtered/sorted)" all-label)
                      nil t)))
        (if (string-prefix-p "Current" choice)
            (dbear-result--current-view-rows)
          dbear-result--all-rows))
    dbear-result--rows))

(defun dbear-result-export ()
  "Export results to a file.
When a filter or sort is active, asks whether to export the
current view or all original rows."
  (interactive)
  (let ((format (completing-read "Export format: " '("CSV" "TSV" "JSON" "SQL") nil t)))
    (cond
     ((string= format "CSV") (dbear-result-export-csv))
     ((string= format "TSV") (dbear-result-export-tsv))
     ((string= format "JSON") (dbear-result-export-json))
     ((string= format "SQL") (dbear-result-export-sql)))))

(defun dbear-result-export-sql ()
  "Write the selected result view as UTF-8 INSERT statements, without executing them."
  (interactive)
  (require 'dbear-core)
  (let* ((rows (dbear-result--export-rows))
         (table (or (dbear-result--table-name)
                    (string-trim (read-string "Target table for INSERT: ")))))
    (dbear-result--split-qualified-name table t)
    (unless dbear-result--columns
      (user-error "No columns to export"))
    (let ((seen (make-hash-table :test 'equal)))
      (dolist (column dbear-result--columns)
        (let ((name (if (stringp column) column (alist-get 'name column))))
          (when (or (not (stringp name)) (string-blank-p name) (gethash name seen))
            (user-error "SQL export requires distinct non-empty target column names"))
          (puthash name t seen))))
    (let ((file (read-file-name "Export to SQL: " nil nil nil "results.sql")))
      (when (and (file-exists-p file)
                 (not (yes-or-no-p (format "Overwrite %s? " file))))
        (user-error "SQL export cancelled"))
      ;; Generate in the result buffer so column metadata and dialect are available.
      (let ((sql (dbear-result--rows-as-insert rows table))
            (coding-system-for-write 'utf-8-unix))
        (write-region sql nil file nil 'silent))
      (message "Exported %d rows to %s" (length rows) file))))

(defun dbear-result-export-csv ()
  "Export results to CSV."
  (interactive)
  (let* ((cols dbear-result--columns)
         (rows (dbear-result--export-rows))
         (file (read-file-name "Export to CSV: " nil nil nil "results.csv"))
         (row-count (length rows))
         (is-large (> row-count dbear-result-large-dataset-threshold))
         (progress-reporter (when is-large
                              (make-progress-reporter "Exporting CSV..." 0 row-count))))
    (with-temp-file file
      ;; Header
      (insert (mapconcat (lambda (c)
                           (dbear-result--csv-escape
                            (if (stringp c) c (alist-get 'name c))))
                         cols ","))
      (insert "\n")
      ;; Rows with progress for large datasets
      (cl-loop for row in rows
               for i from 0
               do (progn
                    (insert (mapconcat (lambda (v)
                                         (cond
                                          ((or (null v) (eq v :null)) "")
                                          ((and (stringp v) (string-empty-p v)) "\"\"")
                                          (t (dbear-result--csv-escape (format "%s" v)))))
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

(defun dbear-result--tsv-escape (str)
  "Escape STR losslessly for TSV output (backslashes first, then tabs and newlines)."
  (setq str (replace-regexp-in-string "\\\\" "\\\\" str t t))
  (setq str (replace-regexp-in-string "\t" "\\t" str t t))
  (setq str (replace-regexp-in-string "\n" "\\n" str t t))
  (replace-regexp-in-string "\r" "\\r" str t t))

(defun dbear-result-export-tsv ()
  "Export results to TSV."
  (interactive)
  (let* ((cols dbear-result--columns)
         (rows (dbear-result--export-rows))
         (file (read-file-name "Export to TSV: " nil nil nil "results.tsv"))
         (row-count (length rows)))
    (with-temp-file file
      ;; Header
      (insert (mapconcat (lambda (c)
                           (dbear-result--tsv-escape
                            (if (stringp c) c (alist-get 'name c))))
                         cols "\t"))
      (insert "\n")
      ;; Rows
      (dolist (row rows)
        (insert (mapconcat (lambda (v)
                             (dbear-result--tsv-escape
                              (format "%s" (or v ""))))
                           row "\t"))
        (insert "\n")))
    (message "Exported %d rows to %s" row-count file)))

(defun dbear-result-export-json ()
  "Export results to JSON."
  (interactive)
  (let* ((cols dbear-result--columns)
         (rows (dbear-result--export-rows))
         (file (read-file-name "Export to JSON: " nil nil nil "results.json"))
         (unique-cols
          (let ((used (make-hash-table :test 'equal))
                (out nil))
            (dolist (col cols)
              (let* ((lbl (and (listp col) (alist-get 'label col)))
                     (base (or (if (stringp col) col
                                 (or (and (stringp lbl) (not (string-empty-p lbl)) lbl)
                                     (alist-get 'name col)))
                               "col"))
                     (key base)
                     (suffix 2))
                (while (gethash key used)
                  (setq key (format "%s_%d" base suffix)
                        suffix (1+ suffix)))
                (puthash key t used)
                (push key out)))
            (nreverse out)))
         (row-count (length rows))
         (is-large (> row-count dbear-result-large-dataset-threshold))
         (progress-reporter (when is-large
                              (make-progress-reporter "Exporting JSON..." 0 row-count))))
    (with-temp-file file
      (insert "[\n")
      (cl-loop for row in rows
               for i from 0
               for first = t then nil
               do (progn
                    (unless first (insert ",\n"))
                    ;; Build row as alist with disambiguated keys so duplicate column
                    ;; aliases never silently overwrite earlier columns in JSON parsers.
                    (let ((row-alist nil))
                      (cl-loop for col-key in (reverse unique-cols)
                               for val in (reverse row)
                               do (push (cons col-key val) row-alist))
                      (insert "  " (json-encode row-alist)))
                    (when (and progress-reporter (zerop (mod i 1000)))
                      (progress-reporter-update progress-reporter i))))
      (insert "\n]\n"))
    (when progress-reporter
      (progress-reporter-done progress-reporter))
    (message "Exported %d rows to %s" row-count file)))

;;; Lazy Loading

(defun dbear-result--append-page (resultset cursor data &optional advance)
  "Append DATA to RESULTSET, optionally ADVANCE to the next visible page.
CURSOR may be nil on several tabs, so compare resultset identity too."
  (let* ((active (eq resultset (nth dbear-result--active-resultset-index
                                    dbear-result--resultsets)))
         (rows (alist-get 'rows data))
         (new-rows (if (vectorp rows) (append rows nil) rows))
         (more (eq t (alist-get 'has_more data)))
         (binary (alist-get 'binary_cells data)))
    (when (if active
              (equal cursor dbear-result--cursor-id)
            (and (memq resultset dbear-result--resultsets)
                 (equal cursor (plist-get resultset :cursor-id))))
      (when binary
        (dbear-result--tag-binary-cells new-rows binary))
      (let ((combined (append (if active dbear-result--all-rows
                                (plist-get resultset :rows))
                              new-rows)))
        (when resultset
          (setf (plist-get resultset :rows) combined
                (plist-get resultset :has-more) more
                (plist-get resultset :cursor-id) (and more cursor)))
        (when active
          (setq dbear-result--all-rows combined
                dbear-result--has-more more
                dbear-result--cursor-id (and more cursor))
          (dbear-result--apply-view)
          (when (and advance
                     (< (* (1+ dbear-result--current-page) dbear-result-page-size)
                        (length dbear-result--rows)))
            (cl-incf dbear-result--current-page))
          (message "Loaded %d more rows (total: %d)"
                   (length new-rows) (length combined)))))))

(defun dbear-result-load-more (&optional advance)
  "Load more rows, optionally ADVANCE if still on the requesting page."
  (interactive)
  (cond
   ((not dbear-result--has-more)
    (message "No more rows available"))
   (dbear-result--loading
    (message "Already loading..."))
   ((not dbear-result--connection-id)
    (message "No connection available"))
   (t
    (require 'dbear-core)
    (let ((buf (current-buffer))
          (generation dbear-result--generation)
          (token (make-symbol "fetch-more"))
          (page dbear-result--current-page)
          (view dbear-result--rows)
          (resultset (nth dbear-result--active-resultset-index dbear-result--resultsets))
          (cursor dbear-result--cursor-id))
      (cl-labels ((finish (response failure)
                    (when (buffer-live-p buf)
                      (with-current-buffer buf
                        (when (and (= generation dbear-result--generation)
                                   (eq dbear-result--loading token))
                          (setq dbear-result--loading nil)
                          (when response
                            (dbear-result--append-page
                             resultset cursor (alist-get 'data response)
                             (and advance (= page dbear-result--current-page)
                                  (eq view dbear-result--rows))))
                          (dbear-result--render)
                          (when failure
                            (dbear-error-handle failure "Loading more rows")))))))
        (setq dbear-result--loading token)
        (condition-case err
            (progn
              (dbear-result--render)
              (dbear-core-fetch-more
               dbear-result--connection-id
               :cursor-id cursor
               :fetch-size dbear-result-page-size
               :callback (lambda (response) (finish response nil))
               :error-callback (lambda (failure) (finish nil failure))))
          ((error quit)
           (finish nil nil)
           (signal (car err) (cdr err)))))))))

(defun dbear-result-goto-source ()
  "Jump back to the source buffer (query editor or browser)."
  (interactive)
  (cond
   ((and dbear-result--source-buffer
         (buffer-live-p dbear-result--source-buffer))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer dbear-result--source-buffer nil dbear-result--connection-id))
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
    (princ "  { }, , .         Narrow/widen current column\n")
    (princ "  G                Cycle grid style (none/minimal/horizontal/full)\n")
    (princ "  |                Cycle line style (solid/dashed/dotted)\n\n")
    (princ "Data Actions\n")
    (princ "  SPC/RET          View full cell value\n")
    (princ "  c                Copy cell\n")
    (princ "  C                Copy row (TSV)\n")
    (princ "  I                Copy as INSERT statement(s)\n")
    (princ "  V                Copy as CSV (with headers)\n")
    (princ "  m / M            Mark selection start/end\n")
    (princ "  w / W            Copy selection (TSV / +header)\n")
    (princ "  x                Export (CSV/TSV/JSON/SQL)\n")
    (princ "  L                Load more rows (auto-loads on scroll)\n")
    (princ "  b                Go to source (query editor/browser)\n")
    (princ "  H                Go to DBear home screen\n")
    (princ "  g                Refresh query\n")
    (princ "  q                Quit\n")
    (princ "\nEdit Actions (requires primary key)\n")
    (princ "  e                Edit cell at point (minibuffer)\n")
    (princ "  E                Toggle edit mode reminder\n")
    (princ "  i                Insert new row\n")
    (princ "  M-d              Delete row at point\n")
    (princ "  C-c i / C-c d    Stage insert / delete\n")
    (princ "  C-c p            Preview pending SQL\n")
    (princ "  C-c C-c          Submit pending changes\n")
    (princ "  C-c C-k          Discard all pending edits\n")))

(defun dbear-result-go-home ()
  "Switch to the DBear home screen."
  (interactive)
  (require 'dbear-home)
  (dbear-home))

;;; Grid Style Commands

(defun dbear-result-cycle-grid-style ()
  "Cycle through grid styles: none → minimal → horizontal → full."
  (interactive)
  (setq dbear-result-grid-style
        (pcase dbear-result-grid-style
          ('none 'minimal)
          ('minimal 'horizontal)
          ('horizontal 'full)
          ('full 'none)))
  (dbear-result--remove-column-dividers)
  (dbear-result--render)
  (message "Grid style: %s" dbear-result-grid-style))

(defun dbear-result-cycle-grid-line-style ()
  "Cycle through grid line styles: solid → dashed → dotted."
  (interactive)
  (setq dbear-result-grid-line-style
        (pcase dbear-result-grid-line-style
          ('line 'dashed)
          ('dashed 'dotted)
          ('dotted 'line)))
  (dbear-result--remove-column-dividers)
  (dbear-result--render)
  (message "Grid line style: %s" (dbear-result--grid-line-style-name)))

;;; Refresh

(defconst dbear-result--watch-safe-functions
  '("COUNT" "SUM" "AVG" "MIN" "MAX"
    "COALESCE" "NULLIF" "IFNULL" "NVL" "IIF" "GREATEST" "LEAST"
    "CAST" "CONVERT" "TYPEOF"
    "LOWER" "UPPER" "LENGTH" "CHAR_LENGTH" "OCTET_LENGTH" "BIT_LENGTH"
    "SUBSTR" "SUBSTRING" "TRIM" "LTRIM" "RTRIM" "CONCAT" "CONCAT_WS"
    "LEFT" "RIGHT" "REPLACE" "POSITION" "STRPOS" "INSTR" "LPAD" "RPAD"
    "ABS" "ROUND" "FLOOR" "CEIL" "CEILING" "MOD" "POWER" "SQRT" "SIGN"
    "EXTRACT" "DATE_TRUNC" "DATE_PART" "DATE" "TIME" "TIMESTAMP"
    "YEAR" "MONTH" "DAY" "HOUR" "MINUTE" "SECOND"
    "NOW" "CURRENT_DATE" "CURRENT_TIME" "CURRENT_TIMESTAMP" "LOCALTIME" "LOCALTIMESTAMP"
    "JSON_EXTRACT" "JSON_VALUE" "JSONB_EXTRACT_PATH" "JSONB_EXTRACT_PATH_TEXT"
    ;; SQL syntax keywords that precede '('
    "EXISTS" "IN" "ANY" "ALL" "SOME" "NOT" "AND" "OR" "OVER" "FILTER" "WITHIN"
    "ARRAY" "ROW" "VALUES" "USING" "ON" "WHEN" "THEN" "ELSE" "CASE" "AS"
    "FROM" "WHERE" "HAVING" "GROUP" "ORDER" "PARTITION" "DISTINCT"
    "SELECT" "UNION" "INTERSECT" "EXCEPT" "LIMIT" "OFFSET" "FETCH"
    "LEFT" "RIGHT" "INNER" "OUTER" "CROSS" "JOIN" "NATURAL" "FULL")
  "Allowlist of pure SQL functions and keywords permitted in Watch mode.")

(defun dbear-result--dollar-quote-dialect-p ()
  "Return non-nil if the active driver supports dollar-quoted string literals (`$$...$$')."
  (let ((drv (downcase (or (dbear-result--active-driver) ""))))
    (and (not (string-empty-p drv))
         (string-match-p
          "\\`\\(?:postgres\\|postgresql\\|timescaledb\\|cockroachdb\\|redshift\\|greenplum\\|duckdb\\|snowflake\\)"
          drv))))

(defun dbear-result--pg-escape-string-dialect-p ()
  "Return non-nil if the active driver supports PostgreSQL/DuckDB `E'...'' escape strings."
  (let ((drv (downcase (or (dbear-result--active-driver) ""))))
    (and (not (string-empty-p drv))
         (string-match-p
          "\\`\\(?:postgres\\|postgresql\\|timescaledb\\|cockroachdb\\|redshift\\|greenplum\\|duckdb\\)"
          drv))))

(defun dbear-result--oracle-q-quote-dialect-p ()
  "Return non-nil if the active driver supports Oracle `q'...'' alternative quote literals."
  (let ((drv (downcase (or (dbear-result--active-driver) ""))))
    (and (not (string-empty-p drv))
         (string-match-p "\\`oracle" drv))))

(defun dbear-result--oracle-q-quote-start-len (sql pos)
  "If POS in SQL starts an Oracle `q'...'' or `nq'...'' literal, return prefix length (2 or 3)."
  (let ((len (length sql)))
    (cond
     ((and (< (1+ pos) len)
           (memq (aref sql pos) '(?Q ?q))
           (= (aref sql (1+ pos)) ?'))
      2)
     ((and (< (+ pos 2) len)
           (memq (aref sql pos) '(?N ?n))
           (memq (aref sql (1+ pos)) '(?Q ?q))
           (= (aref sql (+ pos 2)) ?'))
      3)
     (t nil))))

(defun dbear-result--oracle-q-quote-end (sql pos prefix-len)
  "Scan Oracle q-quote literal starting at POS with PREFIX-LEN (`q''=2 or `nq''=3).
Return index immediately after closing `<d>'' or nil if unterminated."
  (let ((len (length sql))
        (delim-pos (+ pos prefix-len)))
    (when (< (1+ delim-pos) len)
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
        (when close-pos
          (+ close-pos 2))))))

(defun dbear-result--executable-comment-at-p (sql pos)
  "Return non-nil if POS in SQL starts a MySQL (`/*!') or MariaDB (`/*M!') executable comment."
  (let ((len (length sql)))
    (and (< (+ pos 2) len)
         (= (aref sql pos) ?/)
         (= (aref sql (1+ pos)) ?*)
         (or (= (aref sql (+ pos 2)) ?!)
             (and (< (+ pos 3) len)
                  (memq (aref sql (+ pos 2)) '(?M ?m))
                  (= (aref sql (+ pos 3)) ?!))))))

(defun dbear-result--tokenize-sql-for-watch (sql)
  "Tokenize SQL in a single left-to-right pass for Watch mode call inspection.
Accurately skips `--' and `/* */' comments and `'...'` / `$tag$...$tag$` string
literals before classifying quoted identifiers, bare identifiers, dots, and `('."
  (let* ((s (or sql ""))
         (len (length s))
         (i 0)
         (tokens nil))
    (while (< i len)
      (let ((ch (aref s i)))
        (cond
         ;; Whitespace
         ((memq ch '(?\s ?\t ?\n ?\r ?\f))
          (setq i (1+ i)))
         ;; Line comment -- ... (on MySQL/MariaDB, requires trailing whitespace/control/EOF)
         ((and (= ch ?-) (< (1+ i) len) (= (aref s (1+ i)) ?-)
               (or (not (dbear-result--mysql-comment-dialect-p))
                   (>= (+ i 2) len)
                   (<= (aref s (+ i 2)) ?\s)))
          (setq i (+ i 2))
          (while (and (< i len) (/= (aref s i) ?\n))
            (setq i (1+ i))))
         ;; MySQL/MariaDB # line comment
         ((and (= ch ?#) (dbear-result--mysql-comment-dialect-p))
          (setq i (1+ i))
          (while (and (< i len) (/= (aref s i) ?\n))
            (setq i (1+ i))))
         ;; Block comment /* ... */ (reject MySQL /*! and MariaDB /*M! executable comments)
         ((and (= ch ?/) (< (1+ i) len) (= (aref s (1+ i)) ?*))
          (if (dbear-result--executable-comment-at-p s i)
              (progn
                (setq i len)
                (push '(executable-comment . "/*!") tokens))
            (let ((depth 1)
                  (allow-nest (not (dbear-result--mysql-comment-dialect-p))))
              (setq i (+ i 2))
              (while (and (< (1+ i) len) (> depth 0))
                (cond
                 ((and allow-nest (= (aref s i) ?/) (= (aref s (1+ i)) ?*))
                  (setq depth (1+ depth) i (+ i 2)))
                 ((and (= (aref s i) ?*) (= (aref s (1+ i)) ?/))
                  (setq depth (1- depth) i (+ i 2)))
                 (t
                  (setq i (1+ i)))))
              (when (> depth 0)
                (setq i len)
                (push '(unterminated . "/*") tokens)))))
         ;; Oracle alternative quote literal q'<d>...<d>' / nq'<d>...<d>'
         ((and (dbear-result--oracle-q-quote-dialect-p)
               (dbear-result--oracle-q-quote-start-len s i))
          (let* ((plen (dbear-result--oracle-q-quote-start-len s i))
                 (end-pos (dbear-result--oracle-q-quote-end s i plen)))
            (if end-pos
                (progn
                  (setq i end-pos)
                  (push '(literal . "") tokens))
              (setq i len)
              (push '(unterminated . "q'") tokens))))
         ;; PostgreSQL/DuckDB escape string literal E'...' / e'...' (handles \' and \\)
         ((and (dbear-result--pg-escape-string-dialect-p)
               (memq ch '(?E ?e)) (< (1+ i) len) (= (aref s (1+ i)) ?'))
          (let ((done nil))
            (setq i (+ i 2))
            (while (and (< i len) (not done))
              (let ((c (aref s i)))
                (cond
                 ((= c ?\\)
                  (setq i (min len (+ i 2))))
                 ((= c ?')
                  (if (and (< (1+ i) len) (= (aref s (1+ i)) ?'))
                      (setq i (+ i 2))
                    (setq i (1+ i)
                          done t)))
                 (t
                  (setq i (1+ i))))))
            (push (if done '(literal . "") '(unterminated . "E'")) tokens)))
         ;; Single-quoted string literal '...' (handles '' and dialect backslash escapes)
         ((= ch ?')
          (let* ((backslash-esc (dbear-result--mysql-backslash-dialect-p))
                 (done nil))
            (setq i (1+ i))
            (while (and (< i len) (not done))
              (let ((c (aref s i)))
                (cond
                 ((and backslash-esc (= c ?\\))
                  (setq i (min len (+ i 2))))
                 ((= c ?')
                  (if (and (< (1+ i) len) (= (aref s (1+ i)) ?'))
                      (setq i (+ i 2))
                    (setq i (1+ i)
                          done t)))
                 (t
                  (setq i (1+ i))))))
            (push (if done '(literal . "") '(unterminated . "'")) tokens)))
         ;; PostgreSQL/DuckDB/Snowflake dollar-quoted string $tag$...$tag$
         ((and (= ch ?$)
               (dbear-result--dollar-quote-dialect-p)
               (let ((case-fold-search nil))
                 (string-match "\\`\\$[A-Za-z0-9_]*\\$" (substring s i))))
          (let* ((tag (match-string 0 (substring s i)))
                 (tag-len (length tag))
                 (close-pos (string-search tag s (+ i tag-len))))
            (if close-pos
                (progn
                  (setq i (+ close-pos tag-len))
                  (push '(literal . "") tokens))
              (setq i len)
              (push (cons 'unterminated tag) tokens))))
         ;; Quoted identifier: "...", `...`, and [...] only on MSSQL/Sybase dialects
         ((or (memq ch '(?\" ?`))
              (and (= ch ?\[)
                   (let ((drv (downcase (or (dbear-result--active-driver) ""))))
                     (string-match-p "mssql\\|sqlserver\\|sybase\\|jtds\\|access" drv))))
          (let* ((end-ch (if (= ch ?\[) ?\] ch))
                 (backslash-esc (and (= ch ?\") (dbear-result--mysql-backslash-dialect-p)))
                 (buf nil)
                 (done nil))
            (setq i (1+ i))
            (while (and (< i len) (not done))
              (cond
               ((and backslash-esc (= (aref s i) ?\\) (< (1+ i) len))
                (push (aref s (1+ i)) buf)
                (setq i (+ i 2)))
               ((= (aref s i) end-ch)
                (if (and (< (1+ i) len) (= (aref s (1+ i)) end-ch))
                    (progn
                      (push end-ch buf)
                      (setq i (+ i 2)))
                  (setq i (1+ i)
                        done t)))
               (t
                (push (aref s i) buf)
                (setq i (1+ i)))))
            (push (if done
                      (cons 'quoted (apply #'string (nreverse buf)))
                    (cons 'unterminated (char-to-string ch)))
                  tokens)))
         ;; Bare identifier (ASCII + non-ASCII Unicode letters/identifiers)
         ((or (and (>= ch ?A) (<= ch ?Z))
              (and (>= ch ?a) (<= ch ?z))
              (= ch ?_)
              (>= ch 128))
          (let ((start i))
            (setq i (1+ i))
            (while (and (< i len)
                        (let ((c (aref s i)))
                          (or (and (>= c ?A) (<= c ?Z))
                              (and (>= c ?a) (<= c ?z))
                              (and (>= c ?0) (<= c ?9))
                              (= c ?_)
                              (= c ?$)
                              (>= c 128))))
              (setq i (1+ i)))
            (push (cons 'ident (substring s start i)) tokens)))
         ;; Dot
         ((= ch ?.)
          (push '(dot . ".") tokens)
          (setq i (1+ i)))
         ;; Left paren
         ((= ch ?\()
          (push '(lparen . "(") tokens)
          (setq i (1+ i)))
         ;; Any other character
         (t
          (push '(other . "") tokens)
          (setq i (1+ i))))))
    (nreverse tokens)))

(defun dbear-result--watch-unsafe-call (sql)
  "Return the first disallowed function call or sequence increment in SQL, or nil if watch-safe."
  (let ((tokens (dbear-result--tokenize-sql-for-watch sql))
        (prev2 nil)
        (prev1 nil)
        (unsafe nil))
    (dolist (tok tokens)
      (unless unsafe
        (cond
         ;; Unterminated literal/comment or MySQL executable comment: refuse watch mode
         ((eq (car tok) 'unterminated)
          (setq unsafe (format "unterminated %s" (cdr tok))))
         ((eq (car tok) 'executable-comment)
          (setq unsafe (format "executable comment %s" (cdr tok))))
         ;; Function call: ident(...) or quoted(...) or schema.ident(...)
         ((eq (car tok) 'lparen)
          (cond
           ((eq (car prev1) 'quoted)
            (setq unsafe (cdr prev1)))
           ((eq (car prev1) 'ident)
            (if (eq (car prev2) 'dot)
                (setq unsafe (concat "." (cdr prev1)))
              (unless (member (upcase (cdr prev1)) dbear-result--watch-safe-functions)
                (setq unsafe (cdr prev1)))))))
         ;; Oracle / Postgres / DB2 parentheseless sequence increment: seq.NEXTVAL
         ((and (eq (car prev1) 'dot)
               (memq (car tok) '(ident quoted))
               (string= (upcase (cdr tok)) "NEXTVAL"))
          (setq unsafe ".NEXTVAL"))
         ;; ANSI SQL / MSSQL / DB2 / H2 sequence increment: NEXT VALUE FOR seq
         ((and (eq (car prev2) 'ident)
               (string= (upcase (cdr prev2)) "NEXT")
               (eq (car prev1) 'ident)
               (string= (upcase (cdr prev1)) "VALUE")
               (eq (car tok) 'ident)
               (string= (upcase (cdr tok)) "FOR"))
          (setq unsafe "NEXT VALUE FOR"))))
      (setq prev2 prev1
            prev1 tok))
    unsafe))

(defun dbear-result--watch-safe-sql-p (sql)
  "Return non-nil if SQL is strictly read-only and free of mutating function calls."
  (and (dbear-result--read-only-sql-p sql)
       (null (dbear-result--watch-unsafe-call sql))))

(defun dbear-result--read-only-sql-p (sql)
  "Return non-nil if SQL is a side-effect-free read-only query safe to re-execute."
  (let* ((cleaned (string-trim
                   (replace-regexp-in-string
                    "\\`\\(?:--[^\n]*\n\\|/\\*\\(?:.\\|\n\\)*?\\*/\\|[ \t\n\r]+\\)+"
                    ""
                    (or sql ""))))
         (case-fold-search t))
    (and (not (string-empty-p cleaned))
         (string-match-p
          "\\`\\(?:SELECT\\|SHOW\\|DESCRIBE\\|DESC\\|VALUES\\|TABLE\\)\\b"
          cleaned)
         (not (string-match-p "\\bINTO\\b" cleaned))
         (not (string-match-p "\\bFOR\\s-+\\(?:UPDATE\\|NO\\s-+KEY\\s-+UPDATE\\|SHARE\\)\\b" cleaned))
         (not (string-match-p "\\b\\(?:INSERT\\|UPDATE\\|DELETE\\|MERGE\\|CREATE\\|DROP\\|ALTER\\|TRUNCATE\\)\\b" cleaned)))))

(defun dbear-result--request-refresh (conn-id sql callback)
  "Run SQL on CONN-ID and pass the response and its freshness to CALLBACK.
A superseded response still needs to release any cursor it returned."
  (let ((buf (current-buffer))
        (token (make-symbol "refresh")))
    (setq dbear-result--refresh-token token)
    (cl-labels ((finish ()
                  (when (buffer-live-p buf)
                    (with-current-buffer buf
                      (when (eq token dbear-result--refresh-token)
                        (setq dbear-result--refresh-token nil)
                        t)))))
      (condition-case err
          (dbear-core-query
           conn-id sql
           :callback (lambda (response) (funcall callback response (finish)))
           :error-callback (lambda (failure)
                             (when (finish)
                               (message "Refresh failed: %s" failure))))
        ((error quit)
         (finish)
         (signal (car err) (cdr err)))))))

(defun dbear-result-refresh ()
  "Re-execute the query and refresh results in place (read-only queries only)."
  (interactive)
  (when dbear-result--submitting
    (user-error "Cannot refresh while submission is in progress"))
  (when (and dbear-result--connection-id dbear-result--sql)
    (unless (dbear-result--watch-safe-sql-p dbear-result--sql)
      (let ((bad-fn (dbear-result--watch-unsafe-call dbear-result--sql)))
        (user-error "Refusing to refresh query: %s"
                    (if bad-fn
                        (format "invokes non-allowlisted function `%s' (could mutate state)" bad-fn)
                      "query is not strictly read-only"))))
    (let ((proceed t))
      (when (dbear-result--has-unsaved-changes-p)
        (if (called-interactively-p 'any)
            (if (yes-or-no-p "Unsaved edits/inserts/deletes exist. Discard and refresh? ")
                (setq dbear-result--pending-edits nil
                      dbear-result--pending-inserts nil
                      dbear-result--pending-deletes nil)
              (setq proceed nil)
              (message "Refresh cancelled"))
          (setq proceed nil)
          (message "DBear: Skipping auto-refresh while unsaved changes exist")))
      (when proceed
        (require 'dbear-core)
        (let ((buf (current-buffer))
              (conn-id dbear-result--connection-id)
              (sql dbear-result--sql)
              (src-buf dbear-result--source-buffer)
              (src-tbl dbear-result--source-table)
              (title (buffer-name))
              (expected-gen dbear-result--generation)
              (src-tt dbear-result--table-type))
          (message "Refreshing results...")
          (dbear-result--request-refresh
           conn-id sql
           (lambda (response current)
             (let* ((data (alist-get 'data response))
                    (qr (or (alist-get 'query_result data) data))
                    (cols (alist-get 'columns qr))
                    (rows (alist-get 'rows qr))
                    (bin-cells (alist-get 'binary_cells qr))
                    (bin-present (and (assq 'binary_cells qr) t))
                    (cid (alist-get 'cursor_id qr))
                    (hm (eq (alist-get 'has_more qr) t))
                    (applied nil))
               (when (and current (buffer-live-p buf))
                 (with-current-buffer buf
                   (when (and (eql dbear-result--generation expected-gen)
                              (not (dbear-result--has-unsaved-changes-p)))
                     (setq applied t)
                     (dbear-result-display
                      cols rows
                      :title title
                      :sql sql
                      :connection-id conn-id
                      :cursor-id cid
                      :has-more hm
                      :target-buffer buf
                      :source-buffer src-buf
                      :source-table src-tbl
                      :table-type src-tt
                      :binary-cells bin-cells
                      :binary-cells-present bin-present
                      :preserve-watch-timer t))))
               (when (and (not applied) hm cid (dbear-core-running-p))
                 (ignore-errors
                   (dbear-core-request "close_cursor"
                                       `((connection_id . ,conn-id)
                                         (cursor_id . ,cid))
                                       :callback #'ignore
                                       :error-callback #'ignore
                                       :timeout 5)))))))))))

;;; Copy-As Commands (DBeaver/DataGrip style)

(defun dbear-result--mysql-backslash-dialect-p (&optional driver)
  "Return non-nil if DRIVER interprets backslash escapes inside SQL strings."
  (let ((d (downcase (or driver (dbear-result--active-driver) ""))))
    (and (not (string-match-p "oceanbase_oracle" d))
         (string-match-p "\\(?:mysql\\|mariadb\\|tidb\\|starrocks\\|doris\\|oceanbase\\|singlestore\\|polardb\\|clickhouse\\|hive\\|spark\\|snowflake\\)" d))))

(defun dbear-result--mysql-comment-dialect-p (&optional driver)
  "Return non-nil if DRIVER uses MySQL-style `#` and `-- ` comment rules."
  (let ((d (downcase (or driver (dbear-result--active-driver) ""))))
    (and (not (string-match-p "oceanbase_oracle" d))
         (string-match-p "\\(?:mysql\\|mariadb\\|tidb\\|starrocks\\|doris\\|oceanbase\\|singlestore\\|polardb\\)" d))))

(defun dbear-result--format-binary-literal (hex &optional driver)
  "Format even-length HEX string as a dialect-appropriate SQL binary literal."
  (let ((d (downcase (or driver (dbear-result--active-driver) ""))))
    (cond
     ((string-match-p "\\`\\(?:postgresql\\|postgres\\|cockroachdb\\|timescaledb\\|redshift\\|greenplum\\)" d)
      (format "'\\x%s'::bytea" hex))
     ((string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" d)
      (format "0x%s" hex))
     (t
      (format "X'%s'" hex)))))

(defun dbear-result--sql-escape-value (value &optional driver)
  "Format VALUE as a dialect-safe SQL literal for INSERT statements."
  (cond
   ((or (null value) (eq value :null)) "NULL")
   ((numberp value) (number-to-string value))
   (t (concat "'" (dbear-result--sql-escape (format "%s" value) driver) "'"))))

(defun dbear-result--plain-column-name (idx)
  "Get the bare column name for IDX (without type annotation)."
  (let ((col (nth idx dbear-result--columns)))
    (if (stringp col) col (or (alist-get 'name col) (format "col%d" idx)))))

(defun dbear-result--binary-col-p (col-index)
  "Return non-nil if column at COL-INDEX has a binary/BLOB SQL type."
  (let* ((col (nth col-index dbear-result--columns))
         (ctype (and (listp col) (or (alist-get 'type col) (alist-get 'type_name col)))))
    (and (stringp ctype)
         (let ((case-fold-search t))
           (string-match-p "BLOB\\|BYTEA\\|BINARY\\|RAW\\|IMAGE" ctype)))))

(defun dbear-result--rows-as-insert (rows &optional table-name)
  "Generate INSERT statement(s) for ROWS.
TABLE-NAME defaults to the source table or \"table_name\".
Emits SQL hex literals X'...' for binary/BLOB columns."
  (let* ((driver (dbear-result--active-driver))
         (raw-tbl (or table-name dbear-result--source-table "table_name"))
         (tbl (mapconcat (lambda (seg)
                           (dbear-core-quote-identifier (dbear-result--unquote-ident seg) driver))
                         (dbear-result--split-qualified-name raw-tbl) "."))
         (col-count (length dbear-result--columns))
         (has-bin-meta dbear-result--has-binary-cell-meta)
         (binary-cols (mapcar #'dbear-result--binary-col-p
                              (number-sequence 0 (1- col-count))))
         (col-names (mapconcat
                     (lambda (i) (dbear-core-quote-identifier
                                  (dbear-result--plain-column-name i) driver))
                     (number-sequence 0 (1- col-count))
                     ", ")))
    (with-temp-buffer
      (dolist (row rows)
        (insert (format "INSERT INTO %s (%s) VALUES (" tbl col-names))
        (let ((vals nil))
          (dotimes (i col-count)
            (let ((v (dbear-result--row-value row i)))
              (push (if (and (stringp v)
                             (or (get-text-property 0 'dbear-binary v)
                                 (and (not has-bin-meta)
                                      (nth i binary-cols)))
                             (string-match "\\`0x\\([0-9a-fA-F]*\\)\\'" v)
                             (zerop (% (length (match-string 1 v)) 2)))
                        (dbear-result--format-binary-literal (match-string 1 v) driver)
                      (dbear-result--sql-escape-value v driver))
                    vals)))
          (insert (mapconcat #'identity (nreverse vals) ", ")))
        (insert ");\n"))
      (buffer-string))))

(defun dbear-result--rows-as-csv (rows &optional include-header separator)
  "Generate CSV/TSV string for ROWS.
When INCLUDE-HEADER is non-nil, prepend column headers.
SEPARATOR defaults to \",\"."
  (let* ((sep (or separator ","))
         (col-count (length dbear-result--columns))
         (col-names (mapcar #'dbear-result--plain-column-name
                            (number-sequence 0 (1- col-count)))))
    (with-temp-buffer
      (when include-header
        (insert (mapconcat
                 (lambda (name)
                   (if (string= sep ",")
                       (dbear-result--csv-escape name)
                     name))
                 col-names
                 sep))
        (insert "\n"))
      (dolist (row rows)
        (insert (mapconcat
                 (lambda (i)
                   (let ((raw (dbear-result--row-value row i)))
                     (cond
                      ((or (null raw) (eq raw :null)) "")
                      ((string= sep ",")
                       (let ((s (format "%s" raw)))
                         (if (string-empty-p s)
                             "\"\""
                           (dbear-result--csv-escape s))))
                      ((string= sep "\t")
                       (dbear-result--tsv-escape (format "%s" raw)))
                      (t (format "%s" raw)))))
                 (number-sequence 0 (1- col-count))
                 sep))
        (insert "\n"))
      (buffer-string))))

(defun dbear-result--target-rows-for-copy ()
  "Return rows for copy-as commands.
Uses selection if set, otherwise uses current row."
  (if-let* ((bounds (dbear-result--selection-bounds)))
      (dbear-result--current-view-rows (car bounds) (1+ (nth 2 bounds)))
    (when-let* ((vtable dbear-result--vtable)
                (row (vtable-current-object)))
      (list row))))

(defun dbear-result-copy-as-insert ()
  "Copy selected rows (or current row) as INSERT statements.
Copies to the kill ring.  Uses source table name when available."
  (interactive)
  (if-let* ((rows (dbear-result--target-rows-for-copy)))
      (let ((text (dbear-result--rows-as-insert rows)))
        (kill-new text)
        (message "Copied %d INSERT statement%s (%d bytes)"
                 (length rows)
                 (if (= (length rows) 1) "" "s")
                 (length text)))
    (message "No row selected")))

(defun dbear-result-copy-as-csv ()
  "Copy selected rows (or current row) as CSV with headers.
Copies to the kill ring."
  (interactive)
  (if-let* ((rows (dbear-result--target-rows-for-copy)))
      (let ((text (dbear-result--rows-as-csv rows t ",")))
        (kill-new text)
        (message "Copied %d row%s as CSV (%d bytes)"
                 (length rows)
                 (if (= (length rows) 1) "" "s")
                 (length text)))
    (message "No row selected")))

;;; Edit In-Place

(defun dbear-result--column-names ()
  "Return list of bare column name strings."
  (cl-loop for i from 0 below (length dbear-result--columns)
           collect (dbear-result--plain-column-name i)))

(defun dbear-result--current-row-index ()
  "Return the data row index (into `dbear-result--rows') at point, or nil."
  (when-let* ((vtable dbear-result--vtable)
              (obj (vtable-current-object)))
    (dbear-result--row-index obj)))

(defun dbear-result--current-column-name ()
  "Return the column name string at point, or nil."
  (when-let* ((vtable dbear-result--vtable)
              (raw-col (vtable-current-column))
              (data-col (dbear-result--data-column-index raw-col)))
    (when (>= data-col 0)
      (dbear-result--plain-column-name data-col))))

(defun dbear-result--cell-value (row-idx col-name)
  "Return the value at ROW-IDX for COL-NAME in the current displayed view, or nil."
  (let* ((col-idx (cl-position col-name (dbear-result--column-names)
                               :test #'equal))
         (row (dbear-result--view-row row-idx)))
    (when (and col-idx row)
      (dbear-result--row-value row col-idx))))

(defun dbear-result--tokenize-top-level-sql (sql)
  "Tokenize top-level SQL into a list of (TYPE . VALUE) cons cells.
Skips SQL comments (`-- ...', nested `/* ... */') and collapses parenthesized
groups `(...)' into `(group . nil)'.  Distinguishes unquoted identifiers
`(ident . STR)' from quoted identifiers `(qident . STR)' (`\"...\"', `` `...` '',
`[...]'), string literals `(string . nil)', punctuation `(dot . \".\")',
`(comma . \",\")', `(semi . \";\")', and `(other . STR)'.
Returns nil (fail-closed) on unclosed quotes, comments, or parentheses."
  (let ((len (length sql))
        (i 0)
        (tokens nil)
        (failed nil))
    (cl-labels
        ((ident-start-p (ch)
           (or (and (>= ch ?a) (<= ch ?z))
               (and (>= ch ?A) (<= ch ?Z))
               (= ch ?_)))
         (ident-cont-p (ch)
           (or (ident-start-p ch)
               (and (>= ch ?0) (<= ch ?9))
               (= ch ?$)))
         (skip-delimited (open-ch close-ch &optional backslash-esc)
           "Scan from current I (at OPEN-CH) to matching CLOSE-CH with doubled escape.
When BACKSLASH-ESC is non-nil, `\\X' skips the escaped character.
Returns substring or sets FAILED."
           (let ((start i)
                 (j (1+ i))
                 (done nil))
             (while (and (< j len) (not done))
               (let ((c (aref sql j)))
                 (cond
                  ((and backslash-esc (= c ?\\) (< (1+ j) len))
                   (setq j (+ j 2)))
                  ((= c close-ch)
                   (if (and (< (1+ j) len) (= (aref sql (1+ j)) close-ch))
                       (setq j (+ j 2))
                     (setq j (1+ j) done t)))
                  (t
                   (setq j (1+ j))))))
             (if done
                 (prog1 (substring sql start j)
                   (setq i j))
               (setq failed t i len)
               nil)))
         (dollar-quote-tag-at (pos)
           "Return dollar-quote tag (e.g. `$$' or `$fn$') starting at POS, or nil."
           (when (and (< pos len) (= (aref sql pos) ?$))
             (let ((j (1+ pos)))
               (when (and (< j len) (ident-start-p (aref sql j)))
                 (setq j (1+ j))
                 (while (and (< j len)
                             (/= (aref sql j) ?$)
                             (ident-cont-p (aref sql j)))
                   (setq j (1+ j))))
               (when (and (< j len) (= (aref sql j) ?$))
                 (substring sql pos (1+ j))))))
         (skip-dollar-string (tag)
           "Skip a PostgreSQL dollar-quoted string starting with TAG (case-sensitive)."
           (let* ((case-fold-search nil)
                  (close-pos (string-match (regexp-quote tag) sql (+ i (length tag)))))
             (if close-pos
                 (progn (setq i (+ close-pos (length tag))) t)
               (setq failed t i len)
               nil)))
         (skip-oracle-q-string (plen)
           "Skip an Oracle q'<d>...<d>' / nq'<d>...<d>' literal starting at I."
           (let ((end-pos (dbear-result--oracle-q-quote-end sql i plen)))
             (if end-pos
                 (progn (setq i end-pos) t)
               (setq failed t i len)
               nil)))
         (line-comment-at-p (pos)
           "Return non-nil if `--' at POS starts a line comment for the active dialect.
In MySQL-family dialects, `--' requires trailing whitespace, control char, or EOF."
           (and (< (1+ pos) len)
                (= (aref sql pos) ?-)
                (= (aref sql (1+ pos)) ?-)
                (or (not (dbear-result--mysql-comment-dialect-p))
                    (>= (+ pos 2) len)
                    (<= (aref sql (+ pos 2)) ?\s))))
         (skip-block-comment ()
           (if (and (dbear-result--mysql-comment-dialect-p)
                    (dbear-result--executable-comment-at-p sql i))
               ;; MySQL (`/*!') / MariaDB (`/*M!') executable comment: fail closed
               (setq failed t i len)
             (let ((depth 1))
               (setq i (+ i 2))
               (while (and (< i len) (> depth 0))
                 (let ((ch (aref sql i))
                       (next (and (< (1+ i) len) (aref sql (1+ i)))))
                   (cond
                    ((and (not (dbear-result--mysql-comment-dialect-p))
                          (= ch ?/) (eql next ?*))
                     (setq depth (1+ depth) i (+ i 2)))
                    ((and (= ch ?*) (eql next ?/))
                     (setq depth (1- depth) i (+ i 2)))
                    (t (setq i (1+ i))))))
               (when (> depth 0)
                 (setq failed t)))))
         (skip-paren-group ()
           (let ((depth 1))
             (setq i (1+ i))
             (while (and (< i len) (> depth 0) (not failed))
               (let ((ch (aref sql i))
                     (next (and (< (1+ i) len) (aref sql (1+ i)))))
                 (cond
                  ((line-comment-at-p i)
                   (setq i (+ i 2))
                   (while (and (< i len) (/= (aref sql i) ?\n))
                     (setq i (1+ i))))
                  ((and (= ch ?#) (dbear-result--mysql-comment-dialect-p))
                   (setq i (1+ i))
                   (while (and (< i len) (/= (aref sql i) ?\n))
                     (setq i (1+ i))))
                  ((and (= ch ?/) (eql next ?*))
                   (skip-block-comment))
                  ((= ch ?')
                   (skip-delimited ?' ?' (dbear-result--mysql-backslash-dialect-p)))
                  ((and (dbear-result--pg-escape-string-dialect-p)
                        (memq ch '(?E ?e)) (eql next ?')
                        (or (= i 0) (not (ident-cont-p (aref sql (1- i))))))
                   (setq i (1+ i))
                   (skip-delimited ?' ?' t))
                  ((and (dbear-result--oracle-q-quote-dialect-p)
                        (dbear-result--oracle-q-quote-start-len sql i)
                        (or (= i 0) (not (ident-cont-p (aref sql (1- i))))))
                   (skip-oracle-q-string (dbear-result--oracle-q-quote-start-len sql i)))
                  ((and (= ch ?$)
                        (dbear-result--dollar-quote-dialect-p)
                        (dollar-quote-tag-at i))
                   (skip-dollar-string (dollar-quote-tag-at i)))
                  ((= ch ?\")
                   (skip-delimited ?\" ?\" (dbear-result--mysql-backslash-dialect-p)))
                  ((= ch ?`)
                   (skip-delimited ?` ?`))
                  ((= ch ?\[)
                   (skip-delimited ?\[ ?\]))
                  ((= ch ?\()
                   (setq depth (1+ depth) i (1+ i)))
                  ((= ch ?\))
                   (setq depth (1- depth) i (1+ i)))
                  (t (setq i (1+ i))))))
             (when (> depth 0)
               (setq failed t)))))
      (while (and (< i len) (not failed))
        (let ((ch (aref sql i))
              (next (and (< (1+ i) len) (aref sql (1+ i)))))
          (cond
           ((memq ch '(?\s ?\t ?\n ?\r ?\f))
            (setq i (1+ i)))
           ((line-comment-at-p i)
            (setq i (+ i 2))
            (while (and (< i len) (/= (aref sql i) ?\n))
              (setq i (1+ i))))
           ((and (= ch ?#) (dbear-result--mysql-comment-dialect-p))
            (setq i (1+ i))
            (while (and (< i len) (/= (aref sql i) ?\n))
              (setq i (1+ i))))
           ((and (= ch ?/) (eql next ?*))
            (skip-block-comment))
           ((= ch ?')
            (when (skip-delimited ?' ?' (dbear-result--mysql-backslash-dialect-p))
              (push '(string . nil) tokens)))
           ((and (dbear-result--pg-escape-string-dialect-p)
                 (memq ch '(?E ?e)) (eql next ?'))
            (setq i (1+ i))
            (when (skip-delimited ?' ?' t)
              (push '(string . nil) tokens)))
           ((and (dbear-result--oracle-q-quote-dialect-p)
                 (dbear-result--oracle-q-quote-start-len sql i))
            (when (skip-oracle-q-string (dbear-result--oracle-q-quote-start-len sql i))
              (push '(string . nil) tokens)))
           ((and (= ch ?$)
                 (dbear-result--dollar-quote-dialect-p)
                 (dollar-quote-tag-at i))
            (when (skip-dollar-string (dollar-quote-tag-at i))
              (push '(string . nil) tokens)))
           ((= ch ?\")
            (let ((q (skip-delimited ?\" ?\" (dbear-result--mysql-backslash-dialect-p))))
              (when q (push (cons 'qident q) tokens))))
           ((= ch ?`)
            (let ((q (skip-delimited ?` ?`)))
              (when q (push (cons 'qident q) tokens))))
           ((= ch ?\[)
            (let ((q (skip-delimited ?\[ ?\])))
              (when q (push (cons 'qident q) tokens))))
           ((= ch ?\()
            (skip-paren-group)
            (unless failed (push '(group . nil) tokens)))
           ((= ch ?\))
            (setq failed t))
           ((= ch ?.)
            (push '(dot . ".") tokens)
            (setq i (1+ i)))
           ((= ch ?,)
            (push '(comma . ",") tokens)
            (setq i (1+ i)))
           ((= ch ?\;)
            (push '(semi . ";") tokens)
            (setq i (1+ i)))
           ((ident-start-p ch)
            (let ((start i))
              (setq i (1+ i))
              (while (and (< i len) (ident-cont-p (aref sql i)))
                (setq i (1+ i)))
              (push (cons 'ident (substring sql start i)) tokens)))
           (t
            (push (cons 'other (char-to-string ch)) tokens)
            (setq i (1+ i)))))))
    (unless failed
      (nreverse tokens))))

(defun dbear-result--unquote-ident-name (tok)
  "Return the unquoted, downcased identifier name for token TOK."
  (let ((val (cdr tok)))
    (downcase
     (if (eq (car tok) 'qident)
         (let ((inner (substring val 1 (1- (length val)))))
           (cond
            ((string-prefix-p "\"" val)
             (replace-regexp-in-string "\"\"" "\"" inner t t))
            ((string-prefix-p "`" val)
             (replace-regexp-in-string "``" "`" inner t t))
            ((string-prefix-p "[" val)
             (replace-regexp-in-string "\\]\\]" "]" inner t t))
            (t inner)))
       val))))

(defun dbear-result--table-name ()
  "Heuristically extract the single physical table name from the current SQL query.
Returns `dbear-result--source-table' if set.  Otherwise tokenizes the top-level
SELECT's FROM clause (ignoring comments, string literals, quoted aliases,
CTE bodies, and parenthesized subqueries) and validates that the FROM clause
targets a single physical table.  Returns nil (fail-closed) for CTEs,
table-returning functions, JOINs, comma joins, set operations, multiple
statements, or any unrecognized FROM clause structure."
  (or dbear-result--source-table
      (when dbear-result--sql
        (let* ((tokens (dbear-result--tokenize-top-level-sql dbear-result--sql))
               (drv (downcase (or (dbear-result--active-driver) "")))
               (pg-family (string-match-p
                           "\\`\\(?:postgres\\|postgresql\\|timescaledb\\|cockroachdb\\|redshift\\|greenplum\\)"
                           drv))
               (oracle-family (string-match-p
                               "\\`\\(?:oracle\\|db2\\|h2\\|snowflake\\|firebird\\)"
                               drv))
               (clause-end-kws '("WHERE" "GROUP" "HAVING" "ORDER" "LIMIT"
                                 "OFFSET" "FETCH" "FOR" "WINDOW" "QUALIFY"
                                 "RETURNING"))
               (disallowed-kws '("JOIN" "UNION" "INTERSECT" "EXCEPT")))
          (when tokens
            ;; Reject multiple non-empty statements (anything after top-level `;')
            (let ((semi-tail (cl-member 'semi tokens :key #'car)))
              (unless (and semi-tail (cdr semi-tail))
                ;; Strip trailing `;'
                (when semi-tail
                  (setq tokens (cl-subseq tokens 0 (- (length tokens) (length semi-tail)))))
                ;; Reject top-level JOIN or set operations
                (unless (cl-some (lambda (tok)
                                   (and (eq (car tok) 'ident)
                                        (member (upcase (cdr tok)) disallowed-kws)))
                                 tokens)
                  (let ((cte-names nil)
                        (cur tokens))
                    ;; Collect CTE names from top-level WITH [RECURSIVE] clause
                    (when (and cur (eq (caar cur) 'ident)
                               (string= (upcase (cdar cur)) "WITH"))
                      (setq cur (cdr cur))
                      (when (and cur (eq (caar cur) 'ident)
                                 (string= (upcase (cdar cur)) "RECURSIVE"))
                        (setq cur (cdr cur)))
                      (while (and cur (not (and (eq (caar cur) 'ident)
                                                (string= (upcase (cdar cur)) "SELECT"))))
                        (let ((tok (car cur))
                              (after (cdr cur)))
                          (when (memq (car tok) '(ident qident))
                            (when (and after (eq (caar after) 'group))
                              (setq after (cdr after)))
                            (when (and after (eq (caar after) 'ident)
                                       (string= (upcase (cdar after)) "AS"))
                              (push (dbear-result--unquote-ident-name tok) cte-names))))
                        (setq cur (cdr cur))))
                    ;; Must start main query with SELECT
                    (when (and cur (eq (caar cur) 'ident)
                               (string= (upcase (cdar cur)) "SELECT"))
                      ;; Find first top-level FROM after SELECT
                      (while (and cur (not (and (eq (caar cur) 'ident)
                                                (string= (upcase (cdar cur)) "FROM"))))
                        (setq cur (cdr cur)))
                      (when (and cur (cdr cur))
                        (setq cur (cdr cur))
                        ;; Handle PostgreSQL `FROM ONLY <table>' modifier on PG-family dialects only
                        (when (and pg-family
                                   (eq (caar cur) 'ident)
                                   (string= (upcase (cdar cur)) "ONLY")
                                   (cdr cur)
                                   (or (eq (caadr cur) 'qident)
                                       (eq (caadr cur) 'group)
                                       (and (eq (caadr cur) 'ident)
                                            (not (member (upcase (cdadr cur))
                                                         clause-end-kws)))))
                          (setq cur (cdr cur)))
                        ;; Reject non-table FROM modifiers/constructs (fail closed)
                        (unless (and (eq (caar cur) 'ident)
                                     (member (upcase (cdar cur))
                                             '("LATERAL" "VALUES" "TABLE"
                                               "XMLTABLE" "JSON_TABLE" "UNNEST")))
                          ;; Parse qualified table name: ident|qident (dot ident|qident)*
                          (when (memq (caar cur) '(ident qident))
                          (let ((parts (list (car cur)))
                                (malformed nil))
                            (setq cur (cdr cur))
                            (while (and cur (eq (caar cur) 'dot) (not malformed))
                              (setq cur (cdr cur))
                              (if (and cur (memq (caar cur) '(ident qident)))
                                  (progn
                                    (push (car cur) parts)
                                    (setq cur (cdr cur)))
                                (setq malformed t)))
                            (setq parts (nreverse parts))
                            (unless (or malformed (> (length parts) 3))
                              ;; Consume optional table alias: [AS] alias-ident
                              (let ((after-table cur))
                                (cond
                                 ((and after-table
                                       (eq (caar after-table) 'ident)
                                       (string= (upcase (cdar after-table)) "AS"))
                                  (if (and (cdr after-table)
                                           (memq (caadr after-table) '(ident qident)))
                                      (setq after-table (cddr after-table))
                                    (setq malformed t)))
                                 ((and after-table
                                       (memq (caar after-table) '(ident qident))
                                       (not (and (eq (caar after-table) 'ident)
                                                 (member (upcase (cdar after-table))
                                                         (append clause-end-kws
                                                                 '("INNER" "LEFT" "RIGHT" "FULL"
                                                                   "CROSS" "NATURAL" "OUTER" "LATERAL"
                                                                   "STRAIGHT_JOIN" "APPLY" "PIVOT"
                                                                   "UNPIVOT" "TABLESAMPLE"))))))
                                  (setq after-table (cdr after-table))))
                                ;; Fail closed unless next token is EOF or a valid clause terminator
                                (when (and (not malformed)
                                           (or (null after-table)
                                               (and (eq (caar after-table) 'ident)
                                                    (member (upcase (cdar after-table))
                                                            clause-end-kws))))
                                  (let* ((is-cte (and (= (length parts) 1)
                                                      (member (dbear-result--unquote-ident-name
                                                               (car parts))
                                                              cte-names))))
                                    (unless is-cte
                                      (mapconcat
                                       (lambda (tok)
                                         (if (eq (car tok) 'qident)
                                             (cdr tok)
                                           (cond
                                            (pg-family (downcase (cdr tok)))
                                            (oracle-family (upcase (cdr tok)))
                                            (t (cdr tok)))))
                                       parts
                                       "."))))))))))))))))))))

(defun dbear-result--sql-escape (str &optional driver)
  "Escape STR for SQL string literals using DRIVER dialect rules.
Doubles backslashes for MySQL-family dialects and doubles single quotes for all dialects."
  (let ((s (format "%s" str)))
    (when (dbear-result--mysql-backslash-dialect-p driver)
      (setq s (replace-regexp-in-string "\\\\" "\\\\" s t t)))
    (replace-regexp-in-string "'" "''" s t t)))

(defun dbear-result--mark-cell-edited (row-idx col-name &optional displayed-row)
  "Mark COL-NAME in DISPLAYED-ROW or the row at ROW-IDX.
Indicates a pending edit; falls back silently if the cell cannot be located."
  (when-let* ((col-idx (cl-position col-name (dbear-result--column-names)
                                    :test #'equal))
              (vtable-col (+ col-idx (dbear-result--row-number-offset)))
              (row (or displayed-row (dbear-result--view-row row-idx)))
              (pos (and row (save-excursion
                              (vtable-goto-object row)
                              (vtable-goto-column vtable-col)
                              (point)))))
    (let* ((end (save-excursion (goto-char pos) (end-of-line) (point)))
           (ov (make-overlay pos (min (1+ pos) end))))
      (overlay-put ov 'face 'dbear-result-edited-cell)
      (overlay-put ov 'dbear-edit t))))

(defun dbear-result--clear-edit-overlays ()
  "Remove all edit-marker overlays from the buffer."
  (dolist (ov (overlays-in (point-min) (point-max)))
    (when (overlay-get ov 'dbear-edit)
      (delete-overlay ov))))

(defun dbear-result-edit-cell ()
  "Edit the value of the cell at point via the minibuffer.
The edit is recorded as a pending change; use `dbear-result-submit-changes'
to send the UPDATE statement to the database."
  (interactive)
  (when dbear-result--submitting
    (user-error "Cannot edit cells while submission is in progress"))
  (let* ((row-idx (dbear-result--current-row-index))
         (col-name (dbear-result--current-column-name)))
    (unless row-idx (user-error "No row at point"))
    (unless col-name (user-error "Not on a data column"))
    (let* ((generation dbear-result--generation)
           (row (vtable-current-object))
           (row-snapshot (cl-mapcar #'cons (dbear-result--column-names) row))
           (old-value (alist-get col-name row-snapshot nil nil #'equal))
           (new-value (read-string
                       (format "Edit %s [%s]: " col-name
                               (if old-value
                                   (truncate-string-to-width (format "%s" old-value) 30)
                                 "NULL"))
                       (when old-value (format "%s" old-value)))))
      (unless (and (= generation dbear-result--generation)
                   (eql row-idx (dbear-result--row-index row))
                   (eq row (vtable-current-object)))
        (user-error "Results changed while editing; select the cell again"))
      (when dbear-result--stale-after-partial-submit
        (user-error "Result buffer is stale after a partial submit; press g to refresh before editing"))
      (when dbear-result--submitting
        (user-error "Cannot edit cells while submission is in progress"))
      (let* ((pks dbear-result--primary-keys)
             (pk-key (when pks
                       (mapcar (lambda (pk) (cons pk (alist-get pk row-snapshot nil nil #'equal))) pks)))
             (existing (cl-find-if
                        (lambda (e)
                          (and (equal (nth 1 e) col-name)
                               (if pk-key
                                   (equal (mapcar (lambda (pk) (cons pk (alist-get pk (nth 4 e) nil nil #'equal))) pks)
                                          pk-key)
                                 (eql (nth 0 e) row-idx))))
                        dbear-result--pending-edits))
             (orig-old (if existing (nth 2 existing) old-value)))
        (if (and (not (null orig-old))
                 (equal (format "%s" orig-old) new-value))
            (when existing
              (setq dbear-result--pending-edits (delq existing dbear-result--pending-edits))
              (dbear-result--clear-edit-overlays)
              (dolist (e dbear-result--pending-edits)
                (dbear-result--mark-cell-edited (nth 0 e) (nth 1 e)))
              (message "Edit reverted for %s.%s" (or (dbear-result--table-name) "?") col-name))
          (when existing
            (setq dbear-result--pending-edits (delq existing dbear-result--pending-edits)))
          (push (list row-idx col-name orig-old new-value row-snapshot) dbear-result--pending-edits)
          (dbear-result--mark-cell-edited row-idx col-name row)
          (message "Edit recorded: %s.%s = '%s' (C-c C-c to submit, C-c C-k to discard)"
                   (or (dbear-result--table-name) "?") col-name new-value))))))

(defun dbear-result-register-resultset (label columns rows &optional cursor-id has-more binary-cells binary-cells-present)
  "Register an additional resultset with LABEL, COLUMNS, ROWS, CURSOR-ID, and HAS-MORE."
  (when (or binary-cells binary-cells-present)
    (dbear-result--tag-binary-cells rows binary-cells))
  (setq dbear-result--resultsets
        (append dbear-result--resultsets
                (list (list :label label :columns columns :rows rows
                            :cursor-id cursor-id :has-more has-more
                            :has-binary-meta (and (or binary-cells binary-cells-present) t)))))
  (1- (length dbear-result--resultsets)))

(defun dbear-result-next-resultset ()
  "Switch to the next resultset in a multi-result query."
  (interactive)
  (unless (> (length dbear-result--resultsets) 1)
    (user-error "Only one resultset available"))
  (let* ((next-idx (mod (1+ dbear-result--active-resultset-index)
                        (length dbear-result--resultsets)))
         (rs (dbear-result-switch-resultset next-idx)))
    (message "Switched to resultset %d/%d: %s (%d rows)"
             (1+ next-idx)
             (length dbear-result--resultsets)
             (plist-get rs :label)
             (length (plist-get rs :rows)))))

(defun dbear-result-prev-resultset ()
  "Switch to the previous resultset in a multi-result query."
  (interactive)
  (unless (> (length dbear-result--resultsets) 1)
    (user-error "Only one resultset available"))
  (let* ((prev-idx (mod (1- dbear-result--active-resultset-index)
                        (length dbear-result--resultsets)))
         (rs (dbear-result-switch-resultset prev-idx)))
    (message "Switched to resultset %d/%d: %s (%d rows)"
             (1+ prev-idx)
             (length dbear-result--resultsets)
             (plist-get rs :label)
             (length (plist-get rs :rows)))))

(defvar-local dbear-result--pending-inserts nil
  "List of staged INSERT row alists ((col . val) ...) awaiting apply.")

(defvar-local dbear-result--pending-deletes nil
  "List of staged DELETE row PK alists ((pk-col . pk-val) ...) awaiting apply.")

(defun dbear-result--resultset-header-line ()
  "Build header-line tab bar string for multiple resultsets."
  (when (> (length dbear-result--resultsets) 1)
    (mapconcat
     (lambda (idx)
       (let* ((rs (nth idx dbear-result--resultsets))
              (label (or (plist-get rs :label) (format "Result %d" (1+ idx))))
              (rows (length (plist-get rs :rows)))
              (active (= idx dbear-result--active-resultset-index))
              (text (format " %s (%d) " label rows)))
         (propertize text 'face (if active 'bold 'shadow))))
     (number-sequence 0 (1- (length dbear-result--resultsets)))
     " | ")))

(defun dbear-result-switch-resultset (index)
  "Switch active resultset to zero-based INDEX, syncing columns/rows and header-line."
  (interactive "nResultset index (0-based): ")
  (unless (and (>= index 0) (< index (length dbear-result--resultsets)))
    (user-error "Invalid resultset index %d" index))
  (setq dbear-result--active-resultset-index index)
  (let* ((rs (nth index dbear-result--resultsets))
         (rows (plist-get rs :rows)))
    (setq dbear-result--columns (plist-get rs :columns)
          dbear-result--all-rows (copy-sequence rows)
          dbear-result--rows rows
          dbear-result--total-rows (length rows)
          dbear-result--cursor-id (plist-get rs :cursor-id)
          dbear-result--has-more (plist-get rs :has-more)
          dbear-result--has-binary-cell-meta (plist-get rs :has-binary-meta)
          dbear-result--current-page 0
          dbear-result--page 0
          dbear-result--filter-query nil
          dbear-result--cell-filter nil
          dbear-result--sort-state nil)
    (when (fboundp 'dbear-result--apply-view)
      (dbear-result--apply-view))
    (let ((hdr (dbear-result--resultset-header-line)))
      (when hdr
        (setq header-line-format hdr)
        (force-mode-line-update)))
    (when (derived-mode-p 'dbear-result-mode)
      (if (and dbear-result--columns (fboundp 'dbear-result--render))
          (ignore-errors (dbear-result--render))
        (let ((inhibit-read-only t))
          (erase-buffer)
          (insert (propertize (format "%s: no tabular rows returned.\n"
                                      (or (plist-get rs :label) (format "Result %d" (1+ index))))
                              'face 'shadow))
          (goto-char (point-min)))))
    rs))

(defun dbear-result-stage-insert-row (row-alist)
  "Stage a new INSERT row from ROW-ALIST ((col . val) ...)."
  (interactive
   (let ((cols (or dbear-result--columns '("id"))))
     (list (mapcar (lambda (c)
                     (let ((name (if (stringp c) c (alist-get 'name c))))
                       (cons name (read-string (format "Insert %s: " name)))))
                   cols))))
  (when dbear-result--stale-after-partial-submit
    (user-error "Result buffer is stale after a partial submit; press g to refresh before modifying rows"))
  (when dbear-result--submitting
    (user-error "Cannot modify pending edits while submission is in progress"))
  (push row-alist dbear-result--pending-inserts)
  (message "Staged INSERT row (%d pending inserts)" (length dbear-result--pending-inserts))
  row-alist)

(defun dbear-result-stage-delete-row (pk-alist)
  "Stage a DELETE row identified by PK-ALIST ((pk-col . pk-val) ...)."
  (interactive
   (let* ((row-idx (dbear-result--current-row-index))
          (pks (or dbear-result--primary-keys (user-error "No primary key detected"))))
     (unless row-idx (user-error "No row at point"))
     (list (mapcar (lambda (pk) (cons pk (dbear-result--cell-value row-idx pk))) pks))))
  (when dbear-result--stale-after-partial-submit
    (user-error "Result buffer is stale after a partial submit; press g to refresh before modifying rows"))
  (when dbear-result--submitting
    (user-error "Cannot modify pending edits while submission is in progress"))
  (dbear-result--validate-pk-values pk-alist "DELETE")
  (push pk-alist dbear-result--pending-deletes)
  (message "Staged DELETE row (%d pending deletes)" (length dbear-result--pending-deletes))
  pk-alist)

(defun dbear-result--binary-col-name-p (col-name)
  "Return non-nil if column named COL-NAME in `dbear-result--columns' is binary/BLOB."
  (let ((found nil))
    (dotimes (i (length dbear-result--columns))
      (when (and (not found)
                 (equal (dbear-result--plain-column-name i) col-name))
        (setq found (dbear-result--binary-col-p i))))
    found))

(defun dbear-result--sql-value-for-col (col-name val)
  "Format VAL for SQL DML on COL-NAME, preserving NULL, dialect escapes, and binary literals."
  (let ((driver (dbear-result--active-driver)))
    (cond
     ((or (null val) (eq val :null)) "NULL")
     ((and (dbear-result--binary-col-name-p col-name)
           (stringp val)
           (string-match "\\`0x\\([0-9a-fA-F]*\\)\\'" val)
           (zerop (% (length (match-string 1 val)) 2)))
      (dbear-result--format-binary-literal (match-string 1 val) driver))
     (t
      (format "'%s'" (dbear-result--sql-escape (format "%s" val) driver))))))

(defun dbear-result--validate-pk-values (pk-values &optional action)
  "Ensure PK-VALUES has non-NULL values for every primary key component.
Signals a `user-error' if PK-VALUES is empty, missing any column in
`dbear-result--primary-keys', contains a NULL (:null or nil) component,
or targets a SQLite/LibSQL dynamic-typed primary key whose per-cell storage
class cannot be reconstructed from string-serialized rows."
  (let ((act (or action "statement"))
        (driver (downcase (or (dbear-result--active-driver) ""))))
    (unless (and (listp pk-values) pk-values)
      (user-error "Primary key values missing — cannot generate safe %s" act))
    (when dbear-result--primary-keys
      (dolist (pk dbear-result--primary-keys)
        (unless (assoc pk pk-values)
          (user-error "Primary key column %s is missing — cannot generate safe %s"
                      pk act))))
    (dolist (pkv pk-values)
      (let ((col (car pkv))
            (val (cdr pkv)))
        (when (or (null val) (eq val :null))
          (user-error "Primary key column %s is NULL or missing — cannot generate safe %s"
                      col act))
        ;; SQLite/LibSQL dynamic typing allows 1 (INTEGER) and '1' (TEXT) to coexist
        ;; in any primary key except a single-column INTEGER PRIMARY KEY (rowid alias).
        (when (string-match-p "sqlite\\|libsql" driver)
          (let* ((col-info (cl-find-if (lambda (c)
                                         (and (listp c)
                                              (equal (alist-get 'name c) col)))
                                       dbear-result--columns))
                 (col-type (upcase (string-trim
                                    (or (alist-get 'type col-info)
                                        (alist-get 'type_name col-info)
                                        ""))))
                 (strict-rowid-pk (and (= (length pk-values) 1)
                                       (string= col-type "INTEGER")
                                       (stringp val)
                                       (string-match-p "\\`-?[0-9]+\\'" val))))
            (unless strict-rowid-pk
              (user-error "Refusing SQLite %s on dynamic-typed primary key %s (type=%s): per-cell storage class is not preserved; execute explicit SQL instead"
                          act col (if (string-empty-p col-type) "NONE" col-type)))))))))

(defun dbear-result--where-clause-for-col (col-name val)
  "Format WHERE predicate for COL-NAME = VAL, handling NULL and binary X'...' literals."
  (let ((qcol (dbear-result--quote-column col-name)))
    (if (or (null val) (eq val :null))
        (format "%s IS NULL" qcol)
      (format "%s = %s"
              qcol
              (dbear-result--sql-value-for-col col-name val)))))

(defun dbear-result--dml-table-target (quoted-table)
  "Return SQL target table clause for UPDATE/DELETE.
On PostgreSQL-family databases, prefixes `ONLY ' so DML on an inherited parent
table never mutates or deletes rows in child tables, except for declarative
partitioned parent tables (`PartitionedTable') whose rows live in partitions."
  (let ((drv (downcase (or (dbear-result--active-driver) "")))
        (is-partitioned (and (stringp dbear-result--table-type)
                             (string-match-p "partitioned"
                                             (downcase dbear-result--table-type)))))
    (if (and quoted-table
             (not is-partitioned)
             (not (equal quoted-table "<table>"))
             (string-match-p
              "\\`\\(?:postgres\\|postgresql\\|timescaledb\\|cockroachdb\\|redshift\\|greenplum\\)"
              drv))
        (format "ONLY %s" quoted-table)
      quoted-table)))

(defun dbear-result--typed-param-for-col (col-name val)
  "Convert VAL to a typed Emacs/MessagePack parameter matching COL-NAME's metadata.
Returns (SQL-PLACEHOLDER . PARAM-VALUE) so JDBC binds INT/LONG/DOUBLE/BOOLEAN
natively and casts PostgreSQL typed string columns (UUID, NUMERIC, DATE, etc.)
instead of failing with `operator does not exist'."
  (let* ((driver (downcase (or (dbear-result--active-driver) "")))
         (is-pg (string-match-p
                 "\\`\\(?:postgres\\|postgresql\\|timescaledb\\|cockroachdb\\|redshift\\|greenplum\\)"
                 driver))
         (col-info (cl-find-if (lambda (c)
                                 (and (listp c)
                                      (equal (alist-get 'name c) col-name)))
                               dbear-result--columns))
         (orig-type (string-trim (or (alist-get 'type col-info)
                                     (alist-get 'type_name col-info)
                                     "")))
         (raw-type (upcase orig-type))
         (base-type (replace-regexp-in-string "(.*)\\'" "" raw-type))
         (str-val (if (stringp val) val (format "%s" val))))
    (cond
     ;; Integer types -> bind as integer (Rust INT/LONG -> JDBC setInt/setLong)
     ((and (member base-type '("INT" "INTEGER" "INT2" "INT4" "INT8"
                               "SMALLINT" "BIGINT" "TINYINT" "MEDIUMINT"
                               "SERIAL" "BIGSERIAL" "SMALLSERIAL"))
           (or (integerp val) (string-match-p "\\`-?[0-9]+\\'" str-val)))
      (cons "?" (if (integerp val) val (string-to-number str-val))))
     ;; PostgreSQL 32-bit float (REAL / FLOAT4) -> bind exact text via CAST(? AS real)
     ;; so 0.1 matches float4 PK instead of double-promoted 0.10000000000000001.
     ((and is-pg
           (member base-type '("REAL" "FLOAT4"))
           (or (numberp val)
               (string-match-p "\\`-?[0-9]+\\(?:\\.[0-9]+\\)?\\(?:[eE][+-]?[0-9]+\\)?\\'" str-val)))
      (let* ((fval (float (if (numberp val) val (string-to-number str-val))))
             (mantissa (car (split-string str-val "[eE]")))
             (nonzero-mant (string-match-p "[1-9]" mantissa)))
        (when (or (isnan fval) (= fval 1.0e+INF) (= fval -1.0e+INF))
          (user-error "Numeric value %S for %s overflows float range" str-val col-name))
        (when (and nonzero-mant (= fval 0.0))
          (user-error "Numeric value %S for %s underflows float to 0" str-val col-name))
        (cons (format "CAST(? AS %s)" (downcase base-type)) str-val)))
     ;; Floating-point types -> bind as float (Rust DOUBLE -> JDBC setDouble)
     ((and (member base-type '("FLOAT" "FLOAT4" "FLOAT8" "DOUBLE"
                               "DOUBLE PRECISION" "REAL"))
           (or (numberp val)
               (string-match-p "\\`-?[0-9]+\\(?:\\.[0-9]+\\)?\\(?:[eE][+-]?[0-9]+\\)?\\'" str-val)))
      (let* ((fval (float (if (numberp val) val (string-to-number str-val))))
             (mantissa (car (split-string str-val "[eE]")))
             (nonzero-mant (string-match-p "[1-9]" mantissa)))
        (when (or (isnan fval) (= fval 1.0e+INF) (= fval -1.0e+INF))
          (user-error "Numeric value %S for %s overflows 64-bit float" str-val col-name))
        (when (and nonzero-mant (= fval 0.0))
          (user-error "Numeric value %S for %s underflows 64-bit float to 0" str-val col-name))
        (cons "?" fval)))
     ;; Boolean types -> bind as t / :false (Rust BOOLEAN -> JDBC setBoolean);
     ;; preserve non-0/1 integers (e.g. MySQL TINYINT(1) storing 2 or -1) as exact integers.
     ((member base-type '("BOOL" "BOOLEAN"))
      (let ((lc (downcase (string-trim str-val))))
        (cond
         ((or (eq val t) (member lc '("t" "true" "1"))) (cons "?" t))
         ((or (eq val :false) (member lc '("f" "false" "0"))) (cons "?" :false))
         ((string-match-p "\\`-?[0-9]+\\'" (string-trim str-val))
          (cons "?" (string-to-number (string-trim str-val))))
         (t (cons "?" str-val)))))
     ;; PostgreSQL strict non-varchar types -> explicit CAST(? AS <type>)
     ((and is-pg
           (member base-type '("UUID" "DATE" "TIME" "TIMETZ" "TIMESTAMP" "TIMESTAMPTZ"
                               "TIMESTAMP WITHOUT TIME ZONE" "TIMESTAMP WITH TIME ZONE"
                               "TIME WITHOUT TIME ZONE" "TIME WITH TIME ZONE"
                               "NUMERIC" "DECIMAL" "JSON" "JSONB" "INET" "CIDR" "MACADDR")))
      (cons (format "CAST(? AS %s)" base-type) str-val))
     ;; PostgreSQL BIT / VARBIT / BIT VARYING -> explicit varbit cast preserves full bit length
     ;; (CAST(? AS bit) in PostgreSQL means bit(1) and silently truncates multi-bit values).
     ((and is-pg (member base-type '("BIT" "VARBIT" "BIT VARYING")))
      (cons "CAST(? AS varbit)" str-val))
     ;; PostgreSQL user-defined ENUM / domain / custom types (including spaces/quoted identifiers
     ;; like "order status" or app."order status") -> explicit CAST(? AS "type").
     ((and is-pg
           (not (string-empty-p base-type))
           (not (member base-type '("TEXT" "VARCHAR" "CHARACTER VARYING" "CHAR"
                                    "CHARACTER" "BPCHAR" "NAME" "CITEXT"
                                    "BYTEA" "UNKNOWN" "VOID")))
           (not (string-match-p "[;()'\n\r]\\|--\\|/\\*" orig-type)))
      (let* ((is-arr (string-suffix-p "[]" orig-type))
             (core (if is-arr (substring orig-type 0 -2) orig-type))
             ;; Split on dots outside double quotes
             (parts (let ((res nil) (cur nil) (in-q nil) (i 0) (n (length core)))
                      (while (< i n)
                        (let ((ch (aref core i)))
                          (cond
                           ((and (= ch ?\") in-q (< (1+ i) n) (= (aref core (1+ i)) ?\"))
                            (push ?\" cur) (push ?\" cur) (setq i (+ i 2)))
                           ((= ch ?\")
                            (setq in-q (not in-q)) (push ch cur) (setq i (1+ i)))
                           ((and (= ch ?.) (not in-q))
                            (push (apply #'string (nreverse cur)) res)
                            (setq cur nil i (1+ i)))
                           (t
                            (push ch cur) (setq i (1+ i))))))
                      (push (apply #'string (nreverse cur)) res)
                      (nreverse res)))
             (quoted (mapconcat
                      (lambda (p)
                        (let* ((trimmed (string-trim p))
                               (unq (if (and (>= (length trimmed) 2)
                                             (string-prefix-p "\"" trimmed)
                                             (string-suffix-p "\"" trimmed))
                                        (replace-regexp-in-string
                                         "\"\"" "\"" (substring trimmed 1 -1) t t)
                                      trimmed)))
                          (format "\"%s\"" (replace-regexp-in-string "\"" "\"\"" unq t t))))
                      parts ".")))
        (cons (format "CAST(? AS %s%s)" quoted (if is-arr "[]" "")) str-val)))
     (t
      (cons "?" str-val)))))

(defun dbear-result--param-expr-for-col (col-name val)
  "Return (SQL-EXPR . PARAMS-LIST) for binding VAL to COL-NAME safely via JDBC.
Uses `?' parameter binding for non-NULL, non-binary values so dialect session
modes like MySQL `NO_BACKSLASH_ESCAPES' never misinterpret string values."
  (let ((driver (dbear-result--active-driver)))
    (cond
     ((or (null val) (eq val :null))
      (cons "NULL" nil))
     ((and (dbear-result--binary-col-name-p col-name)
           (stringp val)
           (string-match "\\`0x\\([0-9a-fA-F]*\\)\\'" val)
           (zerop (% (length (match-string 1 val)) 2)))
      (cons (dbear-result--format-binary-literal (match-string 1 val) driver) nil))
     (t
      (let ((typed (dbear-result--typed-param-for-col col-name val)))
        (cons (car typed) (list (cdr typed))))))))

(defun dbear-result--param-where-for-col (col-name val)
  "Return (WHERE-SQL . PARAMS-LIST) for COL-NAME = VAL using JDBC parameter binding."
  (let ((qcol (dbear-result--quote-column col-name)))
    (if (or (null val) (eq val :null))
        (cons (format "%s IS NULL" qcol) nil)
      (let ((expr-and-params (dbear-result--param-expr-for-col col-name val)))
        (cons (format "%s = %s" qcol (car expr-and-params))
              (cdr expr-and-params))))))

(defun dbear-result--build-pending-sql-entries (&optional allow-placeholder-table)
  "Build ordered SQL entries (KIND ITEMS SQL) for staged edits, inserts, and deletes.
Uses primary-key WHERE clauses for UPDATE statements and refuses unsafe UPDATE
when primary keys are unavailable.  When ALLOW-PLACEHOLDER-TABLE is non-nil,
falls back to \"<table>\" if table name cannot be determined."
  (let* ((raw-table (or (dbear-result--table-name)
                        (when allow-placeholder-table "<table>")))
         (table (dbear-result--quote-table-name raw-table))
         (dml-table (dbear-result--dml-table-target table))
         (pks dbear-result--primary-keys))
    (unless table
      (user-error "Cannot determine table name (query results may not be editable)"))
    (when (and dbear-result--pending-edits (not pks))
      (user-error "No primary key detected — cannot generate safe UPDATE"))
    (let ((edits-by-row (make-hash-table :test 'equal))
          (sql-list nil))
      (dolist (edit dbear-result--pending-edits)
        (let* ((snap (nth 4 edit))
               (group-key (if (and snap pks)
                              (mapcar (lambda (pk)
                                        (cons pk (alist-get pk snap nil nil #'equal)))
                                      pks)
                            (car edit))))
          (push edit (gethash group-key edits-by-row))))
      (maphash
       (lambda (group-key edits)
         (let* ((pk-values (if (listp group-key)
                               group-key
                             (mapcar (lambda (pk)
                                       (cons pk (dbear-result--cell-value group-key pk)))
                                     pks)))
                (set-clauses (mapcar (lambda (edit)
                                       (format "%s = %s"
                                               (dbear-result--quote-column (nth 1 edit))
                                               (dbear-result--sql-value-for-col (nth 1 edit) (nth 3 edit))))
                                     edits))
                (_ (dbear-result--validate-pk-values pk-values "UPDATE"))
                (where-clauses (mapcar (lambda (pkv)
                                         (dbear-result--where-clause-for-col (car pkv) (cdr pkv)))
                                       pk-values))
                (exec-params nil)
                (param-set-clauses
                 (mapcar (lambda (edit)
                           (let ((ep (dbear-result--param-expr-for-col (nth 1 edit) (nth 3 edit))))
                             (setq exec-params (append exec-params (cdr ep)))
                             (format "%s = %s" (dbear-result--quote-column (nth 1 edit)) (car ep))))
                         edits))
                (param-where-clauses
                 (mapcar (lambda (pkv)
                           (let ((wp (dbear-result--param-where-for-col (car pkv) (cdr pkv))))
                             (setq exec-params (append exec-params (cdr wp)))
                             (car wp)))
                         pk-values)))
           (push (list 'edit edits
                       (format "UPDATE %s SET %s WHERE %s"
                               dml-table
                               (string-join set-clauses ", ")
                               (string-join where-clauses " AND "))
                       (format "UPDATE %s SET %s WHERE %s"
                               dml-table
                               (string-join param-set-clauses ", ")
                               (string-join param-where-clauses " AND "))
                       (vconcat exec-params))
                 sql-list)))
       edits-by-row)
      (dolist (ins (reverse dbear-result--pending-inserts))
        (let* ((exec-params nil)
               (param-vals
                (mapcar (lambda (kv)
                          (let ((ep (dbear-result--param-expr-for-col (car kv) (cdr kv))))
                            (setq exec-params (append exec-params (cdr ep)))
                            (car ep)))
                        ins))
               (cols-str (mapconcat (lambda (kv) (dbear-result--quote-column (car kv))) ins ", ")))
          (push (list 'insert (list ins)
                      (format "INSERT INTO %s (%s) VALUES (%s)"
                              table
                              cols-str
                              (mapconcat (lambda (kv)
                                           (dbear-result--sql-value-for-col (car kv) (cdr kv)))
                                         ins ", "))
                      (format "INSERT INTO %s (%s) VALUES (%s)"
                              table
                              cols-str
                              (string-join param-vals ", "))
                      (vconcat exec-params))
                sql-list)))
      (dolist (del (reverse dbear-result--pending-deletes))
        (dbear-result--validate-pk-values del "DELETE")
        ;; Reject conflicting staged UPDATE and DELETE on the same original primary key
        (let ((conflict nil))
          (maphash
           (lambda (group-key _edits)
             (let ((edit-pks (if (listp group-key)
                                 group-key
                               (mapcar (lambda (pk)
                                         (cons pk (dbear-result--cell-value group-key pk)))
                                       pks))))
               (when (equal edit-pks del)
                 (setq conflict t))))
           edits-by-row)
          (when conflict
            (user-error "Conflicting staged UPDATE and DELETE for the same row (%S); discard one before submitting"
                        del)))
        (let* ((exec-params nil)
               (param-wheres
                (mapcar (lambda (kv)
                          (let ((wp (dbear-result--param-where-for-col (car kv) (cdr kv))))
                            (setq exec-params (append exec-params (cdr wp)))
                            (car wp)))
                        del)))
          (push (list 'delete (list del)
                      (format "DELETE FROM %s WHERE %s"
                              dml-table
                              (mapconcat (lambda (kv)
                                           (dbear-result--where-clause-for-col (car kv) (cdr kv)))
                                         del " AND "))
                      (format "DELETE FROM %s WHERE %s"
                              dml-table
                              (string-join param-wheres " AND "))
                      (vconcat exec-params))
                sql-list)))
      (nreverse sql-list))))

(defun dbear-result-build-pending-sql-string ()
  "Return combined SQL preview string for staged UPDATE, INSERT, and DELETE edits.
Shares the primary-key WHERE generator with `dbear-result-submit-changes'."
  (let ((entries (dbear-result--build-pending-sql-entries t)))
    (mapconcat (lambda (e) (concat (nth 2 e) ";")) entries "\n")))

(defun dbear-result-preview-pending-sql ()
  "Display generated UPDATE/INSERT/DELETE SQL for all staged edits."
  (interactive)
  (unless (or dbear-result--pending-edits
              dbear-result--pending-inserts
              dbear-result--pending-deletes)
    (user-error "No pending edits to preview"))
  (let* ((table (or (dbear-result--table-name) "<table>"))
         (sql (dbear-result-build-pending-sql-string))
         (buf (get-buffer-create "*DBear Pending SQL*")))
    (with-current-buffer buf
      (erase-buffer)
      (insert (format "-- Pending changes for %s\n\n%s\n" table sql))
      (goto-char (point-min)))
    (display-buffer buf)
    sql))

(defun dbear-result--decode-blob-bytes (value)
  "Decode binary/BLOB VALUE into a list of raw byte integers (0..255).
When VALUE is a \"0x...\" hex string from the JDBC bridge, decode hex pairs
back into original bytes; otherwise encode as raw-text bytes."
  (let ((raw (if (stringp value) value (format "%s" (or value "")))))
    (if (and (string-match "\\`0x\\([0-9a-fA-F]*\\)\\'" raw)
             (zerop (% (length (match-string 1 raw)) 2)))
        (let* ((hex (match-string 1 raw))
               (len (/ (length hex) 2))
               (bytes nil))
          (dotimes (i len)
            (push (string-to-number (substring hex (* i 2) (+ (* i 2) 2)) 16) bytes))
          (nreverse bytes))
      (string-to-list (encode-coding-string raw 'raw-text)))))

(defun dbear-result-inspect-blob (value &optional save-path)
  "Inspect binary/BLOB VALUE as hex dump, optionally writing to SAVE-PATH."
  (interactive
   (let* ((row-idx (dbear-result--current-row-index))
          (col-name (dbear-result--current-column-name))
          (val (and row-idx col-name (dbear-result--cell-value row-idx col-name))))
     (list val (when current-prefix-arg
                 (read-file-name "Save BLOB to file: ")))))
  (let* ((bytes (dbear-result--decode-blob-bytes value))
         (hex (mapconcat (lambda (b) (format "%02x" b)) bytes " "))
         (buf (get-buffer-create "*DBear BLOB Inspector*")))
    (when save-path
      (let ((coding-system-for-write 'no-conversion))
        (with-temp-file save-path
          (set-buffer-multibyte nil)
          (insert (apply #'unibyte-string bytes))))
      (message "Saved %d bytes to %s" (length bytes) save-path))
    (with-current-buffer buf
      (erase-buffer)
      (insert (format "BLOB Size: %d bytes\n\nHex:\n%s\n" (length bytes) hex))
      (goto-char (point-min)))
    (display-buffer buf)
    hex))

(defun dbear-result-toggle-edit-mode ()
  "Toggle edit mode.  In edit mode a reminder is shown in the mode-line."
  (interactive)
  (setq dbear-result--edit-mode (not dbear-result--edit-mode))
  (message "Edit mode %s" (if dbear-result--edit-mode "ON" "OFF")))

(defvar-local dbear-result--submitting nil
  "Non-nil while `dbear-result-submit-changes' has an in-flight batch submission.")

(defun dbear-result-submit-changes ()
  "Submit all pending edits (UPDATE, INSERT, DELETE) as SQL statements."
  (interactive)
  (when dbear-result--stale-after-partial-submit
    (user-error "Result buffer is stale after a partial submit; press g to refresh before submitting further changes"))
  (when dbear-result--submitting
    (user-error "Submission already in progress"))
  (unless (or dbear-result--pending-edits
              dbear-result--pending-inserts
              dbear-result--pending-deletes)
    (user-error "No pending edits"))
  (let* ((conn-id dbear-result--connection-id)
         (ordered-entries (dbear-result--build-pending-sql-entries nil))
         (full-sql (mapconcat (lambda (e) (nth 2 e)) ordered-entries ";\n")))
    (require 'dbear-query)
    (require 'dbear-safety)
    (dbear-query--ensure-tx-ready conn-id)
    (when (dbear-query--conn-op-busy-p conn-id)
      (user-error "Another operation is already running on connection %s" conn-id))
    (dolist (entry ordered-entries)
      (dbear-safety-check-execution conn-id (nth 2 entry)))
    (when (yes-or-no-p (format "Execute %d statement(s)?\n%s\n"
                               (length ordered-entries) full-sql))
          (require 'dbear-core)
          (setq dbear-result--submitting t)
          (dbear-query--begin-conn-op conn-id)
          (let ((result-buf (current-buffer)))
            (cl-labels
                ((remove-entry (kind items)
                   (when (buffer-live-p result-buf)
                     (with-current-buffer result-buf
                       (pcase kind
                         ('edit (dolist (it items)
                                  (setq dbear-result--pending-edits
                                        (delq it dbear-result--pending-edits))))
                         ('insert (dolist (it items)
                                    (setq dbear-result--pending-inserts
                                          (delq it dbear-result--pending-inserts))))
                         ('delete (dolist (it items)
                                    (setq dbear-result--pending-deletes
                                          (delq it dbear-result--pending-deletes))))))))
                 (run-next (remaining idx)
                   (cond
                    ((dbear-query--conn-op-aborted-p conn-id)
                     (dbear-query--end-conn-op conn-id)
                     (when (buffer-live-p result-buf)
                       (with-current-buffer result-buf
                         (setq dbear-result--submitting nil)
                         (when (> idx 1)
                           (setq dbear-result--stale-after-partial-submit t))))
                     (message "Submission aborted before statement %d/%d" idx (length ordered-entries)))
                    ((null remaining)
                       (progn
                         (dbear-query--end-conn-op conn-id)
                         (when (buffer-live-p result-buf)
                           (with-current-buffer result-buf
                             (setq dbear-result--submitting nil
                                   dbear-result--stale-after-partial-submit t)
                             (unless dbear-result--pending-edits
                               (dbear-result--clear-edit-overlays))
                             (message "All %d changes submitted successfully" (length ordered-entries))
                             (dbear-result-refresh)))))
                    (t
                     (let* ((entry (car remaining))
                            (kind (nth 0 entry))
                            (items (nth 1 entry))
                            (stmt-sql (or (nth 3 entry) (nth 2 entry)))
                            (stmt-params (nth 4 entry))
                            (fail-handler
                             (lambda (err-msg)
                               (dbear-query--end-conn-op conn-id)
                               (when (buffer-live-p result-buf)
                                 (with-current-buffer result-buf
                                   (setq dbear-result--submitting nil)
                                   (when (> idx 1)
                                     (setq dbear-result--stale-after-partial-submit t))))
                               (if (> idx 1)
                                   (message "Failed at statement %d/%d (%d succeeded & mutated DB). Press g to refresh before further edits/deletes: %s"
                                            idx (length ordered-entries) (1- idx) err-msg)
                                 (message "Failed at statement %d/%d (%d succeeded & cleared): %s"
                                          idx (length ordered-entries) (1- idx) err-msg)))))
                       (condition-case err
                           (dbear-core-query
                            conn-id stmt-sql
                            :params stmt-params
                            :callback (lambda (response)
                                        (let* ((data (alist-get 'data response))
                                               (upd (alist-get 'update_result data))
                                               (affected (or (and upd (alist-get 'affected_rows upd))
                                                             (alist-get 'affected_rows data))))
                                          (if (and (memq kind '(edit delete))
                                                   (numberp affected)
                                                   (zerop affected))
                                              (progn
                                                (dbear-query--end-conn-op conn-id)
                                                (when (buffer-live-p result-buf)
                                                  (with-current-buffer result-buf
                                                    (setq dbear-result--submitting nil)
                                                    (when (> idx 1)
                                                      (setq dbear-result--stale-after-partial-submit t))))
                                                (message "Aborted at statement %d/%d: 0 rows affected (stale row?); pending edit kept"
                                                         idx (length ordered-entries)))
                                            (remove-entry kind items)
                                            (run-next (cdr remaining) (1+ idx)))))
                            :error-callback fail-handler)
                         (error
                          (funcall fail-handler (error-message-string err)))))))))
              (run-next ordered-entries 1))))))

(defun dbear-result-discard-changes ()
  "Discard all pending UPDATE, INSERT, and DELETE edits."
  (interactive)
  (when dbear-result--submitting
    (user-error "Cannot discard changes while submission is in progress"))
  (let ((total (+ (length dbear-result--pending-edits)
                  (length dbear-result--pending-inserts)
                  (length dbear-result--pending-deletes))))
    (if (zerop total)
        (message "No pending edits")
      (when (yes-or-no-p (format "Discard %d pending change(s)? " total))
        (setq dbear-result--pending-edits nil
              dbear-result--pending-inserts nil
              dbear-result--pending-deletes nil)
        (dbear-result--clear-edit-overlays)
        (dbear-result-refresh)
        (message "All pending edits discarded")))))

(defun dbear-result-insert-row ()
  "Prompt for values for each column and execute an INSERT statement."
  (interactive)
  (let* ((columns (dbear-result--column-names))
         (values (mapcar (lambda (col)
                           (cons col (read-string (format "%s: " col))))
                         columns))
         (raw-table (dbear-result--table-name))
         (table (dbear-result--quote-table-name raw-table))
         (conn-id dbear-result--connection-id))
    (unless table (user-error "Cannot determine table name"))
    (require 'dbear-query)
    (require 'dbear-safety)
    (dbear-query--ensure-tx-ready conn-id)
    (when (dbear-query--conn-op-busy-p conn-id)
      (user-error "Another operation is already running on connection %s" conn-id))
    (let* ((cols-str (string-join (mapcar (lambda (v) (dbear-result--quote-column (car v))) values) ", "))
           (preview-sql (format "INSERT INTO %s (%s) VALUES (%s)"
                                table
                                cols-str
                                (string-join (mapcar (lambda (v)
                                                       (dbear-result--sql-value-for-col (car v) (cdr v)))
                                                     values)
                                             ", ")))
           (exec-params nil)
           (param-vals (mapcar (lambda (v)
                                 (let ((ep (dbear-result--param-expr-for-col (car v) (cdr v))))
                                   (setq exec-params (append exec-params (cdr ep)))
                                   (car ep)))
                               values))
           (exec-sql (format "INSERT INTO %s (%s) VALUES (%s)"
                             table
                             cols-str
                             (string-join param-vals ", "))))
      (dbear-safety-check-execution conn-id preview-sql)
      (when (yes-or-no-p (format "Execute INSERT?\n%s\n" preview-sql))
        (require 'dbear-core)
        (dbear-query--begin-conn-op conn-id)
        (let ((result-buf (current-buffer)))
          (condition-case err
              (dbear-core-query
               conn-id exec-sql
               :params (vconcat exec-params)
               :callback (lambda (_)
                           (dbear-query--end-conn-op conn-id)
                           (when (buffer-live-p result-buf)
                             (with-current-buffer result-buf
                               (message "Row inserted")
                               (dbear-result-refresh))))
               :error-callback (lambda (err-msg)
                                 (dbear-query--end-conn-op conn-id)
                                 (message "Insert failed: %s" err-msg)))
            (error
             (dbear-query--end-conn-op conn-id)
             (signal (car err) (cdr err)))))))))

(defun dbear-result-delete-row ()
  "Delete the row at point using a WHERE clause on the primary key(s)."
  (interactive)
  (when dbear-result--stale-after-partial-submit
    (user-error "Result buffer is stale after a partial submit; press g to refresh before deleting rows"))
  (when (dbear-result--has-unsaved-changes-p)
    (user-error "You have unsaved pending edits; submit (C-c C-c) or discard (C-c C-k) them before immediate delete"))
  (let* ((row-idx (dbear-result--current-row-index))
         (raw-table (dbear-result--table-name))
         (table (dbear-result--quote-table-name raw-table))
         (pks dbear-result--primary-keys)
         (conn-id dbear-result--connection-id))
    (unless row-idx (user-error "No row at point"))
    (unless table (user-error "Cannot determine table name"))
    (unless pks (user-error "No primary key — cannot generate safe DELETE"))
    (require 'dbear-query)
    (require 'dbear-safety)
    (dbear-query--ensure-tx-ready conn-id)
    (when (dbear-query--conn-op-busy-p conn-id)
      (user-error "Another operation is already running on connection %s" conn-id))
    (let* ((pk-values (mapcar (lambda (pk)
                                (cons pk (dbear-result--cell-value row-idx pk)))
                              pks))
           (_ (dbear-result--validate-pk-values pk-values "DELETE"))
           (where (string-join
                   (mapcar (lambda (pkv)
                             (dbear-result--where-clause-for-col (car pkv) (cdr pkv)))
                           pk-values)
                   " AND "))
           (sql (format "DELETE FROM %s WHERE %s"
                        (dbear-result--dml-table-target table)
                        where))
           (exec-params nil)
           (param-where (string-join
                         (mapcar (lambda (pkv)
                                   (let ((wp (dbear-result--param-where-for-col (car pkv) (cdr pkv))))
                                     (setq exec-params (append exec-params (cdr wp)))
                                     (car wp)))
                                 pk-values)
                         " AND "))
           (exec-sql (format "DELETE FROM %s WHERE %s"
                             (dbear-result--dml-table-target table)
                             param-where)))
      (dbear-safety-check-execution conn-id sql)
      (when (yes-or-no-p (format "DELETE row where %s? " where))
        (require 'dbear-core)
        (dbear-query--begin-conn-op conn-id)
        (let ((result-buf (current-buffer)))
          (condition-case err
              (dbear-core-query
               conn-id exec-sql
               :params (vconcat exec-params)
               :callback (lambda (resp)
                           (dbear-query--end-conn-op conn-id)
                           (let* ((data (alist-get 'data resp))
                                  (qr (or (alist-get 'query_result data) data))
                                  (ur (alist-get 'update_result data))
                                  (affected (or (and (listp ur) (alist-get 'affected_rows ur))
                                                (alist-get 'affected_rows qr)
                                                (alist-get 'affected_rows data)
                                                (alist-get 'update_count qr))))
                             (when (buffer-live-p result-buf)
                               (with-current-buffer result-buf
                                 (if (and (numberp affected) (zerop affected))
                                     (message "DELETE matched 0 rows (no row deleted)")
                                   (setq dbear-result--stale-after-partial-submit t)
                                   (message "Row deleted%s"
                                            (if (numberp affected)
                                                (format " (%d row(s) affected)" affected)
                                              ""))
                                   (dbear-result-refresh))))))
               :error-callback (lambda (err-msg)
                                 (dbear-query--end-conn-op conn-id)
                                 (message "Delete failed: %s" err-msg)))
            (error
             (dbear-query--end-conn-op conn-id)
             (signal (car err) (cdr err)))))))))

;;; DBeaver-style Markdown Export, Column Stats (Calc), and Filter-by-Cell

(defun dbear-result--format-markdown (columns rows)
  "Format COLUMNS and ROWS as a GitHub-flavored Markdown table string."
  (let* ((col-names (mapcar (lambda (c)
                              (or (and (stringp c) c)
                                  (let ((lbl (and (listp c) (alist-get 'label c))))
                                    (and (stringp lbl) (not (string-empty-p lbl)) lbl))
                                  (and (listp c) (alist-get 'name c))
                                  (format "%s" c)))
                            columns))
         (escape (lambda (s)
                   (replace-regexp-in-string
                    "\n" " "
                    (replace-regexp-in-string "|" "\\\\|" (format "%s" (or s "NULL"))))))
         (header (concat "| " (mapconcat escape col-names " | ") " |"))
         (sep (concat "| " (mapconcat (lambda (_) "---") col-names " | ") " |"))
         (body (mapconcat
                (lambda (row)
                  (let ((vals (if (vectorp row) (append row nil) row)))
                    (concat "| " (mapconcat escape vals " | ") " |")))
                rows "\n")))
    (if (string-empty-p body)
        (concat header "\n" sep "\n")
      (concat header "\n" sep "\n" body "\n"))))

(defvar-local dbear-result--filtered-rows nil
  "Filtered view of rows when a filter is active, or nil to use `dbear-result--rows'.")

(defun dbear-result-copy-as-markdown ()
  "Copy current result table as a GitHub-flavored Markdown table."
  (interactive)
  (let* ((rows (or dbear-result--filtered-rows (dbear-result--current-view-rows)))
         (md (dbear-result--format-markdown dbear-result--columns rows)))
    (kill-new md)
    (message "Copied %d rows as Markdown table" (length rows))))

(defun dbear-result--column-stats (rows col-idx)
  "Compute summary statistics for COL-IDX across ROWS.
Returns a plist with `:count', `:non-null', `:nulls', `:distinct',
and when numeric values exist: `:numeric-count', `:min', `:max', `:sum', `:avg'
plus exact decimal strings `:min-str', `:max-str', `:sum-str', `:avg-str'."
  (require 'dbear-analytics)
  (let ((count 0)
        (non-null 0)
        (seen (make-hash-table :test 'equal))
        (decs nil)
        (flts nil))
    (dolist (row rows)
      (cl-incf count)
      (let ((val (dbear-result--row-value row col-idx)))
        (unless (or (null val) (eq val :null))
          (cl-incf non-null)
          (puthash val t seen)
          (let ((dec (dbear-analytics--parse-exact-decimal val)))
            (cond
             (dec (push dec decs))
             ((numberp val) (push (float val) flts))
             ((and (stringp val)
                   (string-match-p dbear-result--numeric-string-regexp val))
              (push (float (string-to-number (string-trim val))) flts)))))))
    (let ((base (list :count count
                      :non-null non-null
                      :nulls (- count non-null)
                      :distinct (hash-table-count seen))))
      (cond
       ((and decs (null flts))
        (let ((sum-dec (dbear-analytics--decimal-sum-list decs))
              (min-dec (car decs))
              (max-dec (car decs)))
          (dolist (d (cdr decs))
            (when (< (dbear-analytics--decimal-cmp d min-dec) 0)
              (setq min-dec d))
            (when (> (dbear-analytics--decimal-cmp d max-dec) 0)
              (setq max-dec d)))
          (let ((s (dbear-analytics--decimal-to-number sum-dec)))
            (append base (list :numeric-count (length decs)
                               :min (dbear-analytics--decimal-to-number min-dec)
                               :min-str (dbear-analytics--decimal-to-string min-dec)
                               :max (dbear-analytics--decimal-to-number max-dec)
                               :max-str (dbear-analytics--decimal-to-string max-dec)
                               :sum s
                               :sum-str (dbear-analytics--decimal-to-string sum-dec)
                               :avg (/ (float s) (float (length decs)))
                               :avg-str (dbear-analytics--decimal-avg-string sum-dec (length decs)))))))
       ((or decs flts)
        ;; Always sum exact decimals first so extreme-exponent floats (e.g. 1E-401)
        ;; never cause float64 cancellation or promote an exact integer to float64
        ;; when flt-sum is 0.0.
        (let* ((sum-dec (when decs (dbear-analytics--decimal-sum-list decs)))
               (dec-sum-num (and sum-dec (dbear-analytics--decimal-to-number sum-dec)))
               (flt-sum (if flts (apply #'+ flts) 0.0))
               (sum (cond
                     ((and dec-sum-num (= flt-sum 0.0)) dec-sum-num)
                     (dec-sum-num (+ dec-sum-num flt-sum))
                     (t flt-sum)))
               (sum-str (and sum-dec (= flt-sum 0.0)
                             (dbear-analytics--decimal-to-string sum-dec)))
               (total-nums (+ (length decs) (length flts)))
               (all-nums (append (mapcar #'dbear-analytics--decimal-to-number decs) flts))
               (min-v (apply #'min all-nums))
               (max-v (apply #'max all-nums))
               (avg (/ (float sum) (float total-nums))))
          (append base (list :numeric-count total-nums
                             :min min-v :max max-v :sum sum :avg avg)
                  (when sum-str (list :sum-str sum-str)))))
       (t base)))))

(defun dbear-result-column-stats ()
  "Display DBeaver Calc-style summary statistics for the column at point."
  (interactive)
  (let* ((pos (dbear-result--current-position))
         (col-idx (and pos (cdr pos)))
         (rows (or dbear-result--filtered-rows (dbear-result--current-view-rows))))
    (unless col-idx
      (user-error "Move cursor to a data column first"))
    (let* ((col-name (or (dbear-result--column-name col-idx) (format "col#%d" col-idx)))
           (st (dbear-result--column-stats rows col-idx)))
      (if (plist-get st :numeric-count)
          (message "Calc [%s]: count=%d non-null=%d distinct=%d | min=%s max=%s sum=%s avg=%s"
                   col-name
                   (plist-get st :count) (plist-get st :non-null) (plist-get st :distinct)
                   (or (plist-get st :min-str) (format "%g" (plist-get st :min)))
                   (or (plist-get st :max-str) (format "%g" (plist-get st :max)))
                   (or (plist-get st :sum-str) (format "%g" (plist-get st :sum)))
                   (or (plist-get st :avg-str) (format "%.4g" (plist-get st :avg))))
        (message "Calc [%s]: count=%d non-null=%d nulls=%d distinct=%d"
                 col-name
                 (plist-get st :count) (plist-get st :non-null)
                 (plist-get st :nulls) (plist-get st :distinct))))))

(defun dbear-result-filter-by-cell ()
  "Filter the result grid by the exact value of the cell at point (column-scoped)."
  (interactive)
  (unless (dbear-result--cell-selected-p)
    (user-error "No cell selected"))
  (let* ((pos (dbear-result--current-position))
         (col-idx (and pos (cdr pos)))
         (val (dbear-result--get-current-cell))
         (col-name (or (and col-idx (dbear-result--column-name col-idx))
                       (format "col#%s" col-idx)))
         (disp (if (or (null val) (eq val :null)) "NULL" (format "%s" val))))
    (unless col-idx
      (user-error "Move cursor to a data column first"))
    (setq dbear-result--filter-query nil)
    (setq dbear-result--cell-filter (cons col-idx val))
    (setq dbear-result--current-page 0)
    (dbear-result--apply-view)
    (dbear-result--render)
    (message "Filtered %s = %s" col-name disp)))

;;; FK Follow, Live Watch Mode, and PII Masking

(defcustom dbear-result-sensitive-column-patterns
  '("password" "passwd" "secret" "token" "api_key" "apikey" "ssn"
    "social_security" "credit_card" "card_number" "cvv" "email" "phone" "mobile")
  "Column name substrings automatically masked when PII masking is enabled."
  :type '(repeat string)
  :group 'dbear-result)

(defvar-local dbear-result--masking-enabled nil
  "When non-nil, mask values in sensitive PII columns.")

(defvar-local dbear-result--watch-timer nil
  "Active timer object for live auto-refresh watch mode.")

(defvar-local dbear-result--watch-interval nil
  "Current watch refresh interval in seconds.")

(defun dbear-result--sensitive-column-p (col-name)
  "Return non-nil if COL-NAME matches a sensitive PII pattern."
  (let ((lower (downcase (or col-name ""))))
    (cl-some (lambda (pat) (string-match-p (regexp-quote pat) lower))
             dbear-result-sensitive-column-patterns)))

(defun dbear-result--mask-value (col-name value)
  "Mask VALUE for sensitive COL-NAME while preserving readability."
  (cond
   ((or (null value) (eq value :null) (equal value "NULL")) value)
   ((not (dbear-result--sensitive-column-p col-name)) value)
   (t
    (let ((s (format "%s" value)))
      (cond
       ((string-match "\\`\\(.\\)[^@]*\\(@.+\\)\\'" s)
        (concat (match-string 1 s) "***" (match-string 2 s)))
       ((<= (length s) 4) "****")
       (t (concat (substring s 0 1) "***" (substring s (- (length s) 2)))))))))

(defun dbear-result-toggle-masking ()
  "Toggle PII sensitive-column masking in the current result buffer."
  (interactive)
  (setq dbear-result--masking-enabled (not dbear-result--masking-enabled))
  (dbear-result--render)
  (message "PII masking %s" (if dbear-result--masking-enabled "ON" "OFF")))

(defun dbear-result--build-fk-query (target-table target-column value &optional driver)
  "Build a safe SELECT query following a foreign key to TARGET-TABLE.TARGET-COLUMN.
Uses dialect-appropriate row-limit syntax for MSSQL and Oracle."
  (require 'dbear-tools)
  (let* ((drv (downcase (or driver (dbear-result--active-driver) "")))
         (q-table (if (string-empty-p drv)
                      (dbear-tools--quote-ident target-table)
                    (dbear-result--quote-table-name target-table)))
         (q-col (if (string-empty-p drv)
                    (dbear-tools--quote-ident target-column)
                  (dbear-core-quote-identifier target-column drv)))
         (lit (cond
               ((null value) "NULL")
               ((numberp value) (format "%s" value))
               (t (format "'%s'" (dbear-result--sql-escape value drv))))))
    (cond
     ((string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" drv)
      (format "SELECT TOP 100 * FROM %s WHERE %s = %s;" q-table q-col lit))
     ((string-match-p "\\`oracle" drv)
      (format "SELECT * FROM %s WHERE %s = %s FETCH FIRST 100 ROWS ONLY;" q-table q-col lit))
     (t
      (format "SELECT * FROM %s WHERE %s = %s LIMIT 100;" q-table q-col lit)))))

(defun dbear-result-follow-fk (target-table target-column)
  "Follow the foreign key value at point to TARGET-TABLE.TARGET-COLUMN."
  (interactive
   (let* ((col (or (dbear-result--column-name (cdr (dbear-result--current-position))) ""))
          (guess-table (if (string-suffix-p "_id" (downcase col))
                           (concat (substring col 0 -3) "s")
                         "")))
     (list (read-string "Target table: " guess-table)
           (read-string "Target column: " "id"))))
  (unless (dbear-result--cell-selected-p)
    (user-error "No cell selected"))
  (unless dbear-result--connection-id
    (user-error "No active DBear connection"))
  (let* ((val (dbear-result--get-current-cell))
         (sql (dbear-result--build-fk-query target-table target-column val)))
    (require 'dbear-query)
    (dbear-query-execute-sql dbear-result--connection-id sql)))

(defun dbear-result--stop-watch ()
  "Cancel any active watch timer in the current result buffer."
  (when (timerp dbear-result--watch-timer)
    (cancel-timer dbear-result--watch-timer))
  (setq dbear-result--watch-timer nil
        dbear-result--watch-interval nil))

(defun dbear-result-toggle-watch (&optional seconds)
  "Toggle live auto-refresh watch mode every SECONDS (default 5)."
  (interactive
   (list (unless dbear-result--watch-timer
           (read-number "Refresh interval (seconds): " 5))))
  (if dbear-result--watch-timer
      (progn
        (dbear-result--stop-watch)
        (message "DBear watch mode stopped"))
    (let ((buf (current-buffer))
          (interval (max 1 (or seconds 5))))
      (unless (dbear-result--watch-safe-sql-p dbear-result--sql)
        (let ((bad-fn (dbear-result--watch-unsafe-call dbear-result--sql)))
          (user-error "Refusing to start watch mode: %s"
                      (if bad-fn
                          (format "query invokes non-allowlisted function `%s' (could mutate data)" bad-fn)
                        "query is not strictly read-only"))))
      (add-hook 'kill-buffer-hook #'dbear-result--stop-watch nil t)
      (setq dbear-result--watch-interval interval
            dbear-result--watch-timer
            (run-with-timer
             interval interval
             (lambda ()
               (if (buffer-live-p buf)
                   (with-current-buffer buf
                     (if (dbear-result--watch-safe-sql-p dbear-result--sql)
                         (unless (or dbear-result--refresh-token dbear-result--submitting)
                           (condition-case err
                               (dbear-result-refresh)
                             (error (message "DBear watch refresh failed: %s"
                                             (error-message-string err)))))
                       (dbear-result--stop-watch)))
                 (cancel-timer dbear-result--watch-timer)))))
      (message "DBear watch mode started (every %ds)" interval))))

(defun dbear-result-chart ()
  "Display an inline Unicode sparkline and bar chart for the current column."
  (interactive)
  (let* ((pos (dbear-result--current-position))
         (val-col (or (and pos (cdr pos)) 0))
         (lbl-col (if (= val-col 0) 0 0))
         (rows (or dbear-result--filtered-rows (dbear-result--current-view-rows)))
         (title (or (dbear-result--column-name val-col) (format "col#%d" val-col))))
    (require 'dbear-analytics)
    (dbear-analytics-show-chart title lbl-col val-col rows)))

(defun dbear-result--disambiguated-column-alist ()
  "Return alist of `(DISPLAY-NAME . COL-IDX)' with guaranteed unique keys.
Prefixes every entry with its 1-based column position `[N]' so duplicate
aliases or literal names like `x (#1)' can never collide."
  (cl-loop for i from 0 below (length dbear-result--columns)
           for name = (or (dbear-result--column-name i) (format "col#%d" i))
           collect (cons (format "[%d] %s" (1+ i) name) i)))

(defun dbear-result-pivot (group-col value-col)
  "Compute an in-memory group-by pivot over the current result rows."
  (interactive
   (let* ((names (dbear-result--disambiguated-column-alist))
          (g (completing-read "Group by column: " (mapcar #'car names) nil t))
          (v (completing-read "Aggregate numeric column (optional): "
                              (cons "" (mapcar #'car names)) nil t)))
     (list (cdr (assoc g names))
           (unless (string-empty-p v) (cdr (assoc v names))))))
  (let* ((rows (or dbear-result--filtered-rows (dbear-result--current-view-rows)))
         (g-name (or (dbear-result--column-name group-col) (format "col#%d" group-col)))
         (v-name (and value-col (dbear-result--column-name value-col))))
    (require 'dbear-analytics)
    (dbear-analytics-show-pivot g-name v-name
                                (dbear-analytics--pivot rows group-col value-col))))

(defun dbear-result-view-json ()
  "Pretty-print the JSON/JSONB cell at point in a dedicated viewer buffer."
  (interactive)
  (unless (dbear-result--cell-selected-p)
    (user-error "No cell selected"))
  (let* ((val (dbear-result--get-current-cell))
         (pos (dbear-result--current-position))
         (col (and pos (dbear-result--column-name (cdr pos)))))
    (require 'dbear-analytics)
    (dbear-analytics-show-json val col)))

;;; Vertical Record View (\G style) & TSV/Org-Table Export

(defun dbear-result--format-vertical-record (columns row &optional row-num)
  "Format a single ROW vertically (`column: value' per line, like psql \\x / \\G)."
  (let* ((col-names (mapcar (lambda (c) (or (alist-get 'name c) (format "%s" c))) columns))
         (vals (if (vectorp row) (append row nil) row))
         (max-w (if col-names (apply #'max (mapcar #'string-width col-names)) 10))
         (hdr (format "*************************** %d. row ***************************\n"
                      (or row-num 1))))
    (concat
     hdr
     (mapconcat
      (lambda (pair)
        (let ((col (car pair))
              (val (cdr pair)))
          (format (format "%%%ds: %%s" max-w)
                  col
                  (if (or (null val) (eq val :null)) "NULL" val))))
      (cl-mapcar #'cons col-names vals)
      "\n")
     "\n")))

(defun dbear-result-view-record-vertical ()
  "Display the row at point in vertical `\\G' single-record format."
  (interactive)
  (let* ((pos (dbear-result--current-position))
         (row-idx (and pos (car pos)))
         (rows (or dbear-result--filtered-rows (dbear-result--current-view-rows))))
    (unless (and row-idx (< row-idx (length rows)))
      (user-error "No row selected"))
    (let ((text (dbear-result--format-vertical-record
                 dbear-result--columns (nth row-idx rows) (1+ row-idx)))
          (buf (get-buffer-create "*DBear Record*")))
      (with-current-buffer buf
        (let ((inhibit-read-only t))
          (erase-buffer)
          (insert text))
        (special-mode)
        (goto-char (point-min)))
      (require 'dbear-layout)
      (dbear-layout-pop-to-buffer buf 'bottom dbear-result--connection-id))))

(defun dbear-result--format-tsv (columns rows)
  "Format COLUMNS and ROWS as a lossless tab-separated values (TSV) string."
  (let* ((col-names (mapcar (lambda (c) (or (alist-get 'name c) (format "%s" c))) columns))
         (clean (lambda (v)
                  (dbear-result--tsv-escape
                   (if (or (null v) (eq v :null)) "" (format "%s" v))))))
    (concat
     (mapconcat clean col-names "\t") "\n"
     (mapconcat (lambda (r)
                  (let ((vals (if (vectorp r) (append r nil) r)))
                    (mapconcat clean vals "\t")))
                rows "\n")
     "\n")))

(defun dbear-result-copy-as-tsv ()
  "Copy current result table as TSV (Excel/Sheets paste friendly)."
  (interactive)
  (let ((rows (or dbear-result--filtered-rows (dbear-result--current-view-rows))))
    (kill-new (dbear-result--format-tsv dbear-result--columns rows))
    (message "Copied %d rows as TSV" (length rows))))

;;; Batch Edit Preview & Undo Before Commit

(defun dbear-result--build-pending-edit-sql (table pk-cols pending-edits rows columns)
  "Build previewable UPDATE SQL list from PENDING-EDITS on TABLE.
Supports both `(ROW-IDX COL-NAME OLD-VAL NEW-VAL &optional PK-SNAPSHOT)' and
legacy `((ROW-IDX . COL-IDX) . NEW-VAL)' entries."
  (require 'dbear-tools)
  (let ((qtable (dbear-result--dml-table-target (dbear-result--quote-table-name table)))
        (stmts nil))
    (dolist (edit pending-edits)
      (let* ((legacy-p (consp (car edit)))
             (row-idx (if legacy-p (caar edit) (nth 0 edit)))
             (col-name (if legacy-p
                           (let ((col-idx (cdar edit)))
                             (or (alist-get 'name (nth col-idx columns))
                                 (format "col_%d" col-idx)))
                         (nth 1 edit)))
             (new-val (if legacy-p (cdr edit) (nth 3 edit)))
             (pk-snap (unless legacy-p (nth 4 edit)))
             (row (nth row-idx rows))
             (where-parts
              (if pk-cols
                  (mapcar (lambda (pk)
                            (let* ((pk-val (if pk-snap
                                               (alist-get pk pk-snap nil nil #'equal)
                                             (let ((pk-idx (cl-position pk columns
                                                                        :test (lambda (k c) (equal k (alist-get 'name c))))))
                                               (and pk-idx (dbear-result--row-value row pk-idx))))))
                              (if (null pk-val)
                                  (format "%s IS NULL" (dbear-result--quote-column pk))
                                (format "%s = %s"
                                        (dbear-result--quote-column pk)
                                        (dbear-tools--sql-literal pk-val)))))
                          pk-cols)
                (when pk-snap
                  (mapcar (lambda (pkv)
                            (if (null (cdr pkv))
                                (format "%s IS NULL" (dbear-result--quote-column (car pkv)))
                              (format "%s = %s"
                                      (dbear-result--quote-column (car pkv))
                                      (dbear-tools--sql-literal (cdr pkv)))))
                          pk-snap)))))
        (push (format "UPDATE %s SET %s = %s WHERE %s;"
                      qtable
                      (dbear-result--quote-column col-name)
                      (dbear-tools--sql-literal new-val)
                      (if where-parts (mapconcat #'identity where-parts " AND ") "1=0"))
              stmts)))
    (nreverse stmts)))

(defun dbear-result-preview-edits ()
  "Preview all pending inline grid edits as SQL statements matching commit order."
  (interactive)
  (unless (or dbear-result--pending-edits
              dbear-result--pending-inserts
              dbear-result--pending-deletes)
    (user-error "No pending edits to preview"))
  (let* ((entries (dbear-result--build-pending-sql-entries nil))
         (stmts (mapcar (lambda (e) (concat (nth 2 e) ";")) entries))
         (buf (get-buffer-create "*DBear Pending Edits*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "-- Pending Edits Preview (%d statements)\n\n" (length stmts)))
        (insert (mapconcat #'identity stmts "\n") "\n"))
      (sql-mode)
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom dbear-result--connection-id)))

(defun dbear-result-undo-edit ()
  "Undo the most recent pending inline cell edit."
  (interactive)
  (when dbear-result--submitting
    (user-error "Cannot undo edits while submission is in progress"))
  (unless dbear-result--pending-edits
    (user-error "No pending edits to undo"))
  (let* ((removed (pop dbear-result--pending-edits))
         (legacy-p (consp (car removed)))
         (row-num (1+ (if legacy-p (caar removed) (or (nth 0 removed) 0))))
         (col-label (if legacy-p (format "col %d" (1+ (cdar removed))) (format "%s" (nth 1 removed)))))
    (dbear-result--render)
    (message "Undid pending edit at row %d (%s) (%d remaining)"
             row-num col-label
             (length dbear-result--pending-edits))))

(provide 'dbear-result)
;;; dbear-result.el ends here
