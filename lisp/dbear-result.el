;;; dbear-result.el --- DBear Query Result Viewer -*- lexical-binding: t; -*-

;; Copyright (C) 2026  Tim Lee

;; Author: Tim Lee <tim.lee@example.com>
;; Keywords: db, tools, ui, table

;; This file is not part of GNU Emacs.

;;; Commentary:
;;
;; This file implements the display of query results using vtable.el.
;;

;;; Code:

(require 'vtable)

;; ---------------------------------------------------------------------
;; 1. Helper function to format values (example)
;; ---------------------------------------------------------------------

(defun dbear-format-value (value column-index vtable)
  "Example formatter for vtable.
Formats numbers as strings, otherwise returns value as is."
  (cond
   ((numberp value) (format "%d" value))
   ((stringp value) value)
   (t (format "%S" value))))

;; ---------------------------------------------------------------------
;; 2. Main function to display query results
;; ---------------------------------------------------------------------

(defun dbear-display-query-results (column-names rows &optional buffer-name)
  "Display query results in a new buffer using `vtable.el'.
COLUMN-NAMES is a list of strings for column headers.
ROWS is a list of lists, where each inner list represents a row of data.
BUFFER-NAME is an optional name for the result buffer."
  (interactive)
  (let* ((buf (get-buffer-create (or buffer-name "*DBear Query Results*")))
         (vtable-columns (mapcar (lambda (name) `(:name ,name)) column-names)))
    (with-current-buffer buf
      (erase-buffer)
      (insert "DBear Query Results\n\n")
      (make-vtable
       :columns vtable-columns
       :objects rows
       :formatter 'dbear-format-value ; Apply a custom formatter
       :row-colors '("gray10" "gray15") ; Alternating row colors
       :actions '(("RET" . dbear-view-row-details)) ; Example action
       :keymap (define-keymap
                 "q" #'kill-buffer))
      (goto-char (point-min))
      (set-buffer-modified-p nil)
      (display-buffer buf))))

;; ---------------------------------------------------------------------
;; 3. Example action for vtable
;; ---------------------------------------------------------------------

(defun dbear-view-row-details (row)
  "Display details of the selected ROW."
  (interactive "r") ; This interactive spec is for direct call, not vtable action
  (message "Selected row: %S" row))

;; ---------------------------------------------------------------------
;; 4. Example Usage (for testing)
;; ---------------------------------------------------------------------

(defun dbear-show-example-results ()
  "Generate and display example query results."
  (interactive)
  (let ((columns '("ID" "Name" "Age" "City" "Salary"))
        (data '(
                (1 "Alice" 30 "New York" 75000)
                (2 "Bob" 24 "London" 50000)
                (3 "Charlie" 35 "Paris" 90000)
                (4 "David" 29 "Berlin" 60000)
                (5 "Eve" 42 "Tokyo" 120000)
                (6 "Frank" 22 "Sydney" 45000)
                (7 "Grace" 31 "Toronto" 80000)
                (8 "Heidi" 27 "Zurich" 95000)
                (9 "Ivan" 38 "Moscow" 70000)
                (10 "Judy" 25 "Beijing" 55000)
                )))
    (dbear-display-query-results columns data)))

(provide 'dbear-result)
;;; dbear-result.el ends here
