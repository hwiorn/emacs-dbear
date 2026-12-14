;;; dbear-analytics.el --- Inline Charts, Pivot & JSONB Viewer for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, analytics, chart, json

;; This file is part of DBear.

;;; Commentary:
;;
;; In-memory analytics and visualization tools for DBear result grids:
;; 1. Inline Unicode sparklines and horizontal bar charts (`dbear-analytics--sparkline',
;;    `dbear-analytics--bar-chart', `dbear-result-chart')
;; 2. In-memory group-by pivot aggregation (`dbear-analytics--pivot', `dbear-result-pivot')
;; 3. JSON / JSONB pretty-printer and optional `jq' filter (`dbear-analytics--pretty-json',
;;    `dbear-result-view-json')

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'subr-x)

(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))

;;; 1. Inline Sparkline & Bar Chart

(defconst dbear-analytics--spark-blocks "▁▂▃▄▅▆▇█"
  "Eight Unicode vertical bar blocks for inline sparklines.")

(defun dbear-analytics--to-number (val)
  "Convert VAL to an exact integer or float if numeric (including scientific notation), otherwise nil."
  (cond
   ((integerp val) val)
   ((numberp val) (float val))
   ((and (stringp val)
         (string-match-p "\\`[ \t]*[+-]?[0-9]+[ \t]*\\'" val))
    (string-to-number (string-trim val)))
   ((and (stringp val)
         (string-match-p
          "\\`[ \t]*[+-]?\\(?:[0-9]+\\(?:\\.[0-9]*\\)?\\|\\.[0-9]+\\)\\(?:[eE][+-]?[0-9]+\\)?[ \t]*\\'"
          val))
    (float (string-to-number (string-trim val))))
   (t nil)))

