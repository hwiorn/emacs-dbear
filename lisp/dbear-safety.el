;;; dbear-safety.el --- Connection Environment Profiles & SQL Safety Guards -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, safety

;; This file is part of DBear.

;;; Commentary:
;;
;; Protects production and read-only database connections from accidental
;; destructive SQL execution (DBeaver-style connection types & guards):
;; - Per-connection environment (`dev', `staging', `prod') and `read-only' flag.
;; - SQL classifier distinguishing `read', `transaction', `dml-write',
;;   `dml-unbounded' (UPDATE/DELETE without WHERE), and `ddl-destructive'
;;   (DROP/TRUNCATE).
;; - Visual environment badges for header-line / mode-line display.

;;; Code:

(require 'cl-lib)

(defgroup dbear-safety nil
  "Database connection environment and destructive query safety settings."
  :group 'dbear
  :prefix "dbear-safety-")

(defcustom dbear-safety-enabled t
  "When non-nil, enforce read-only and production SQL confirmation guards."
  :type 'boolean
  :group 'dbear-safety)

(defface dbear-safety-env-dev
  '((t :foreground "#2e7d32" :weight bold))
  "Face for development environment badge."
  :group 'dbear-safety)

(defface dbear-safety-env-staging
  '((t :foreground "#ed6c02" :weight bold))
  "Face for staging environment badge."
  :group 'dbear-safety)

(defface dbear-safety-env-prod
  '((t :foreground "#ffffff" :background "#c62828" :weight bold))
  "Face for production environment badge."
  :group 'dbear-safety)

(defface dbear-safety-readonly-face
  '((t :foreground "#1565c0" :weight bold))
  "Face for read-only connection badge."
  :group 'dbear-safety)

;;; Per-Connection Safety Profiles

(defvar dbear-safety--profiles (make-hash-table :test 'equal)
  "Map from connection ID to plist `(:env SYMBOL :read-only BOOL)'.")

(defun dbear-safety-set-profile (conn-id &optional env read-only)
  "Set environment ENV (`dev', `staging', `prod') and READ-ONLY for CONN-ID."
  (puthash conn-id
           (list :env (or env 'dev)
                 :read-only (and read-only t))
           dbear-safety--profiles))

(defun dbear-safety-get-profile (conn-id)
  "Return safety profile plist for CONN-ID."
  (or (and conn-id (gethash conn-id dbear-safety--profiles))
      '(:env dev :read-only nil)))

(defun dbear-safety-badge (conn-id)
  "Return a propertized badge string for CONN-ID's environment/read-only state."
  (let* ((prof (dbear-safety-get-profile conn-id))
         (env (plist-get prof :env))
         (ro (plist-get prof :read-only))
         (env-str (pcase env
                    ('prod (propertize " PROD " 'face 'dbear-safety-env-prod))
                    ('staging (propertize "[STAGING]" 'face 'dbear-safety-env-staging))
                    (_ "")))
         (ro-str (if ro (propertize "[RO]" 'face 'dbear-safety-readonly-face) "")))
    (string-trim (concat env-str (when (and (not (string-empty-p env-str))
                                            (not (string-empty-p ro-str)))
                                   " ")
                         ro-str))))

;;; SQL Classification

(defun dbear-safety--strip-comments-and-strings (sql)
  "Remove SQL comments and single-quoted string contents for safe classification."
  (let ((s (replace-regexp-in-string "--[^\n]*" " " (or sql ""))))
    (setq s (replace-regexp-in-string "/\\*\\(.\\|\n\\)*?\\*/" " " s))
    (setq s (replace-regexp-in-string "'\\(?:''\\|[^']\\)*'" "''" s))
    (string-trim s)))

(defun dbear-safety--after-with-cte (clean)
  "Return the top-level SQL statement following a leading WITH CTE clause in CLEAN.
Skips balanced parenthesized CTE column lists and bodies so WHERE clauses inside
CTEs are not mistaken for top-level WHERE clauses."
  (let ((len (length clean))
        (i 0)
        (depth 0)
        (seen-body nil)
        (result nil)
        (case-fold-search nil))
    (while (and (< i len) (not result))
      (let ((ch (aref clean i)))
        (cond
         ((= ch ?\()
          (setq depth (1+ depth)
                seen-body t
                i (1+ i)))
         ((= ch ?\))
          (setq depth (max 0 (1- depth))
                i (1+ i))
          (when (and (= depth 0) seen-body)
            (let ((k i))
              (while (and (< k len) (memq (aref clean k) '(?\s ?\t ?\n ?\r)))
                (setq k (1+ k)))
              (when (< k len)
                (let ((rest (substring clean k)))
                  (unless (or (= (aref clean k) ?,)
                              (string-match-p "\\`AS\\b" rest))
                    (setq result rest)))))))
         (t
          (setq i (1+ i))))))
    result))

(defun dbear-safety-classify-sql (sql)
  "Classify SQL into a risk category symbol.
Returns one of:
- `read'            (SELECT, SHOW, EXPLAIN, DESCRIBE, PRAGMA, WITH ... SELECT)
- `transaction'     (BEGIN, COMMIT, ROLLBACK, SAVEPOINT)
- `ddl-destructive' (DROP, TRUNCATE)
- `dml-unbounded'   (UPDATE or DELETE lacking a WHERE clause)
- `dml-write'       (INSERT, UPDATE/DELETE with WHERE, MERGE, UPSERT)
- `ddl-other'       (CREATE, ALTER, GRANT, REVOKE, etc.)"
  (let* ((clean (upcase (dbear-safety--strip-comments-and-strings sql)))
         (case-fold-search nil))
    (cond
     ((string-empty-p clean) 'read)
     ((string-match-p "\\`\\(BEGIN\\|START[ \t\n]+TRANSACTION\\|COMMIT\\|ROLLBACK\\|SAVEPOINT\\)\\b" clean)
      'transaction)
     ((string-match-p "\\`EXPLAIN\\b" clean)
      (cond
       ((string-match-p "\\b\\(DROP\\|TRUNCATE\\)\\b" clean) 'ddl-destructive)
       ((string-match-p "\\b\\(INSERT\\|UPDATE\\|DELETE\\|MERGE\\|REPLACE\\)\\b" clean) 'dml-write)
       ((string-match-p "\\b\\(CREATE\\|ALTER\\|GRANT\\|REVOKE\\)\\b" clean) 'ddl-other)
       (t 'read)))
     ((string-match-p "\\`\\(SELECT\\|SHOW\\|DESCRIBE\\|DESC\\|PRAGMA\\|VALUES\\)\\b" clean)
      'read)
     ((string-match-p "\\`WITH\\b" clean)
      (let ((main-stmt (dbear-safety--after-with-cte clean)))
        (cond
         ((string-match-p "\\b\\(DROP\\|TRUNCATE\\)\\b" clean) 'ddl-destructive)
         ((and main-stmt
               (string-match-p "\\`\\(UPDATE\\|DELETE\\)\\b" main-stmt)
               (not (string-match-p "\\bWHERE\\b" main-stmt)))
          'dml-unbounded)
         ((string-match-p "\\b\\(INSERT\\|UPDATE\\|DELETE\\|MERGE\\|REPLACE\\)\\b" clean)
          'dml-write)
         ((string-match-p "\\b\\(CREATE\\|ALTER\\|GRANT\\|REVOKE\\|CALL\\|EXEC\\|EXECUTE\\|COPY\\)\\b" clean)
          'ddl-other)
         ((and main-stmt (string-match-p "\\`\\(SELECT\\|VALUES\\|TABLE\\)\\b" main-stmt))
          'read)
         (t 'ddl-other))))
     ((string-match-p "\\b\\(DROP\\|TRUNCATE\\)\\b" clean)
      'ddl-destructive)
     ((and (string-match-p "\\`\\(UPDATE\\|DELETE\\)\\b" clean)
           (not (string-match-p "\\bWHERE\\b" clean)))
      'dml-unbounded)
     ((string-match-p "\\`\\(INSERT\\|UPDATE\\|DELETE\\|MERGE\\|REPLACE\\)\\b" clean)
      'dml-write)
     (t 'ddl-other))))

;;; Guard Enforcement

(defun dbear-safety-check-execution (conn-id sql)
  "Validate whether SQL is allowed to execute on CONN-ID.
Signals `user-error' if blocked by read-only mode or cancelled by user.
Returns non-nil when execution may proceed."
  (if (not dbear-safety-enabled)
      t
    (let* ((prof (dbear-safety-get-profile conn-id))
           (env (plist-get prof :env))
           (ro (plist-get prof :read-only))
           (kind (dbear-safety-classify-sql sql)))
      (cond
       ((memq kind '(read transaction)) t)
       (ro
        (user-error "Connection %s is READ-ONLY: blocked %s query" conn-id kind))
       ((and (eq env 'prod) (memq kind '(ddl-destructive dml-unbounded)))
        (let ((answer (read-string
                       (format "DANGER [%s PROD] %s detected! Type YES to execute: "
                               conn-id kind))))
          (unless (equal answer "YES")
            (user-error "Aborted destructive query on production connection %s" conn-id))
          t))
       ((eq env 'prod)
        (unless (yes-or-no-p (format "[%s PROD] Execute %s query? " conn-id kind))
          (user-error "Aborted write query on production connection %s" conn-id))
        t)
       ((eq kind 'dml-unbounded)
        (unless (yes-or-no-p (format "[%s] UPDATE/DELETE without WHERE clause. Proceed? " conn-id))
          (user-error "Aborted unbounded DML query"))
        t)
       (t t)))))

;;; Interactive Commands

;;;###autoload
(defun dbear-safety-configure-connection (conn-id env read-only)
  "Interactively configure environment ENV and READ-ONLY mode for CONN-ID."
  (interactive
   (let* ((cid (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
                   (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
                   (read-string "Connection ID: ")))
          (env (intern (completing-read (format "Environment for %s: " cid)
                                        '("dev" "staging" "prod") nil t nil nil "dev")))
          (ro (y-or-n-p (format "Enable Read-Only protection for %s? " cid))))
     (list cid env ro)))
  (dbear-safety-set-profile conn-id env read-only)
  (message "DBear safety profile for %s: env=%s read-only=%s"
           conn-id env (if read-only "ON" "OFF")))

;;;###autoload
(defun dbear-safety-toggle-read-only (&optional conn-id)
  "Toggle read-only protection for CONN-ID (or current buffer's connection)."
  (interactive)
  (let* ((cid (or conn-id
                  (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
                  (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
                  (user-error "No active DBear connection in this buffer")))
         (prof (dbear-safety-get-profile cid))
         (new-ro (not (plist-get prof :read-only))))
    (dbear-safety-set-profile cid (plist-get prof :env) new-ro)
    (message "DBear %s read-only mode: %s" cid (if new-ro "ON" "OFF"))))

(provide 'dbear-safety)
;;; dbear-safety.el ends here
