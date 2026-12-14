;;; dbear-nosql-completion.el --- NoSQL Query Completion -*- lexical-binding: t; -*-

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'dbear-core)

;; Forward declarations for buffer-local variables from dbear-nosql-query
(defvar dbear-nosql-query--database)
(defvar dbear-nosql-query--collection)
(defvar dbear-nosql-query--connection-id)
(defvar dbear-nosql-query--category)

(defvar-local dbear-nosql-completion--schema-cache nil
  "Cached schema for the current collection.")

(defvar-local dbear-nosql-completion--schema-timestamp nil
  "Timestamp of the cached schema.")

(defconst dbear-nosql-completion--redis-commands
  '("GET" "SET" "DEL" "EXISTS" "RENAME" "TYPE" "TTL" "EXPIRE" "PERSIST" "KEYS"
    "HGET" "HSET" "HGETALL" "HDEL" "HKEYS" "HLEN"
    "LPUSH" "RPUSH" "LRANGE" "LPOP" "RPOP" "LLEN"
    "SADD" "SMEMBERS" "SREM" "SCARD" "SISMEMBER"
    "ZADD" "ZRANGE" "ZREM" "ZCARD" "ZSCORE" "ZRANK"
    "DBSIZE" "INFO" "PING")
  "Redis commands supported by the DBear KV query editor.")

(defconst dbear-nosql-completion--mql-operators
  '("$eq" "$ne" "$gt" "$gte" "$lt" "$lte" "$in" "$nin"
    "$and" "$or" "$not" "$nor"
    "$exists" "$type" "$regex" "$options"
    "$all" "$elemMatch" "$size"
    "$set" "$unset" "$inc" "$push" "$pull" "$addToSet" "$pop"
    "$match" "$group" "$project" "$sort" "$limit" "$skip"
    "$lookup" "$unwind" "$count" "$facet" "$bucket"
    "$sum" "$avg" "$min" "$max" "$first" "$last"
    "$concat" "$substr" "$toLower" "$toUpper" "$trim"
    "$dateToString" "$year" "$month" "$dayOfMonth"
    "$cond" "$ifNull" "$switch")
  "MongoDB Query Language operators.")

(defconst dbear-nosql-completion--mql-types
  '("double" "string" "object" "array" "binData" "objectId"
    "bool" "date" "null" "regex" "int" "timestamp" "long"
    "decimal" "minKey" "maxKey")
  "MongoDB BSON types for $type operator.")

