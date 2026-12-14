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
      (dbear-nosql-query--insert-template)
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
    (dbear-layout-pop-to-buffer buf 'main conn-id)))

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
     (insert "// String:  GET key | SET key value | DEL key | EXISTS key | RENAME key newkey\n")
     (insert "// Hash:    HGET key field | HSET key field value | HGETALL key | HKEYS key | HLEN key | HDEL key field\n")
     (insert "// List:    LPUSH key val | RPUSH key val | LRANGE key 0 -1 | LPOP key | RPOP key | LLEN key\n")
     (insert "// Set:     SADD key member | SMEMBERS key | SREM key member | SCARD key | SISMEMBER key member\n")
     (insert "// ZSet:    ZADD key score member | ZRANGE key 0 -1 | ZREM key member | ZCARD key | ZSCORE key member | ZRANK key member\n")
     (insert "// Util:    KEYS pattern | TTL key | EXPIRE key secs | PERSIST key | TYPE key | DBSIZE | INFO | PING\n\n"))
    ("GRAPH"
     (insert "// Cypher Query (Neo4j)\n")
     (insert "// Press C-c C-c to execute\n\n")
     (insert "// Example:\n")
     (insert "// MATCH (n:Person) RETURN n LIMIT 10\n\n"))
    (_
     (insert "// NoSQL Query\n")
     (insert "// Press C-c C-c to execute\n\n"))))

;;; Query Execution

(defun dbear-nosql-query-execute ()
  "Execute the query in the buffer."
  (interactive)
  (let ((query (dbear-nosql-query--get-query)))
    (when query
      (dbear-nosql-query--add-to-history query)
      (pcase dbear-nosql-query--category
        ("DOCUMENT" (dbear-nosql-query--execute-document-query query))
        ("KEY_VALUE" (dbear-nosql-query--execute-kv-command query))
        ("GRAPH" (dbear-nosql-query--execute-graph-query query))
        (_ (message "Query execution not supported for this category"))))))

(defun dbear-nosql-query-execute-region (start end)
  "Execute the query in region from START to END."
  (interactive "r")
  (let ((query (buffer-substring-no-properties start end)))
    (when (and query (not (string-empty-p (string-trim query))))
      (dbear-nosql-query--add-to-history query)
      (pcase dbear-nosql-query--category
        ("DOCUMENT" (dbear-nosql-query--execute-document-query query))
        ("KEY_VALUE" (dbear-nosql-query--execute-kv-command query))
        ("GRAPH" (dbear-nosql-query--execute-graph-query query))
        (_ (message "Query execution not supported"))))))

(defun dbear-nosql-query--get-query ()
  "Get the query from the buffer, excluding comments."
  (let ((content (buffer-substring-no-properties (point-min) (point-max))))
    (with-temp-buffer
      (insert content)
      (goto-char (point-min))
      (while (re-search-forward "^//.*$" nil t)
        (replace-match ""))
      (string-trim (buffer-string)))))

