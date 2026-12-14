;;; dbear-eieio.el --- EIEIO classes for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, eieio

;;; Commentary:
;;
;; This file defines the core EIEIO classes for DBear's database objects.
;; The hierarchy follows DBeaver's model:
;;
;;   DataSource (Connection)
;;     └── Database (Catalog)
;;           └── Schema
;;                 ├── Table
;;                 │     ├── Column
;;                 │     ├── Index
;;                 │     ├── Constraint (PK, FK, Unique, Check)
;;                 │     └── Trigger
;;                 ├── View
;;                 │     └── Column
;;                 ├── Procedure/Function
;;                 ├── Sequence
;;                 └── DataType
;;
;; Each entity supports:
;; - Navigation: parent/children relationships
;; - CRUD: create, read, update, delete operations
;; - Metadata: lazy loading of properties

;;; Code:

(require 'eieio)
(require 'cl-lib)
(require 'dbear-async)
(declare-function dbear-error-handle "dbear-error")

;;; Base Class

(defclass dbear-entity ()
  ((name :initarg :name
         :type string
         :initform ""
         :accessor dbear-entity-name
         :documentation "Name of the entity.")
   (parent :initarg :parent
           :initform nil
           :accessor dbear-entity-parent
           :documentation "Parent entity in the hierarchy.")
   (loaded-p :initarg :loaded-p
             :type boolean
             :initform nil
             :accessor dbear-entity-loaded-p
             :documentation "Whether children have been loaded.")
   (metadata :initarg :metadata
              :type list
              :initform nil
              :accessor dbear-entity-metadata
              :documentation "Additional metadata as alist.")
   (loading-p :initarg :loading-p
              :type boolean
              :initform nil
              :accessor dbear-entity-loading-p
              :documentation "Whether children are currently being loaded.")
   (load-generation :initarg :load-generation
                    :type integer
                    :initform 0
                    :accessor dbear-entity-load-generation
                    :documentation "Generation counter to detect stale callbacks.")
   (load-started-at :initform nil
                    :accessor dbear-entity-load-started-at
                    :documentation "Timestamp when loading started, for timeout detection.")
   (detail-loaded-p :initform nil
                    :accessor dbear-entity-detail-loaded-p
                    :documentation "Non-nil when detailed children (columns, indexes) are loaded."))
  "Base class for all DBear database entities."
  :abstract t)

(cl-defmethod dbear-entity-full-name ((entity dbear-entity))
  "Return the fully qualified name of ENTITY."
  (let ((parent (dbear-entity-parent entity)))
    (if parent
        (concat (dbear-entity-full-name parent) "." (dbear-entity-name entity))
      (dbear-entity-name entity))))

(defvar dbear-entity-loaded-hook nil
  "Hook run with ENTITY when asynchronous child loading finishes.")

(cl-defmethod dbear-entity-quoted-full-name ((entity dbear-entity))
  "Return the SQL-safe qualified identifier for ENTITY, excluding the connection name.
Applies dialect-appropriate quoting and qualification."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection entity))
         (driver (downcase (or (and conn (dbear-connection-driver conn)) "")))
         (parts nil)
         (cur entity))
    (while (and cur (not (object-of-class-p cur 'dbear-connection)))
      (let ((name (dbear-entity-name cur)))
        (unless (or (null name)
                    (string-empty-p name)
                    (and (object-of-class-p cur 'dbear-database)
                         parts
                         (member driver '("postgresql" "postgres" "cockroachdb" "timescaledb"
                                          "redshift" "greenplum" "sqlite" "libsql" "oracle" "duckdb"))))
          (push (dbear-core-quote-identifier name driver) parts)))
      (setq cur (dbear-entity-parent cur)))
    (mapconcat #'identity parts ".")))

(cl-defmethod dbear-entity-connection ((entity dbear-entity))
  "Return the connection for ENTITY by traversing up the hierarchy."
  (let ((current entity))
    (while (and current (not (object-of-class-p current 'dbear-connection)))
      (setq current (dbear-entity-parent current)))
    current))

;;; Connection (DataSource)

(defclass dbear-connection (dbear-entity)
  ((id :initarg :id
       :type string
       :accessor dbear-connection-id
       :documentation "Unique connection identifier.")
   (driver :initarg :driver
           :type string
           :initform "generic"
           :accessor dbear-connection-driver
           :documentation "Database driver type (postgresql, mysql, sqlite, etc.).")
   (host :initarg :host
         :type string
         :initform "localhost"
         :accessor dbear-connection-host
         :documentation "Database server hostname.")
   (port :initarg :port
         :type (or null integer)
         :initform nil
         :accessor dbear-connection-port
         :documentation "Database server port.")
   (database :initarg :database
             :type string
             :initform ""
             :accessor dbear-connection-database
             :documentation "Default database name.")
   (user :initarg :user
         :type (or null string)
         :initform nil
         :accessor dbear-connection-user
         :documentation "Username for authentication.")
   (state :initarg :state
          :type symbol
          :initform 'disconnected
          :accessor dbear-connection-state
          :documentation "Connection state: connected, disconnected, connecting, error.")
   (databases :initarg :databases
              :type list
              :initform nil
              :accessor dbear-connection-databases
              :documentation "List of dbear-database objects."))
   "Represents a database connection/data source.")

(cl-defmethod dbear-connection-connected-p ((conn dbear-connection))
  "Return non-nil if CONN is connected."
  (eq (dbear-connection-state conn) 'connected))

;;; Database (Catalog)

(defclass dbear-database (dbear-entity)
  ((schemas :initarg :schemas
            :type list
            :initform nil
            :accessor dbear-database-schemas
            :documentation "List of dbear-schema objects.")
   (default-schema :initarg :default-schema
                   :type (or null string)
                   :initform nil
                   :accessor dbear-database-default-schema
                   :documentation "Name of the default schema."))
  "Represents a database/catalog.")

;;; Schema

(defclass dbear-schema (dbear-entity)
  ((tables :initarg :tables
           :type list
           :initform nil
           :accessor dbear-schema-tables
           :documentation "List of dbear-table objects.")
   (views :initarg :views
          :type list
          :initform nil
          :accessor dbear-schema-views
          :documentation "List of dbear-view objects.")
   (procedures :initarg :procedures
               :type list
               :initform nil
               :accessor dbear-schema-procedures
               :documentation "List of dbear-procedure objects.")
   (sequences :initarg :sequences
              :type list
              :initform nil
              :accessor dbear-schema-sequences
              :documentation "List of dbear-sequence objects.")
   (types :initarg :types
          :type list
          :initform nil
          :accessor dbear-schema-types
          :documentation "List of dbear-datatype objects."))
  "Represents a database schema.")

;;; Table

(defclass dbear-table (dbear-entity)
  ((table-type :initarg :table-type
               :type string
               :initform "TABLE"
               :accessor dbear-table-type
               :documentation "Table type: TABLE, SYSTEM TABLE, etc.")
   (columns :initarg :columns
            :type list
            :initform nil
            :accessor dbear-table-columns
            :documentation "List of dbear-column objects.")
   (indexes :initarg :indexes
            :type list
            :initform nil
            :accessor dbear-table-indexes
            :documentation "List of dbear-index objects.")
   (constraints :initarg :constraints
                :type list
                :initform nil
                :accessor dbear-table-constraints
                :documentation "List of dbear-constraint objects.")
   (triggers :initarg :triggers
             :type list
             :initform nil
             :accessor dbear-table-triggers
             :documentation "List of dbear-trigger objects.")
   (row-count :initarg :row-count
              :type (or null integer)
              :initform nil
              :accessor dbear-table-row-count
              :documentation "Estimated row count.")
   (comment :initarg :comment
            :type (or null string)
            :initform nil
            :accessor dbear-table-comment
            :documentation "Table comment/description."))
  "Represents a database table.")

;;; View

(defclass dbear-view (dbear-entity)
  ((columns :initarg :columns
            :type list
            :initform nil
            :accessor dbear-view-columns
            :documentation "List of dbear-column objects.")
   (definition :initarg :definition
               :type (or null string)
               :initform nil
               :accessor dbear-view-definition
               :documentation "View SQL definition.")
   (materialized-p :initarg :materialized-p
                   :type boolean
                   :initform nil
                   :accessor dbear-view-materialized-p
                   :documentation "Whether this is a materialized view."))
  "Represents a database view.")

;;; Column

(defclass dbear-column (dbear-entity)
  ((data-type :initarg :data-type
              :type string
              :initform ""
              :accessor dbear-column-data-type
              :documentation "Column data type name.")
   (sql-type :initarg :sql-type
             :type (or null integer)
             :initform nil
             :accessor dbear-column-sql-type
             :documentation "JDBC SQL type code.")
   (size :initarg :size
         :type (or null integer)
         :initform nil
         :accessor dbear-column-size
         :documentation "Column size/precision.")
   (scale :initarg :scale
          :type (or null integer)
          :initform nil
          :accessor dbear-column-scale
          :documentation "Decimal scale.")
   (nullable-p :initarg :nullable-p
               :type boolean
               :initform t
               :accessor dbear-column-nullable-p
               :documentation "Whether column allows NULL.")
   (primary-key-p :initarg :primary-key-p
                  :type boolean
                  :initform nil
                  :accessor dbear-column-primary-key-p
                  :documentation "Whether column is part of primary key.")
   (auto-increment-p :initarg :auto-increment-p
                     :type boolean
                     :initform nil
                     :accessor dbear-column-auto-increment-p
                     :documentation "Whether column auto-increments.")
   (default-value :initarg :default-value
                  :initform nil
                  :accessor dbear-column-default-value
                  :documentation "Default value expression.")
   (ordinal :initarg :ordinal
            :type integer
            :initform 0
            :accessor dbear-column-ordinal
            :documentation "Column ordinal position (1-based).")
   (comment :initarg :comment
            :type (or null string)
            :initform nil
            :accessor dbear-column-comment
            :documentation "Column comment."))
  "Represents a table/view column.")

(cl-defmethod dbear-column-type-display ((col dbear-column))
  "Return display string for column type."
  (let ((type (dbear-column-data-type col))
        (size (dbear-column-size col))
        (scale (dbear-column-scale col)))
    (cond
     ((and size scale (> scale 0))
      (format "%s(%d,%d)" type size scale))
     (size
      (format "%s(%d)" type size))
     (t type))))

;;; Index

(defclass dbear-index (dbear-entity)
  ((unique-p :initarg :unique-p
             :type boolean
             :initform nil
             :accessor dbear-index-unique-p
             :documentation "Whether index is unique.")
   (primary-p :initarg :primary-p
              :type boolean
              :initform nil
              :accessor dbear-index-primary-p
              :documentation "Whether index is primary key.")
   (columns :initarg :columns
            :type list
            :initform nil
            :accessor dbear-index-columns
            :documentation "List of column names in index order.")
   (index-type :initarg :index-type
               :type (or null string)
               :initform nil
               :accessor dbear-index-type
               :documentation "Index type (BTREE, HASH, etc.)."))
  "Represents a table index.")

;;; Constraint

(defclass dbear-constraint (dbear-entity)
  ((constraint-type :initarg :constraint-type
                    :type string
                    :initform "UNKNOWN"
                    :accessor dbear-constraint-type
                    :documentation "Constraint type: PRIMARY KEY, FOREIGN KEY, UNIQUE, CHECK.")
   (columns :initarg :columns
            :type list
            :initform nil
            :accessor dbear-constraint-columns
            :documentation "List of column names.")
   (ref-table :initarg :ref-table
              :type (or null string)
              :initform nil
              :accessor dbear-constraint-ref-table
              :documentation "Referenced table (for FK).")
   (ref-columns :initarg :ref-columns
                :type list
                :initform nil
                :accessor dbear-constraint-ref-columns
                :documentation "Referenced columns (for FK).")
   (check-clause :initarg :check-clause
                 :type (or null string)
                 :initform nil
                 :accessor dbear-constraint-check-clause
                 :documentation "Check constraint expression."))
  "Represents a table constraint.")

;;; Trigger

(defclass dbear-trigger (dbear-entity)
  ((event :initarg :event
          :type string
          :initform ""
          :accessor dbear-trigger-event
          :documentation "Trigger event: INSERT, UPDATE, DELETE.")
   (timing :initarg :timing
           :type string
           :initform "BEFORE"
           :accessor dbear-trigger-timing
           :documentation "Trigger timing: BEFORE, AFTER, INSTEAD OF.")
   (table-name :initarg :table-name
               :type (or null string)
               :initform nil
               :accessor dbear-trigger-table-name
               :documentation "Name of the table this trigger is on.")
   (definition :initarg :definition
               :type (or null string)
               :initform nil
               :accessor dbear-trigger-definition
               :documentation "Trigger body/definition."))
  "Represents a table trigger.")

;;; Procedure/Function

(defclass dbear-procedure (dbear-entity)
  ((procedure-type :initarg :procedure-type
                   :type string
                   :initform "PROCEDURE"
                   :accessor dbear-procedure-type
                   :documentation "Type: PROCEDURE or FUNCTION.")
   (parameters :initarg :parameters
               :type list
               :initform nil
               :accessor dbear-procedure-parameters
               :documentation "List of parameter definitions.")
   (return-type :initarg :return-type
                :type (or null string)
                :initform nil
                :accessor dbear-procedure-return-type
                :documentation "Return type (for functions).")
   (definition :initarg :definition
               :type (or null string)
               :initform nil
               :accessor dbear-procedure-definition
               :documentation "Procedure/function body."))
  "Represents a stored procedure or function.")

;;; Sequence

(defclass dbear-sequence (dbear-entity)
  ((start-value :initarg :start-value
                :type (or null integer)
                :initform nil
                :accessor dbear-sequence-start-value
                :documentation "Sequence start value.")
   (increment :initarg :increment
              :type (or null integer)
              :initform nil
              :accessor dbear-sequence-increment
              :documentation "Sequence increment.")
   (min-value :initarg :min-value
              :type (or null integer)
              :initform nil
              :accessor dbear-sequence-min-value
              :documentation "Minimum value.")
   (max-value :initarg :max-value
              :type (or null integer)
              :initform nil
              :accessor dbear-sequence-max-value
              :documentation "Maximum value.")
   (current-value :initarg :current-value
                  :type (or null integer)
                  :initform nil
                  :accessor dbear-sequence-current-value
                  :documentation "Current value."))
  "Represents a database sequence.")

;;; DataType

(defclass dbear-datatype (dbear-entity)
  ((base-type :initarg :base-type
              :type (or null string)
              :initform nil
              :accessor dbear-datatype-base-type
              :documentation "Base type name.")
   (sql-type :initarg :sql-type
             :type (or null integer)
             :initform nil
             :accessor dbear-datatype-sql-type
             :documentation "JDBC SQL type code."))
  "Represents a database data type.")

;;; Extension (PostgreSQL specific)

(defclass dbear-extension (dbear-entity)
  ((version :initarg :version
            :type (or null string)
            :initform nil
            :accessor dbear-extension-version
            :documentation "Extension version.")
   (schema :initarg :schema
           :type (or null string)
           :initform nil
           :accessor dbear-extension-schema
           :documentation "Schema where extension is installed.")
   (description :initarg :description
                :type (or null string)
                :initform nil
                :accessor dbear-extension-description
                :documentation "Extension description."))
  "Represents a database extension (PostgreSQL).")

;;; Role (User/Role)

(defclass dbear-role (dbear-entity)
  ((superuser-p :initarg :superuser-p
                :type boolean
                :initform nil
                :accessor dbear-role-superuser-p
                :documentation "Whether role is a superuser.")
   (can-login-p :initarg :can-login-p
                :type boolean
                :initform nil
                :accessor dbear-role-can-login-p
                :documentation "Whether role can login.")
   (create-db-p :initarg :create-db-p
                :type boolean
                :initform nil
                :accessor dbear-role-create-db-p
                :documentation "Whether role can create databases.")
   (create-role-p :initarg :create-role-p
                  :type boolean
                  :initform nil
                  :accessor dbear-role-create-role-p
                  :documentation "Whether role can create other roles.")
   (inherit-p :initarg :inherit-p
              :type boolean
              :initform t
              :accessor dbear-role-inherit-p
              :documentation "Whether role inherits privileges.")
   (connection-limit :initarg :connection-limit
                     :type (or null integer)
                     :initform nil
                     :accessor dbear-role-connection-limit
                     :documentation "Connection limit (-1 = unlimited).")
   (valid-until :initarg :valid-until
                :type (or null string)
                :initform nil
                :accessor dbear-role-valid-until
                :documentation "Password expiration timestamp."))
  "Represents a database role/user.")

;;; Tablespace

(defclass dbear-tablespace (dbear-entity)
  ((location :initarg :location
             :type (or null string)
             :initform nil
             :accessor dbear-tablespace-location
             :documentation "Filesystem location.")
   (owner :initarg :owner
          :type (or null string)
          :initform nil
          :accessor dbear-tablespace-owner
          :documentation "Tablespace owner.")
   (size :initarg :size
         :type (or null integer)
         :initform nil
         :accessor dbear-tablespace-size
         :documentation "Size in bytes."))
  "Represents a database tablespace.")

;;; Session (Active Connection)

(defclass dbear-session (dbear-entity)
  ((pid :initarg :pid
        :type (or null integer)
        :initform nil
        :accessor dbear-session-pid
        :documentation "Process ID.")
   (user :initarg :user
         :type (or null string)
         :initform nil
         :accessor dbear-session-user
         :documentation "Connected user.")
   (database :initarg :database
             :type (or null string)
             :initform nil
             :accessor dbear-session-database
             :documentation "Connected database.")
   (client-addr :initarg :client-addr
                :type (or null string)
                :initform nil
                :accessor dbear-session-client-addr
                :documentation "Client IP address.")
   (state :initarg :state
          :type (or null string)
          :initform nil
          :accessor dbear-session-state
          :documentation "Session state (active, idle, etc.).")
   (query :initarg :query
          :type (or null string)
          :initform nil
          :accessor dbear-session-query
          :documentation "Current query.")
   (query-start :initarg :query-start
                :type (or null string)
                :initform nil
                :accessor dbear-session-query-start
                :documentation "Query start timestamp.")
   (backend-start :initarg :backend-start
                  :type (or null string)
                  :initform nil
                  :accessor dbear-session-backend-start
                  :documentation "Backend start timestamp."))
  "Represents an active database session.")

;;; Lock

(defclass dbear-lock (dbear-entity)
  ((pid :initarg :pid
        :type (or null integer)
        :initform nil
        :accessor dbear-lock-pid
        :documentation "Process ID holding the lock.")
   (lock-type :initarg :lock-type
              :type (or null string)
              :initform nil
              :accessor dbear-lock-type
              :documentation "Lock type (relation, tuple, etc.).")
   (mode :initarg :mode
         :type (or null string)
         :initform nil
         :accessor dbear-lock-mode
         :documentation "Lock mode (AccessShareLock, etc.).")
   (granted-p :initarg :granted-p
              :type boolean
              :initform nil
              :accessor dbear-lock-granted-p
              :documentation "Whether lock is granted.")
   (relation :initarg :relation
             :type (or null string)
             :initform nil
             :accessor dbear-lock-relation
             :documentation "Locked relation name.")
   (waiting-p :initarg :waiting-p
              :type boolean
              :initform nil
              :accessor dbear-lock-waiting-p
              :documentation "Whether waiting for lock."))
  "Represents a database lock.")

;;; Proxy Configuration

(defclass dbear-proxy-config ()
  ((type :initarg :type
         :type symbol
         :initform 'none
         :accessor dbear-proxy-config-type
         :documentation "Proxy type: none, socks4, socks5, http.")
   (host :initarg :host
         :type (or null string)
         :initform nil
         :accessor dbear-proxy-config-host
         :documentation "Proxy server hostname.")
   (port :initarg :port
         :type integer
         :initform 1080
         :accessor dbear-proxy-config-port
         :documentation "Proxy server port.")
   (user :initarg :user
         :type (or null string)
         :initform nil
         :accessor dbear-proxy-config-user
         :documentation "Proxy username (optional).")
   (password :initarg :password
             :type (or null string)
             :initform nil
             :accessor dbear-proxy-config-password
             :documentation "Proxy password (optional)."))
  "Proxy configuration for SSH connections.")

(cl-defmethod dbear-proxy-config-enabled-p ((config dbear-proxy-config))
  "Return non-nil if proxy CONFIG is enabled."
  (and (not (eq (dbear-proxy-config-type config) 'none))
       (dbear-proxy-config-host config)
       (not (string-empty-p (dbear-proxy-config-host config)))))

(cl-defmethod dbear-proxy-config-to-properties ((config dbear-proxy-config))
  "Convert proxy CONFIG to a property alist for the Java bridge."
  (when (dbear-proxy-config-enabled-p config)
    (let ((props `(("proxy.type" . ,(symbol-name (dbear-proxy-config-type config)))
                   ("proxy.host" . ,(dbear-proxy-config-host config))
                   ("proxy.port" . ,(number-to-string (dbear-proxy-config-port config))))))
      (when (dbear-proxy-config-user config)
        (push `("proxy.user" . ,(dbear-proxy-config-user config)) props))
      (when (dbear-proxy-config-password config)
        (push `("proxy.password" . ,(dbear-proxy-config-password config)) props))
      props)))

(defun dbear-make-proxy-config (&rest args)
  "Create a new proxy configuration with ARGS."
  (apply #'make-instance 'dbear-proxy-config args))

;;; Network Hop (unified SSH/Proxy hop for chaining)

(defclass dbear-network-hop ()
  ((hop-type :initarg :hop-type
             :type symbol
             :initform 'ssh
             :accessor dbear-network-hop-type
             :documentation "Hop type: ssh, socks4, socks5, http.")
   (host :initarg :host
         :type (or null string)
         :initform nil
         :accessor dbear-network-hop-host)
   (port :initarg :port
         :type integer
         :initform 22
         :accessor dbear-network-hop-port)
   (user :initarg :user
         :type (or null string)
         :initform nil
         :accessor dbear-network-hop-user)
   (password :initarg :password
             :type (or null string)
             :initform nil
             :accessor dbear-network-hop-password)
   (auth-type :initarg :auth-type
              :type symbol
              :initform 'password
              :accessor dbear-network-hop-auth-type
              :documentation "SSH auth type: password, public-key, agent. Ignored for proxy hops.")
   (private-key-path :initarg :private-key-path
                     :type (or null string)
                     :initform nil
                     :accessor dbear-network-hop-private-key-path)
   (passphrase :initarg :passphrase
               :type (or null string)
               :initform nil
               :accessor dbear-network-hop-passphrase))
  "A single hop in a network path (SSH or Proxy).")

(cl-defmethod dbear-network-hop-ssh-p ((hop dbear-network-hop))
  "Return non-nil if HOP is an SSH hop."
  (eq (dbear-network-hop-type hop) 'ssh))

(cl-defmethod dbear-network-hop-proxy-p ((hop dbear-network-hop))
  "Return non-nil if HOP is a proxy hop."
  (memq (dbear-network-hop-type hop) '(socks4 socks5 http)))

(cl-defmethod dbear-network-hop-to-properties ((hop dbear-network-hop) prefix)
  "Convert HOP to properties with PREFIX."
  (let ((props `((,(concat prefix "type") . ,(symbol-name (dbear-network-hop-type hop)))
                 (,(concat prefix "host") . ,(or (dbear-network-hop-host hop) ""))
                 (,(concat prefix "port") . ,(number-to-string (dbear-network-hop-port hop))))))
    (when (dbear-network-hop-user hop)
      (push `(,(concat prefix "user") . ,(dbear-network-hop-user hop)) props))
    (when (dbear-network-hop-password hop)
      (push `(,(concat prefix "password") . ,(dbear-network-hop-password hop)) props))
    (when (dbear-network-hop-ssh-p hop)
      (push `(,(concat prefix "authType") . ,(pcase (dbear-network-hop-auth-type hop)
                                               ('public-key "publicKey")
                                               ('agent "agent")
                                               (_ "password"))) props)
      (when (dbear-network-hop-private-key-path hop)
        (push `(,(concat prefix "privateKeyPath") . ,(expand-file-name (dbear-network-hop-private-key-path hop))) props))
      (when (dbear-network-hop-passphrase hop)
        (push `(,(concat prefix "passphrase") . ,(dbear-network-hop-passphrase hop)) props)))
    props))

(cl-defmethod dbear-network-hop-display ((hop dbear-network-hop))
  "Return display string for HOP."
  (let ((type (dbear-network-hop-type hop))
        (host (dbear-network-hop-host hop))
        (port (dbear-network-hop-port hop))
        (user (dbear-network-hop-user hop)))
    (if (eq type 'ssh)
        (format "SSH %s@%s:%d" (or user "?") (or host "?") port)
      (format "%s %s:%d" (upcase (symbol-name type)) (or host "?") port))))

(defun dbear-make-network-hop (&rest args)
  "Create a new network hop with ARGS."
  (apply #'make-instance 'dbear-network-hop args))

(defun dbear-make-ssh-hop (&rest args)
  "Create a new SSH hop with ARGS."
  (apply #'dbear-make-network-hop :hop-type 'ssh args))

(defun dbear-make-proxy-hop (type &rest args)
  "Create a new proxy hop of TYPE with ARGS."
  (apply #'dbear-make-network-hop :hop-type type :port 1080 args))

;;; Network Path (chain of hops)

(defclass dbear-network-path ()
  ((hops :initarg :hops
         :type list
         :initform nil
         :accessor dbear-network-path-hops
         :documentation "List of dbear-network-hop objects.")
   (keep-alive-interval :initarg :keep-alive-interval
                        :type integer
                        :initform 30
                        :accessor dbear-network-path-keep-alive-interval)
   (connection-timeout :initarg :connection-timeout
                       :type integer
                       :initform 30000
                       :accessor dbear-network-path-connection-timeout)
   (local-port :initarg :local-port
               :type (or null integer)
               :initform nil
               :accessor dbear-network-path-local-port))
  "A network path consisting of multiple hops to reach the database.")

(cl-defmethod dbear-network-path-enabled-p ((path dbear-network-path))
  "Return non-nil if PATH has any hops."
  (and (dbear-network-path-hops path)
       (> (length (dbear-network-path-hops path)) 0)))

(cl-defmethod dbear-network-path-to-properties ((path dbear-network-path))
  "Convert PATH to properties for the Java bridge."
  (when (dbear-network-path-enabled-p path)
    (let* ((hops (dbear-network-path-hops path))
           (props `(("network.hops.count" . ,(number-to-string (length hops)))
                    ("network.keepAliveInterval" . ,(number-to-string (dbear-network-path-keep-alive-interval path)))
                    ("network.connectionTimeout" . ,(number-to-string (dbear-network-path-connection-timeout path))))))
      (when (dbear-network-path-local-port path)
        (push `("network.localPort" . ,(number-to-string (dbear-network-path-local-port path))) props))
      (cl-loop for hop in hops
               for i from 0
               do (let ((prefix (format "network.hops.%d." i)))
                    (setq props (append (dbear-network-hop-to-properties hop prefix) props))))
      props)))

(cl-defmethod dbear-network-path-display ((path dbear-network-path))
  "Return display string for PATH."
  (if (dbear-network-path-enabled-p path)
      (mapconcat #'dbear-network-hop-display (dbear-network-path-hops path) " -> ")
    "Direct connection"))

(defun dbear-make-network-path (&rest args)
  "Create a new network path with ARGS."
  (apply #'make-instance 'dbear-network-path args))

;;; SSH Configuration (legacy, kept for backward compatibility)

(defclass dbear-ssh-jump-host ()
  ((host :initarg :host
         :type (or null string)
         :initform nil
         :accessor dbear-ssh-jump-host-host)
   (port :initarg :port
         :type integer
         :initform 22
         :accessor dbear-ssh-jump-host-port)
   (user :initarg :user
         :type (or null string)
         :initform nil
         :accessor dbear-ssh-jump-host-user)
   (auth-type :initarg :auth-type
              :type symbol
              :initform 'password
              :accessor dbear-ssh-jump-host-auth-type)
   (password :initarg :password
             :type (or null string)
             :initform nil
             :accessor dbear-ssh-jump-host-password)
   (private-key-path :initarg :private-key-path
                     :type (or null string)
                     :initform nil
                     :accessor dbear-ssh-jump-host-private-key-path)
   (passphrase :initarg :passphrase
               :type (or null string)
               :initform nil
               :accessor dbear-ssh-jump-host-passphrase))
  "SSH jump host (bastion) configuration for multi-hop tunneling.")

(defun dbear-make-ssh-jump-host (&rest args)
  "Create a new SSH jump host with ARGS."
  (apply #'make-instance 'dbear-ssh-jump-host args))

(defclass dbear-ssh-config ()
  ((enabled :initarg :enabled
            :type boolean
            :initform nil
            :accessor dbear-ssh-config-enabled
            :documentation "Whether SSH tunnel is enabled.")
   (host :initarg :host
         :type (or null string)
         :initform nil
         :accessor dbear-ssh-config-host
         :documentation "Final SSH server hostname (closest to database).")
   (port :initarg :port
         :type integer
         :initform 22
         :accessor dbear-ssh-config-port
         :documentation "Final SSH server port.")
   (user :initarg :user
         :type (or null string)
         :initform nil
         :accessor dbear-ssh-config-user
         :documentation "Final SSH username.")
   (auth-type :initarg :auth-type
              :type symbol
              :initform 'password
              :accessor dbear-ssh-config-auth-type
              :documentation "Authentication type: password, public-key, agent.")
   (password :initarg :password
             :type (or null string)
             :initform nil
             :accessor dbear-ssh-config-password
             :documentation "SSH password (for password auth).")
   (private-key-path :initarg :private-key-path
                     :type (or null string)
                     :initform nil
                     :accessor dbear-ssh-config-private-key-path
                     :documentation "Path to private key file.")
   (passphrase :initarg :passphrase
               :type (or null string)
               :initform nil
               :accessor dbear-ssh-config-passphrase
               :documentation "Passphrase for private key.")
   (local-port :initarg :local-port
               :type (or null integer)
               :initform nil
               :accessor dbear-ssh-config-local-port
               :documentation "Local port for forwarding (auto-assigned if nil).")
   (keep-alive-interval :initarg :keep-alive-interval
                        :type integer
                        :initform 30
                        :accessor dbear-ssh-config-keep-alive-interval
                        :documentation "SSH keep-alive interval in seconds.")
   (connection-timeout :initarg :connection-timeout
                       :type integer
                       :initform 30000
                       :accessor dbear-ssh-config-connection-timeout
                       :documentation "Connection timeout in milliseconds.")
   (jump-hosts :initarg :jump-hosts
                :type list
                :initform nil
                :accessor dbear-ssh-config-jump-hosts
                :documentation "List of dbear-ssh-jump-host objects for multi-hop.")
   (proxy :initarg :proxy
          :initform nil
          :accessor dbear-ssh-config-proxy
          :documentation "Proxy configuration (dbear-proxy-config) for SSH connection."))
  "SSH tunnel configuration for database connections.")

(cl-defmethod dbear-ssh-config-to-properties ((config dbear-ssh-config))
  "Convert SSH CONFIG to a property alist for the Java bridge."
  (when (dbear-ssh-config-enabled config)
    (let ((props `(("ssh.enabled" . "true")
                   ("ssh.host" . ,(or (dbear-ssh-config-host config) ""))
                   ("ssh.port" . ,(number-to-string (dbear-ssh-config-port config)))
                   ("ssh.user" . ,(or (dbear-ssh-config-user config) ""))
                   ("ssh.authType" . ,(pcase (dbear-ssh-config-auth-type config)
                                        ('public-key "publicKey")
                                        ('agent "agent")
                                        (_ "password"))))))
      (when (dbear-ssh-config-password config)
        (push `("ssh.password" . ,(dbear-ssh-config-password config)) props))
      (when (dbear-ssh-config-private-key-path config)
        (push `("ssh.privateKeyPath" . ,(expand-file-name (dbear-ssh-config-private-key-path config))) props))
      (when (dbear-ssh-config-passphrase config)
        (push `("ssh.passphrase" . ,(dbear-ssh-config-passphrase config)) props))
      (when (dbear-ssh-config-local-port config)
        (push `("ssh.localPort" . ,(number-to-string (dbear-ssh-config-local-port config))) props))
      (push `("ssh.keepAliveInterval" . ,(number-to-string (dbear-ssh-config-keep-alive-interval config))) props)
      (push `("ssh.connectionTimeout" . ,(number-to-string (dbear-ssh-config-connection-timeout config))) props)
      
      (let ((jump-hosts (dbear-ssh-config-jump-hosts config)))
        (when jump-hosts
          (push `("ssh.jumpHosts.count" . ,(number-to-string (length jump-hosts))) props)
          (cl-loop for jump in jump-hosts
                   for i from 0
                   do (let ((prefix (format "ssh.jumpHosts.%d." i)))
                        (push `(,(concat prefix "host") . ,(or (dbear-ssh-jump-host-host jump) "")) props)
                        (push `(,(concat prefix "port") . ,(number-to-string (dbear-ssh-jump-host-port jump))) props)
                        (push `(,(concat prefix "user") . ,(or (dbear-ssh-jump-host-user jump) "")) props)
                        (push `(,(concat prefix "authType") . ,(pcase (dbear-ssh-jump-host-auth-type jump)
                                                                 ('public-key "publicKey")
                                                                 ('agent "agent")
                                                                 (_ "password"))) props)
                        (when (dbear-ssh-jump-host-password jump)
                          (push `(,(concat prefix "password") . ,(dbear-ssh-jump-host-password jump)) props))
                        (when (dbear-ssh-jump-host-private-key-path jump)
                          (push `(,(concat prefix "privateKeyPath") . ,(expand-file-name (dbear-ssh-jump-host-private-key-path jump))) props))
                        (when (dbear-ssh-jump-host-passphrase jump)
                           (push `(,(concat prefix "passphrase") . ,(dbear-ssh-jump-host-passphrase jump)) props))))))
      ;; Add proxy configuration if present
      (let ((proxy (dbear-ssh-config-proxy config)))
        (when (and proxy (dbear-proxy-config-enabled-p proxy))
          (setq props (append (dbear-proxy-config-to-properties proxy) props))))
      props)))

(defun dbear-make-ssh-config (&rest args)
  "Create a new SSH configuration with ARGS."
  (apply #'make-instance 'dbear-ssh-config args))

;;; Category (Virtual container for tree grouping)

(defclass dbear-category (dbear-entity)
  ((category-type :initarg :category-type
                  :type symbol
                  :initform 'generic
                  :accessor dbear-category-type
                  :documentation "Category type: tables, views, procedures, etc.")
   (items :initarg :items
          :type list
          :initform nil
          :accessor dbear-category-items
          :documentation "List of items in this category."))
  "Virtual container for grouping entities in tree view.")

;;; Entity Actions (CRUD Interface)

(cl-defgeneric dbear-entity-load-children (entity)
  "Load children of ENTITY from the database.")

(cl-defmethod dbear-entity-load-children :around ((entity dbear-entity))
  "Guard against concurrent loads on ENTITY.
Skips the load if already in progress.  Increments the generation counter
so stale callbacks from previous loads can be detected and discarded.
If loading has been in progress for more than 60 seconds, resets the flag
to allow retrying a stalled load."
  (when (dbear-entity-loading-p entity)
    ;; Check for stale loading state (timeout after 60 seconds)
    (let ((started (dbear-entity-load-started-at entity)))
      (if (and started (> (- (float-time) started) 60))
          (progn
            (oset entity loading-p nil)
            (oset entity load-started-at nil)
            (message "DBear: Loading timeout for %s, retrying..." (dbear-entity-name entity)))
        (cl-return-from dbear-entity-load-children nil))))
  (oset entity loading-p t)
  (oset entity load-started-at (float-time))
  (cl-incf (dbear-entity-load-generation entity))
  (cl-call-next-method))

(cl-defgeneric dbear-entity-refresh (entity)
  "Refresh ENTITY data from the database.")

(cl-defgeneric dbear-entity-create (entity)
  "Create ENTITY in the database.")

(cl-defgeneric dbear-entity-update (entity)
  "Update ENTITY in the database.")

(cl-defgeneric dbear-entity-delete (entity)
  "Delete ENTITY from the database.")

(cl-defgeneric dbear-entity-get-ddl (entity)
  "Get DDL statement for ENTITY.")

(cl-defgeneric dbear-entity-get-data (entity &optional limit offset)
  "Get data from ENTITY (for tables/views).")

(cl-defgeneric dbear-entity-load-details (entity &optional callback)
  "Load detailed information for ENTITY (columns, indexes, constraints).
This is the second tier of loading — called when the user explicitly expands
or selects an entity that was previously loaded with metadata only.")

(cl-defmethod dbear-entity-load-details ((entity dbear-entity) &optional callback)
  "Default: entities that do not support two-tier loading are already fully loaded."
  (when callback (funcall callback entity)))

(cl-defgeneric dbear-entity-unload (entity)
  "Unload detailed children to free memory.
Resets the entity to Tier 1 state (metadata only).")

(cl-defmethod dbear-entity-unload ((entity dbear-entity))
  "Clear children and reset loading state."
  (oset entity loaded-p nil)
  (oset entity loading-p nil)
  (oset entity detail-loaded-p nil)
  (oset entity load-started-at nil))

;;; Memory monitoring

(defvar dbear-entity--loaded-count 0
  "Number of fully-loaded entities for memory monitoring.")

(defun dbear-entity-memory-stats ()
  "Display memory usage statistics for loaded entities."
  (interactive)
  (message "DBear: %d entities fully loaded" dbear-entity--loaded-count))

;;; CRUD Implementations

(declare-function dbear-core-metadata "dbear-core")
(declare-function dbear-core-query "dbear-core")
(declare-function dbear-core-quote-identifier "dbear-core")

;; Connection

(cl-defmethod dbear-entity-load-children ((conn dbear-connection))
  "Load databases for CONNECTION."
  (require 'dbear-core)
  (unless (dbear-connection-connected-p conn)
    (setf (dbear-entity-loading-p conn) nil)
    (error "Connection %s is not connected" (dbear-connection-id conn)))
  
  (let ((conn-id (dbear-connection-id conn))
        (gen (dbear-entity-load-generation conn)))
    (dbear-core-metadata
     conn-id "catalogs"
     :callback
     (lambda (response)
       (when (= gen (dbear-entity-load-generation conn))
         (let* ((data (alist-get 'data response))
                (catalogs (alist-get 'catalogs data))
                (databases nil))
           (dolist (catalog catalogs)
             (let ((db-name (alist-get 'name catalog)))
               (push (dbear-make-database db-name conn) databases)))
           (setf (dbear-connection-databases conn) (nreverse databases))
           (setf (dbear-entity-loaded-p conn) t)
           (setf (dbear-entity-loading-p conn) nil)
           (run-hook-with-args 'dbear-entity-loaded-hook conn))))
     :error-callback
     (lambda (err)
       (when (= gen (dbear-entity-load-generation conn))
         (setf (dbear-entity-loading-p conn) nil))
       (dbear-error-handle err "Loading databases")))))

(cl-defmethod dbear-entity-refresh ((conn dbear-connection))
  "Refresh connection metadata."
  (cl-incf (dbear-entity-load-generation conn))
  (setf (dbear-entity-loaded-p conn) nil)
  (setf (dbear-entity-loading-p conn) nil)
  (setf (dbear-connection-databases conn) nil)
  (dbear-entity-load-children conn))

;; Database

(cl-defmethod dbear-entity-load-children ((db dbear-database))
  "Load schemas for DATABASE."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection db))
         (conn-id (dbear-connection-id conn))
         (catalog (dbear-entity-name db))
         (gen (dbear-entity-load-generation db)))
    (dbear-core-metadata
     conn-id "schemas"
     :catalog catalog
     :callback
     (lambda (response)
       (when (= gen (dbear-entity-load-generation db))
         (let* ((data (alist-get 'data response))
                (schema-list (alist-get 'schemas data))
                (schemas nil))
           (dolist (schema-data schema-list)
             (let ((schema-name (alist-get 'name schema-data)))
               (push (dbear-make-schema schema-name db) schemas)))
           ;; For databases without schemas (e.g. MySQL/SQLite), expose a default
           ;; catalog-direct schema node so tables remain browsable.
           (unless schemas
             (push (dbear-make-schema "" db) schemas))
           (setf (dbear-database-schemas db) (nreverse schemas))
           (setf (dbear-entity-loaded-p db) t)
           (setf (dbear-entity-loading-p db) nil)
           (run-hook-with-args 'dbear-entity-loaded-hook db))))
     :error-callback
     (lambda (err)
       (when (= gen (dbear-entity-load-generation db))
         (setf (dbear-entity-loading-p db) nil))
       (dbear-error-handle err "Loading schemas")))))

(cl-defmethod dbear-entity-refresh ((db dbear-database))
  "Refresh database metadata."
  (cl-incf (dbear-entity-load-generation db))
  (setf (dbear-entity-loaded-p db) nil)
  (setf (dbear-entity-loading-p db) nil)
  (setf (dbear-database-schemas db) nil)
  ;; Clear cached lazy-loaded categories (extensions, roles, etc.)
  (setf (dbear-entity-metadata db)
        (cl-remove-if (lambda (pair) (string-prefix-p ":category-" (symbol-name (car pair))))
                      (dbear-entity-metadata db)))
  (dbear-entity-load-children db))

;; Schema

(cl-defmethod dbear-entity-load-children ((schema dbear-schema))
  "Load tables, views, procedures for SCHEMA."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection schema))
         (conn-id (dbear-connection-id conn))
         (db (dbear-entity-parent schema))
         (catalog (dbear-entity-name db))
         (schema-name (dbear-entity-name schema))
         (gen (dbear-entity-load-generation schema))
         ;; 6 parallel requests: tables, views, procedures, functions,
         ;; sequences, materialized-views
         (barrier (dbear-async-barrier-create
                   :count 6
                   :timeout 60
                   :callback
                   (lambda (results errors)
                     (dbear-async-barrier-report-errors errors "schema-load")
                     (when (= gen (dbear-entity-load-generation schema))
                       ;; Merge functions into procedures (deferred to avoid race)
                       (let ((funcs (cdr (assq 'functions results))))
                         (when funcs
                           (dolist (func funcs)
                             (unless (cl-find (dbear-entity-name func)
                                              (dbear-schema-procedures schema)
                                              :key #'dbear-entity-name
                                              :test #'string=)
                               (push func (dbear-schema-procedures schema))))))
                       ;; Merge materialized views into views (deferred to avoid race)
                       (let ((mvs (cdr (assq 'materialized-views results))))
                         (when mvs
                           (dolist (mv mvs)
                             (push mv (dbear-schema-views schema)))))
                       (setf (dbear-entity-loaded-p schema) t)
                       (setf (dbear-entity-loading-p schema) nil))))))

    ;; Load tables
    (let ((cb (dbear-async-barrier-cb barrier 'tables)))
      (dbear-core-metadata
       conn-id "tables"
       :catalog catalog
       :schema schema-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation schema))
           (let* ((data (alist-get 'data response))
                  (table-list (alist-get 'tables data))
                  (tables nil))
             (dolist (table-data table-list)
               (let ((table-name (alist-get 'name table-data))
                     (table-type (alist-get 'type table-data)))
                 (push (dbear-make-table table-name schema
                                         :table-type table-type)
                       tables)))
             (setf (dbear-schema-tables schema) (nreverse tables))))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'tables)))

    ;; Load views
    (let ((cb (dbear-async-barrier-cb barrier 'views)))
      (dbear-core-metadata
       conn-id "views"
       :catalog catalog
       :schema schema-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation schema))
           (let* ((data (alist-get 'data response))
                  (view-list (alist-get 'views data))
                  (views nil))
             (dolist (view-data view-list)
               (let ((view-name (alist-get 'name view-data)))
                 (push (dbear-make-view view-name schema) views)))
             (setf (dbear-schema-views schema) (nreverse views))))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'views)))

    ;; Load procedures
    (let ((cb (dbear-async-barrier-cb barrier 'procedures)))
      (dbear-core-metadata
       conn-id "procedures"
       :catalog catalog
       :schema schema-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation schema))
           (let* ((data (alist-get 'data response))
                  (proc-list (alist-get 'procedures data))
                  (procedures nil))
             (dolist (proc-data proc-list)
               (let ((proc-name (alist-get 'name proc-data))
                     (proc-type (alist-get 'type proc-data)))
                 (push (dbear-make-procedure proc-name schema
                                             :procedure-type proc-type)
                       procedures)))
             (setf (dbear-schema-procedures schema) (nreverse procedures))))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'procedures)))

    ;; Load functions (collected into barrier results, merged in final callback)
    (let ((cb (dbear-async-barrier-cb barrier 'functions)))
      (dbear-core-metadata
       conn-id "functions"
       :catalog catalog
       :schema schema-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation schema))
           (let* ((data (alist-get 'data response))
                  (func-list (alist-get 'functions data))
                  (funcs nil))
             (when func-list
               (dolist (func-data func-list)
                 (let ((func-name (alist-get 'name func-data))
                       (func-type (or (alist-get 'type func-data) "FUNCTION")))
                   (push (dbear-make-procedure func-name schema
                                               :procedure-type func-type)
                         funcs))))
             ;; Pass collected functions as barrier result for deferred merge
             (funcall cb (nreverse funcs))))
         (unless (= gen (dbear-entity-load-generation schema))
           (funcall cb nil)))
       :error-callback (dbear-async-barrier-err barrier 'functions)))

    ;; Load sequences
    (let ((cb (dbear-async-barrier-cb barrier 'sequences)))
      (dbear-core-metadata
       conn-id "sequences"
       :catalog catalog
       :schema schema-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation schema))
           (let* ((data (alist-get 'data response))
                  (seq-list (alist-get 'sequences data))
                  (sequences nil))
             (dolist (seq-data seq-list)
               (let ((seq-name (alist-get 'name seq-data))
                     (current (alist-get 'current_value seq-data))
                     (increment (alist-get 'increment seq-data))
                     (start-val (alist-get 'start_value seq-data))
                     (min-val (alist-get 'min_value seq-data))
                     (max-val (alist-get 'max_value seq-data))
                     (data-type (alist-get 'data_type seq-data))
                     (is-cyclic (alist-get 'is_cyclic seq-data)))
                 (push (dbear-make-sequence seq-name schema
                                            :current-value current
                                            :increment increment
                                            :start-value start-val
                                            :min-value min-val
                                            :max-value max-val)
                       sequences)
                 ;; Store extra fields in metadata
                 (let ((seq (car sequences)))
                   (when data-type
                     (push (cons 'data-type data-type) (dbear-entity-metadata seq)))
                   (when is-cyclic
                     (push (cons 'cyclic t) (dbear-entity-metadata seq))))))
             (setf (dbear-schema-sequences schema) (nreverse sequences))))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'sequences)))

    ;; Load materialized views (collected into barrier results, merged in final callback)
    (let ((cb (dbear-async-barrier-cb barrier 'materialized-views)))
      (dbear-core-metadata
       conn-id "materialized_views"
       :catalog catalog
       :schema schema-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation schema))
           (let* ((data (alist-get 'data response))
                  (mv-list (alist-get 'materialized_views data))
                  (mvs nil))
             (when mv-list
               (dolist (mv-data mv-list)
                 (let ((mv-name (alist-get 'name mv-data)))
                   (push (dbear-make-view mv-name schema :materialized-p t) mvs))))
             ;; Pass collected mat-views as barrier result for deferred merge
             (funcall cb (nreverse mvs))))
         (unless (= gen (dbear-entity-load-generation schema))
           (funcall cb nil)))
       :error-callback (dbear-async-barrier-err barrier 'materialized-views)))))

(cl-defmethod dbear-entity-refresh ((schema dbear-schema))
  "Refresh schema metadata."
  (cl-incf (dbear-entity-load-generation schema))
  (setf (dbear-entity-loaded-p schema) nil)
  (setf (dbear-entity-loading-p schema) nil)
  (setf (dbear-schema-tables schema) nil)
  (setf (dbear-schema-views schema) nil)
  (setf (dbear-schema-procedures schema) nil)
  (setf (dbear-schema-sequences schema) nil)
  ;; Clear cached lazy-loaded categories (triggers, etc.)
  (setf (dbear-entity-metadata schema)
        (cl-remove-if (lambda (pair) (string-prefix-p ":category-" (symbol-name (car pair))))
                      (dbear-entity-metadata schema)))
  (dbear-entity-load-children schema))

;; Table

(cl-defmethod dbear-entity-load-children ((table dbear-table))
  "Load columns, indexes, constraints for TABLE."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection table))
         (conn-id (dbear-connection-id conn))
         (schema (dbear-entity-parent table))
         (db (dbear-entity-parent schema))
         (catalog (dbear-entity-name db))
         (schema-name (dbear-entity-name schema))
         (table-name (dbear-entity-name table))
         (gen (dbear-entity-load-generation table))
         (barrier (dbear-async-barrier-create
                   :count 4
                   :timeout 30
                   :callback
                   (lambda (_results errors)
                     (dbear-async-barrier-report-errors errors "table-load")
                     (when (= gen (dbear-entity-load-generation table))
                       (setf (dbear-entity-loaded-p table) t)
                       (setf (dbear-entity-loading-p table) nil)
                       (dbear-entity--table-detail-finalize table))))))

    ;; Load columns
    (let ((cb (dbear-async-barrier-cb barrier 'columns)))
      (dbear-core-metadata
       conn-id "columns"
       :catalog catalog
       :schema schema-name
       :table table-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation table))
           (let* ((data (alist-get 'data response))
                  (column-list (alist-get 'columns data))
                  (columns nil))
             (dolist (col-data column-list)
               (let ((col-name (alist-get 'name col-data))
                     (data-type (alist-get 'type col-data))
                     (size (alist-get 'size col-data))
                     (nullable (alist-get 'nullable col-data))
                     (ordinal (alist-get 'ordinal col-data)))
                 (push (dbear-make-column col-name table
                                          :data-type data-type
                                          :size size
                                          :nullable-p nullable
                                          :ordinal ordinal)
                       columns)))
             (setf (dbear-table-columns table) (nreverse columns))))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'columns)))

    ;; Load indexes
    (let ((cb (dbear-async-barrier-cb barrier 'indexes)))
      (dbear-core-metadata
       conn-id "indexes"
       :catalog catalog
       :schema schema-name
       :table table-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation table))
           (let* ((data (alist-get 'data response))
                  (index-list (alist-get 'indexes data))
                  (indexes nil))
             (dolist (idx-data index-list)
               (let ((idx-name (alist-get 'name idx-data))
                     (unique (alist-get 'unique idx-data))
                     (columns (alist-get 'columns idx-data)))
                 (push (dbear-make-index idx-name table
                                         :unique-p unique
                                         :columns columns)
                       indexes)))
             (setf (dbear-table-indexes table) (nreverse indexes))))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'indexes)))

    ;; Load primary keys
    (let ((cb (dbear-async-barrier-cb barrier 'primary-keys)))
      (dbear-core-metadata
       conn-id "primary_keys"
       :catalog catalog
       :schema schema-name
       :table table-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation table))
           (let* ((data (alist-get 'data response))
                  (pk-list (alist-get 'primary_keys data)))
             (when pk-list
               (let ((pk-name (alist-get 'pk_name (car pk-list)))
                     (pk-columns (mapcar (lambda (pk) (alist-get 'column pk)) pk-list)))
                 (push (dbear-make-constraint (or pk-name "PRIMARY")
                                              table
                                              :constraint-type "PRIMARY KEY"
                                              :columns pk-columns)
                       (dbear-table-constraints table))))))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'primary-keys)))

    ;; Load foreign keys
    (let ((cb (dbear-async-barrier-cb barrier 'foreign-keys)))
      (dbear-core-metadata
       conn-id "foreign_keys"
       :catalog catalog
       :schema schema-name
       :table table-name
       :callback
       (lambda (response)
         (when (= gen (dbear-entity-load-generation table))
           (let* ((data (alist-get 'data response))
                  (fk-list (alist-get 'foreign_keys data))
                  (fk-groups (make-hash-table :test 'equal)))
             (dolist (fk fk-list)
               (let ((fk-name (alist-get 'fk_name fk)))
                 (push fk (gethash fk-name fk-groups))))
             (maphash
              (lambda (fk-name fks)
                (let ((ref-table (alist-get 'pk_table (car fks)))
                      (columns (mapcar (lambda (fk) (alist-get 'fk_column fk)) fks)))
                  (push (dbear-make-constraint fk-name table
                                               :constraint-type "FOREIGN KEY"
                                               :columns columns
                                               :ref-table ref-table)
                        (dbear-table-constraints table))))
              fk-groups)))
         (funcall cb t))
       :error-callback (dbear-async-barrier-err barrier 'foreign-keys)))))

(cl-defmethod dbear-entity-refresh ((table dbear-table))
  "Refresh table metadata."
  (cl-incf (dbear-entity-load-generation table))
  (setf (dbear-entity-loaded-p table) nil)
  (setf (dbear-entity-loading-p table) nil)
  (setf (dbear-entity-detail-loaded-p table) nil)
  (setf (dbear-table-columns table) nil)
  (setf (dbear-table-indexes table) nil)
  (setf (dbear-table-constraints table) nil)
  (dbear-entity-load-children table))

(cl-defmethod dbear-entity-load-details ((table dbear-table) &optional callback)
  "Load columns, indexes, and constraints for TABLE (Tier 2).
If detail is already loaded, immediately invoke CALLBACK."
  (if (dbear-entity-detail-loaded-p table)
      (when callback (funcall callback table))
    (when callback
      (push (cons :detail-callback callback)
            (dbear-entity-metadata table)))
    (dbear-entity-load-children table)))

(defun dbear-entity--table-detail-finalize (table)
  "Mark TABLE detail-loaded-p and fire any pending detail callback.
Called after `dbear-entity-load-children' completes for TABLE."
  (oset table detail-loaded-p t)
  (cl-incf dbear-entity--loaded-count)
  (let* ((meta (dbear-entity-metadata table))
         (cb-pair (assq :detail-callback meta)))
    (when cb-pair
      (setf (dbear-entity-metadata table)
            (cl-remove :detail-callback meta :key #'car))
      (funcall (cdr cb-pair) table))))

(defun dbear-entity--view-detail-finalize (view)
  "Mark VIEW detail-loaded-p and fire any pending detail callback."
  (oset view detail-loaded-p t)
  (cl-incf dbear-entity--loaded-count)
  (let* ((meta (dbear-entity-metadata view))
         (cb-pair (assq :detail-callback meta)))
    (when cb-pair
      (setf (dbear-entity-metadata view)
            (cl-remove :detail-callback meta :key #'car))
      (funcall (cdr cb-pair) view))))

(defun dbear-entity--paginated-sql (table-name driver &optional limit offset)
  "Generate paginated SELECT SQL for TABLE-NAME appropriate for DRIVER.
LIMIT and OFFSET default to 1000 and 0."
  (let ((lim (or limit 1000))
        (off (or offset 0))
        (drv (downcase (or driver ""))))
    (cond
     ;; SQL Server / Sybase
     ((string-match-p "mssql\\|sqlserver\\|sybase" drv)
      (if (> off 0)
          (format "SELECT * FROM %s ORDER BY 1 OFFSET %d ROWS FETCH NEXT %d ROWS ONLY"
                  table-name off lim)
        (format "SELECT TOP %d * FROM %s" lim table-name)))
     ;; Oracle
     ((string-match-p "oracle" drv)
      (format "SELECT * FROM %s OFFSET %d ROWS FETCH NEXT %d ROWS ONLY"
              table-name off lim))
     ;; DB2
     ((string-match-p "db2" drv)
      (format "SELECT * FROM %s OFFSET %d ROWS FETCH FIRST %d ROWS ONLY"
              table-name off lim))
     ;; Default: PostgreSQL, MySQL, SQLite, etc.
     (t
      (format "SELECT * FROM %s LIMIT %d OFFSET %d"
              table-name lim off)))))

(cl-defmethod dbear-entity-get-data ((table dbear-table) &optional limit offset)
  "Get data from TABLE with optional LIMIT and OFFSET."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection table))
         (conn-id (dbear-connection-id conn))
         (driver (dbear-connection-driver conn))
         (safe-name (dbear-entity-quoted-full-name table))
         (sql (dbear-entity--paginated-sql safe-name driver limit offset)))
    (dbear-core-query conn-id sql)))

(cl-defmethod dbear-entity-get-ddl ((table dbear-table))
  "Get DDL for TABLE."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection table))
         (conn-id (dbear-connection-id conn))
         (driver (dbear-connection-driver conn))
         (safe-name (dbear-entity-quoted-full-name table))
         (escaped-name (replace-regexp-in-string "'" "''" (dbear-entity-name table))))
    ;; Driver-specific DDL retrieval
    (cond
     ((string-match-p "postgres" driver)
      (dbear-core-query
       conn-id
       (format "SELECT pg_get_tabledef('%s'::regclass)" escaped-name)))
     ((string-match-p "mysql" driver)
      (dbear-core-query
       conn-id
       (format "SHOW CREATE TABLE %s" safe-name)))
     ((string-match-p "sqlite" driver)
      (dbear-core-query
       conn-id
       (format "SELECT sql FROM sqlite_master WHERE type='table' AND name='%s'"
               escaped-name)))
     (t
      (error "DDL retrieval not supported for driver: %s" driver)))))

;; View

(cl-defmethod dbear-entity-load-children ((view dbear-view))
  "Load columns for VIEW."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection view))
         (conn-id (dbear-connection-id conn))
         (schema (dbear-entity-parent view))
         (db (dbear-entity-parent schema))
         (catalog (dbear-entity-name db))
         (schema-name (dbear-entity-name schema))
         (view-name (dbear-entity-name view))
         (gen (dbear-entity-load-generation view)))
    
    (dbear-core-metadata
     conn-id "columns"
     :catalog catalog
     :schema schema-name
     :table view-name
     :callback
     (lambda (response)
       (when (= gen (dbear-entity-load-generation view))
         (let* ((data (alist-get 'data response))
                (column-list (alist-get 'columns data))
                (columns nil))
           (dolist (col-data column-list)
             (let ((col-name (alist-get 'name col-data))
                   (data-type (alist-get 'type col-data)))
               (push (dbear-make-column col-name view
                                        :data-type data-type)
                     columns)))
           (setf (dbear-view-columns view) (nreverse columns))
           (setf (dbear-entity-loaded-p view) t)
           (setf (dbear-entity-loading-p view) nil)
           (dbear-entity--view-detail-finalize view))))
     :error-callback
     (lambda (err)
       (when (= gen (dbear-entity-load-generation view))
         (setf (dbear-entity-loading-p view) nil))
       (dbear-error-handle err "Loading view columns")))))

(cl-defmethod dbear-entity-refresh ((view dbear-view))
  "Refresh view metadata."
  (cl-incf (dbear-entity-load-generation view))
  (setf (dbear-entity-loaded-p view) nil)
  (setf (dbear-entity-loading-p view) nil)
  (setf (dbear-entity-detail-loaded-p view) nil)
  (setf (dbear-view-columns view) nil)
  (dbear-entity-load-children view))

(cl-defmethod dbear-entity-load-details ((view dbear-view) &optional callback)
  "Load columns for VIEW (Tier 2).
If detail is already loaded, immediately invoke CALLBACK."
  (if (dbear-entity-detail-loaded-p view)
      (when callback (funcall callback view))
    (when callback
      (push (cons :detail-callback callback)
            (dbear-entity-metadata view)))
    (dbear-entity-load-children view)))

(cl-defmethod dbear-entity-get-data ((view dbear-view) &optional limit offset)
  "Get data from VIEW with optional LIMIT and OFFSET."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection view))
         (conn-id (dbear-connection-id conn))
         (driver (dbear-connection-driver conn))
         (safe-name (dbear-entity-quoted-full-name view))
         (sql (dbear-entity--paginated-sql safe-name driver limit offset)))
    (dbear-core-query conn-id sql)))

(cl-defmethod dbear-entity-get-ddl ((view dbear-view))
  "Get DDL for VIEW."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection view))
         (conn-id (dbear-connection-id conn))
         (driver (dbear-connection-driver conn))
         (safe-name (dbear-entity-quoted-full-name view))
         (escaped-name (replace-regexp-in-string "'" "''" (dbear-entity-name view))))
    (cond
     ((string-match-p "postgres" driver)
      (dbear-core-query
       conn-id
       (format "SELECT pg_get_viewdef('%s'::regclass)" escaped-name)))
     ((string-match-p "mysql" driver)
      (dbear-core-query
       conn-id
       (format "SHOW CREATE VIEW %s" safe-name)))
     ((string-match-p "sqlite" driver)
      (dbear-core-query
       conn-id
       (format "SELECT sql FROM sqlite_master WHERE type='view' AND name='%s'"
               escaped-name)))
     (t
      (error "DDL retrieval not supported for driver: %s" driver)))))

;; Default implementations for entities without children

(cl-defmethod dbear-entity-load-children ((_entity dbear-column))
  "Columns have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-index))
  "Indexes have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-constraint))
  "Constraints have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-trigger))
  "Triggers have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-procedure))
  "Procedures have no children (parameters loaded separately)."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-sequence))
  "Sequences have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-extension))
  "Extensions have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-role))
  "Roles have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-tablespace))
  "Tablespaces have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-session))
  "Sessions have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((_entity dbear-lock))
  "Locks have no children."
  nil)

(cl-defmethod dbear-entity-load-children ((category dbear-category))
  "Load items for CATEGORY based on its type."
  (require 'dbear-core)
  (let* ((conn (dbear-entity-connection category))
         (conn-id (dbear-connection-id conn))
         (category-type (dbear-category-type category))
         (gen (dbear-entity-load-generation category))
         (complete-fn (lambda ()
                        (when (= gen (dbear-entity-load-generation category))
                          (setf (dbear-entity-loaded-p category) t)
                          (setf (dbear-entity-loading-p category) nil))))
         (error-fn (lambda (err context)
                     (when (= gen (dbear-entity-load-generation category))
                       (setf (dbear-entity-loading-p category) nil))
                     (dbear-error-handle err (format "Loading %s" context)))))
    (pcase category-type
      ('extensions
       (dbear-core-metadata
        conn-id "extensions"
        :callback
        (lambda (response)
          (when (= gen (dbear-entity-load-generation category))
            (let* ((data (alist-get 'data response))
                   (ext-list (alist-get 'extensions data))
                   (extensions nil))
              (dolist (ext-data ext-list)
                (let ((ext-name (alist-get 'name ext-data))
                      (version (alist-get 'version ext-data))
                      (ext-schema (alist-get 'schema ext-data))
                      (relocatable (alist-get 'relocatable ext-data)))
                  (let ((ext (dbear-make-extension ext-name category
                                                   :version version
                                                   :schema ext-schema)))
                    (when relocatable
                      (push (cons 'relocatable t) (dbear-entity-metadata ext)))
                    (push ext extensions))))
              (setf (dbear-category-items category) (nreverse extensions))))
          (funcall complete-fn))
        :error-callback
        (lambda (err) (funcall error-fn err "extensions"))))
      ('roles
       (dbear-core-metadata
        conn-id "roles"
        :callback
        (lambda (response)
          (when (= gen (dbear-entity-load-generation category))
            (let* ((data (alist-get 'data response))
                   (role-list (alist-get 'roles data))
                   (roles nil))
              (dolist (role-data role-list)
                (let ((role-name (alist-get 'name role-data))
                      (superuser (alist-get 'superuser role-data))
                      (can-login (alist-get 'can_login role-data))
                      (can-create-db (alist-get 'can_create_db role-data))
                      (can-create-role (alist-get 'can_create_role role-data))
                      (is-replication (alist-get 'is_replication role-data))
                      (conn-limit (alist-get 'connection_limit role-data)))
                  (let ((role (dbear-make-role role-name category
                                              :superuser-p superuser
                                              :can-login-p can-login
                                              :create-db-p can-create-db
                                              :create-role-p can-create-role
                                              :connection-limit conn-limit)))
                    (when is-replication
                      (push (cons 'replication t) (dbear-entity-metadata role)))
                    (push role roles))))
              (setf (dbear-category-items category) (nreverse roles))))
          (funcall complete-fn))
        :error-callback
        (lambda (err) (funcall error-fn err "roles"))))
      ('tablespaces
       (dbear-core-metadata
        conn-id "tablespaces"
        :callback
        (lambda (response)
          (when (= gen (dbear-entity-load-generation category))
            (let* ((data (alist-get 'data response))
                   (ts-list (alist-get 'tablespaces data))
                   (tablespaces nil))
              (dolist (ts-data ts-list)
                (let ((ts-name (alist-get 'name ts-data))
                      (location (alist-get 'location ts-data)))
                  (push (dbear-make-tablespace ts-name category
                                               :location location)
                        tablespaces)))
              (setf (dbear-category-items category) (nreverse tablespaces))))
          (funcall complete-fn))
        :error-callback
        (lambda (err) (funcall error-fn err "tablespaces"))))
      ('sessions
       (dbear-core-metadata
        conn-id "sessions"
        :callback
        (lambda (response)
          (when (= gen (dbear-entity-load-generation category))
            (let* ((data (alist-get 'data response))
                   (session-list (alist-get 'sessions data))
                   (sessions nil))
              (dolist (sess-data session-list)
                (let ((pid (alist-get 'pid sess-data))
                      (user (alist-get 'user sess-data))
                      (state (alist-get 'state sess-data))
                      (database (alist-get 'database sess-data))
                      (client-addr (alist-get 'client_addr sess-data))
                      (query (alist-get 'query sess-data))
                      (backend-start (alist-get 'backend_start sess-data)))
                  (push (dbear-make-session (format "PID %s" (or pid "?")) category
                                            :pid pid
                                            :user user
                                            :state state
                                            :database database
                                            :client-addr client-addr
                                            :query query
                                            :backend-start backend-start)
                        sessions)))
              (setf (dbear-category-items category) (nreverse sessions))))
          (funcall complete-fn))
        :error-callback
        (lambda (err) (funcall error-fn err "sessions"))))
      ('locks
       (dbear-core-metadata
        conn-id "locks"
        :callback
        (lambda (response)
          (when (= gen (dbear-entity-load-generation category))
            (let* ((data (alist-get 'data response))
                   (lock-list (alist-get 'locks data))
                   (locks nil))
              (dolist (lock-data lock-list)
                (let ((pid (alist-get 'pid lock-data))
                      (lock-type (alist-get 'type lock-data))
                      (mode (alist-get 'mode lock-data))
                      (granted (alist-get 'granted lock-data))
                      (relation (alist-get 'relation lock-data))
                      (database (alist-get 'database lock-data)))
                  (push (dbear-make-lock (format "PID %s - %s" (or pid "?") (or mode "?"))
                                         category
                                         :pid pid
                                         :lock-type lock-type
                                         :mode mode
                                         :granted-p granted
                                         :relation relation)
                        locks)
                  ;; Store database in metadata
                  (when database
                    (push (cons 'database database)
                          (dbear-entity-metadata (car locks))))))
              (setf (dbear-category-items category) (nreverse locks))))
          (funcall complete-fn))
        :error-callback
        (lambda (err) (funcall error-fn err "locks"))))
      ('triggers
       ;; Schema-level triggers: need catalog + schema from parent hierarchy
       (let* ((parent (dbear-entity-parent category))
              (catalog (when (and parent (dbear-entity-parent parent))
                         (dbear-entity-name (dbear-entity-parent parent))))
              (schema-name (when parent (dbear-entity-name parent))))
         (dbear-core-metadata
          conn-id "triggers"
          :catalog catalog
          :schema schema-name
          :callback
           (lambda (response)
             (when (= gen (dbear-entity-load-generation category))
               (let* ((data (alist-get 'data response))
                      (trigger-list (alist-get 'triggers data))
                      (triggers nil))
                 (dolist (trig-data trigger-list)
                   (let ((trig-name (alist-get 'name trig-data))
                         (event (or (alist-get 'event trig-data) ""))
                         (timing (or (alist-get 'timing trig-data) ""))
                         (tbl-name (alist-get 'table_name trig-data))
                         (definition (alist-get 'definition trig-data)))
                     (push (dbear-make-trigger trig-name category
                                               :event event
                                               :timing timing
                                               :table-name tbl-name
                                               :definition definition)
                           triggers)))
                 (setf (dbear-category-items category) (nreverse triggers))))
             (funcall complete-fn))
          :error-callback
          (lambda (err) (funcall error-fn err "triggers")))))
      (_
       (setf (dbear-entity-loaded-p category) t)
       (setf (dbear-entity-loading-p category) nil)))))

;; Default refresh: just reload children

(cl-defmethod dbear-entity-refresh ((entity dbear-entity))
  "Default refresh: reload children."
  (cl-incf (dbear-entity-load-generation entity))
  (setf (dbear-entity-loaded-p entity) nil)
  (setf (dbear-entity-loading-p entity) nil)
  (dbear-entity-load-children entity))

;;; Factory Functions

(defun dbear-make-connection (id &rest args)
  "Create a new connection with ID and ARGS."
  (apply #'make-instance 'dbear-connection :id id :name id args))

(defun dbear-make-database (name parent &rest args)
  "Create a new database with NAME under PARENT connection."
  (apply #'make-instance 'dbear-database :name name :parent parent args))

(defun dbear-make-schema (name parent &rest args)
  "Create a new schema with NAME under PARENT database."
  (apply #'make-instance 'dbear-schema :name name :parent parent args))

(defun dbear-make-table (name parent &rest args)
  "Create a new table with NAME under PARENT schema."
  (apply #'make-instance 'dbear-table :name name :parent parent args))

(defun dbear-make-view (name parent &rest args)
  "Create a new view with NAME under PARENT schema."
  (apply #'make-instance 'dbear-view :name name :parent parent args))

(defun dbear-make-column (name parent &rest args)
  "Create a new column with NAME under PARENT table/view."
  (apply #'make-instance 'dbear-column :name name :parent parent args))

(defun dbear-make-index (name parent &rest args)
  "Create a new index with NAME under PARENT table."
  (apply #'make-instance 'dbear-index :name name :parent parent args))

(defun dbear-make-constraint (name parent &rest args)
  "Create a new constraint with NAME under PARENT table."
  (apply #'make-instance 'dbear-constraint :name name :parent parent args))

(defun dbear-make-trigger (name parent &rest args)
  "Create a new trigger with NAME under PARENT."
  (apply #'make-instance 'dbear-trigger :name name :parent parent args))

(defun dbear-make-procedure (name parent &rest args)
  "Create a new procedure with NAME under PARENT schema."
  (apply #'make-instance 'dbear-procedure :name name :parent parent args))

(defun dbear-make-sequence (name parent &rest args)
  "Create a new sequence with NAME under PARENT schema."
  (apply #'make-instance 'dbear-sequence :name name :parent parent args))

(defun dbear-make-extension (name parent &rest args)
  "Create a new extension with NAME under PARENT."
  (apply #'make-instance 'dbear-extension :name name :parent parent args))

(defun dbear-make-role (name parent &rest args)
  "Create a new role with NAME under PARENT."
  (apply #'make-instance 'dbear-role :name name :parent parent args))

(defun dbear-make-tablespace (name parent &rest args)
  "Create a new tablespace with NAME under PARENT."
  (apply #'make-instance 'dbear-tablespace :name name :parent parent args))

(defun dbear-make-session (name parent &rest args)
  "Create a new session with NAME under PARENT."
  (apply #'make-instance 'dbear-session :name name :parent parent args))

(defun dbear-make-lock (name parent &rest args)
  "Create a new lock with NAME under PARENT."
  (apply #'make-instance 'dbear-lock :name name :parent parent args))

(defun dbear-make-category (category-type parent &rest args)
  "Create a new category of CATEGORY-TYPE under PARENT."
  (let ((name (pcase category-type
                ('tables "Tables")
                ('views "Views")
                ('procedures "Procedures")
                ('functions "Functions")
                ('sequences "Sequences")
                ('triggers "Triggers")
                ('indexes "Indexes")
                ('constraints "Constraints")
                ('extensions "Extensions")
                ('roles "Roles")
                ('tablespaces "Tablespaces")
                ('sessions "Sessions")
                ('locks "Locks")
                (_ (symbol-name category-type)))))
    (apply #'make-instance 'dbear-category
           :name name
           :category-type category-type
           :parent parent
           args)))

(provide 'dbear-eieio)
;;; dbear-eieio.el ends here
