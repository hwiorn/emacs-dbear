;;; dbear-nosql-connect-form.el --- DBear NoSQL Connection Form (widget.el) -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Widget.el-based connection forms for NoSQL databases.
;; Replaces sequential minibuffer prompts with a proper form buffer.
;;
;; Supported: MongoDB, Redis, Neo4j, Cassandra/ScyllaDB, Milvus, Qdrant,
;; ArangoDB, CouchDB.

;;; Code:

(require 'dbear-widget)
(require 'dbear-faces)

(declare-function dbear-nosql-connect "dbear-nosql")
(declare-function dbear-nosql-connection-id "dbear-nosql")

;;; Driver Definitions

(defconst dbear-nosql-connect-form--driver-defaults
  '(("mongodb"   . ((host . "localhost")
                    (port . 27017)
                    (database . "")
                    (user . "")
                    (password . "")))
    ("redis"     . ((host . "localhost")
                    (port . 6379)
                    (password . "")))
    ("valkey"    . ((host . "localhost")
                    (port . 6379)
                    (user . "")
                    (password . "")))
    ("dragonfly" . ((host . "localhost")
                    (port . 6379)
                    (password . "")))
    ("keydb"     . ((host . "localhost")
                    (port . 6379)
                    (user . "")
                    (password . "")))
    ("garnet"    . ((host . "localhost")
                    (port . 3278)
                    (password . "")))
    ("kvrocks"   . ((host . "localhost")
                    (port . 6666)
                    (password . "")))
    ("hazelcast" . ((host . "localhost")
                    (port . 5701)
                    (cluster-name . "dev")
                    (user . "")
                    (password . "")))
    ("ignite"    . ((host . "localhost")
                    (port . 10800)
                    (user . "")
                    (password . "")))
    ("neo4j"     . ((host . "localhost")
                    (port . 7687)
                    (user . "neo4j")
                    (password . "")))
    ("cassandra" . ((host . "localhost")
                    (port . 9042)
                    (keyspace . "")
                    (user . "")
                    (password . "")
                    (datacenter . "")))
    ("scylladb"  . ((host . "localhost")
                    (port . 8000)
                    (keyspace . "")
                    (user . "")
                    (password . "")))
    ("milvus"    . ((host . "localhost")
                    (port . 19530)
                    (database . "default")
                    (user . "")
                    (password . "")
                    (token . "")))
    ("qdrant"    . ((host . "localhost")
                    (port . 6333)
                    (grpc-port . 6334)
                    (api-key . "")
                    (collection . "")))
    ("datastax"  . ((host . "localhost")
                    (port . 443)
                    (database . "")
                    (password . "")))
    ("turso"     . ((host . "localhost")
                    (port . 443)
                    (organization . "")
                    (database . "")
                    (password . ""))))
  "Default NoSQL connection parameters per driver.")

(defconst dbear-nosql-connect-form--driver-titles
  '(("mongodb"   . "MongoDB Connection")
    ("redis"     . "Redis Connection")
    ("valkey"    . "Valkey Connection")
    ("dragonfly" . "DragonflyDB Connection")
    ("keydb"     . "KeyDB Connection")
    ("garnet"    . "Garnet Connection")
    ("kvrocks"   . "Kvrocks Connection")
    ("hazelcast" . "Hazelcast Connection")
    ("ignite"    . "Apache Ignite Connection")
    ("neo4j"     . "Neo4j Connection")
    ("cassandra" . "Cassandra Connection")
    ("scylladb"  . "ScyllaDB Connection")
    ("milvus"    . "Milvus Connection")
    ("qdrant"    . "Qdrant Connection")
    ("datastax"  . "DataStax Astra Connection")
    ("turso"     . "Turso / LibSQL Connection"))
  "Form title per NoSQL driver.")

;;; Buffer-local State

(defvar-local dbear-nosql-connect-form--driver nil
  "NoSQL driver type for this form buffer.")

;;; Form Creation

(defun dbear-nosql-connect-form-open (driver)
  "Open a widget form for NoSQL DRIVER connection.
DRIVER is one of \"mongodb\", \"redis\", \"neo4j\"."
  (let* ((title (or (cdr (assoc driver dbear-nosql-connect-form--driver-titles))
                    (format "%s Connection" (capitalize driver))))
         (buf-name (format "*DBear: %s*" title)))
    (dbear-widget-form-create
     buf-name title
     (lambda () (dbear-nosql-connect-form--insert-fields driver))
     (lambda (values) (dbear-nosql-connect-form--on-submit driver values))
     #'dbear-nosql-connect-form--on-cancel
     14)
    (setq dbear-nosql-connect-form--driver driver)))

;;; Field Insertion

(defun dbear-nosql-connect-form--insert-fields (driver)
  "Insert form fields for NoSQL DRIVER."
  (pcase driver
    ("mongodb"   (dbear-nosql-connect-form--insert-mongodb-fields))
    ("redis"     (dbear-nosql-connect-form--insert-redis-fields))
    ("neo4j"     (dbear-nosql-connect-form--insert-neo4j-fields))
    ("cassandra" (dbear-nosql-connect-form--insert-cassandra-fields))
    ("milvus"    (dbear-nosql-connect-form--insert-milvus-fields))
    ("qdrant"    (dbear-nosql-connect-form--insert-qdrant-fields))
    (_           (dbear-nosql-connect-form--insert-generic-fields driver))))

