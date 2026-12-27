;;; dbear-nosql.el --- DBear NoSQL Database Support -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, nosql, mongodb, redis

;;; Commentary:
;;
;; This file implements NoSQL database support for DBear.
;; Supported database types:
;; - Document stores (MongoDB, Firestore, CouchDB)
;; - Key-value stores (Redis, Valkey, KeyDB)
;; - Graph databases (Neo4j, TinkerPop)
;; - Vector databases (Milvus, Pinecone, Qdrant)

;;; Code:

(require 'cl-lib)
(require 'eieio)
(require 'json)
(require 'dbear-core)
(require 'dbear-faces)
(require 'dbear-safety)

(declare-function dbear-nosql-connect-form-open "dbear-nosql-connect-form")

;;; Customization

(defgroup dbear-nosql nil
  "DBear NoSQL database settings."
  :group 'dbear
  :prefix "dbear-nosql-")

(defcustom dbear-nosql-default-limit 100
  "Default limit for document queries."
  :type 'integer
  :group 'dbear-nosql)

(defcustom dbear-nosql-json-pretty-print t
  "Whether to pretty-print JSON documents."
  :type 'boolean
  :group 'dbear-nosql)

;;; NoSQL Categories

(defconst dbear-nosql-categories
  '((document . "Document Store")
    (key-value . "Key-Value Store")
    (wide-column . "Wide-Column Store")
    (graph . "Graph Database")
    (vector . "Vector Database")
    (time-series . "Time-Series Database")
    (search . "Search Engine"))
  "NoSQL database categories.")

;;; Data Structures

(cl-defstruct (dbear-nosql-driver
               (:constructor dbear-nosql-driver-create))
  "NoSQL driver information."
  id name category available default-port url-template)

(cl-defstruct (dbear-nosql-connection
               (:constructor dbear-nosql-connection-create))
  "NoSQL connection information."
  id driver category host port state connected-at)

(cl-defstruct (dbear-nosql-collection
               (:constructor dbear-nosql-collection-create))
  "Collection/bucket information."
  name type document-count size-bytes)

(cl-defstruct (dbear-nosql-document
               (:constructor dbear-nosql-document-create))
  "Document with ID and JSON content."
  id json)

;;; Connection Management

(defvar dbear-nosql--connections (make-hash-table :test 'equal)
  "Hash table of active NoSQL connections.")

(defun dbear-nosql--read-only-p (connection-id)
  "Return non-nil if safety guards CONNECTION-ID against writes."
  (and dbear-safety-enabled
       (plist-get (dbear-safety-get-profile connection-id) :read-only)))

(defun dbear-nosql--ensure-writable (connection-id)
  "Reject mutations on CONNECTION-ID when its read-only guard is active."
  (when (dbear-nosql--read-only-p connection-id)
    (user-error "Connection %s is read-only" connection-id)))

(defun dbear-nosql--check-raw-read (connection-id query language)
  "Restrict read-only CONNECTION-ID to simple reads in QUERY's LANGUAGE.
This conservative token check also rejects ambiguous literals and comments.
It is not a parser or a substitute for database permissions."
  (when (dbear-nosql--read-only-p connection-id)
    (let* ((text (and (stringp query) (string-remove-suffix ";" (string-trim query))))
           (words (and text (split-string (upcase text) "[^A-Z0-9_]+" t))))
      (unless (and words (string-match-p "\\`[a-zA-Z]" text)
                   (not (cl-some (lambda (marker) (string-search marker text))
                                 '(";" "//" "/*" "\\")))
                   (pcase language
                     ('cypher (and (member (car words) '("MATCH" "OPTIONAL" "RETURN" "WITH" "UNWIND"))
                                   (member "RETURN" words)))
                     ('cql (and (equal (car words) "SELECT") (not (string-search "--" text)))))
                   (not (cl-intersection
                         words '("CREATE" "INSERT" "MERGE" "SET" "DELETE" "REMOVE" "UPDATE"
                                 "DROP" "TRUNCATE" "ALTER" "GRANT" "REVOKE" "CALL" "APOC"
                                 "FOREACH" "LOAD" "INTO" "BATCH" "UNION")
                         :test #'equal)))
        (user-error "Read-only connection %s permits only simple %s reads" connection-id language)))))

(defun dbear-nosql--read-pipeline-p (pipeline)
  "Accept only known read stages and reject nested writes in JSON PIPELINE."
  (let ((stages (and (stringp pipeline)
                     (condition-case nil (json-parse-string pipeline)
                       (json-parse-error nil)))))
    (cl-labels ((safe (value)
                  (cond
                   ((hash-table-p value)
                    (cl-every (lambda (key)
                                (and (not (member key '("$out" "$merge" "$function"
                                                        "$accumulator" "$where")))
                                     (safe (gethash key value))))
                              (hash-table-keys value)))
                   ((vectorp value) (cl-every #'safe value))
                   (t t))))
      (and (vectorp stages)
           (cl-every (lambda (stage)
                       (and (hash-table-p stage) (= 1 (hash-table-count stage))
                            (member (car (hash-table-keys stage))
                                    '("$match" "$project" "$group" "$sort" "$limit" "$skip"
                                      "$count" "$unwind" "$lookup" "$facet" "$sample"
                                      "$addFields" "$set" "$unset" "$sortByCount" "$replaceRoot"))
                            (safe stage)))
                     stages)))))

(defun dbear-nosql--unwrap (response)
  "Unwrap Rust `((type . \"success\") (data . PAYLOAD))' envelope if present."
  (if (and (listp response) (assq 'data response))
      (alist-get 'data response)
    response))

(defun dbear-nosql-list-drivers (&optional callback)
  "List available NoSQL drivers.
If CALLBACK is provided, call it with the list of drivers."
  (dbear-core-request
   "nosql_list_drivers"
   nil
   :callback (lambda (response)
               (let* ((payload (dbear-nosql--unwrap response))
                      (raw (cond
                            ((and (listp payload) (assq 'drivers payload))
                             (alist-get 'drivers payload))
                            ((vectorp payload) (append payload nil))
                            (t payload)))
                      (drivers (mapcar #'dbear-nosql--parse-driver
                                       (if (vectorp raw) (append raw nil) raw))))
                 (when callback
                   (funcall callback drivers))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_list_drivers failed: %s" err))))

(defun dbear-nosql--parse-driver (data)
  "Parse driver DATA into a `dbear-nosql-driver' struct."
  (dbear-nosql-driver-create
   :id (alist-get 'id data)
   :name (alist-get 'name data)
   :category (alist-get 'category data)
   :available (alist-get 'available data)
   :default-port (or (alist-get 'default_port data) (alist-get 'defaultPort data))
   :url-template (or (alist-get 'url_template data) (alist-get 'urlTemplate data))))

(defun dbear-nosql-connect (driver url &optional user password properties callback)
  "Connect to a NoSQL database.
DRIVER is the driver ID (e.g., \"mongodb\", \"redis\").
URL is the connection URL.
USER and PASSWORD are optional credentials.
PROPERTIES is an alist of additional connection properties.
CALLBACK is called with the connection info on success."
  (let ((connection-id (format "nosql-%s" (md5 (format "%s%s%s%d" driver url (format-time-string "%s.%N") (random 1000000))))))
    (dbear-core-request
     "nosql_connect"
     `((connectionId . ,connection-id)
       (driver . ,driver)
       (url . ,url)
       (user . ,(or user ""))
       (password . ,(or password ""))
       (properties . ,(or properties '())))
     :callback (lambda (response)
                 (let* ((conn (dbear-nosql--parse-connection (dbear-nosql--unwrap response)))
                        (actual-id (or (dbear-nosql-connection-id conn) connection-id)))
                   (puthash actual-id conn dbear-nosql--connections)
                   (message "Connected to %s" (dbear-nosql-connection-driver conn))
                   (when callback
                     (funcall callback conn))))
     :error-callback (lambda (err)
                       (message "DBear NoSQL: nosql_connect failed: %s" err)))))

(defun dbear-nosql--parse-connection (data)
  "Parse connection DATA into a `dbear-nosql-connection' struct."
  (dbear-nosql-connection-create
   :id (or (alist-get 'connection_id data) (alist-get 'connectionId data))
   :driver (alist-get 'driver data)
   :category (alist-get 'category data)
   :host (alist-get 'host data)
   :port (alist-get 'port data)
   :state (alist-get 'state data)
   :connected-at (or (alist-get 'connected_at data) (alist-get 'connectedAt data))))

(defun dbear-nosql-disconnect (connection-id &optional callback)
  "Disconnect from a NoSQL database.
CONNECTION-ID is the connection identifier.
CALLBACK is called on success."
  (dbear-core-request
   "nosql_disconnect"
   `((connectionId . ,connection-id))
   :callback (lambda (_response)
               (remhash connection-id dbear-nosql--connections)
               (message "Disconnected from NoSQL database")
               (when callback
                 (funcall callback)))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_disconnect failed: %s" err))))

(defun dbear-nosql-ping (connection-id &optional callback)
  "Ping a NoSQL connection to check if it's alive.
CONNECTION-ID is the connection identifier.
CALLBACK is called with t on success, nil on failure."
  (dbear-core-request
   "nosql_ping"
   `((connectionId . ,connection-id))
   :callback (lambda (_response)
               (when callback
                 (funcall callback t)))
   :error-callback (lambda (_err)
                     (when callback
                       (funcall callback nil)))))

;;; Document Store Operations

(defun dbear-nosql-list-databases (connection-id &optional callback)
  "List databases in a document store.
CONNECTION-ID is the connection identifier.
CALLBACK is called with the list of database names."
  (dbear-core-request
   "nosql_list_databases"
   `((connectionId . ,connection-id))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (dbs (if (and (listp resp) (assq 'databases resp))
                               (alist-get 'databases resp)
                             resp)))
                 (when callback
                   (funcall callback (if (vectorp dbs) (append dbs nil) dbs)))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_list_databases failed: %s" err))))

(defun dbear-nosql-list-collections (connection-id database &optional callback)
  "List collections in a database.
CONNECTION-ID is the connection identifier.
DATABASE is the database name.
CALLBACK is called with the list of collections."
  (dbear-core-request
   "nosql_list_collections"
   `((connectionId . ,connection-id)
     (database . ,database))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (raw (or (and (listp resp) (alist-get 'collections resp))
                               resp))
                      (items (if (vectorp raw) (append raw nil) raw))
                      (collections (mapcar #'dbear-nosql--parse-collection items)))
                 (when callback
                   (funcall callback collections))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_list_collections failed: %s" err))))

(defun dbear-nosql--parse-collection (data)
  "Parse collection DATA into a `dbear-nosql-collection' struct."
  (dbear-nosql-collection-create
   :name (alist-get 'name data)
   :type (alist-get 'type data)
   :document-count (alist-get 'documentCount data)
   :size-bytes (alist-get 'sizeBytes data)))

(defun dbear-nosql-find (connection-id database collection
                                       &optional filter projection skip limit callback error-callback)
  "Find documents in a collection.
CONNECTION-ID is the connection identifier.
DATABASE is the database name.
COLLECTION is the collection name.
FILTER is a JSON string for filtering documents.
PROJECTION is a JSON string for field projection.
SKIP is the number of documents to skip.
LIMIT is the maximum number of documents to return.
CALLBACK is called with the result."
  (dbear-core-request
   "nosql_document_find"
   `((connectionId . ,connection-id)
     (database . ,database)
     (collection . ,collection)
     (filter . ,(or filter "{}"))
     (projection . ,projection)
     (skip . ,(or skip 0))
     (limit . ,(or limit dbear-nosql-default-limit)))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (raw-docs (alist-get 'documents resp))
                      (documents (mapcar #'dbear-nosql--parse-document
                                         (if (vectorp raw-docs) (append raw-docs nil) raw-docs)))
                      (total-count (or (alist-get 'totalCount resp) (alist-get 'total_count resp) 0))
                      (has-more (or (eq (alist-get 'hasMore resp) t)
                                    (eq (alist-get 'has_more resp) t))))
                 (when callback
                   (funcall callback documents total-count has-more))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_document_find failed: %s" err)
                     (when error-callback
                       (funcall error-callback err)))))

(defun dbear-nosql--parse-document (data)
  "Parse document DATA into a `dbear-nosql-document' struct."
  (dbear-nosql-document-create
   :id (alist-get 'id data)
   :json (alist-get 'json data)))

(defun dbear-nosql-insert (connection-id database collection documents &optional callback)
  "Insert documents into a collection.
CONNECTION-ID is the connection identifier.
DATABASE is the database name.
COLLECTION is the collection name.
DOCUMENTS is a list of JSON strings.
CALLBACK is called with the insert result."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_document_insert"
   `((connectionId . ,connection-id)
     (database . ,database)
     (collection . ,collection)
     (documents . ,(vconcat (if (listp documents) documents (list documents)))))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (inserted-count (or (alist-get 'insertedCount resp) (alist-get 'inserted_count resp) 0))
                      (inserted-ids (or (alist-get 'insertedIds resp) (alist-get 'inserted_ids resp))))
                 (message "Inserted %d document(s)" inserted-count)
                 (when callback
                   (funcall callback inserted-count inserted-ids))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_document_insert failed: %s" err))))

(defun dbear-nosql-update (connection-id database collection filter update
                                         &optional multi callback)
  "Update documents in a collection.
CONNECTION-ID is the connection identifier.
DATABASE is the database name.
COLLECTION is the collection name.
FILTER is a JSON string for matching documents.
UPDATE is a JSON string with update operations.
MULTI if non-nil, update all matching documents.
CALLBACK is called with the update result."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_document_update"
   `((connectionId . ,connection-id)
     (database . ,database)
     (collection . ,collection)
     (filter . ,filter)
     (update . ,update)
     (multi . ,(if multi t :false)))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (matched-count (or (alist-get 'matchedCount resp) (alist-get 'matched_count resp) 0))
                      (modified-count (or (alist-get 'modifiedCount resp) (alist-get 'modified_count resp) 0)))
                 (message "Updated %d of %d document(s)" modified-count matched-count)
                 (when callback
                   (funcall callback matched-count modified-count))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_document_update failed: %s" err))))

(defun dbear-nosql-delete (connection-id database collection filter
                                         &optional multi callback)
  "Delete documents from a collection.
CONNECTION-ID is the connection identifier.
DATABASE is the database name.
COLLECTION is the collection name.
FILTER is a JSON string for matching documents.
MULTI if non-nil, delete all matching documents.
CALLBACK is called with the delete result."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_document_delete"
   `((connectionId . ,connection-id)
     (database . ,database)
     (collection . ,collection)
     (filter . ,filter)
     (multi . ,(if multi t :false)))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (deleted-count (or (alist-get 'deletedCount resp)
                                         (alist-get 'deleted_count resp) 0)))
                 (message "Deleted %d document(s)" deleted-count)
                 (when callback
                   (funcall callback deleted-count))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_document_delete failed: %s" err))))

(defun dbear-nosql-aggregate (connection-id database collection pipeline &optional callback)
  "Run an aggregation PIPELINE on COLLECTION in DATABASE.
PIPELINE should be a JSON string representing the aggregation stages array."
  (when (and (dbear-nosql--read-only-p connection-id)
             (not (dbear-nosql--read-pipeline-p pipeline)))
    (user-error "Read-only connection %s requires a read-only aggregation pipeline" connection-id))
  (dbear-core-request
   "nosql_document_aggregate"
   `((connectionId . ,connection-id)
     (database . ,database)
     (collection . ,collection)
     (pipeline . ,pipeline))
   :callback (lambda (response)
               (let ((data (alist-get 'data response)))
                 (when callback
                   (funcall callback data))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: aggregation failed: %s" err))))

(defun dbear-nosql-list-indexes (connection-id database collection &optional callback)
  "List indexes on COLLECTION in DATABASE."
  (dbear-core-request
   "nosql_list_indexes"
   `((connectionId . ,connection-id)
     (database . ,database)
     (collection . ,collection))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (items (if (and (listp resp) (assq 'indexes resp))
                                 (alist-get 'indexes resp)
                               resp)))
                 (when callback
                   (funcall callback (if (vectorp items) (append items nil) items)))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: list indexes failed: %s" err))))

;;; Key-Value Store Operations

(defun dbear-nosql-kv-get (connection-id key &optional callback)
  "Get a value from a key-value store.
CONNECTION-ID is the connection identifier.
KEY is the key to retrieve.
CALLBACK is called with the value."
  (dbear-core-request
   "nosql_kv_get"
   `((connectionId . ,connection-id)
     (key . ,key))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (value (alist-get 'value resp)))
                 (when callback
                   (funcall callback value))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_kv_get failed: %s" err))))

(defun dbear-nosql-kv-set (connection-id key value &optional ttl callback)
  "Set a value in a key-value store.
CONNECTION-ID is the connection identifier.
KEY is the key to set.
VALUE is the value to store.
TTL is an optional positive duration in seconds.  The bridge also accepts
-3 for create-only and -2 for updates to existing strings preserving expiry.
CALLBACK is called on success."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_kv_set"
   `((connectionId . ,connection-id)
     (key . ,key)
     (value . ,value)
     ,@(when ttl `((ttlSeconds . ,ttl))))
   :callback (lambda (_response)
               (message "Set key: %s" key)
               (when callback
                 (funcall callback)))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_kv_set failed: %s" err))))

(defun dbear-nosql-kv-delete (connection-id keys &optional callback)
  "Delete keys from a key-value store.
CONNECTION-ID is the connection identifier.
KEYS is a list of keys to delete.
CALLBACK is called with the number of deleted keys."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_kv_delete"
   `((connectionId . ,connection-id)
     (keys . ,(vconcat (if (listp keys) keys (list keys)))))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (deleted-count (if (numberp resp) resp
                                       (or (alist-get 'deleted resp)
                                           (alist-get 'deletedCount resp) 0))))
                 (message "Deleted %d key(s)" deleted-count)
                 (when callback
                   (funcall callback deleted-count))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_kv_delete failed: %s" err))))

(defun dbear-nosql-kv-scan (connection-id pattern &optional count cursor callback)
  "Scan keys in a key-value store.
CONNECTION-ID is the connection identifier.
PATTERN is the key pattern to match (e.g., \"user:*\").
COUNT is the approximate number of keys to return per scan.
CURSOR is the cursor for pagination (default \"0\").
CALLBACK is called with keys, next cursor, and has-more flag."
  (dbear-core-request
   "nosql_kv_scan"
   `((connectionId . ,connection-id)
     (pattern . ,pattern)
     (count . ,(or count 100))
     (cursor . ,(or cursor "0")))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (raw-keys (alist-get 'keys resp))
                      (keys (if (vectorp raw-keys) (append raw-keys nil) raw-keys))
                      (next-cursor (alist-get 'cursor resp))
                      (raw-more (or (alist-get 'hasMore resp) (alist-get 'has_more resp)))
                      (has-more (and (eq raw-more t)
                                     (not (equal next-cursor "0")))))
                 (when callback
                   (funcall callback keys next-cursor has-more))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_kv_scan failed: %s" err))))

(defun dbear-nosql-kv-ttl (connection-id key &optional callback)
  "Get the TTL of a key.
CONNECTION-ID is the connection identifier.
KEY is the key to check.
CALLBACK is called with the TTL in seconds (-1 if no TTL, -2 if missing)."
  (dbear-core-request
   "nosql_kv_ttl"
   `((connectionId . ,connection-id)
     (key . ,key))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (ttl-val (if (numberp resp) resp (or (alist-get 'ttl resp) -1))))
                 (when callback
                   (funcall callback ttl-val))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_kv_ttl failed: %s" err))))

(defun dbear-nosql-kv-expire (connection-id key seconds &optional callback)
  "Set expiration on a key.
CONNECTION-ID is the connection identifier.
KEY is the key to expire.
SECONDS is the TTL in seconds.
CALLBACK is called with t on success."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_kv_expire"
   `((connectionId . ,connection-id)
     (key . ,key)
     (seconds . ,seconds))
   :callback (lambda (response)
               (let ((resp (dbear-nosql--unwrap response)))
                 (when callback
                   (funcall callback resp))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_kv_expire failed: %s" err))))

(defun dbear-nosql-kv-type (connection-id key &optional callback)
  "Get the type of a key.
CONNECTION-ID is the connection identifier.
KEY is the key to check.
CALLBACK is called with the type string."
  (dbear-core-request
   "nosql_kv_type"
   `((connectionId . ,connection-id)
     (key . ,key))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (val (if (stringp resp) resp (or (alist-get 'type resp) resp))))
                 (when callback
                   (funcall callback val))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_kv_type failed: %s" err))))

;;; Graph Database Operations

(cl-defstruct (dbear-nosql-graph-node
               (:constructor dbear-nosql-graph-node-create))
  "Graph node."
  id labels properties)

(cl-defstruct (dbear-nosql-graph-relationship
               (:constructor dbear-nosql-graph-relationship-create))
  "Graph relationship."
  id type start-node-id end-node-id properties)

(cl-defstruct (dbear-nosql-graph-result
               (:constructor dbear-nosql-graph-result-create))
  "Graph query result."
  records keys total-count)

(defun dbear-nosql-graph-query (connection-id query &optional parameters callback)
  "Execute a Cypher query on a graph database.
CONNECTION-ID is the connection identifier.
QUERY is the Cypher query string.
PARAMETERS is an optional alist of query parameters.
CALLBACK is called with the result."
  (dbear-nosql--check-raw-read connection-id query 'cypher)
  (dbear-core-request
   "nosql_graph_query"
   `((connectionId . ,connection-id)
     (query . ,query)
     (parameters . ,(json-encode (or parameters '()))))
   :callback (lambda (response)
               (let ((result (dbear-nosql--parse-graph-result (dbear-nosql--unwrap response))))
                 (when callback
                   (funcall callback result))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_query failed: %s" err))))

(defun dbear-nosql--parse-graph-result (data)
  "Parse graph result DATA."
  (let* ((raw-recs (alist-get 'records data))
         (rec-list (if (vectorp raw-recs) (append raw-recs nil) raw-recs))
         (raw-keys (alist-get 'keys data)))
    (dbear-nosql-graph-result-create
     :records (mapcar (lambda (r)
                        (if (stringp r)
                            (json-parse-string r
                                               :object-type 'hash-table
                                               :array-type 'array
                                               :null-object :null
                                               :false-object :false)
                          r))
                      rec-list)
     :keys (if (vectorp raw-keys) (append raw-keys nil) raw-keys)
     :total-count (or (alist-get 'totalCount data) (alist-get 'total_count data) 0))))

(defun dbear-nosql-graph-list-labels (connection-id &optional callback)
  "List all node labels in the graph.
CONNECTION-ID is the connection identifier.
CALLBACK is called with the list of labels."
  (dbear-core-request
   "nosql_graph_list_labels"
   `((connectionId . ,connection-id))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (items (or (and (listp resp) (assq 'labels resp) (alist-get 'labels resp)) resp)))
                 (when callback
                   (funcall callback (if (vectorp items) (append items nil) items)))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_list_labels failed: %s" err))))

(defun dbear-nosql-graph-list-relationship-types (connection-id &optional callback)
  "List all relationship types in the graph.
CONNECTION-ID is the connection identifier.
CALLBACK is called with the list of types."
  (dbear-core-request
   "nosql_graph_list_relationship_types"
   `((connectionId . ,connection-id))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (items (or (and (listp resp) (assq 'types resp) (alist-get 'types resp)) resp)))
                 (when callback
                   (funcall callback (if (vectorp items) (append items nil) items)))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_list_relationship_types failed: %s" err))))

(defun dbear-nosql-graph-list-property-keys (connection-id &optional callback)
  "List all property keys in the graph.
CONNECTION-ID is the connection identifier.
CALLBACK is called with the list of property keys."
  (dbear-core-request
   "nosql_graph_list_property_keys"
   `((connectionId . ,connection-id))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (items (or (and (listp resp) (assq 'keys resp) (alist-get 'keys resp)) resp)))
                 (when callback
                   (funcall callback (if (vectorp items) (append items nil) items)))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_list_property_keys failed: %s" err))))

(defun dbear-nosql-graph-create-node (connection-id labels properties &optional callback)
  "Create a node in the graph.
CONNECTION-ID is the connection identifier.
LABELS is a list of label strings.
PROPERTIES is an alist of properties.
CALLBACK is called with the created node."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_graph_create_node"
   `((connectionId . ,connection-id)
     (labels . ,(vconcat labels))
     (properties . ,(json-encode properties)))
   :callback (lambda (response)
               (let ((node (dbear-nosql--parse-graph-node (dbear-nosql--unwrap response))))
                 (when callback
                   (funcall callback node))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_create_node failed: %s" err))))

(defun dbear-nosql--parse-graph-node (data)
  "Parse graph node DATA."
  (dbear-nosql-graph-node-create
   :id (alist-get 'id data)
   :labels (alist-get 'labels data)
   :properties (when-let* ((props (alist-get 'properties data)))
                 (json-read-from-string props))))

(defun dbear-nosql-graph-create-relationship (connection-id start-node-id end-node-id
                                                            type properties &optional callback)
  "Create a relationship in the graph.
CONNECTION-ID is the connection identifier.
START-NODE-ID is the source node ID.
END-NODE-ID is the target node ID.
TYPE is the relationship type.
PROPERTIES is an alist of properties.
CALLBACK is called with the created relationship."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_graph_create_relationship"
   `((connectionId . ,connection-id)
     (startNodeId . ,start-node-id)
     (endNodeId . ,end-node-id)
     (relType . ,type)
     (properties . ,(json-encode properties)))
   :callback (lambda (response)
               (let ((rel (dbear-nosql--parse-graph-relationship (dbear-nosql--unwrap response))))
                 (when callback
                   (funcall callback rel))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_create_relationship failed: %s" err))))

(defun dbear-nosql--parse-graph-relationship (data)
  "Parse graph relationship DATA."
  (dbear-nosql-graph-relationship-create
   :id (alist-get 'id data)
   :type (alist-get 'type data)
   :start-node-id (alist-get 'startNodeId data)
   :end-node-id (alist-get 'endNodeId data)
   :properties (when-let* ((props (alist-get 'properties data)))
                 (json-read-from-string props))))

(defun dbear-nosql-graph-get-node (connection-id node-id &optional callback)
  "Get a node by ID.
CONNECTION-ID is the connection identifier.
NODE-ID is the node ID.
CALLBACK is called with the node."
  (dbear-core-request
   "nosql_graph_get_node"
   `((connectionId . ,connection-id)
     (nodeId . ,node-id))
   :callback (lambda (response)
               (let ((resp (dbear-nosql--unwrap response)))
                 (when callback
                   (funcall callback (when resp (dbear-nosql--parse-graph-node resp))))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_get_node failed: %s" err))))

(defun dbear-nosql-graph-update-node (connection-id node-id properties &optional callback)
  "Update a node's properties.
CONNECTION-ID is the connection identifier.
NODE-ID is the node ID.
PROPERTIES is an alist of properties to update.
CALLBACK is called with the updated node."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_graph_update_node"
   `((connectionId . ,connection-id)
     (nodeId . ,node-id)
     (properties . ,(json-encode properties)))
   :callback (lambda (response)
               (let ((node (dbear-nosql--parse-graph-node (dbear-nosql--unwrap response))))
                 (when callback
                   (funcall callback node))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_update_node failed: %s" err))))

(defun dbear-nosql-graph-update-relationship (connection-id relationship-id properties
                                                            &optional callback)
  "Update a relationship's properties.
CONNECTION-ID is the connection identifier.
RELATIONSHIP-ID is the relationship ID.
PROPERTIES is an alist of properties to update.
CALLBACK is called with the updated relationship."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_graph_update_relationship"
   `((connectionId . ,connection-id)
     (relationshipId . ,relationship-id)
     (properties . ,(json-encode properties)))
   :callback (lambda (response)
               (let ((rel (dbear-nosql--parse-graph-relationship (dbear-nosql--unwrap response))))
                 (when callback
                   (funcall callback rel))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_update_relationship failed: %s" err))))

(defun dbear-nosql-graph-delete-node (connection-id node-id &optional callback)
  "Delete a node.
CONNECTION-ID is the connection identifier.
NODE-ID is the node ID.
CALLBACK is called on success."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_graph_delete_node"
   `((connectionId . ,connection-id)
     (nodeId . ,node-id))
   :callback (lambda (_response)
               (message "Node deleted: %s" node-id)
               (when callback
                 (funcall callback)))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_delete_node failed: %s" err))))

(defun dbear-nosql-graph-delete-relationship (connection-id relationship-id &optional callback)
  "Delete a relationship.
CONNECTION-ID is the connection identifier.
RELATIONSHIP-ID is the relationship ID.
CALLBACK is called on success."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_graph_delete_relationship"
   `((connectionId . ,connection-id)
     (relationshipId . ,relationship-id))
   :callback (lambda (_response)
               (message "Relationship deleted: %s" relationship-id)
               (when callback
                 (funcall callback)))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_delete_relationship failed: %s" err))))

(defun dbear-nosql-graph-count-nodes (connection-id &optional label callback)
  "Count nodes in the graph.
CONNECTION-ID is the connection identifier.
LABEL is an optional label to filter by.
CALLBACK is called with the count."
  (dbear-core-request
   "nosql_graph_count_nodes"
   `((connectionId . ,connection-id)
     (label . ,(or label "")))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (cnt (if (numberp resp) resp (or (alist-get 'count resp) 0))))
                 (when callback
                   (funcall callback cnt))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_count_nodes failed: %s" err))))

(defun dbear-nosql-graph-count-relationships (connection-id &optional type callback)
  "Count relationships in the graph.
CONNECTION-ID is the connection identifier.
TYPE is an optional relationship type to filter by.
CALLBACK is called with the count."
  (dbear-core-request
   "nosql_graph_count_relationships"
   `((connectionId . ,connection-id)
     (relType . ,(or type "")))
   :callback (lambda (response)
               (let* ((resp (dbear-nosql--unwrap response))
                      (cnt (if (numberp resp) resp (or (alist-get 'count resp) 0))))
                 (when callback
                   (funcall callback cnt))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: nosql_graph_count_relationships failed: %s" err))))

;;; UI Helpers

(defun dbear-nosql-format-json (json-string)
  "Format JSON-STRING for display."
  (if dbear-nosql-json-pretty-print
      (with-temp-buffer
        (insert json-string)
        (json-pretty-print-buffer)
        (buffer-string))
    json-string))

(defun dbear-nosql-format-size (bytes)
  "Format BYTES as human-readable size."
  (cond
   ((< bytes 1024) (format "%d B" bytes))
   ((< bytes (* 1024 1024)) (format "%.1f KB" (/ bytes 1024.0)))
   ((< bytes (* 1024 1024 1024)) (format "%.1f MB" (/ bytes (* 1024.0 1024))))
   (t (format "%.1f GB" (/ bytes (* 1024.0 1024 1024))))))

;;; Vector Database Operations

(defun dbear-nosql-vector-list-collections (connection-id &optional callback)
  "List vector collections for CONNECTION-ID.
CALLBACK is called with the list of collection alists."
  (dbear-core-request
   "nosql_vector_list_collections"
   `((connectionId . ,connection-id))
   :callback (lambda (response)
               (when callback
                 (funcall callback (alist-get 'collections (alist-get 'data response)))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: vector list collections failed: %s" err))))

(defun dbear-nosql-vector-search (connection-id collection-name vector
                                                &optional limit callback filter)
  "Search vectors in COLLECTION-NAME on CONNECTION-ID.
VECTOR is the query vector (a list of floats).
LIMIT is the maximum number of results (default 10).
FILTER is an optional JSON filter string.
CALLBACK is called with the result data."
  (dbear-core-request
   "nosql_vector_search"
   `((connectionId . ,connection-id)
     (collectionName . ,collection-name)
     (vector . ,(vconcat vector))
     (limit . ,(or limit 10))
     ,@(when (and (stringp filter) (not (string-empty-p filter)))
         `((filter . ,filter))))
   :callback (lambda (response)
               (when callback
                 (funcall callback (alist-get 'data response))))
   :error-callback (lambda (err)
                     (message "DBear NoSQL: vector search failed: %s" err))))

(defun dbear-nosql-vector-upsert (connection-id collection-name vectors
                                                &optional callback error-callback)
  "Upsert VECTORS (JSON string of [{id, vector, metadata}]) into COLLECTION-NAME on CONNECTION-ID."
  (dbear-nosql--ensure-writable connection-id)
  (dbear-core-request
   "nosql_vector_upsert"
   `((connectionId . ,connection-id)
     (collectionName . ,collection-name)
     (vectors . ,vectors))
   :callback (lambda (response)
               (when callback
                 (funcall callback (alist-get 'data response))))
   :error-callback (lambda (err)
                     (if error-callback
                         (funcall error-callback err)
                       (message "DBear NoSQL: vector upsert failed: %s" err)))))

(defun dbear-nosql-wide-column-query (connection-id cql
                                                    &optional callback error-callback)
  "Execute CQL query on Wide-Column CONNECTION-ID."
  (dbear-nosql--check-raw-read connection-id cql 'cql)
  (dbear-core-request
   "nosql_wide_column_query"
   `((connectionId . ,connection-id)
     (query . ,cql))
   :callback (lambda (response)
               (when callback
                 (funcall callback (alist-get 'data response))))
   :error-callback (lambda (err)
                     (if error-callback
                         (funcall error-callback err)
                       (message "DBear NoSQL: CQL query failed: %s" err)))))

;;; Interactive Commands

;;;###autoload
(defun dbear-nosql-connect-mongodb ()
  "Connect to MongoDB via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "mongodb"))

;;;###autoload
(defun dbear-nosql-connect-redis ()
  "Connect to Redis via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "redis"))

;;;###autoload
(defun dbear-nosql-connect-neo4j ()
  "Connect to Neo4j via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "neo4j"))

;;;###autoload
(defun dbear-nosql-connect-cassandra ()
  "Connect to Cassandra/ScyllaDB via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "cassandra"))

;;;###autoload
(defun dbear-nosql-connect-milvus ()
  "Connect to Milvus vector database via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "milvus"))

;;;###autoload
(defun dbear-nosql-connect-chroma ()
  "Connect to a Chroma vector database."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "chroma"))

;;;###autoload
(defun dbear-nosql-connect-surrealdb ()
  "Connect to a SurrealDB document database."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "surrealdb"))

;;;###autoload
(defun dbear-nosql-connect-couchdb ()
  "Connect to CouchDB via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "couchdb"))

;;;###autoload
(defun dbear-nosql-connect-arangodb ()
  "Connect to ArangoDB via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "arangodb"))

;;;###autoload
(defun dbear-nosql-connect-opensearch-doc ()
  "Connect to OpenSearch (Documents) via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "opensearch-doc"))

;;;###autoload
(defun dbear-nosql-connect-elasticsearch-doc ()
  "Connect to Elasticsearch (Documents) via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "elasticsearch-doc"))

(defun dbear-nosql-connect-cratedb-http ()
  "Connect to CrateDB (HTTP) via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "cratedb-http"))

;;;###autoload
(defun dbear-nosql-connect-duckdb-http ()
  "Connect to DuckDB (HTTP) via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "duckdb-http"))

;;;###autoload
(defun dbear-nosql-connect-manticore-http ()
  "Connect to Manticore Search (HTTP) via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "manticore-http"))

;;;###autoload
(defun dbear-nosql-connect-redis-vectorset ()
  "Connect to Redis Vector Set via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "redis-vectorset"))

;;;###autoload
(defun dbear-nosql-connect-redis-search ()
  "Connect to Redis Search via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "redis-search"))

;;;###autoload
(defun dbear-nosql-connect-falkordb ()
  "Connect to FalkorDB via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "falkordb"))

;;;###autoload
;;;###autoload
(defun dbear-nosql-connect-meilisearch ()
  "Connect to Meilisearch via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "meilisearch"))

;;;###autoload
(defun dbear-nosql-connect-typesense ()
  "Connect to Typesense via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "typesense"))

;;;###autoload
(defun dbear-nosql-connect-influxdb2 ()
  "Connect to InfluxDB 2 via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "influxdb2"))

;;;###autoload
(defun dbear-nosql-connect-vespa ()
  "Connect to Vespa via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "vespa"))

;;;###autoload
(defun dbear-nosql-connect-weaviate ()
  "Connect to Weaviate via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "weaviate"))

;;;###autoload
(defun dbear-nosql-connect-vearch ()
  "Connect to Vearch via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "vearch"))

;;;###autoload
(defun dbear-nosql-connect-infinity ()
  "Connect to Infinity via the NoSQL form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "infinity"))

;;;###autoload
(defun dbear-nosql-connect-qdrant ()
  "Connect to Qdrant vector database via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "qdrant"))

;;;###autoload
(defun dbear-nosql-connect-valkey ()
  "Connect to Valkey via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "valkey"))

;;;###autoload
(defun dbear-nosql-connect-dragonfly ()
  "Connect to DragonflyDB via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "dragonfly"))

;;;###autoload
(defun dbear-nosql-connect-keydb ()
  "Connect to KeyDB via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "keydb"))

;;;###autoload
(defun dbear-nosql-connect-garnet ()
  "Connect to Garnet via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "garnet"))

;;;###autoload
(defun dbear-nosql-connect-kvrocks ()
  "Connect to Kvrocks via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "kvrocks"))

;;;###autoload
(defun dbear-nosql-connect-hazelcast ()
  "Connect to Hazelcast via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "hazelcast"))

;;;###autoload
(defun dbear-nosql-connect-ignite ()
  "Connect to Apache Ignite via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "ignite"))

;;;###autoload
(defun dbear-nosql-connect-scylladb ()
  "Connect to ScyllaDB (Alternator API) via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "scylladb"))

;;;###autoload
(defun dbear-nosql-connect-datastax ()
  "Connect to DataStax Astra via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "datastax"))

;;;###autoload
(defun dbear-nosql-connect-turso ()
  "Connect to Turso / LibSQL via widget form."
  (interactive)
  (require 'dbear-nosql-connect-form)
  (dbear-nosql-connect-form-open "turso"))

(provide 'dbear-nosql)

;;; dbear-nosql.el ends here