(defun dbear-nosql-completion--fetch-schema (connection-id database collection callback)
  "Fetch schema for COLLECTION in DATABASE via CONNECTION-ID.
Call CALLBACK with the schema info."
  (dbear-core-request
   "nosql_mongo_infer_detailed_schema"
   `((connectionId . ,connection-id)
     (database . ,database)
     (collection . ,collection)
     (sampleSize . 100))
   :callback (lambda (response)
               (let ((payload (if (and (listp response) (assq 'data response))
                                  (alist-get 'data response)
                                response)))
                 (when callback
                   (funcall callback payload))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: schema fetch failed: %s" err))))

(defun dbear-nosql-completion--get-field-paths (schema-info)
  "Extract field paths from SCHEMA-INFO."
  (let* ((raw-fields (alist-get 'fields schema-info))
         (fields (if (vectorp raw-fields) (append raw-fields nil) raw-fields))
         (paths '()))
    (dolist (field fields)
      (let* ((path (if (stringp field) field (alist-get 'path field)))
             (raw-nested (and (listp field) (alist-get 'nestedFields field)))
             (nested (if (vectorp raw-nested) (append raw-nested nil) raw-nested)))
        (when path
          (push path paths)
          (dolist (nf nested)
            (let ((npath (if (stringp nf) nf (alist-get 'path nf))))
              (when npath
                (push (concat path "." npath) paths)))))))
    (nreverse paths)))

(defun dbear-nosql-completion--in-string-p ()
  "Check if point is inside a JSON string."
  (let ((state (syntax-ppss)))
    (nth 3 state)))

(defun dbear-nosql-completion--get-context ()
  "Determine completion context at point.
Returns one of: operator, field, type, value, or nil."
  (save-excursion
    (let ((start (point)))
      (skip-chars-backward "a-zA-Z0-9_.$")
      (let ((prefix (buffer-substring-no-properties (point) start)))
        (cond
         ((string-prefix-p "$" prefix) 'operator)
         ((looking-back "\"\\$type\"\\s-*:\\s-*\"?" (line-beginning-position)) 'type)
         ((looking-back "\"" (1- (point))) 'field)
         (t nil))))))

(defun dbear-nosql-completion--prefix-bounds ()
  "Get the bounds of the current completion prefix."
  (save-excursion
    (let ((end (point)))
      (skip-chars-backward "a-zA-Z0-9_.$")
      (cons (point) end))))

(defun dbear-nosql-completion--redis-at-point ()
  "Completion-at-point function for Redis KEY_VALUE queries.
Completes command names at the start of a line."
  (when (and (bound-and-true-p dbear-nosql-query--category)
             (equal dbear-nosql-query--category "KEY_VALUE"))
    (save-excursion
      (let ((end (point)))
        (skip-chars-backward "A-Za-z")
        (when (bolp)
          (list (point) end
                dbear-nosql-completion--redis-commands
                :exclusive 'no
                :annotation-function (lambda (_) " [Redis]")))))))

(defun dbear-nosql-completion-at-point ()
  "Completion-at-point function for MongoDB queries."
  (when (and (bound-and-true-p dbear-nosql-query--category)
             (equal dbear-nosql-query--category "DOCUMENT"))
    (let* ((bounds (dbear-nosql-completion--prefix-bounds))
           (start (car bounds))
           (end (cdr bounds))
           (_prefix (buffer-substring-no-properties start end))
           (context (dbear-nosql-completion--get-context)))
      (when context
        (list start end
              (pcase context
                ('operator dbear-nosql-completion--mql-operators)
                ('type dbear-nosql-completion--mql-types)
                ('field (or (dbear-nosql-completion--get-cached-fields) '()))
                (_ '()))
              :exclusive 'no
              :annotation-function
              (lambda (_candidate)
                (pcase context
                  ('operator " [MQL op]")
                  ('type " [BSON type]")
                  ('field " [field]")
                  (_ ""))))))))

(defun dbear-nosql-completion--get-cached-fields ()
  "Get cached field names for current collection."
  (when (and dbear-nosql-completion--schema-cache
             dbear-nosql-completion--schema-timestamp
             (< (- (float-time) dbear-nosql-completion--schema-timestamp) 300))
    (dbear-nosql-completion--get-field-paths dbear-nosql-completion--schema-cache)))

(defun dbear-nosql-completion-refresh-schema ()
  "Refresh the schema cache for the current collection."
  (interactive)
  (when (and (bound-and-true-p dbear-nosql-query--connection-id)
             (bound-and-true-p dbear-nosql-query--database)
             (bound-and-true-p dbear-nosql-query--collection))
    (message "Fetching schema for %s.%s..."
             dbear-nosql-query--database
             dbear-nosql-query--collection)
    (dbear-nosql-completion--fetch-schema
     dbear-nosql-query--connection-id
     dbear-nosql-query--database
     dbear-nosql-query--collection
     (lambda (schema)
       (setq dbear-nosql-completion--schema-cache schema)
       (setq dbear-nosql-completion--schema-timestamp (float-time))
       (message "Schema loaded: %d fields"
                (length (dbear-nosql-completion--get-field-paths schema)))))))

;;; Multi-Driver NoSQL Keyword/Operator Completions (MQL, Cypher, CQL, Redis-family)

(defconst dbear-nosql-completion--mongodb-operators
  '("$match" "$group" "$project" "$sort" "$limit" "$skip" "$unwind" "$lookup"
    "$addFields" "$count" "$facet" "$bucket" "$merge" "$out"
    "$eq" "$ne" "$gt" "$gte" "$lt" "$lte" "$in" "$nin" "$and" "$or" "$not" "$nor"
    "$exists" "$type" "$regex" "$elemMatch" "$size" "$all"
    "$set" "$unset" "$inc" "$push" "$pull" "$addToSet" "$sum" "$avg" "$min" "$max")
  "MongoDB MQL query and aggregation pipeline operators.")

(defconst dbear-nosql-completion--cypher-keywords
  '("MATCH" "OPTIONAL MATCH" "WHERE" "RETURN" "WITH" "UNWIND" "CREATE" "MERGE"
    "ON CREATE SET" "ON MATCH SET" "SET" "REMOVE" "DELETE" "DETACH DELETE"
    "ORDER BY" "SKIP" "LIMIT" "DISTINCT" "AS" "AND" "OR" "NOT" "IN" "CONTAINS"
    "STARTS WITH" "ENDS WITH" "IS NULL" "IS NOT NULL" "COUNT" "COLLECT"
    "SHORTESTPATH" "ALLSHORTESTPATHS" "EXPLAIN" "PROFILE" "CALL")
  "Neo4j Cypher query language keywords and functions.")

(defconst dbear-nosql-completion--cql-keywords
  '("SELECT" "FROM" "WHERE" "INSERT INTO" "VALUES" "UPDATE" "SET" "DELETE"
    "ALLOW FILTERING" "USING TTL" "USING TIMESTAMP" "IF NOT EXISTS" "IF EXISTS"
    "CREATE KEYSPACE" "CREATE TABLE" "PRIMARY KEY" "WITH CLUSTERING ORDER BY"
    "TOKEN" "WRITETIME" "TTL" "JSON" "LIMIT" "PER PARTITION LIMIT" "BATCH")
  "Cassandra and ScyllaDB CQL keywords.")

(defun dbear-nosql-completion-candidates-for-driver (driver)
  "Return NoSQL query completion candidates list for DRIVER."
  (let ((d (downcase (or driver ""))))
    (cond
     ((member d '("redis" "valkey" "dragonfly" "keydb" "garnet" "kvrocks"))
      dbear-nosql-completion--redis-commands)
     ((member d '("mongodb" "datastax"))
      dbear-nosql-completion--mongodb-operators)
     ((equal d "neo4j")
      dbear-nosql-completion--cypher-keywords)
     ((member d '("cassandra" "scylladb"))
      dbear-nosql-completion--cql-keywords)
     (t nil))))

(defun dbear-nosql-completion--driver-at-point ()
  "Completion at point for driver-specific ops, Graph (Cypher), and CQL."
  (let* ((driver (and (boundp 'dbear-nosql-query--driver) dbear-nosql-query--driver))
         (cat (and (boundp 'dbear-nosql-query--category) dbear-nosql-query--category))
         (candidates
          (or (and driver (dbear-nosql-completion-candidates-for-driver driver))
              (cond
               ((equal cat "GRAPH") dbear-nosql-completion--cypher-keywords)
               ((equal cat "WIDE_COLUMN") dbear-nosql-completion--cql-keywords)
               ((equal cat "DOCUMENT") dbear-nosql-completion--mongodb-operators)
               (t nil)))))
    (when candidates
      (let ((bounds (bounds-of-thing-at-point 'symbol)))
        (when bounds
          (list (car bounds) (cdr bounds) candidates
                :exclusive 'no
                :annotation-function
                (lambda (_)
                  (cond
                   ((equal cat "GRAPH") " Cypher")
                   ((equal cat "WIDE_COLUMN") " CQL")
                   ((equal cat "KEY_VALUE") " KV")
                   (t " NoSQL")))))))))

(defun dbear-nosql-completion-setup ()
  "Set up completion for NoSQL query buffers."
  (add-hook 'completion-at-point-functions
            #'dbear-nosql-completion--redis-at-point nil t)
  (add-hook 'completion-at-point-functions
            #'dbear-nosql-completion--driver-at-point nil t)
  (add-hook 'completion-at-point-functions
            #'dbear-nosql-completion-at-point nil t))

(provide 'dbear-nosql-completion)

;;; dbear-nosql-completion.el ends here
