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

;;; Variables

(defvar-local dbear-result--columns nil
  "Column definitions for the current result.")

(defvar-local dbear-result--rows nil
  "All rows in the current result.")

(defvar-local dbear-result--sql nil
  "The SQL query that produced this result.")

(defvar-local dbear-result--connection-id nil
  "Connection ID for this result.")

(defvar-local dbear-result--current-page 0
  "Current page number (0-indexed).")

(defvar-local dbear-result--vtable nil
  "The vtable object for this buffer.")

;;; Mode Definition

(defvar dbear-result-mode-map
  (let ((map (make-sparse-keymap)))
    ;; Navigation
    (define-key map "n" #'dbear-result-next-row)
    (define-key map "p" #'dbear-result-previous-row)
    (define-key map "j" #'dbear-result-next-row)
    (define-key map "k" #'dbear-result-previous-row)
    (define-key map (kbd "C-n") #'dbear-result-next-row)
    (define-key map (kbd "C-p") #'dbear-result-previous-row)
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
    (define-key map "e" #'dbear-result-export)
    ;; Sorting
    (define-key map "s" #'dbear-result-sort-column)
    ;; Buffer
    (define-key map "g" #'dbear-result-refresh)
    (define-key map "q" #'quit-window)
    map)
  "Keymap for DBear result mode.")

(define-derived-mode dbear-result-mode special-mode "DBear-Result"
  "Major mode for viewing query results.

\\{dbear-result-mode-map}"
  :group 'dbear-result
  (setq-local truncate-lines t)
  (setq-local buffer-read-only t))

;;; Result Display

(defvar dbear-result--buffer-counter 0
  "Counter for result buffer names.")

(cl-defun dbear-result-display (columns rows &key title sql connection-id)
  "Display query results with COLUMNS and ROWS.
TITLE is the buffer title.
SQL is the query that produced the results.
CONNECTION-ID is the connection used."
  (let* ((buf-name (format "*DBear Results %d*"
                           (cl-incf dbear-result--buffer-counter)))
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (dbear-result-mode)
        ;; Store metadata
        (setq dbear-result--columns columns)
        (setq dbear-result--rows rows)
        (setq dbear-result--sql sql)
        (setq dbear-result--connection-id connection-id)
        (setq dbear-result--current-page 0)
        ;; Render
        (dbear-result--render title)))
    (pop-to-buffer buf)
    buf))

(defun dbear-result--render (&optional title)
  "Render the result table with optional TITLE."
  (let ((inhibit-read-only t))
    (erase-buffer)
    ;; Header
    (insert (propertize (or title "Query Results") 'face 'dbear-title))
    (insert "\n")
    ;; Info line
    (insert (format "Rows: %d" (length dbear-result--rows)))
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
    (insert (propertize "[n/p]Navigate [SPC]View [c]Copy [s]Sort [e]Export [q]Quit\n"
                        'face 'dbear-info))
    (goto-char (point-min))))

(defun dbear-result--insert-vtable ()
  "Insert the vtable for results."
  (let* ((columns (dbear-result--make-vtable-columns))
         (page-rows (dbear-result--get-page-rows))
         (start-pos (point)))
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
  (mapcar (lambda (col)
            (let ((name (if (stringp col) col (alist-get 'name col))))
              (list :name name
                    :min-width dbear-result-min-column-width
                    :max-width dbear-result-max-column-width
                    :align 'left)))
          dbear-result--columns))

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
        (insert "[>] Next")))))

;;; Navigation

(defun dbear-result-next-row ()
  "Move to the next row."
  (interactive)
  (forward-line 1))

(defun dbear-result-previous-row ()
  "Move to the previous row."
  (interactive)
  (forward-line -1))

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
              (row-idx (vtable-current-object vtable))
              (col-idx (vtable-current-column vtable)))
    (dbear-result--vtable-getter row-idx col-idx vtable)))

(defun dbear-result-view-cell ()
  "View the full content of the current cell."
  (interactive)
  (let ((value (dbear-result--get-current-cell)))
    (if value
        (let ((buf (get-buffer-create "*DBear Cell Value*")))
          (with-current-buffer buf
            (let ((inhibit-read-only t))
              (erase-buffer)
              (insert (propertize "Cell Value\n\n" 'face 'dbear-title))
              (insert (if (null value)
                          (propertize "NULL" 'face 'dbear-null-value)
                        (format "%s" value)))
              (goto-char (point-min)))
            (special-mode)
            (local-set-key "q" #'quit-window))
          (pop-to-buffer buf))
      (message "No cell selected"))))

(defun dbear-result-copy-cell ()
  "Copy the current cell value to the kill ring."
  (interactive)
  (let ((value (dbear-result--get-current-cell)))
    (if value
        (progn
          (kill-new (format "%s" value))
          (message "Copied: %s" (truncate-string-to-width
                                 (format "%s" value) 50 nil nil "...")))
      (message "No cell selected"))))

(defun dbear-result-copy-row ()
  "Copy the current row to the kill ring (tab-separated)."
  (interactive)
  (when-let* ((vtable dbear-result--vtable)
              (row (vtable-current-object vtable)))
    (let ((values (if (listp row)
                      row
                    (append row nil))))
      (kill-new (mapconcat (lambda (v) (format "%s" (or v "")))
                           values "\t"))
      (message "Row copied to kill ring"))))

;;; Sorting

(defun dbear-result-sort-column ()
  "Sort by the current column."
  (interactive)
  (when-let* ((vtable dbear-result--vtable)
              (col-idx (vtable-current-column vtable)))
    (let* ((col-name (nth col-idx dbear-result--columns))
           (ascending (yes-or-no-p (format "Sort by %s ascending? " col-name))))
      (setq dbear-result--rows
            (sort (copy-sequence dbear-result--rows)
                  (lambda (a b)
                    (let ((va (nth col-idx a))
                          (vb (nth col-idx b)))
                      (if ascending
                          (dbear-result--compare va vb)
                        (dbear-result--compare vb va))))))
      (setq dbear-result--current-page 0)
      (dbear-result--render))))

(defun dbear-result--compare (a b)
  "Compare values A and B for sorting."
  (cond
   ((and (null a) (null b)) nil)
   ((null a) t)
   ((null b) nil)
   ((and (numberp a) (numberp b)) (< a b))
   (t (string< (format "%s" a) (format "%s" b)))))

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
  (let ((file (read-file-name "Export to CSV: " nil nil nil "results.csv")))
    (with-temp-file file
      ;; Header
      (insert (mapconcat (lambda (c)
                           (dbear-result--csv-escape
                            (if (stringp c) c (alist-get 'name c))))
                         dbear-result--columns ","))
      (insert "\n")
      ;; Rows
      (dolist (row dbear-result--rows)
        (insert (mapconcat (lambda (v)
                             (dbear-result--csv-escape (format "%s" (or v ""))))
                           row ","))
        (insert "\n")))
    (message "Exported to %s" file)))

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
  (let ((file (read-file-name "Export to JSON: " nil nil nil "results.json")))
    (with-temp-file file
      (insert "[\n")
      (let ((first t))
        (dolist (row dbear-result--rows)
          (unless first (insert ",\n"))
          (setq first nil)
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
          (insert "}")))
      (insert "\n]\n"))
    (message "Exported to %s" file)))

;;; Refresh

(defun dbear-result-refresh ()
  "Re-execute the query and refresh results."
  (interactive)
  (when (and dbear-result--connection-id dbear-result--sql)
    (require 'dbear-query)
    (dbear-query-execute-sql dbear-result--connection-id dbear-result--sql)))

(provide 'dbear-result)
;;; dbear-result.el ends here
