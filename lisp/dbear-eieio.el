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
             :documentation "Additional metadata as alist."))
  "Base class for all DBear database entities."
  :abstract t)

(cl-defmethod dbear-entity-full-name ((entity dbear-entity))
  "Return the fully qualified name of ENTITY."
  (let ((parent (dbear-entity-parent entity)))
    (if parent
        (concat (dbear-entity-full-name parent) "." (dbear-entity-name entity))
      (dbear-entity-name entity))))

(cl-defmethod dbear-entity-connection ((entity dbear-entity))
  "Return the connection for ENTITY by traversing up the hierarchy."
  (let ((current entity))
    (while (and current (not (cl-typep current 'dbear-connection)))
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

;;; Entity Actions (CRUD Interface)

(cl-defgeneric dbear-entity-load-children (entity)
  "Load children of ENTITY from the database.")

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

(defun dbear-make-procedure (name parent &rest args)
  "Create a new procedure with NAME under PARENT schema."
  (apply #'make-instance 'dbear-procedure :name name :parent parent args))

(defun dbear-make-sequence (name parent &rest args)
  "Create a new sequence with NAME under PARENT schema."
  (apply #'make-instance 'dbear-sequence :name name :parent parent args))

(provide 'dbear-eieio)
;;; dbear-eieio.el ends here
