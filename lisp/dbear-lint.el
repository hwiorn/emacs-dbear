;;; dbear-lint.el --- SQL Anti-Pattern Static Linter for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, sql, lint

;; This file is part of DBear.

;;; Commentary:
;;
;; Static SQL anti-pattern diagnostics (DataGrip-style inspections):
;; - `select-star': SELECT * hurts index-only scans & schema stability
;; - `unbounded-dml': UPDATE/DELETE without WHERE clause
;; - `leading-wildcard': LIKE '%...' prevents B-tree index usage
;; - `not-in-subquery': NOT IN (SELECT ...) fails silently when NULLs exist
;; - `limit-without-order': LIMIT without ORDER BY yields non-deterministic rows
;; - `implicit-cross-join': comma-separated FROM tables without JOIN

;;; Code:

(require 'cl-lib)
(require 'subr-x)

(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))

(defun dbear-lint-sql (sql)
  "Analyze SQL string and return a list of warning plists.
Each warning has `:rule', `:severity', and `:message'."
  (let* ((clean (replace-regexp-in-string "--[^\n]*" " " (or sql "")))
         (clean (replace-regexp-in-string "/\\*\\(.\\|\n\\)*?\\*/" " " clean))
         (upper (upcase clean))
         (case-fold-search nil)
         (findings nil))
    (when (string-match-p "\\bSELECT[ \t\n]+\\*" upper)
      (push (list :rule 'select-star
                  :severity 'info
                  :message "Avoid SELECT *; specify explicit columns for stability and index-only scans.")
            findings))
    (when (and (string-match-p "\\b\\(UPDATE\\|DELETE\\)\\b" upper)
               (not (string-match-p "\\bWHERE\\b" upper)))
      (push (list :rule 'unbounded-dml
                  :severity 'error
                  :message "UPDATE or DELETE without a WHERE clause will modify every row in the table.")
            findings))
    (when (string-match-p "\\bI?LIKE[ \t\n]+'%[^']*'" upper)
      (push (list :rule 'leading-wildcard
                  :severity 'warning
                  :message "Leading wildcard LIKE '%...' prevents B-tree index usage; consider trigram/full-text index.")
            findings))
    (when (string-match-p "\\bNOT[ \t\n]+IN[ \t\n]*([ \t\n]*SELECT\\b" upper)
      (push (list :rule 'not-in-subquery
                  :severity 'warning
                  :message "NOT IN (SELECT ...) returns empty if subquery yields NULL; prefer NOT EXISTS.")
            findings))
    (when (and (string-match-p "\\bLIMIT[ \t\n]+[0-9]+" upper)
               (not (string-match-p "\\bORDER[ \t\n]+BY\\b" upper)))
      (push (list :rule 'limit-without-order
                  :severity 'info
                  :message "LIMIT without ORDER BY produces non-deterministic row ordering.")
            findings))
    (when (string-match-p "\\bFROM[ \t\n]+[A-Z0-9_.\" ]+,[ \t\n]*[A-Z0-9_.\"]+" upper)
      (push (list :rule 'implicit-cross-join
                  :severity 'warning
                  :message "Implicit comma join in FROM clause; use explicit JOIN ... ON syntax.")
            findings))
    (nreverse findings)))

;;;###autoload
(defun dbear-lint-buffer ()
  "Run SQL anti-pattern lint checks on the current buffer and display findings."
  (interactive)
  (let ((findings (dbear-lint-sql (buffer-substring-no-properties (point-min) (point-max)))))
    (if (null findings)
        (message "DBear Lint: 0 issues found")
      (let ((buf (get-buffer-create "*DBear SQL Lint*")))
        (with-current-buffer buf
          (let ((inhibit-read-only t))
            (erase-buffer)
            (insert (format "DBear SQL Lint (%d findings)\n\n" (length findings)))
            (dolist (f findings)
              (insert (format "[%-7s] %-20s  %s\n"
                              (upcase (symbol-name (plist-get f :severity)))
                              (plist-get f :rule)
                              (plist-get f :message)))))
          (special-mode)
          (goto-char (point-min)))
        (require 'dbear-layout)
        (dbear-layout-pop-to-buffer buf 'bottom)))
    findings))

(provide 'dbear-lint)
;;; dbear-lint.el ends here
