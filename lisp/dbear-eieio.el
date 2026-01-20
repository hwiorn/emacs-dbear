;;; dbear-eieio.el --- EIEIO classes for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026  Tim Lee

;; Author: Tim Lee <tim.lee@example.com>
;; Keywords: db, tools, eieio

;; This file is not part of GNU Emacs.

;;; Commentary:
;;
;; This file defines the core EIEIO classes for DBear's database objects.
;;

;;; Code:

(require 'eieio)

(defclass dbear-database ()
  ((name :initarg :name
         :type string
         :initform ""
         :documentation "Name of the database.")
   (connection :initarg :connection
               :type dbear-connection
               :documentation "The associated DBear connection object.")
   (schemas :initarg :schemas
            :type list
            :initform nil
            :documentation "List of dbear-schema objects within this database."))
  "Represents a database instance in DBear.")

(defclass dbear-schema ()
  ((name :initarg :name
         :type string
         :initform ""
         :documentation "Name of the schema.")
   (database :initarg :database
             :type dbear-database
             :documentation "The parent dbear-database object.")
   (tables :initarg :tables
           :type list
           :initform nil
           :documentation "List of dbear-table objects within this schema.")
   (views :initarg :views
          :type list
          :initform nil
          :documentation "List of dbear-view objects within this schema.")
   (procedures :initarg :procedures
               :type list
               :initform nil
               :documentation "List of dbear-procedure objects within this schema."))
  "Represents a schema within a database in DBear.")

(defclass dbear-table ()
  ((name :initarg :name
         :type string
         :initform ""
         :documentation "Name of the table.")
   (schema :initarg :schema
           :type dbear-schema
           :documentation "The parent dbear-schema object.")
   (columns :initarg :columns
            :type list
            :initform nil
            :documentation "List of dbear-column objects in this table.")
   (indexes :initarg :indexes
            :type list
            :initform nil
            :documentation "List of dbear-index objects for this table.")
   (constraints :initarg :constraints
                :type list
                :initform nil
                :documentation "List of dbear-constraint objects for this table."))
  "Represents a table within a schema in DBear.")

;; Placeholder for dbear-connection class, which would be defined elsewhere
(defclass dbear-connection ()
  ((id :initarg :id :type string)
   (name :initarg :name :type string))
  "Placeholder for DBear connection object.")

;; Placeholder for other object types (views, procedures, columns, indexes, constraints)
(defclass dbear-view () ((name :initarg :name :type string)) "Placeholder for DBear view object.")
(defclass dbear-procedure () ((name :initarg :name :type string)) "Placeholder for DBear procedure object.")
(defclass dbear-column () ((name :initarg :name :type string)) "Placeholder for DBear column object.")
(defclass dbear-index () ((name :initarg :name :type string)) "Placeholder for DBear index object.")
(defclass dbear-constraint () ((name :initarg :name :type string)) "Placeholder for DBear constraint object.")

(provide 'dbear-eieio)
;;; dbear-eieio.el ends here