(defun dbear-nosql-query--execute-document-query (query)
  "Execute document QUERY (MongoDB-style)."
  (unless dbear-nosql-query--database
    (call-interactively #'dbear-nosql-query-set-database))
  (unless dbear-nosql-query--collection
    (call-interactively #'dbear-nosql-query-set-collection))
  (when (and dbear-nosql-query--database dbear-nosql-query--collection)
    (let ((conn-id dbear-nosql-query--connection-id)
          (db dbear-nosql-query--database)
          (coll dbear-nosql-query--collection)
          (flt query))
      (message "Executing query...")
      (dbear-nosql-find
       conn-id db coll flt nil 0 100
       (lambda (docs total has-more)
         (dbear-nosql-result-show docs total has-more
                                  conn-id db coll flt))))))

(defun dbear-nosql-query--kv-raw (conn-id command args callback)
  "Send a raw Redis COMMAND with ARGS to CONN-ID, calling CALLBACK with response."
  (dbear-core-request
   "nosql_kv_execute"
   `((connectionId . ,conn-id)
     (command . ,command)
     (args . ,(vconcat args)))
   :callback callback
   :error-callback (lambda (err)
                     (message "Redis %s failed: %s" command err))))

(defun dbear-nosql-query--execute-kv-command (command)
  "Execute Redis-style COMMAND."
  (let* ((parts (split-string (string-trim command)))
         (cmd (upcase (car parts)))
         (args (cdr parts))
         (conn-id dbear-nosql-query--connection-id))
    (pcase cmd
      ;; String / core operations
      ("GET"
       (dbear-nosql-kv-get conn-id (car args)
        (lambda (value)
          (dbear-nosql-result-show-value (car args) value))))
      ("SET"
       (unless (>= (length args) 2)
         (user-error "SET requires key and value"))
       (let* ((key (car args))
              (val (cadr args))
              (opts (cddr args))
              (ttl nil))
         (while opts
           (let ((opt (upcase (car opts))))
             (cond
              ((equal opt "EX")
               (let ((secs (cadr opts)))
                 (unless (and secs (string-match-p "\\`[0-9]+\\'" secs))
                   (user-error "SET EX requires a non-negative integer seconds value"))
                 (setq ttl (string-to-number secs)
                       opts (cddr opts))))
              ((equal opt "PX")
               (let ((ms (cadr opts)))
                 (unless (and ms (string-match-p "\\`[0-9]+\\'" ms))
                   (user-error "SET PX requires a non-negative integer milliseconds value"))
                 (setq ttl (max 1 (/ (+ (string-to-number ms) 999) 1000))
                       opts (cddr opts))))
              ((member opt '("NX" "XX" "GET" "KEEPTTL" "EXAT" "PXAT"))
               (user-error "SET option '%s' is not supported by the generic KV backend" opt))
              (t
               (user-error "Unexpected extra SET argument '%s'; quote multi-word values or use EX <seconds>" (car opts))))))
         (dbear-nosql-kv-set conn-id key val ttl
          (lambda () (message "OK")))))
      ("DEL"
       (dbear-nosql-kv-delete conn-id args
        (lambda (count) (message "Deleted %d key(s)" count))))
      ("KEYS"
       (dbear-nosql-kv-scan conn-id (or (car args) "*")
        100 "0"
        (lambda (keys _cursor _has-more)
          (dbear-nosql-result-show-keys keys))))
      ("TTL"
       (dbear-nosql-kv-ttl conn-id (car args)
        (lambda (ttl)
          (message "TTL: %s" (cond ((= ttl -2) "Key does not exist")
                                   ((= ttl -1) "No expiration")
                                   (t (format "%d seconds" ttl)))))))
      ("EXPIRE"
       (unless (and (car args) (cadr args)
                    (string-match-p "\\`[0-9]+\\'" (cadr args)))
         (user-error "EXPIRE requires <key> <non-negative integer seconds>"))
       (dbear-nosql-kv-expire conn-id (car args)
        (string-to-number (cadr args))
        (lambda (success)
          (message (if success "OK" "Key not found")))))
      ("TYPE"
       (dbear-nosql-kv-type conn-id (car args)
        (lambda (type) (message "Type: %s" type))))
      ("EXISTS"
       (dbear-nosql-query--kv-raw conn-id "EXISTS" args
        (lambda (res)
          (message "EXISTS: %s" (if (alist-get 'data res) "1 (exists)" "0 (not found)")))))
      ("PERSIST"
       (dbear-nosql-query--kv-raw conn-id "PERSIST" args
        (lambda (res)
          (message (if (alist-get 'data res) "Timeout removed" "Key has no timeout or does not exist")))))
      ("RENAME"
       (dbear-nosql-query--kv-raw conn-id "RENAME" args
        (lambda (_res) (message "OK"))))
      ("DBSIZE"
       (dbear-nosql-query--kv-raw conn-id "DBSIZE" nil
        (lambda (res)
          (message "DBSIZE: %s" (alist-get 'data res)))))
      ("INFO"
       (dbear-nosql-query--kv-raw conn-id "INFO" args
        (lambda (res)
          (let ((buf (get-buffer-create "*DBear Redis INFO*")))
            (with-current-buffer buf
              (let ((inhibit-read-only t))
                (erase-buffer)
                (insert (or (alist-get 'data res) ""))
                (goto-char (point-min)))
              (special-mode))
            (pop-to-buffer buf)))))
      ("PING"
       (dbear-nosql-query--kv-raw conn-id "PING" nil
        (lambda (res)
          (message "PING: %s" (or (alist-get 'data res) "PONG")))))
      ;; Hash operations
      ("HGET"
       (dbear-nosql-query--kv-raw conn-id "HGET" args
        (lambda (res)
          (dbear-nosql-result-show-value (car args) (alist-get 'data res)))))
      ("HSET"
       (dbear-nosql-query--kv-raw conn-id "HSET" args
        (lambda (_res) (message "OK"))))
      ("HGETALL"
       (dbear-nosql-query--kv-raw conn-id "HGETALL" args
        (lambda (res)
          (dbear-nosql-result-show-value (car args) (alist-get 'data res)))))
      ("HDEL"
       (dbear-nosql-query--kv-raw conn-id "HDEL" args
        (lambda (res)
          (message "HDEL: %s field(s) removed" (or (alist-get 'data res) 0)))))
      ("HKEYS"
       (dbear-nosql-query--kv-raw conn-id "HKEYS" args
        (lambda (res)
          (dbear-nosql-result-show-keys (alist-get 'data res)))))
      ("HLEN"
       (dbear-nosql-query--kv-raw conn-id "HLEN" args
        (lambda (res)
          (message "HLEN: %s" (alist-get 'data res)))))
      ;; List operations
      ("LPUSH"
       (dbear-nosql-query--kv-raw conn-id "LPUSH" args
        (lambda (res) (message "List length: %s" (alist-get 'data res)))))
      ("RPUSH"
       (dbear-nosql-query--kv-raw conn-id "RPUSH" args
        (lambda (res) (message "List length: %s" (alist-get 'data res)))))
      ("LRANGE"
       (dbear-nosql-query--kv-raw conn-id "LRANGE" args
        (lambda (res)
          (dbear-nosql-result-show-value (car args) (alist-get 'data res)))))
      ("LPOP"
       (dbear-nosql-query--kv-raw conn-id "LPOP" args
        (lambda (res)
          (dbear-nosql-result-show-value (car args) (alist-get 'data res)))))
      ("RPOP"
       (dbear-nosql-query--kv-raw conn-id "RPOP" args
        (lambda (res)
          (dbear-nosql-result-show-value (car args) (alist-get 'data res)))))
      ("LLEN"
       (dbear-nosql-query--kv-raw conn-id "LLEN" args
        (lambda (res) (message "LLEN: %s" (alist-get 'data res)))))
      ;; Set operations
      ("SADD"
       (dbear-nosql-query--kv-raw conn-id "SADD" args
        (lambda (res) (message "SADD: %s element(s) added" (or (alist-get 'data res) 0)))))
      ("SMEMBERS"
       (dbear-nosql-query--kv-raw conn-id "SMEMBERS" args
        (lambda (res)
          (dbear-nosql-result-show-keys (alist-get 'data res)))))
      ("SREM"
       (dbear-nosql-query--kv-raw conn-id "SREM" args
        (lambda (res) (message "SREM: %s element(s) removed" (or (alist-get 'data res) 0)))))
      ("SCARD"
       (dbear-nosql-query--kv-raw conn-id "SCARD" args
        (lambda (res) (message "SCARD: %s" (alist-get 'data res)))))
      ("SISMEMBER"
       (dbear-nosql-query--kv-raw conn-id "SISMEMBER" args
        (lambda (res) (message "SISMEMBER: %s" (if (alist-get 'data res) "1 (member)" "0 (not member)")))))
      ;; Sorted set operations
      ("ZADD"
       (dbear-nosql-query--kv-raw conn-id "ZADD" args
        (lambda (res) (message "ZADD: %s element(s) added" (or (alist-get 'data res) 0)))))
      ("ZRANGE"
       (dbear-nosql-query--kv-raw conn-id "ZRANGE" args
        (lambda (res)
          (dbear-nosql-result-show-value (car args) (alist-get 'data res)))))
      ("ZREM"
       (dbear-nosql-query--kv-raw conn-id "ZREM" args
        (lambda (res) (message "ZREM: %s element(s) removed" (or (alist-get 'data res) 0)))))
      ("ZCARD"
       (dbear-nosql-query--kv-raw conn-id "ZCARD" args
        (lambda (res) (message "ZCARD: %s" (alist-get 'data res)))))
      ("ZSCORE"
       (dbear-nosql-query--kv-raw conn-id "ZSCORE" args
        (lambda (res) (message "ZSCORE: %s" (alist-get 'data res)))))
      ("ZRANK"
       (dbear-nosql-query--kv-raw conn-id "ZRANK" args
        (lambda (res) (message "ZRANK: %s" (alist-get 'data res)))))
      (_
       (message "Unknown command: %s. Use PING to test connection." cmd)))))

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
      (alist-get 'databases (alist-get 'data response)))))

(defun dbear-nosql-query--get-collections ()
  "Get list of collections synchronously."
  (when dbear-nosql-query--database
    (let ((response (dbear-core-request
                     "nosql_list_collections"
                     `((connectionId . ,dbear-nosql-query--connection-id)
                       (database . ,dbear-nosql-query--database))
                     :sync t)))
      (when (and response (equal (alist-get 'type response) "success"))
        (mapcar (lambda (c) (or (alist-get 'name c) c))
                (alist-get 'collections (alist-get 'data response)))))))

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
        (insert (propertize "  Strings\n" 'face 'italic))
        (insert "  GET key                   Get value\n")
        (insert "  SET key value             Set value\n")
        (insert "  DEL key [key ...]         Delete key(s)\n")
        (insert "  EXISTS key                Check if key exists\n")
        (insert "  RENAME key newkey         Rename a key\n")
        (insert "  TYPE key                  Get key type\n")
        (insert "  TTL key                   Get time-to-live\n")
        (insert "  EXPIRE key seconds        Set expiration\n")
        (insert "  PERSIST key               Remove expiration\n")
        (insert "  KEYS pattern              List matching keys\n")
        (insert "\n")
        (insert (propertize "  Hashes\n" 'face 'italic))
        (insert "  HGET key field            Get hash field\n")
        (insert "  HSET key field value      Set hash field\n")
        (insert "  HGETALL key               Get all fields+values\n")
        (insert "  HDEL key field            Delete hash field\n")
        (insert "  HKEYS key                 List hash fields\n")
        (insert "  HLEN key                  Hash field count\n")
        (insert "\n")
        (insert (propertize "  Lists\n" 'face 'italic))
        (insert "  LPUSH key value           Push to list head\n")
        (insert "  RPUSH key value           Push to list tail\n")
        (insert "  LRANGE key start stop     Get list range\n")
        (insert "  LPOP key                  Pop from list head\n")
        (insert "  RPOP key                  Pop from list tail\n")
        (insert "  LLEN key                  List length\n")
        (insert "\n")
        (insert (propertize "  Sets\n" 'face 'italic))
        (insert "  SADD key member           Add to set\n")
        (insert "  SMEMBERS key              Get all members\n")
        (insert "  SREM key member           Remove from set\n")
        (insert "  SCARD key                 Set cardinality\n")
        (insert "  SISMEMBER key member      Check membership\n")
        (insert "\n")
        (insert (propertize "  Sorted Sets\n" 'face 'italic))
        (insert "  ZADD key score member     Add with score\n")
        (insert "  ZRANGE key start stop     Get range\n")
        (insert "  ZREM key member           Remove member\n")
        (insert "  ZCARD key                 Sorted set size\n")
        (insert "  ZSCORE key member         Get member score\n")
        (insert "  ZRANK key member          Get member rank\n")
        (insert "\n")
        (insert (propertize "  Server\n" 'face 'italic))
        (insert "  DBSIZE                    Number of keys\n")
        (insert "  INFO [section]            Server info\n")
        (insert "  PING                      Test connection\n")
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
