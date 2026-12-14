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
  "Remove SQL comments, string literals, and quoted identifiers for safe classification.
Replaces quoted identifiers (\"...\", `...`, [...]) with `_IDENT_' so column
names like \"where\" or \"drop\" are never mistaken for SQL keywords."
  (let* ((s (or sql ""))
         (len (length s))
         (i 0)
         (out nil))
    (while (< i len)
      (let ((ch (aref s i)))
        (cond
         ;; Line comment -- ...
         ((and (= ch ?-) (< (1+ i) len) (= (aref s (1+ i)) ?-))
          (setq i (+ i 2))
          (while (and (< i len) (/= (aref s i) ?\n))
            (setq i (1+ i)))
          (push ?\s out))
         ;; Block comment /* ... */
         ((and (= ch ?/) (< (1+ i) len) (= (aref s (1+ i)) ?*))
          (setq i (+ i 2))
          (let ((closed nil))
            (while (and (< (1+ i) len) (not closed))
              (if (and (= (aref s i) ?*) (= (aref s (1+ i)) ?/))
                  (setq i (+ i 2) closed t)
                (setq i (1+ i))))
            (unless closed (setq i len)))
          (push ?\s out))
         ;; Single-quoted string literal '...' (also handles E'...')
         ((= ch ?')
          (let ((done nil))
            (setq i (1+ i))
            (while (and (< i len) (not done))
              (cond
               ((= (aref s i) ?\\)
                (setq i (min len (+ i 2))))
               ((= (aref s i) ?')
                (if (and (< (1+ i) len) (= (aref s (1+ i)) ?'))
                    (setq i (+ i 2))
                  (setq i (1+ i) done t)))
               (t (setq i (1+ i))))))
          (dolist (c (string-to-list " '' ")) (push c out)))
         ;; Quoted identifiers: "...", `...`, [...]
         ((memq ch '(?\" ?` ?\[))
          (let ((end-ch (if (= ch ?\[) ?\] ch))
                (done nil))
            (setq i (1+ i))
            (while (and (< i len) (not done))
              (if (= (aref s i) end-ch)
                  (if (and (< (1+ i) len) (= (aref s (1+ i)) end-ch))
                      (setq i (+ i 2))
                    (setq i (1+ i) done t))
                (setq i (1+ i)))))
          (dolist (c (string-to-list " _IDENT_ ")) (push c out)))
         (t
          (push ch out)
          (setq i (1+ i))))))
    (string-trim (apply #'string (nreverse out)))))

(defconst dbear-safety--readonly-pragmas
  '("TABLE_INFO" "TABLE_XINFO" "TABLE_LIST" "INDEX_LIST" "INDEX_INFO" "INDEX_XINFO"
    "FOREIGN_KEY_LIST" "DATABASE_LIST" "COLLATION_LIST" "MODULE_LIST" "FUNCTION_LIST"
    "PRAGMA_LIST" "COMPILE_OPTIONS" "INTEGRITY_CHECK" "QUICK_CHECK" "FOREIGN_KEY_CHECK"
    "USER_VERSION" "APPLICATION_ID" "SCHEMA_VERSION" "DATA_VERSION" "ENCODING"
    "PAGE_SIZE" "PAGE_COUNT" "FREELIST_COUNT" "JOURNAL_MODE" "SYNCHRONOUS"
    "FOREIGN_KEYS" "AUTO_VACUUM" "CACHE_SIZE" "TEMP_STORE" "LOCKING_MODE"
    "BUSY_TIMEOUT" "MAX_PAGE_COUNT" "MMAP_SIZE" "SECURE_DELETE" "RECURSIVE_TRIGGERS")
  "Allowlist of SQLite PRAGMAs that are read-only when called without assignment.")

(defun dbear-safety--readonly-pragma-p (clean)
  "Return non-nil if CLEAN is a strictly read-only PRAGMA query (no assignment or mutation)."
  (let ((case-fold-search nil))
    (and (string-match-p "\\`PRAGMA\\b" clean)
         (not (string-match-p "=" clean))
         (cond
          ;; PRAGMA [schema.]name (no parentheses, no assignment) -> read-only if allowlisted
          ((string-match "\\`PRAGMA[ \t\n]+\\(?:[A-Z0-9_]+\\.\\)?\\([A-Z0-9_]+\\)[ \t\n;]*\\'" clean)
           (member (match-string 1 clean) dbear-safety--readonly-pragmas))
          ;; PRAGMA [schema.]name(arg) -> read-only ONLY for introspection table/index/check pragmas
          ((string-match "\\`PRAGMA[ \t\n]+\\(?:[A-Z0-9_]+\\.\\)?\\([A-Z0-9_]+\\)[ \t\n]*(" clean)
           (member (match-string 1 clean)
                   '("TABLE_INFO" "TABLE_XINFO" "INDEX_LIST" "INDEX_INFO" "INDEX_XINFO"
                     "FOREIGN_KEY_LIST" "INTEGRITY_CHECK" "QUICK_CHECK" "FOREIGN_KEY_CHECK")))
          (t nil)))))

(defun dbear-safety--severity (kind)
  "Return numeric severity rank for SQL risk category KIND."
  (pcase kind
    ('read 0)
    ('transaction 1)
    ('ddl-other 2)
    ('dml-write 3)
    ('dml-unbounded 4)
    ('ddl-destructive 5)
    (_ 2)))

(defun dbear-safety--has-top-level-keyword-p (clean keyword)
  "Return non-nil if CLEAN contains KEYWORD as a standalone word at parenthesis depth 0."
  (let ((len (length clean))
        (i 0)
        (depth 0)
        (chars nil)
        (case-fold-search nil))
    (while (< i len)
      (let ((ch (aref clean i)))
        (cond
         ((= ch ?\() (setq depth (1+ depth)) (push ?\s chars))
         ((= ch ?\)) (setq depth (max 0 (1- depth))) (push ?\s chars))
         ((= depth 0) (push ch chars))
         (t (push ?\s chars))))
      (setq i (1+ i)))
    (string-match-p (format "\\b%s\\b" (regexp-quote keyword))
                    (apply #'string (nreverse chars)))))

(defun dbear-safety--has-top-level-where-p (clean)
  "Return non-nil if CLEAN contains a WHERE keyword at parenthesis depth 0."
  (dbear-safety--has-top-level-keyword-p clean "WHERE"))

(defun dbear-safety--split-with-parts (clean)
  "Split leading WITH CTE query CLEAN into (CTE-BODIES . MAIN-STMT).
CTE-BODIES is a list of inner SQL strings for each CTE body (excluding column
lists). MAIN-STMT is the top-level SQL statement following the CTEs."
  (let ((len (length clean))
        (i 0)
        (depth 0)
        (body-start nil)
        (bodies nil)
        (main-stmt nil)
        (case-fold-search nil))
    (while (and (< i len) (not main-stmt))
      (let ((ch (aref clean i)))
        (cond
         ((= ch ?\()
          (when (= depth 0)
            (setq body-start (1+ i)))
          (setq depth (1+ depth)
                i (1+ i)))
         ((= ch ?\))
          (setq depth (max 0 (1- depth)))
          (when (= depth 0)
            (let ((inner (when body-start (string-trim (substring clean body-start i))))
                  (k (1+ i)))
              (while (and (< k len) (memq (aref clean k) '(?\s ?\t ?\n ?\r)))
                (setq k (1+ k)))
              (let ((rest (if (< k len) (substring clean k) "")))
                (cond
                 ;; Column list `(col1, col2) AS (...)` -> not a CTE body
                 ((string-match-p "\\`AS\\b" rest)
                  nil)
                 ;; Another CTE follows -> record this CTE body and continue
                 ((and (< k len) (= (aref clean k) ?,))
                  (when (and inner (not (string-empty-p inner)))
                    (push inner bodies)))
                 ;; Top-level main statement starts at k -> record last CTE body & finish
                 (t
                  (when (and inner (not (string-empty-p inner)))
                    (push inner bodies))
                  (when (< k len)
                    (setq main-stmt rest)))))))
          (setq i (1+ i)))
         (t
          (setq i (1+ i))))))
    (cons (nreverse bodies) main-stmt)))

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
     ((string-match-p "\\`SELECT\\b" clean)
      (cond
       ((or (dbear-safety--has-top-level-keyword-p clean "DROP")
            (dbear-safety--has-top-level-keyword-p clean "TRUNCATE"))
        'ddl-destructive)
       ((or (dbear-safety--has-top-level-keyword-p clean "INSERT")
            (dbear-safety--has-top-level-keyword-p clean "UPDATE")
            (dbear-safety--has-top-level-keyword-p clean "DELETE")
            (dbear-safety--has-top-level-keyword-p clean "MERGE")
            (dbear-safety--has-top-level-keyword-p clean "REPLACE"))
        'dml-write)
       ((or (dbear-safety--has-top-level-keyword-p clean "INTO")
            (dbear-safety--has-top-level-keyword-p clean "CREATE")
            (dbear-safety--has-top-level-keyword-p clean "ALTER")
            (dbear-safety--has-top-level-keyword-p clean "GRANT")
            (dbear-safety--has-top-level-keyword-p clean "REVOKE")
            (dbear-safety--has-top-level-keyword-p clean "EXEC")
            (dbear-safety--has-top-level-keyword-p clean "EXECUTE")
            (dbear-safety--has-top-level-keyword-p clean "CALL")
            (dbear-safety--has-top-level-keyword-p clean "COPY"))
        'ddl-other)
       (t 'read)))
     ((string-match-p "\\`\\(SHOW\\|DESCRIBE\\|DESC\\|VALUES\\)\\b" clean)
      'read)
     ((string-match-p "\\`PRAGMA\\b" clean)
      (if (dbear-safety--readonly-pragma-p clean) 'read 'ddl-other))
     ((string-match-p "\\`WITH\\b" clean)
      (let* ((parts (dbear-safety--split-with-parts clean))
             (cte-bodies (car parts))
             (main-stmt (cdr parts))
             (worst 'read))
        (if (not main-stmt)
            'ddl-other
          (dolist (sub (append cte-bodies (list main-stmt)))
            (let ((k (dbear-safety-classify-sql sub)))
              (when (> (dbear-safety--severity k) (dbear-safety--severity worst))
                (setq worst k))))
          worst)))
     ((string-match-p "\\b\\(DROP\\|TRUNCATE\\)\\b" clean)
      'ddl-destructive)
     ((and (string-match-p "\\`\\(UPDATE\\|DELETE\\)\\b" clean)
           (not (dbear-safety--has-top-level-where-p clean)))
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
