;;; dbear-nosql-query.el --- DBear NoSQL Query Editor -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, nosql, mongodb, redis

;;; Commentary:
;;
;; This file implements the NoSQL query editor for DBear.
;; Supports different query languages:
;; - MongoDB: JSON-based queries
;; - Redis: Command-based queries
;; - Cypher: Graph queries for Neo4j

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'js)
(require 'dbear-core)
(require 'dbear-nosql)
(require 'dbear-nosql-completion)
(require 'dbear-nosql-result)

(declare-function dbear-nosql-result-show "dbear-nosql-result")
(declare-function dbear-nosql-result-show-value "dbear-nosql-result")
(declare-function dbear-nosql-result-show-keys "dbear-nosql-result")
(declare-function dbear-nosql-result-show-graph "dbear-nosql-result")

;;; Customization

(defgroup dbear-nosql-query nil
  "DBear NoSQL query editor settings."
  :group 'dbear
  :prefix "dbear-nosql-query-")

(defcustom dbear-nosql-query-history-size 100
  "Maximum number of queries to keep in history."
  :type 'integer
  :group 'dbear-nosql-query)

;;; Buffer-local Variables

(defvar-local dbear-nosql-query--connection-id nil
  "The NoSQL connection ID for this query buffer.")

(defvar-local dbear-nosql-query--category nil
  "The NoSQL category for this query buffer.")

(defvar-local dbear-nosql-query--driver nil
  "The NoSQL driver ID (e.g., \"valkey\", \"mongodb\", \"neo4j\") for this buffer.")

(defvar-local dbear-nosql-query--database nil
  "The current database for document queries.")

(defvar-local dbear-nosql-query--collection nil
  "The current collection for document queries.")

(defvar-local dbear-nosql-query--history nil
  "Query history for this buffer (per-connection/category).")

;;; Cypher Keywords

(defconst dbear-nosql-query--cypher-keywords
  '("MATCH" "OPTIONAL" "WHERE" "RETURN" "WITH" "UNWIND" "ORDER" "BY"
    "SKIP" "LIMIT" "CREATE" "MERGE" "DELETE" "DETACH" "SET" "REMOVE"
    "FOREACH" "CALL" "YIELD" "UNION" "ALL" "AS" "ON" "CASE" "WHEN"
    "THEN" "ELSE" "END" "AND" "OR" "NOT" "IN" "STARTS" "ENDS"
    "CONTAINS" "IS" "NULL" "TRUE" "FALSE" "EXISTS" "COUNT" "COLLECT"
    "DISTINCT" "ASC" "DESC" "ASCENDING" "DESCENDING" "NODE" "RELATIONSHIP"
    "CONSTRAINT" "INDEX" "DROP" "USING" "PERIODIC" "COMMIT" "EXPLAIN" "PROFILE")
  "Cypher query language keywords for Neo4j.")

;;; Mode Definition

(defvar dbear-nosql-query-mode-map
  (let ((map (make-sparse-keymap)))
    (define-key map (kbd "C-c C-c") #'dbear-nosql-query-execute)
    (define-key map (kbd "C-c C-e") #'dbear-nosql-query-execute-region)
    (define-key map (kbd "C-c C-d") #'dbear-nosql-query-set-database)
    (define-key map (kbd "C-c C-l") #'dbear-nosql-query-set-collection)
    (define-key map (kbd "C-c C-f") #'dbear-nosql-query-format)
    (define-key map (kbd "C-c C-s") #'dbear-nosql-completion-refresh-schema)
    (define-key map (kbd "M-p") #'dbear-nosql-query-history-prev)
    (define-key map (kbd "M-n") #'dbear-nosql-query-history-next)
    (define-key map (kbd "C-c C-q") #'dbear-nosql-query-quit)
    (define-key map "?" #'dbear-nosql-query-help)
    map)
  "Keymap for DBear NoSQL query mode.")

(define-derived-mode dbear-nosql-query-mode js-mode "DBear-NoSQL-Query"
  "Major mode for editing NoSQL queries.

For MongoDB, write JSON queries:
  {\"name\": \"John\", \"age\": {\"$gt\": 21}}

For Redis, write commands:
  GET user:1
  SET user:2 '{\"name\": \"Jane\"}'
  KEYS user:*

\\{dbear-nosql-query-mode-map}"
  :group 'dbear-nosql-query
  (setq-local comment-start "// ")
  (setq-local comment-end "")
  (dbear-nosql-completion-setup))

(defcustom dbear-nosql-query-auto-cypher-lsp t
  "When non-nil, auto-attach `eglot' if `cypher-language-server' is on PATH."
  :type 'boolean
  :group 'dbear-nosql-query)

(defun dbear-nosql-query--maybe-enable-cypher-lsp ()
  "Attach `cypher-language-server' via `eglot' for GRAPH buffers when installed."
  (when (and dbear-nosql-query-auto-cypher-lsp
             (equal dbear-nosql-query--category "GRAPH")
             (executable-find "cypher-language-server")
             (require 'eglot nil t)
             (boundp 'eglot-server-programs))
    (add-to-list 'eglot-server-programs
                 '(dbear-nosql-query-mode . ("cypher-language-server" "--stdio")))
    (when (fboundp 'eglot-ensure)
      (eglot-ensure))))

;;; Buffer Management

(defun dbear-nosql-query--buffer-name (conn-id)
  "Generate query buffer name for CONN-ID."
  (format "*DBear NoSQL Query: %s*" conn-id))

;;;###autoload
(defun dbear-nosql-query-open (connection-id category &optional database collection driver)
  "Open a NoSQL query editor for CONNECTION-ID.
CATEGORY is the NoSQL category (DOCUMENT, KEY_VALUE, etc.).
Optional DATABASE, COLLECTION, and DRIVER customize completions and templates."
  (let* ((buf-name (dbear-nosql-query--buffer-name connection-id))
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (dbear-nosql-query-mode)
      (setq dbear-nosql-query--connection-id connection-id)
      (setq dbear-nosql-query--category category)
      (setq dbear-nosql-query--database database)
      (setq dbear-nosql-query--collection collection)
      (setq dbear-nosql-query--driver driver)
      (when (zerop (buffer-size))
        (dbear-nosql-query--insert-template))
      (when (equal category "GRAPH")
        (dbear-nosql-query--maybe-enable-cypher-lsp)
        (font-lock-add-keywords nil
          `((,(regexp-opt dbear-nosql-query--cypher-keywords 'symbols)
             . font-lock-keyword-face)
            ;; Node patterns (variable:Label)
            ("\\b\\([a-zA-Z_][a-zA-Z0-9_]*\\)\\s-*:" 1 font-lock-variable-name-face)
            ;; Relationship types [:TYPE]
            ("\\[\\([a-zA-Z_:*][a-zA-Z0-9_:*]*\\)\\]" 1 font-lock-type-face)
            ;; Properties in braces {key: value}
            ("{\\([a-zA-Z_][a-zA-Z0-9_]*\\)\\s-*:" 1 font-lock-constant-face)
            ;; String literals
            ("'[^']*'" . font-lock-string-face)
            ("\"[^\"]*\"" . font-lock-string-face))
          t)
        (font-lock-flush)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'main connection-id)))

(defun dbear-nosql-query--insert-template ()
  "Insert a query template based on the database category."
  (erase-buffer)
  (pcase dbear-nosql-query--category
    ("DOCUMENT"
     (insert "// MongoDB Query\n")
     (insert "// Database: " (or dbear-nosql-query--database "(not set)") "\n")
     (insert "// Collection: " (or dbear-nosql-query--collection "(not set)") "\n")
     (insert "// Use C-c C-d to set database, C-c C-l to set collection\n")
     (insert "// Press C-c C-c to execute\n\n")
     (insert "// Find query (filter):\n")
     (insert "{\n  \n}\n"))
    ("KEY_VALUE"
     (insert "// Redis Commands\n")
     (insert "// Press C-c C-c to execute\n\n")
     (insert "// Read:    GET key | MGET key ... | EXISTS key ... | TYPE key | TTL key\n")
     (insert "// Write:   SET key value [EX seconds | PX ms | NX | XX KEEPTTL]\n")
     (insert "//          DEL key ... | RENAME key newkey | EXPIRE key seconds\n")
     (insert "// Hash:    HSET key field value | HGETALL key\n")
     (insert "// List:    LPUSH key value ... | LRANGE key 0 -1\n")
     (insert "// Set:     SADD key member ... | SMEMBERS key\n")
     (insert "// Browse:  SCAN 0 MATCH pattern COUNT 100 | KEYS pattern | PING\n\n"))
    ("DISTRIBUTED_SQL"
     (insert "// Management connection: list databases with C-c C-c.\n")
     (insert "// Use a SQL connection to run queries against a database.\n\n")
     (insert "SHOW DATABASES;\n"))
    ("VECTOR"
     (insert "// Run one JSON object with C-c C-c. Select an example without //.\n")
     (insert "// {\"action\":\"create\",\"collection\":\"books\",\"dimension\":2,\"metric\":\"COSINE\"}\n")
     (insert "// {\"action\":\"upsert\",\"collection\":\"books\",\"vectors\":[{\"id\":\"a\",\"vector\":[1,0]}]}\n")
     (insert "// {\"collection\":\"books\",\"vector\":[1,0],\"top_k\":5}\n")
     (insert "// {\"action\":\"delete\",\"collection\":\"books\",\"ids\":[\"a\"]}\n")
     (insert "// {\"action\":\"drop\",\"collection\":\"books\"}\n\n"))
    ("GRAPH"
     (insert "// Cypher Query (Neo4j)\n")
     (insert "// Press C-c C-c to execute\n\n")
     (insert "// Example:\n")
     (insert "// MATCH (n:Person) RETURN n LIMIT 10\n\n"))
    (_
     (insert "// NoSQL Query\n")
     (insert "// Press C-c C-c to execute\n\n"))))

;;; Query Execution

(defun dbear-nosql-query--extract-top-level-json-field (json-str target-key)
  "Extract the raw JSON value substring for top-level TARGET-KEY in JSON-STR.
Properly decodes JSON string escapes (such as \\u0076ector) and handles nested
objects, arrays, and string literals without parsing numeric values."
  (with-temp-buffer
    (insert json-str)
    (goto-char (point-min))
    (skip-chars-forward " \t\r\n")
    (when (eq (char-after) ?\{)
      (forward-char 1)
      (let ((found nil)
            (done nil))
        (while (and (not done) (< (point) (point-max)))
          (skip-chars-forward " \t\r\n,")
          (cond
           ((or (eobp) (eq (char-after) ?\}))
            (setq done t))
           ((eq (char-after) ?\")
            (let* ((kstart (point))
                   (kend (condition-case nil
                             (progn (forward-sexp 1) (point))
                           (error nil)))
                   (decoded-key (and kend
                                     (condition-case nil
                                         (json-read-from-string (buffer-substring-no-properties kstart kend))
                                       (error nil)))))
              (if (not kend)
                  (setq done t)
                (skip-chars-forward " \t\r\n")
                (if (not (eq (char-after) ?:))
                    (setq done t)
                  (forward-char 1)
                  (skip-chars-forward " \t\r\n")
                  (let* ((vstart (point))
                         (vend (cond
                                ((memq (char-after) '(?\{ ?\[ ?\"))
                                 (condition-case nil
                                     (progn (forward-sexp 1) (point))
                                   (error nil)))
                                (t
                                 (skip-chars-forward "^,}\r\n \t")
                                 (point)))))
                    (if (not vend)
                        (setq done t)
                      (when (equal decoded-key target-key)
                        (setq found (string-trim (buffer-substring-no-properties vstart vend))
                              done t))))))))
           (t (setq done t))))
        found))))

(defun dbear-nosql-query--validate-vector-json-tokens (query)
  "Validate raw numeric tokens inside the \"vector\" array of QUERY before JSON parsing.
Uses JSON-aware top-level key extraction (handling \\uXXXX escapes) and checks
exact IEEE 754 float32 round-to-nearest-even overflow/underflow thresholds so
valid subnormals like 1e-45 are accepted while 1e-50 and 1e-400 are rejected."
  (let ((raw-vec (dbear-nosql-query--extract-top-level-json-field query "vector")))
    (when (and raw-vec
               (string-prefix-p "[" raw-vec)
               (string-suffix-p "]" raw-vec))
      (let ((inner (substring raw-vec 1 -1))
            (pos 0))
        (while (string-match "-?[0-9]+\\(?:\\.[0-9]+\\)?\\(?:[eE][+-]?[0-9]+\\)?" inner pos)
          (let* ((tok (match-string 0 inner))
                 (fval (float (string-to-number tok)))
                 (mantissa (car (split-string tok "[eE]")))
                 (nonzero-mant (string-match-p "[1-9]" mantissa)))
            (when (or (isnan fval)
                      (= fval 1.0e+INF)
                      (= fval -1.0e+INF)
                      (>= (abs fval) 3.4028235677973366e+38))
              (user-error "Vector coordinate %s overflows 32-bit float range" tok))
            (when (and nonzero-mant (<= (abs fval) 7.006492321624085e-46))
              (user-error "Vector coordinate %s underflows 32-bit float to 0" tok)))
          (setq pos (match-end 0)))))))

(defun dbear-nosql-query--vector-write (conn-id collection action parsed query)
  "Validate ACTION in PARSED vector QUERY and update COLLECTION on CONN-ID."
  (dbear-nosql--ensure-writable conn-id)
  (let* ((done (lambda (_data)
                 (message "Vector %s succeeded for %s" action collection)
                 (when (fboundp 'dbear-nosql-browser-refresh)
                   (dolist (buf (buffer-list))
                     (with-current-buffer buf
                       (when (and (derived-mode-p 'dbear-nosql-browser-mode)
                                  (equal conn-id (bound-and-true-p dbear-nosql-browser--connection-id)))
                         (dbear-nosql-browser-refresh)))))))
         (send (lambda (op args)
                 (dbear-core-request
                  op (append `((connectionId . ,conn-id) (collectionName . ,collection)) args)
                  :callback done
                  :error-callback (lambda (err) (message "Vector %s failed: %s" action err))))))
    (pcase action
      ("create"
       (let* ((dimension (alist-get 'dimension parsed))
              (metric (or (alist-get 'metric parsed) "COSINE")))
         (unless (and (integerp dimension) (<= 1 dimension #x7fffffff))
           (user-error "Specify a positive 32-bit vector dimension"))
         (unless (and (stringp metric)
                      (member (upcase metric) '("L2" "COSINE" "INNER_PRODUCT" "HAMMING" "JACCARD")))
           (user-error "Unknown vector metric"))
         (funcall send "nosql_vector_create_collection"
                  `((dimension . ,dimension) (metricType . ,(upcase metric))))))
      ((or "insert" "upsert")
       (let ((vectors (alist-get 'vectors parsed))
             (raw (dbear-nosql-query--extract-top-level-json-field query "vectors")))
         (unless (and (vectorp vectors) (> (length vectors) 0) (stringp raw))
           (user-error "Specify a non-empty vectors array"))
         (if (equal action "upsert")
             (dbear-nosql-vector-upsert conn-id collection raw done)
           (funcall send "nosql_vector_insert" `((vectors . ,raw))))))
      ("delete"
       (let ((ids (alist-get 'ids parsed)))
         (unless (and (vectorp ids) (> (length ids) 0)
                      (cl-every (lambda (id) (and (stringp id) (not (string-blank-p id)))) ids))
           (user-error "Specify a non-empty array of string ids"))
         (when (yes-or-no-p (format "Delete %d vector(s) from %s on %s? "
                                    (length ids) collection conn-id))
           (funcall send "nosql_vector_delete" `((ids . ,ids))))))
      ("drop"
       (when (yes-or-no-p (format "Drop collection %s and all its vectors on %s? "
                                  collection conn-id))
         (funcall send "nosql_vector_drop_collection" nil)))
      (_ (user-error "Unknown vector action: %s" action)))))

(defun dbear-nosql-query--execute-vector-query (query)
  "Execute one vector QUERY.  Only searches may use the ambient collection."
  (let* ((parsed (condition-case err
                     (json-parse-string query :object-type 'alist)
                   (json-parse-error
                    (user-error "Invalid vector JSON: %s" (error-message-string err)))))
         (_ (unless (listp parsed) (user-error "Expected a JSON object")))
         (action (downcase (format "%s" (or (alist-get 'action parsed) "search"))))
         (collection (or (alist-get 'collection parsed)
                         (alist-get 'collectionName parsed)
                         (and (equal action "search") dbear-nosql-query--collection)))
         (conn-id dbear-nosql-query--connection-id))
    (unless (and (stringp collection) (not (string-blank-p collection)))
      (user-error "Specify a non-empty collection name"))
    (if (equal action "search")
        (dbear-nosql-query--vector-search conn-id collection parsed query)
      (dbear-nosql-query--vector-write conn-id collection action parsed query))))

(defun dbear-nosql-query--vector-search (conn-id collection parsed query)
  "Search COLLECTION on CONN-ID with the PARSED vector QUERY."
  (dbear-nosql-query--validate-vector-json-tokens query)
  (let* ((raw-filter-json (dbear-nosql-query--extract-top-level-json-field query "filter"))
         (vector (alist-get 'vector parsed))
         (top-k (or (alist-get 'top_k parsed)
                    (alist-get 'topK parsed)
                    (alist-get 'limit parsed)
                    10))
         (raw-filter (alist-get 'filter parsed))
         (filter-str (cond
                      ((or (null raw-filter-json)
                           (string= raw-filter-json "null"))
                       nil)
                      ((stringp raw-filter) raw-filter)
                      (t raw-filter-json))))
    (unless (and (vectorp vector) (> (length vector) 0) (cl-every #'numberp vector))
      (user-error "Specify a non-empty numeric vector array"))
    (unless (and (integerp top-k) (<= 1 top-k #x7fffffff))
      (user-error "Specify a positive 32-bit top_k"))
    (message "Executing vector search on %s..." collection)
    (dbear-nosql-vector-search
     conn-id collection vector top-k
     (lambda (data)
       (let* ((raw-matches (or (alist-get 'matches data)
                               (alist-get 'results data)))
              (match-list (if (vectorp raw-matches)
                              (append raw-matches nil)
                            raw-matches))
              (result (dbear-nosql-graph-result-create
                       :records match-list
                       :keys '("id" "score" "metadata")
                       :total-count (length match-list))))
         (dbear-nosql-result-show-graph result conn-id)))
     filter-str)))

(defun dbear-nosql-query--execute-wide-column-query (query)
  "Execute a Wide-Column CQL QUERY."
  (let ((conn-id dbear-nosql-query--connection-id))
    (message "Executing CQL query...")
    (dbear-nosql-wide-column-query
     conn-id query
     (lambda (data)
       (let ((result (dbear-nosql--parse-graph-result data)))
         (dbear-nosql-result-show-graph result conn-id))))))

(defun dbear-nosql-query--dispatch (query)
  "Dispatch QUERY according to `dbear-nosql-query--category'."
  (pcase dbear-nosql-query--category
    ("DOCUMENT" (dbear-nosql-query--execute-document-query query))
    ("KEY_VALUE" (dbear-nosql-query--execute-kv-command query))
    ("GRAPH" (dbear-nosql-query--execute-graph-query query))
    ("VECTOR" (dbear-nosql-query--execute-vector-query query))
    ("DISTRIBUTED_SQL"
     (let ((case-fold-search t))
       (unless (string-match-p "\\`show[[:space:]]+databases[[:space:]]*;?\\'" (string-trim query))
         (user-error "Management connection supports SHOW DATABASES only; use a SQL connection for queries")))
     (require 'dbear-result)
     (dbear-nosql-list-databases
      dbear-nosql-query--connection-id
      (lambda (names)
        (dbear-result-display '(((name . "database"))) (mapcar #'list names)
                              :title "Databases"))))
    ("WIDE_COLUMN" (dbear-nosql-query--execute-wide-column-query query))
    (_ (message "Query execution not supported for category: %s"
                dbear-nosql-query--category))))

(defun dbear-nosql-query-execute ()
  "Execute the query in the buffer."
  (interactive)
  (let ((query (dbear-nosql-query--get-query)))
    (when query
      (dbear-nosql-query--add-to-history query)
      (dbear-nosql-query--dispatch query))))

(defun dbear-nosql-query-execute-region (start end)
  "Execute the query in region from START to END."
  (interactive "r")
  (let* ((raw (buffer-substring-no-properties start end))
         (query (dbear-nosql-query--strip-comment-lines
                 raw
                 (equal dbear-nosql-query--category "WIDE_COLUMN")
                 (equal dbear-nosql-query--category "KEY_VALUE"))))
    (when (and query (not (string-empty-p (string-trim query))))
      (dbear-nosql-query--add-to-history query)
      (dbear-nosql-query--dispatch query))))

(defun dbear-nosql-query--trim-preserving-escaped-space (s)
  "Trim leading whitespace and trailing newlines/unescaped spaces from S.
Preserves a trailing space or tab escaped by an odd number of backslashes
(e.g. Redis `DEL x\\ ')."
  (let* ((trimmed (string-trim-left s))
         (trimmed (string-trim-right trimmed "[\r\n]+"))
         (end (length trimmed)))
    (while (and (> end 0)
                (memq (aref trimmed (1- end)) '(?\s ?\t))
                (let ((bs 0) (p (- end 2)))
                  (while (and (>= p 0) (= (aref trimmed p) ?\\))
                    (setq bs (1+ bs) p (1- p)))
                  (zerop (% bs 2))))
      (setq end (1- end)))
    (substring trimmed 0 end)))

(defun dbear-nosql-query--strip-comment-lines (content &optional allow-dash-comment preserve-escaped-trailing-ws)
  "Remove full-line `//' comments from CONTENT without altering string literals.
Preserves `//' lines inside `$$...$$', single-quoted, double-quoted, and
backtick-quoted multi-line strings.  When ALLOW-DASH-COMMENT is non-nil (CQL),
also recognizes `--' line comments so apostrophes inside them do not toggle
quote state (disabled for Cypher where `-->' is a relationship arrow).
When PRESERVE-ESCAPED-TRAILING-WS is non-nil (Redis/KEY_VALUE), trailing spaces
preceded by an odd number of backslashes are preserved."
  (let ((len (length content))
        (i 0)
        (at-bol t)
        (in-dollar nil)
        (quote-ch nil)
        (out nil))
    (while (< i len)
      (let ((ch (aref content i)))
        (cond
         ;; Inside $$...$$ (Cassandra CQL dollar-quoted string)
         (in-dollar
          (if (and (= ch ?$) (< (1+ i) len) (= (aref content (1+ i)) ?$))
              (progn
                (push ?$ out)
                (push ?$ out)
                (setq in-dollar nil
                      at-bol nil
                      i (+ i 2)))
            (push ch out)
            (setq at-bol (= ch ?\n)
                  i (1+ i))))
         ;; Inside '...', "...", or `...`
         ;; In Cypher/MongoDB/Redis (allow-dash-comment nil), backslash escapes quotes
         ;; inside both '...' and "...".  In CQL (allow-dash-comment non-nil), quotes
         ;; are escaped by doubling ('' and "") and backslash is a literal character.
         (quote-ch
          (cond
           ((and (not allow-dash-comment) (= ch ?\\) (< (1+ i) len))
            (push ch out)
            (push (aref content (1+ i)) out)
            (setq at-bol nil
                  i (+ i 2)))
           ((= ch quote-ch)
            (if (and allow-dash-comment
                     (memq quote-ch '(?' ?\"))
                     (< (1+ i) len)
                     (= (aref content (1+ i)) quote-ch))
                (progn
                  (push quote-ch out)
                  (push quote-ch out)
                  (setq at-bol nil
                        i (+ i 2)))
              (push ch out)
              (setq quote-ch nil
                    at-bol nil
                    i (1+ i))))
           (t
            (push ch out)
            (setq at-bol (= ch ?\n)
                  i (1+ i)))))
         ;; Outside any string: full-line // comment at beginning of line -> strip
         ((and at-bol (= ch ?/) (< (1+ i) len) (= (aref content (1+ i)) ?/))
          (while (and (< i len) (not (= (aref content i) ?\n)))
            (setq i (1+ i)))
          ;; Keep newline if present so line structure is preserved
          (when (and (< i len) (= (aref content i) ?\n))
            (push ?\n out)
            (setq i (1+ i)
                  at-bol t)))
         ;; Outside any string: -- line comment (CQL only) or inline // comment -> copy verbatim
         ;; so apostrophes/quotes inside comments never corrupt string tracking.
         ((or (and allow-dash-comment (= ch ?-) (< (1+ i) len) (= (aref content (1+ i)) ?-))
              (and (not at-bol) (= ch ?/) (< (1+ i) len) (= (aref content (1+ i)) ?/)))
          (while (and (< i len) (not (= (aref content i) ?\n)))
            (push (aref content i) out)
            (setq i (1+ i)))
          (when (and (< i len) (= (aref content i) ?\n))
            (push ?\n out)
            (setq i (1+ i)
                  at-bol t)))
         ;; Outside any string: /* ... */ block comment -> copy verbatim
         ((and (= ch ?/) (< (1+ i) len) (= (aref content (1+ i)) ?*))
          (push ?/ out)
          (push ?* out)
          (setq i (+ i 2)
                at-bol nil)
          (let ((closed nil))
            (while (and (< i len) (not closed))
              (if (and (= (aref content i) ?*) (< (1+ i) len) (= (aref content (1+ i)) ?/))
                  (progn
                    (push ?* out)
                    (push ?/ out)
                    (setq i (+ i 2)
                          at-bol nil
                          closed t))
                (let ((c2 (aref content i)))
                  (push c2 out)
                  (setq at-bol (= c2 ?\n)
                        i (1+ i)))))))
         ;; Start of $$...$$
         ((and (= ch ?$) (< (1+ i) len) (= (aref content (1+ i)) ?$))
          (push ?$ out)
          (push ?$ out)
          (setq in-dollar t
                at-bol nil
                i (+ i 2)))
         ;; Start of '...', "...", or `...`
         ((memq ch '(?' ?\" ?`))
          (push ch out)
          (setq quote-ch ch
                at-bol nil
                i (1+ i)))
         (t
          (push ch out)
          (setq at-bol (= ch ?\n)
                i (1+ i))))))
    (let ((joined (apply #'string (nreverse out))))
      (if preserve-escaped-trailing-ws
          (dbear-nosql-query--trim-preserving-escaped-space joined)
        (string-trim joined)))))

(defun dbear-nosql-query--get-query ()
  "Get the query from the buffer, excluding top-level `//' comment lines."
  (dbear-nosql-query--strip-comment-lines
   (buffer-substring-no-properties (point-min) (point-max))
   (equal dbear-nosql-query--category "WIDE_COLUMN")
   (equal dbear-nosql-query--category "KEY_VALUE")))

(defun dbear-nosql-query--execute-document-query (query)
  "Execute document QUERY (MongoDB-style filter object or aggregation pipeline array)."
  (unless dbear-nosql-query--database
    (call-interactively #'dbear-nosql-query-set-database))
  (unless dbear-nosql-query--collection
    (call-interactively #'dbear-nosql-query-set-collection))
  (when (and dbear-nosql-query--database dbear-nosql-query--collection)
    (let* ((conn-id dbear-nosql-query--connection-id)
           (db dbear-nosql-query--database)
           (coll dbear-nosql-query--collection)
           (trimmed (string-trim (or query ""))))
      (cond
       ;; MongoDB shell helpers (e.g. db.collection.getIndexes()) are not JSON find filters
       ((string-prefix-p "db." trimmed)
        (user-error "MongoDB shell command \"%s\" is not supported in document query; pass a JSON filter {} or aggregation pipeline [...]" trimmed))
       ;; Aggregation pipeline array: [{"$match": ...}, {"$limit": ...}]
       ((string-prefix-p "[" trimmed)
        (message "Executing aggregation pipeline on %s.%s..." db coll)
        (dbear-nosql-aggregate
         conn-id db coll trimmed
         (lambda (data)
           (let* ((cell (and (listp data)
                             (or (assq 'rawDocuments data)
                                 (assq 'documents data))))
                  (raw-docs (if cell (cdr cell) data))
                  (doc-list (cond
                             ((vectorp raw-docs) (append raw-docs nil))
                             ((listp raw-docs) raw-docs)
                             (t nil)))
                  (docs (mapcar (lambda (d)
                                  (cond
                                   ((dbear-nosql-document-p d) d)
                                   ((stringp d)
                                    (dbear-nosql-document-create :id "" :json d))
                                   (t
                                    ;; Do NOT inspect (alist-get 'json d) — user documents
                                    ;; may legitimately contain a field named "json".
                                    (dbear-nosql-document-create :id "" :json (json-encode d)))))
                                doc-list)))
             ;; Pass nil connection/database/collection because aggregation outputs are
             ;; synthetic computed documents and MUST NOT allow `D' to delete documents
             ;; from the source collection by synthetic `_id'.
             (dbear-nosql-result-show docs (length docs) nil nil nil nil trimmed)))))
       (t
        ;; Reject command envelopes like {"explain": {...}} instead of silently running coll.find()
        (let ((parsed (condition-case nil
                          (json-parse-string trimmed :object-type 'hash-table)
                        (error nil))))
          (when (and (hash-table-p parsed)
                     (= (hash-table-count parsed) 1)
                     (hash-table-p (gethash "explain" parsed)))
            (user-error "MongoDB \"explain\" command is not supported by document find; pass a filter document {} or aggregation pipeline [...]")))
        (message "Executing query...")
        (dbear-nosql-find
         conn-id db coll trimmed nil 0 100
         (lambda (docs total has-more)
           (dbear-nosql-result-show docs total has-more
                                    conn-id db coll trimmed))))))))

(defun dbear-nosql-query--kv-raw (conn-id command args callback)
  "Send a raw Redis COMMAND with ARGS to CONN-ID, calling CALLBACK with response."
  (unless (member (upcase command) '("GET" "TTL" "TYPE" "SCAN" "KEYS" "PING" "EXISTS" "MGET"
                                     "HGETALL" "LRANGE" "SMEMBERS"))
    (dbear-nosql--ensure-writable conn-id))
  (dbear-core-request
   "nosql_kv_execute"
   `((connectionId . ,conn-id)
     (command . ,command)
     (args . ,(vconcat args)))
   :callback callback
   :error-callback (lambda (err)
                     (message "Redis %s failed: %s" command err))))

(defun dbear-nosql-query--tokenize-kv-line (line)
  "Tokenize a single KV command LINE respecting single/double quotes and escapes.
Signals `user-error' on unterminated quotes."
  (let ((len (length line))
        (i 0)
        (tokens nil)
        (cur nil)
        (in-quote nil)
        (has-token nil))
    (while (< i len)
      (let ((ch (aref line i)))
        (cond
         (in-quote
          (cond
           ((and (= ch ?\\) (= in-quote ?\") (< (1+ i) len))
            (push (aref line (1+ i)) cur)
            (setq i (+ i 2)))
           ((= ch in-quote)
            (setq in-quote nil i (1+ i)))
           (t
            (push ch cur)
            (setq i (1+ i)))))
         ((or (= ch ?\") (= ch ?'))
          (setq in-quote ch has-token t i (1+ i)))
         ((and (= ch ?\\) (< (1+ i) len))
          (push (aref line (1+ i)) cur)
          (setq has-token t i (+ i 2)))
         ((or (= ch ?\s) (= ch ?\t))
          (when has-token
            (push (apply #'string (nreverse cur)) tokens)
            (setq cur nil has-token nil))
          (setq i (1+ i)))
         (t
          (push ch cur)
          (setq has-token t i (1+ i))))))
    (when in-quote
      (user-error "Unterminated quote in KV command"))
    (when has-token
      (push (apply #'string (nreverse cur)) tokens))
    (nreverse tokens)))

(defun dbear-nosql-query--expiry-seconds (value unit)
  "Parse VALUE as a nonnegative EXPIRE or positive SET EX/PX duration in UNIT."
  (let* ((n (and (string-match-p "\\`[0-9]+\\'" value) (string-to-number value)))
         (scale (if (equal unit "PX") 1000 1)))
    (unless (and n (or (> n 0) (equal unit "EXPIRE"))
                 (zerop (% n scale)) (<= (/ n scale) #x7fffffffffffffff))
      (user-error "%s requires %s whole seconds within the supported range%s"
                  unit (if (equal unit "EXPIRE") "non-negative" "positive")
                  (if (equal unit "PX") " (multiples of 1000 ms)" "")))
    (/ n scale)))

(defun dbear-nosql-query--set-mode (options)
  "Translate SET OPTIONS to the bridge's atomic modes or a TTL in seconds."
  (pcase (mapcar #'upcase options)
    ('nil nil)
    ('("NX") -3)
    ((or '("XX" "KEEPTTL") '("KEEPTTL" "XX")) -2)
    (`(,(and unit (or "EX" "PX")) ,_)
     (dbear-nosql-query--expiry-seconds (cadr options) unit))
    (_ (user-error "SET supports EX seconds, PX ms, NX or XX KEEPTTL; quote multi-word values"))))

(defun dbear-nosql-query--list-index-p (text)
  "Return non-nil for a signed 64-bit integer TEXT accepted by LRANGE."
  (and (string-match-p "\\`[-+]?[0-9]+\\'" text)
       (<= (- #x8000000000000000) (string-to-number text) #x7fffffffffffffff)))

(defun dbear-nosql-query--kv-collection (conn-id cmd args)
  "Validate collection CMD and ARGS and execute once on CONN-ID."
  (unless (pcase cmd
            ("HSET" (= (length args) 3))
            ((or "LPUSH" "SADD") (cdr args))
            ((or "HGETALL" "SMEMBERS") (= (length args) 1))
            ("LRANGE" (and (= (length args) 3)
                           (cl-every #'dbear-nosql-query--list-index-p (cdr args)))))
    (user-error "Invalid arguments for %s; see the KV command help" cmd))
  (dbear-nosql-query--kv-raw
   conn-id cmd args
   (lambda (response)
     (let ((result (alist-get 'result (alist-get 'data response))))
       (if (member cmd '("HGETALL" "LRANGE" "SMEMBERS"))
           (let ((hash-p (equal cmd "HGETALL")))
             (require 'dbear-result)
             (dbear-result-display
              (if hash-p '(((name . "field")) ((name . "value"))) '(((name . "value"))))
              (if hash-p result (mapcar #'list result))
              :title (format "%s %s" cmd (car args))))
         (message "%s: %s" cmd result))))))

(defun dbear-nosql-query--execute-kv-command (command)
  "Execute a single Redis-style COMMAND line.
Rejects multi-line input and parses quoted arguments properly."
  (let* ((lines (seq-filter (lambda (l) (not (string-empty-p (string-trim l))))
                            (mapcar (lambda (l) (string-trim-right l "\r"))
                                    (split-string (or command "") "\n"))))
         (_ (when (> (length lines) 1)
              (user-error "Execute one KV command per line (got %d lines)" (length lines))))
         (single-line (or (car lines) ""))
         (parts (dbear-nosql-query--tokenize-kv-line single-line))
         (cmd (upcase (or (car parts) "")))
         (args (cdr parts))
         (conn-id dbear-nosql-query--connection-id))
    (when (and (member cmd '("DEL" "MGET" "EXISTS")) (null args))
      (user-error "%s requires at least one key" cmd))
    (when (and (equal cmd "RENAME") (/= (length args) 2))
      (user-error "RENAME requires a key and a new name"))
    (pcase cmd
      ;; String / core operations
      ("GET"
       (unless (and (= (length args) 1) (car args))
         (user-error "GET requires exactly 1 key argument"))
       (dbear-nosql-kv-get conn-id (car args)
        (lambda (value)
          (dbear-nosql-result-show-value (car args) value))))
      ("SET"
       (unless (>= (length args) 2)
         (user-error "SET requires key and value"))
       (dbear-nosql-kv-set conn-id (car args) (cadr args)
                           (dbear-nosql-query--set-mode (cddr args))
                           (lambda () (message "OK"))))
      ("DEL"
       (dbear-nosql-kv-delete conn-id args
        (lambda (count) (message "Deleted %d key(s)" count))))
      ("KEYS"
       (when (> (length args) 1)
         (user-error "KEYS takes at most 1 pattern argument, got %d" (length args)))
       (let ((pattern (or (car args) "*"))
             (all-keys nil)
             (max-pages 50))
         (cl-labels
             ((scan-page (cursor page)
                (dbear-nosql-kv-scan
                 conn-id pattern 100 cursor
                 (lambda (keys next-cursor has-more)
                   (setq all-keys (nconc all-keys (if (vectorp keys) (append keys nil) keys)))
                   (if (and has-more
                            next-cursor
                            (not (equal next-cursor "0")))
                       (if (and (< page max-pages) (< (length all-keys) 5000))
                           (scan-page next-cursor (1+ page))
                         (dbear-nosql-result-show-keys all-keys)
                         (message "DBear: KEYS truncated at %d keys (more keys exist on server)"
                                  (length all-keys)))
                     (dbear-nosql-result-show-keys all-keys))))))
           (scan-page "0" 1))))
      ("TTL"
       (unless (and (= (length args) 1) (car args))
         (user-error "TTL requires exactly 1 key argument"))
       (dbear-nosql-kv-ttl conn-id (car args)
        (lambda (ttl)
          (message "TTL: %s" (cond ((= ttl -2) "Key does not exist")
                                   ((= ttl -1) "No expiration")
                                   (t (format "%d seconds" ttl)))))))
      ("EXPIRE"
       (unless (= (length args) 2)
         (user-error "EXPIRE requires a key and a duration in seconds"))
       (dbear-nosql-kv-expire conn-id (car args)
        (dbear-nosql-query--expiry-seconds (cadr args) "EXPIRE")
        (lambda (success)
          (message (if (eq success t) "OK" "Key not found")))))
      ("TYPE"
       (unless (and (= (length args) 1) (car args))
         (user-error "TYPE requires exactly 1 key argument"))
       (dbear-nosql-kv-type conn-id (car args)
        (lambda (type) (message "Type: %s" type))))
      ("EXISTS"
       (dbear-nosql-query--kv-raw conn-id "EXISTS" args
        (lambda (res)
          (let* ((data (alist-get 'data res))
                 (val (if (listp data) (alist-get 'result data) data)))
            (message "EXISTS: %s"
                     (cond
                      ((and (numberp val) (> val 0)) (format "%d (exists)" val))
                      ((eq val t) "1 (exists)")
                      (t "0 (not found)")))))))
      ("RENAME"
       (dbear-nosql-query--kv-raw conn-id "RENAME" args
        (lambda (_res) (message "OK"))))
      ("SCAN"
       (dbear-nosql-query--kv-raw conn-id "SCAN" (or args '("0"))
        (lambda (res)
          (let* ((data (alist-get 'data res))
                 (raw-keys (alist-get 'keys data))
                 (keys (if (vectorp raw-keys) (append raw-keys nil) raw-keys))
                 (cursor (or (alist-get 'cursor data) "0")))
            (dbear-nosql-result-show-keys keys)
            (message "SCAN returned %d key(s) (next cursor: %s)" (length keys) cursor)))))
      ("PING"
       (when (> (length args) 1)
         (user-error "PING takes at most 1 message argument, got %d" (length args)))
       (dbear-nosql-query--kv-raw conn-id "PING" args
        (lambda (res)
          (message "PING: %s" (or (alist-get 'result (alist-get 'data res)) "PONG")))))
      ((or "HSET" "HGETALL" "LPUSH" "LRANGE" "SADD" "SMEMBERS")
       (dbear-nosql-query--kv-collection conn-id cmd args))
      ("MGET"
       (dbear-nosql-query--kv-raw conn-id "MGET" args
        (lambda (res)
          (let* ((raw (alist-get 'values (alist-get 'data res)))
                 (vals (if (vectorp raw) (append raw nil) raw))
                 (formatted
                  (mapconcat (lambda (pair)
                               (format "%s = %s" (car pair) (or (cdr pair) "(nil)")))
                             (cl-mapcar #'cons args vals)
                             "\n")))
            (dbear-nosql-result-show-value (string-join args ", ") formatted)))))
      (_ (user-error "Unsupported KV command %s (supported: %s)" cmd
                     (string-join dbear-nosql-completion--redis-commands ", "))))))

(defun dbear-nosql-query--execute-graph-query (query)
  "Execute Cypher QUERY."
  (message "Executing Cypher query...")
  (dbear-nosql-graph-query
   dbear-nosql-query--connection-id
   query
   nil
   (lambda (result)
     (dbear-nosql-result-show-graph result dbear-nosql-query--connection-id))))

;;; Database/Collection Selection

(defun dbear-nosql-query-set-database (database)
  "Set the DATABASE for document queries."
  (interactive
   (list (completing-read "Database: "
                          (dbear-nosql-query--get-databases)
                          nil nil dbear-nosql-query--database)))
  (setq dbear-nosql-query--database database)
  (message "Database set to: %s" database))

(defun dbear-nosql-query-set-collection (collection)
  "Set the COLLECTION for document queries."
  (interactive
   (list (completing-read "Collection: "
                          (dbear-nosql-query--get-collections)
                          nil nil dbear-nosql-query--collection)))
  (setq dbear-nosql-query--collection collection)
  (message "Collection set to: %s" collection))

(defun dbear-nosql-query--get-databases ()
  "Get list of databases synchronously."
  (let ((response (dbear-core-request
                   "nosql_list_databases"
                   `((connectionId . ,dbear-nosql-query--connection-id))
                   :sync t)))
    (when (and response (equal (alist-get 'type response) "success"))
      (let* ((data (alist-get 'data response))
             (raw (cond
                   ((vectorp data) (append data nil))
                   ((and (listp data) (alist-get 'databases data))
                    (let ((dbs (alist-get 'databases data)))
                      (if (vectorp dbs) (append dbs nil) dbs)))
                   ((listp data) data)
                   (t nil))))
        (mapcar (lambda (d) (if (stringp d) d (format "%s" d))) raw)))))

(defun dbear-nosql-query--get-collections ()
  "Get list of collections synchronously."
  (when dbear-nosql-query--database
    (let ((response (dbear-core-request
                     "nosql_list_collections"
                     `((connectionId . ,dbear-nosql-query--connection-id)
                       (database . ,dbear-nosql-query--database))
                     :sync t)))
      (when (and response (equal (alist-get 'type response) "success"))
        (let* ((data (alist-get 'data response))
               (raw (cond
                     ((vectorp data) (append data nil))
                     ((and (listp data) (alist-get 'collections data))
                      (let ((cols (alist-get 'collections data)))
                        (if (vectorp cols) (append cols nil) cols)))
                     ((listp data) data)
                     (t nil))))
          (mapcar (lambda (c)
                    (cond
                     ((stringp c) c)
                     ((listp c) (or (alist-get 'name c) (format "%s" c)))
                     (t (format "%s" c))))
                  raw))))))

;;; Query Formatting

(defun dbear-nosql-query-format ()
  "Format the JSON query in the buffer."
  (interactive)
  (when (equal dbear-nosql-query--category "DOCUMENT")
    (let ((query (dbear-nosql-query--get-query)))
      (when (and query (not (string-empty-p query)))
        (condition-case err
            (let ((formatted (with-temp-buffer
                               (insert query)
                               (json-pretty-print-buffer)
                               (buffer-string))))
              (save-excursion
                (goto-char (point-min))
                (when (re-search-forward "^{" nil t)
                  (let ((start (match-beginning 0)))
                    (goto-char (point-max))
                    (when (re-search-backward "^}" nil t)
                      (let ((end (1+ (point))))
                        (delete-region start end)
                        (goto-char start)
                        (insert formatted)))))))
          (error (message "Failed to format: %s" (error-message-string err))))))))

;;; Query History

(defun dbear-nosql-query--add-to-history (query)
  "Add QUERY to history."
  (push query dbear-nosql-query--history)
  (when (> (length dbear-nosql-query--history) dbear-nosql-query-history-size)
    (setq dbear-nosql-query--history
          (cl-subseq dbear-nosql-query--history 0 dbear-nosql-query-history-size))))

(defvar-local dbear-nosql-query--history-index -1
  "Current position in query history.")

(defun dbear-nosql-query-history-prev ()
  "Insert previous query from history."
  (interactive)
  (when dbear-nosql-query--history
    (setq dbear-nosql-query--history-index
          (min (1+ dbear-nosql-query--history-index)
               (1- (length dbear-nosql-query--history))))
    (dbear-nosql-query--insert-from-history)))

(defun dbear-nosql-query-history-next ()
  "Insert next query from history."
  (interactive)
  (when (> dbear-nosql-query--history-index 0)
    (cl-decf dbear-nosql-query--history-index)
    (dbear-nosql-query--insert-from-history)))

(defun dbear-nosql-query--insert-from-history ()
  "Insert query from history at current index."
  (when (and (>= dbear-nosql-query--history-index 0)
             (< dbear-nosql-query--history-index (length dbear-nosql-query--history)))
    (let ((query (nth dbear-nosql-query--history-index dbear-nosql-query--history)))
      (erase-buffer)
      (dbear-nosql-query--insert-template)
      (goto-char (point-max))
      (insert "\n" query))))

;;; Help

(defun dbear-nosql-query-help ()
  "Show keybindings for DBear NoSQL query mode."
  (interactive)
  (let ((buf (get-buffer-create "*DBear NoSQL Query Help*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "DBear NoSQL Query Mode — Keybindings\n\n" 'face 'bold))
        (insert (propertize "Execution\n" 'face 'underline))
        (insert "  C-c C-c    Execute query\n")
        (insert "  C-c C-e    Execute region\n")
        (insert "\n")
        (insert (propertize "Database / Collection\n" 'face 'underline))
        (insert "  C-c C-d    Set database\n")
        (insert "  C-c C-l    Set collection\n")
        (insert "\n")
        (insert (propertize "Formatting\n" 'face 'underline))
        (insert "  C-c C-f    Format JSON query\n")
        (insert "  C-c C-s    Refresh schema completion\n")
        (insert "\n")
        (insert (propertize "History\n" 'face 'underline))
        (insert "  M-p        Previous query in history\n")
        (insert "  M-n        Next query in history\n")
        (insert "\n")
        (insert (propertize "Other\n" 'face 'underline))
        (insert "  ?          Show this help\n")
        (insert "  C-c C-q    Quit query editor\n")
        (insert "\n")
        (insert (propertize "Redis Commands (KEY_VALUE mode)\n" 'face 'underline))
        (insert "  GET key                   Get value\n")
        (insert "  MGET key [key ...]        Get multiple values\n")
        (insert "  SET key value             Set value; quote multi-word values\n")
        (insert "    EX seconds | PX ms      Use positive whole seconds\n")
        (insert "    NX | XX KEEPTTL         Create only | update existing string, keeping expiry\n")
        (insert "  DEL key [key ...]         Delete key(s)\n")
        (insert "  EXISTS key [key ...]      Count existing keys\n")
        (insert "  RENAME key newkey         Rename a key\n")
        (insert "  TYPE key                  Get key type\n")
        (insert "  TTL key                   Get time-to-live\n")
        (insert "  EXPIRE key seconds        Set expiration (zero expires immediately)\n")
        (insert "  KEYS pattern              List matching keys (bounded)\n")
        (insert "  SCAN cursor [MATCH pattern] [COUNT n]  Read one page, starting at 0\n")
        (insert "  HSET key field value      Write one hash field\n")
        (insert "  HGETALL key               List hash fields and values\n")
        (insert "  LPUSH key value ...       Push one or more values at the head\n")
        (insert "  LRANGE key start stop     List a range (0 -1 for all)\n")
        (insert "  SADD key member ...       Add one or more set members\n")
        (insert "  SMEMBERS key              List all members of a set\n")
        (insert "  PING [message]            Test connection\n")
        (goto-char (point-min)))
      (special-mode))
    (pop-to-buffer buf)))

;;; Quit

(defun dbear-nosql-query-quit ()
  "Quit the query editor."
  (interactive)
  (kill-buffer))

(provide 'dbear-nosql-query)

;;; dbear-nosql-query.el ends here
