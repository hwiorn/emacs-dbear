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
         ;; Single-quoted string literal '...' (only treat backslash as escape
         ;; inside PostgreSQL E'...' / e'...' escape strings; standard SQL uses '')
         ((= ch ?')
          (let* ((is-escape-str
                  (and out
                       (memq (car out) '(?E ?e))
                       (or (null (cdr out))
                           (not (let ((prev (cadr out)))
                                  (or (and (>= prev ?a) (<= prev ?z))
                                      (and (>= prev ?A) (<= prev ?Z))
                                      (and (>= prev ?0) (<= prev ?9))
                                      (= prev ?_)))))))
                 (done nil))
            (setq i (1+ i))
            (while (and (< i len) (not done))
              (cond
               ((and is-escape-str (= (aref s i) ?\\))
                (setq i (min len (+ i 2))))
               ((= (aref s i) ?')
                (if (and (< (1+ i) len) (= (aref s (1+ i)) ?'))
                    (setq i (+ i 2))
                  (setq i (1+ i) done t)))
               (t (setq i (1+ i))))))
          (dolist (c (string-to-list " '' ")) (push c out)))
         ;; Quoted identifiers: "...", `...`
         ;; Preserve identifier text when immediately followed by `(' so quoted
         ;; function calls like pg_catalog."nextval"('seq') remain visible to
         ;; state-mutating function checks.
         ((memq ch '(?\" ?`))
          (let ((end-ch ch)
                (ident-chars nil)
                (done nil))
            (setq i (1+ i))
            (while (and (< i len) (not done))
              (if (= (aref s i) end-ch)
                  (if (and (< (1+ i) len) (= (aref s (1+ i)) end-ch))
                      (progn (push end-ch ident-chars)
                             (setq i (+ i 2)))
                    (setq i (1+ i) done t))
                (push (aref s i) ident-chars)
                (setq i (1+ i))))
            (let ((k i))
              (while (and (< k len) (memq (aref s k) '(?\s ?\t ?\n ?\r)))
                (setq k (1+ k)))
              (let ((replacement
                     (if (and (< k len) (= (aref s k) ?\())
                         (concat " " (apply #'string (nreverse ident-chars)) " ")
                       " _IDENT_ ")))
                (dolist (c (string-to-list replacement)) (push c out))))))
         ;; Bracketed tokens: [...] can be either SQL Server quoted identifiers
         ;; (e.g. [DROP], [order id]) or PostgreSQL array constructors/subscripts
         ;; (e.g. ARRAY[nextval('s')], arr[nextval('s')]). Only collapse to _IDENT_
         ;; when not preceded by ARRAY and when the interior has no expression tokens.
         ((= ch ?\[)
          (let* ((prefix (upcase (string-trim-right (apply #'string (nreverse (copy-sequence out))))))
                 (after-array (string-match-p "\\bARRAY\\'" prefix))
                 (j (1+ i))
                 (has-expr nil)
                 (closed nil))
            (while (and (< j len) (not closed))
              (let ((c2 (aref s j)))
                (cond
                 ((= c2 ?\])
                  (if (and (< (1+ j) len) (= (aref s (1+ j)) ?\]))
                      (setq j (+ j 2))
                    (setq closed t)))
                 ((memq c2 '(?\( ?\) ?\; ?' ?\[))
                  (setq has-expr t
                        j (1+ j)))
                 (t (setq j (1+ j))))))
            (if (or after-array has-expr (not closed))
                (progn
                  (push ch out)
                  (setq i (1+ i)))
              (setq i (1+ j))
              (dolist (c (string-to-list " _IDENT_ ")) (push c out)))))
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

(defun dbear-safety--has-top-level-keyword-p (clean keyword &optional ignore-fn-call)
  "Return non-nil if CLEAN contains KEYWORD as a standalone word at parenthesis depth 0.
When IGNORE-FN-CALL is non-nil, ignore matches immediately followed by `(' so
scalar function calls like `REPLACE(...)' or `TRUNCATE(...)' are not treated
as top-level DML/DDL statements."
  (let ((len (length clean))
        (i 0)
        (depth 0)
        (chars nil)
        (case-fold-search nil))
    (while (< i len)
      (let ((ch (aref clean i)))
        (cond
         ((= ch ?\()
          (when (= depth 0) (push ch chars))
          (setq depth (1+ depth)))
         ((= ch ?\))
          (setq depth (max 0 (1- depth)))
          (when (= depth 0) (push ch chars)))
         ((= depth 0) (push ch chars))
         (t (push ?\s chars))))
      (setq i (1+ i)))
    (let ((top (apply #'string (nreverse chars)))
          (re (format "\\b%s\\b" (regexp-quote keyword)))
          (pos 0)
          (found nil))
      (while (and (not found) (string-match re top pos))
        (let ((end (match-end 0)))
          (if (and ignore-fn-call
                   (< end (length top))
                   (string-match "\\`[ \t\n\r]*(" (substring top end)))
              (setq pos end)
            (setq found t))))
      found)))

(defconst dbear-safety--state-mutating-fn-regexp
  (concat "\\b\\("
          "SETVAL\\|NEXTVAL\\|SET_CONFIG"
          "\\|PG_ADVISORY_LOCK\\|PG_ADVISORY_LOCK_SHARED"
          "\\|PG_TRY_ADVISORY_LOCK\\|PG_TRY_ADVISORY_LOCK_SHARED"
          "\\|PG_ADVISORY_XACT_LOCK\\|PG_ADVISORY_XACT_LOCK_SHARED"
          "\\|PG_TRY_ADVISORY_XACT_LOCK\\|PG_TRY_ADVISORY_XACT_LOCK_SHARED"
          "\\|PG_ADVISORY_UNLOCK\\|PG_ADVISORY_UNLOCK_SHARED\\|PG_ADVISORY_UNLOCK_ALL"
          "\\|PG_TERMINATE_BACKEND\\|PG_CANCEL_BACKEND"
          "\\|PG_RELOAD_CONF\\|PG_ROTATE_LOGFILE\\|PG_SWITCH_WAL\\|PG_SWITCH_XLOG"
          "\\|PG_CREATE_RESTORE_POINT\\|PG_START_BACKUP\\|PG_STOP_BACKUP"
          "\\|PG_BACKUP_START\\|PG_BACKUP_STOP"
          "\\|PG_CREATE_PHYSICAL_REPLICATION_SLOT\\|PG_CREATE_LOGICAL_REPLICATION_SLOT"
          "\\|PG_DROP_REPLICATION_SLOT"
          "\\|PG_REPLICATION_ORIGIN_CREATE\\|PG_REPLICATION_ORIGIN_DROP"
          "\\|PG_REPLICATION_ORIGIN_ADVANCE"
          "\\|PG_STAT_RESET\\|PG_STAT_RESET_SHARED"
          "\\|PG_STAT_RESET_SINGLE_TABLE_COUNTERS\\|PG_STAT_RESET_SINGLE_FUNCTION_COUNTERS"
          "\\|LO_CREATE\\|LO_CREAT\\|LO_UNLINK\\|LO_IMPORT\\|LO_EXPORT"
          "\\|LO_PUT\\|LO_TRUNCATE\\|LO_TRUNCATE64\\|LO_WRITE"
          "\\|PG_FILE_WRITE\\|PG_FILE_RENAME\\|PG_FILE_UNLINK"
          "\\|GET_LOCK\\|RELEASE_LOCK\\|RELEASE_ALL_LOCKS"
          "\\|GEN_ID"
          "\\)\\b[ \t\n\r]*("
          "\\|\\.[ \t\n\r]*NEXTVAL\\b"
          "\\|\\bNEXT[ \t\n\r]+VALUE[ \t\n\r]+FOR\\b"
          "\\|\\bNEXTVAL[ \t\n\r]+FOR\\b")
  "Regexp matching known state-mutating database function calls and sequence increments in uppercased SQL.")

(defun dbear-safety--explain-analyze-inner-sql (clean)
  "If uppercased stripped CLEAN is an EXPLAIN ANALYZE statement, return its inner SQL.
Returns nil for plain EXPLAIN without ANALYZE."
  (let ((case-fold-search nil))
    (when (string-match "\\`EXPLAIN\\b" clean)
      (let ((rest (string-trim-left (substring clean (match-end 0))))
            (is-analyze nil))
        ;; Parenthesized options: EXPLAIN (ANALYZE, BUFFERS) ...
        (when (and (> (length rest) 0) (= (aref rest 0) ?\())
          (let ((depth 0)
                (i 0)
                (len (length rest)))
            (while (and (< i len) (or (= i 0) (> depth 0)))
              (let ((ch (aref rest i)))
                (cond ((= ch ?\() (setq depth (1+ depth)))
                      ((= ch ?\)) (setq depth (1- depth)))))
              (setq i (1+ i)))
            (let ((opts (substring rest 0 i)))
              (when (and (string-match-p "\\bANALY[ZS]E\\b" opts)
                         (not (string-match-p "\\bANALY[ZS]E[ \t\n\r]+\\(?:FALSE\\|OFF\\|0\\)\\b" opts)))
                (setq is-analyze t)))
            (setq rest (string-trim-left (substring rest i)))))
        ;; Unparenthesized options: EXPLAIN ANALYZE / ANALYSE VERBOSE ...
        (let ((continue t))
          (while continue
            (cond
             ((string-match "\\`ANALY[ZS]E\\b" rest)
              (setq is-analyze t
                    rest (string-trim-left (substring rest (match-end 0)))))
             ((string-match "\\`\\(?:VERBOSE\\|QUERY[ \t\n\r]+PLAN\\|EXTENDED\\|PARTITIONS\\|TREE\\)\\b" rest)
              (setq rest (string-trim-left (substring rest (match-end 0)))))
             ((string-match "\\`FORMAT[ \t\n\r]*=?[ \t\n\r]*[A-Z_]+\\b" rest)
              (setq rest (string-trim-left (substring rest (match-end 0)))))
             (t (setq continue nil)))))
        (when (and is-analyze (not (string-empty-p rest)))
          rest)))))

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
      (let ((analyze-inner (dbear-safety--explain-analyze-inner-sql clean)))
        (cond
         ;; EXPLAIN ANALYZE executes the inner statement, so preserve its exact risk
         ;; classification (including dml-unbounded and ddl-destructive).
         (analyze-inner
          (dbear-safety-classify-sql analyze-inner))
         ((string-match-p "\\b\\(DROP\\|TRUNCATE\\)\\b" clean) 'ddl-destructive)
         ((string-match-p "\\b\\(INSERT\\|UPDATE\\|DELETE\\|MERGE\\|REPLACE\\)\\b" clean) 'dml-write)
         ((string-match-p "\\b\\(CREATE\\|ALTER\\|GRANT\\|REVOKE\\)\\b" clean) 'ddl-other)
         (t 'read))))
     ((string-match-p "\\`SELECT\\b" clean)
      (cond
       ((or (dbear-safety--has-top-level-keyword-p clean "DROP" t)
            (dbear-safety--has-top-level-keyword-p clean "TRUNCATE" t))
        'ddl-destructive)
       ((or (dbear-safety--has-top-level-keyword-p clean "INSERT" t)
            (dbear-safety--has-top-level-keyword-p clean "UPDATE" t)
            (dbear-safety--has-top-level-keyword-p clean "DELETE" t)
            (dbear-safety--has-top-level-keyword-p clean "MERGE" t)
            (dbear-safety--has-top-level-keyword-p clean "REPLACE" t)
            (string-match-p dbear-safety--state-mutating-fn-regexp clean))
        'dml-write)
       ((or (dbear-safety--has-top-level-keyword-p clean "INTO" t)
            (dbear-safety--has-top-level-keyword-p clean "CREATE" t)
            (dbear-safety--has-top-level-keyword-p clean "ALTER" t)
            (dbear-safety--has-top-level-keyword-p clean "GRANT" t)
            (dbear-safety--has-top-level-keyword-p clean "REVOKE" t)
            (dbear-safety--has-top-level-keyword-p clean "EXEC" t)
            (dbear-safety--has-top-level-keyword-p clean "EXECUTE" t)
            (dbear-safety--has-top-level-keyword-p clean "CALL" t)
            (dbear-safety--has-top-level-keyword-p clean "COPY" t))
        'ddl-other)
       (t 'read)))
     ((string-match-p "\\`VALUES\\b" clean)
      (cond
       ((or (dbear-safety--has-top-level-keyword-p clean "DROP" t)
            (dbear-safety--has-top-level-keyword-p clean "TRUNCATE" t))
        'ddl-destructive)
       ((or (dbear-safety--has-top-level-keyword-p clean "INSERT" t)
            (dbear-safety--has-top-level-keyword-p clean "UPDATE" t)
            (dbear-safety--has-top-level-keyword-p clean "DELETE" t)
            (dbear-safety--has-top-level-keyword-p clean "MERGE" t)
            (dbear-safety--has-top-level-keyword-p clean "REPLACE" t)
            (string-match-p dbear-safety--state-mutating-fn-regexp clean))
        'dml-write)
       ((or (dbear-safety--has-top-level-keyword-p clean "CREATE" t)
            (dbear-safety--has-top-level-keyword-p clean "ALTER" t)
            (dbear-safety--has-top-level-keyword-p clean "GRANT" t)
            (dbear-safety--has-top-level-keyword-p clean "REVOKE" t)
            (dbear-safety--has-top-level-keyword-p clean "EXEC" t)
            (dbear-safety--has-top-level-keyword-p clean "EXECUTE" t)
            (dbear-safety--has-top-level-keyword-p clean "CALL" t)
            (dbear-safety--has-top-level-keyword-p clean "COPY" t))
        'ddl-other)
       (t 'read)))
     ((string-match-p "\\`\\(SHOW\\|DESCRIBE\\|DESC\\)\\b" clean)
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