(defun dbear-nosql-connect-form--insert-mongodb-fields ()
  "Insert MongoDB connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 27017 nil nil 'port 1 65535)
  (dbear-widget-text-field "Database" "" nil nil 'database)
  (dbear-widget-text-field "User" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-redis-fields ()
  "Insert Redis connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 6379 nil nil 'port 1 65535)
  (dbear-widget-text-field "Username" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-text-field "TLS (true/false)" "" nil nil 'ssl)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-neo4j-fields ()
  "Insert Neo4j connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 7687 nil nil 'port 1 65535)
  (dbear-widget-text-field "User" "neo4j" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-cassandra-fields ()
  "Insert Cassandra/ScyllaDB connection form fields."
  (dbear-widget-text-field "Contact Points" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 9042 nil nil 'port 1 65535)
  (dbear-widget-text-field "Keyspace" "" nil nil 'keyspace)
  (dbear-widget-text-field "User" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-text-field "Local Datacenter" "" nil nil 'datacenter)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-milvus-fields ()
  "Insert Milvus connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "gRPC Port" 19530 nil nil 'port 1 65535)
  (dbear-widget-text-field "Database" "default" nil nil 'database)
  (dbear-widget-text-field "User" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-text-field "API Token (optional)" "" nil nil 'token)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-qdrant-fields ()
  "Insert Qdrant connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "REST Port" 6333 nil nil 'port 1 65535)
  (dbear-widget-number-field "gRPC Port" 6334 nil nil 'grpc-port 1 65535)
  (dbear-widget-text-field "API Key (optional)" "" nil nil 'api-key)
  (dbear-widget-text-field "Default Collection (optional)" "" nil nil 'collection)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-arangodb-fields ()
  "Insert ArangoDB connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 8529 nil nil 'port 1 65535)
  (dbear-widget-text-field "Database" "_system" nil nil 'database)
  (dbear-widget-text-field "User" "root" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-couchdb-fields ()
  "Insert CouchDB connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 5984 nil nil 'port 1 65535)
  (dbear-widget-text-field "Database" "" nil nil 'database)
  (dbear-widget-text-field "User" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-text-field "Use SSL (yes/no)" "no" nil nil 'ssl)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-generic-fields (driver)
  "Insert generic NoSQL connection form fields for DRIVER."
  (let ((defaults (cdr (assoc driver dbear-nosql-connect-form--driver-defaults))))
    (dbear-widget-text-field "Host" (or (alist-get 'host defaults) "localhost") nil nil 'host)
    (let ((default-port (or (alist-get 'port defaults) 0)))
      (dbear-widget-number-field "Port" default-port nil nil 'port (if (> default-port 0) 1 0) 65535))
    (when (assq 'organization defaults)
      (dbear-widget-text-field "Organization" (or (alist-get 'organization defaults) "") nil nil 'organization))
    (when (assq 'cluster-name defaults)
      (dbear-widget-text-field "Cluster Name" (or (alist-get 'cluster-name defaults) "dev") nil nil 'cluster-name))
    (when (assq 'database defaults)
      (dbear-widget-text-field "Database" (or (alist-get 'database defaults) "") nil nil 'database))
    (when (assq 'user defaults)
      (dbear-widget-text-field "User" (or (alist-get 'user defaults) "") nil nil 'user))
    (dbear-widget-password-field "Password" nil nil 'password)
    (dbear-widget-blank-line)
    (dbear-widget-button-row
     (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
     (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
    (dbear-widget-blank-line)
    (dbear-widget--insert-label-spacer)
    (insert (propertize "C-c C-c" 'face 'dbear-form-status))
    (insert (propertize " connect  " 'face 'dbear-form-status))
    (insert (propertize "C-c C-k" 'face 'dbear-form-status))
    (insert (propertize " cancel" 'face 'dbear-form-status))
    (insert "\n")))

;;; Actions

(defun dbear-nosql-connect-form--parse-port (raw label &optional allow-zero)
  "Strictly validate RAW port value for LABEL and return integer port.
Signals `user-error' if RAW is not strictly digits within the valid range."
  (let* ((min-port (if allow-zero 0 1))
         (num (cond
               ((integerp raw) raw)
               ((stringp raw)
                (let ((trimmed (string-trim raw)))
                  (unless (string-match-p "\\`[0-9]+\\'" trimmed)
                    (user-error "Invalid %s %S: must be an integer (%d-65535)"
                                label raw min-port))
                  (string-to-number trimmed)))
               (t
                (user-error "Invalid %s %S: must be an integer (%d-65535)"
                            label raw min-port)))))
    (unless (and (integerp num) (>= num min-port) (<= num 65535))
      (user-error "Invalid %s %S: must be between %d and 65535"
                  label raw min-port))
    num))

(defun dbear-nosql-connect-form--do-connect ()
  "Connect from the NoSQL widget form."
  (interactive)
  (when (fboundp 'dbear-widget-form-validate)
    (let ((errors (dbear-widget-form-validate (current-buffer))))
      (when errors
        (user-error "%s" (mapconcat #'identity errors "; ")))))
  (let* ((driver dbear-nosql-connect-form--driver)
         (defaults (cdr (assoc driver dbear-nosql-connect-form--driver-defaults)))
         (allow-zero (and (not (member driver '("mongodb" "redis" "neo4j" "cassandra" "milvus" "qdrant" "arangodb" "couchdb")))
                          (= (or (alist-get 'port defaults) 0) 0)))
         (values (dbear-widget-form-read (current-buffer)))
         (host (or (alist-get 'host values) "localhost"))
         (port (dbear-nosql-connect-form--parse-port (alist-get 'port values) "port" allow-zero))
         (_grpc-check (let ((gp (alist-get 'grpc-port values)))
                        (when (and gp (not (equal gp "")))
                          (dbear-nosql-connect-form--parse-port gp "gRPC port" nil))))
         (user (let ((u (alist-get 'user values)))
                 (when (and u (not (string-empty-p u))) u)))
         (password (let ((p (alist-get 'password values)))
                     (when (and p (not (string-empty-p p))) p)))
         (props (let ((p nil))
                  (dolist (key '(organization cluster-name api-key token datacenter keyspace collection grpc-port auth-source ssl))
                    (let ((v (alist-get key values)))
                      (when (and v (not (equal v "")))
                        (let ((prop-name (pcase key
                                           ('cluster-name "clusterName")
                                           ('api-key "apiKey")
                                           ('auth-source "authSource")
                                           (_ (symbol-name key)))))
                          (push (cons prop-name (format "%s" v)) p)))))
                  (nreverse p)))
         (url (dbear-nosql-connect-form--build-url driver host port values))
         (buf (current-buffer)))
    (when (and (equal driver "turso")
               (not (assoc "organization" props))
               (not user))
      (user-error "Turso requires an Organization name"))
    (require 'dbear-nosql)
    (dbear-nosql-connect driver url user password props
                         (lambda (conn)
                           (message "Connected to %s: %s"
                                    (capitalize driver)
                                    (dbear-nosql-connection-id conn))
                           (when (buffer-live-p buf)
                             (kill-buffer buf))))))

(defun dbear-nosql-connect-form--build-url (driver host port values)
  "Build connection URL for DRIVER from HOST, PORT, and form VALUES alist."
  (cl-flet ((db-path (key default)
               (let ((v (alist-get key values)))
                 (if (and v (not (string-empty-p v))) v default))))
    (pcase driver
      ("mongodb"
       (let ((db (db-path 'database "")))
         (if (string-empty-p db)
             (format "mongodb://%s:%d" host port)
           (format "mongodb://%s:%d/%s" host port db))))
      ("redis"
       (let* ((ssl-val (alist-get 'ssl values))
              (use-tls (and ssl-val
                            (not (member (downcase (string-trim (format "%s" ssl-val)))
                                         '("" "nil" "false" "0" "no"))))))
         (format "%s://%s:%d" (if use-tls "rediss" "redis") host port)))
      ("neo4j"
       (format "bolt://%s:%d" host port))
      ("cassandra"
       (let ((ks (db-path 'keyspace "")))
         (if (string-empty-p ks)
             (format "cassandra://%s:%d" host port)
           (format "cassandra://%s:%d/%s" host port ks))))
      ("milvus"
       (let ((db (db-path 'database "default")))
         (format "milvus://%s:%d/%s" host port db)))
      ("qdrant"
       (let* ((raw-gp (alist-get 'grpc-port values))
              (gp (cond ((numberp raw-gp) raw-gp)
                        ((and (stringp raw-gp) (not (string-empty-p raw-gp))) (string-to-number raw-gp))
                        (t 6334))))
         (format "qdrant://%s:%d" host (if (> gp 0) gp 6334))))
      ((or "valkey" "dragonfly" "keydb" "garnet" "kvrocks")
       (format "%s://%s:%d" driver host port))
      ("scylladb"
       (format "http://%s:%d" host port))
      ("datastax"
       (let ((db (db-path 'database "")))
         (if (string-empty-p db)
             (format "https://%s:%d" host port)
           (format "https://%s:%d/%s" host port db))))
      ("turso"
       (let ((db (db-path 'database "")))
         (if (string-empty-p db)
             (format "libsql://%s" host)
           (format "libsql://%s/%s" host db))))
      (_
       (format "%s://%s:%d" driver host port)))))

(defun dbear-nosql-connect-form--on-submit (driver values)
  "Handle form submission for DRIVER with VALUES."
  (ignore driver values)
  (dbear-nosql-connect-form--do-connect))

(defun dbear-nosql-connect-form--on-cancel ()
  "Handle form cancellation."
  (interactive)
  (kill-buffer))

(provide 'dbear-nosql-connect-form)
;;; dbear-nosql-connect-form.el ends here