(defun dbear-analytics--sparkline (values)
  "Render numeric VALUES list as a Unicode sparkline string."
  (let ((nums (delq nil (mapcar #'dbear-analytics--to-number values))))
    (if (null nums)
        ""
      (let* ((lo (apply #'min nums))
             (hi (apply #'max nums))
             (span (- hi lo))
             (max-idx (1- (length dbear-analytics--spark-blocks))))
        (apply #'string
               (mapcar (lambda (n)
                         (let ((idx (if (<= span 0.0)
                                        (/ max-idx 2)
                                      (round (* max-idx (/ (float (- n lo)) (float span)))))))
                           (aref dbear-analytics--spark-blocks
                                 (max 0 (min max-idx idx)))))
                       nums))))))

(defun dbear-analytics--bar-chart (pairs &optional max-width)
  "Render `(LABEL . NUMBER)' PAIRS as an aligned horizontal Unicode bar chart."
  (let* ((width (or max-width 32))
         (valid (cl-loop for (lbl . v) in pairs
                         for num = (dbear-analytics--to-number v)
                         when num collect (cons (format "%s" (or lbl "NULL")) num))))
    (if (null valid)
        "(No numeric data to chart)"
      (let* ((max-v (max 1e-9 (apply #'max (mapcar (lambda (p) (abs (cdr p))) valid))))
             (lbl-w (min 24 (apply #'max 1 (mapcar (lambda (p) (string-width (car p))) valid)))))
        (mapconcat
         (lambda (pair)
           (let* ((lbl (truncate-string-to-width (car pair) lbl-w nil ?\s))
                  (num (cdr pair))
                  (bar-len (max 1 (round (* width (/ (float (abs num)) (float max-v)))))))
             (format "%s | %s  %g" lbl (make-string bar-len ?█) num)))
         valid "\n")))))

;;; 2. In-Memory Group-By Pivot Aggregation

(defun dbear-analytics--pivot (rows group-col value-col)
  "Group ROWS by GROUP-COL and aggregate numeric VALUE-COL.
Returns list of plists `(:key K :count N :sum S :avg A :min LO :max HI)'."
  (let ((groups (make-hash-table :test 'equal))
        (order nil))
    (dolist (row rows)
      (let* ((vals (if (vectorp row) (append row nil) row))
             (raw-k (nth group-col vals))
             (k (if (or (null raw-k) (eq raw-k :null))
                    :dbear-null
                  raw-k))
             (v (and value-col (dbear-analytics--to-number (nth value-col vals)))))
        (unless (gethash k groups)
          (push k order)
          (puthash k (list 0 nil) groups))
        (let ((entry (gethash k groups)))
          (setcar entry (1+ (car entry)))
          (when v
            (setcar (cdr entry) (cons v (cadr entry)))))))
    (mapcar (lambda (k)
              (let* ((entry (gethash k groups))
                     (cnt (car entry))
                     (nums (cadr entry))
                     (display-key (if (eq k :dbear-null) "<NULL>" k)))
                (if nums
                    (let ((s (apply #'+ nums)))
                      (list :key display-key :count cnt
                            :sum s
                            :avg (/ s (float (length nums)))
                            :min (apply #'min nums)
                            :max (apply #'max nums)))
                  (list :key display-key :count cnt))))
            (nreverse order))))

;;; 3. JSON / JSONB Pretty Viewer

(defun dbear-analytics--pretty-json (raw)
  "Pretty-print JSON/JSONB string RAW with 2-space indentation."
  (let ((text (string-trim (format "%s" (or raw "")))))
    (with-temp-buffer
      (insert text)
      (json-pretty-print-buffer)
      (buffer-string))))

;;; Interactive Entrypoints (called from `dbear-result-mode')

(defun dbear-analytics-show-chart (title label-col value-col rows)
  "Display sparkline and bar chart buffer for ROWS using LABEL-COL and VALUE-COL."
  (let* ((pairs (mapcar (lambda (r)
                          (let ((v (if (vectorp r) (append r nil) r)))
                            (cons (nth label-col v) (nth value-col v))))
                        rows))
         (spark (dbear-analytics--sparkline (mapcar #'cdr pairs)))
         (bars (dbear-analytics--bar-chart pairs))
         (buf (get-buffer-create "*DBear Chart*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "DBear Chart: %s\n\nSparkline: %s\n\n%s\n" title spark bars)))
      (special-mode)
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(defun dbear-analytics-show-pivot (group-name value-name groups)
  "Display formatted pivot aggregation summary buffer."
  (let ((buf (get-buffer-create "*DBear Pivot*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "DBear Pivot: GROUP BY %s (agg: %s)\n\n"
                        group-name (or value-name "COUNT")))
        (insert (format "%-24s | %8s | %12s | %12s | %10s | %10s\n"
                        group-name "COUNT" "SUM" "AVG" "MIN" "MAX"))
        (insert (make-string 88 ?-) "\n")
        (dolist (g groups)
          (insert (format "%-24s | %8d | %12s | %12s | %10s | %10s\n"
                          (truncate-string-to-width (format "%s" (plist-get g :key)) 24)
                          (plist-get g :count)
                          (if (plist-get g :sum) (format "%.2f" (plist-get g :sum)) "-")
                          (if (plist-get g :avg) (format "%.2f" (plist-get g :avg)) "-")
                          (if (plist-get g :min) (format "%g" (plist-get g :min)) "-")
                          (if (plist-get g :max) (format "%g" (plist-get g :max)) "-")))))
      (special-mode)
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(defun dbear-analytics-show-json (raw &optional title)
  "Open a formatted JSON/JSONB viewer buffer for RAW."
  (let ((pretty (condition-case nil
                    (dbear-analytics--pretty-json raw)
                  (error (format "%s" raw))))
        (buf (get-buffer-create (format "*DBear JSON: %s*" (or title "cell")))))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert pretty "\n"))
      (if (fboundp 'js-json-mode) (js-json-mode) (special-mode))
      (setq buffer-read-only t)
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(provide 'dbear-analytics)
;;; dbear-analytics.el ends here
