;;; dbear-tree.el --- DBear Database Tree View -*- lexical-binding: t; -*-

;; Copyright (C) 2026  Tim Lee

;; Author: Tim Lee <tim.lee@example.com>
;; Keywords: db, tools, ui, tree

;; This file is not part of GNU Emacs.

;;; Commentary:
;;
;; This file implements the database browser tree view using hierarchy.el
;; and magit-section.
;;

;;; Code:

(require 'eieio)
(require 'magit-section)
(require 'hierarchy)
(require 'dbear-eieio) ; Our EIEIO classes

;; ---------------------------------------------------------------------
;; 1. Define magit-section classes for DBear objects
;; ---------------------------------------------------------------------

(defclass dbear-database-section (magit-section)
  ((database :initarg :database
             :type dbear-database
             :documentation "The dbear-database object this section represents."))
  "Magit section for a DBear database.")

(defclass dbear-schema-section (magit-section)
  ((schema :initarg :schema
           :type dbear-schema
           :documentation "The dbear-schema object this section represents."))
  "Magit section for a DBear schema.")

(defclass dbear-table-section (magit-section)
  ((table :initarg :table
          :type dbear-table
          :documentation "The dbear-table object this section represents."))
  "Magit section for a DBear table.")

(defclass dbear-view-section (magit-section)
  ((view :initarg :view
         :type dbear-view
         :documentation "The dbear-view object this section represents."))
  "Magit section for a DBear view.")

(defclass dbear-procedure-section (magit-section)
  ((procedure :initarg :procedure
              :type dbear-procedure
              :documentation "The dbear-procedure object this section represents."))
  "Magit section for a DBear procedure.")

(defclass dbear-column-section (magit-section)
  ((column :initarg :column
           :type dbear-column
           :documentation "The dbear-column object this section represents."))
  "Magit section for a DBear column.")

;; ---------------------------------------------------------------------
;; 2. Helper functions to get children of DBear EIEIO objects
;; ---------------------------------------------------------------------

(cl-defgeneric dbear-object-children (object)
  "Return a list of child objects for a given DBear object."
  (cl-error "No method for %S" object))

(cl-defmethod dbear-object-children ((database dbear-database))
  (eieio-oref database schemas))

(cl-defmethod dbear-object-children ((schema dbear-schema))
  (append (eieio-oref schema tables)
          (eieio-oref schema views)
          (eieio-oref schema procedures)))

(cl-defmethod dbear-object-children ((table dbear-table))
  (eieio-oref table columns))

(cl-defmethod dbear-object-children ((view dbear-view))
  ;; Views might have columns, or other properties, depending on implementation
  nil)

(cl-defmethod dbear-object-children ((procedure dbear-procedure))
  nil)

(cl-defmethod dbear-object-children ((column dbear-column))
  nil)

;; ---------------------------------------------------------------------
;; 3. Function to insert a DBear object as a magit-section
;; ---------------------------------------------------------------------

(cl-defgeneric dbear-insert-object-section (object &optional hide)
  "Insert a DBear object as a magit-section into the current buffer.
If HIDE is non-nil, the section body will be hidden by default."
  (cl-error "No method for %S" object))

(cl-defmethod dbear-insert-object-section ((database dbear-database) &optional hide)
  (magit-insert-section (dbear-database-section database)
    (magit-insert-heading (format "%s %s\n" (magit-section-icon 'database) (eieio-oref database name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children database))
        (dbear-insert-object-section child hide)))))

(cl-defmethod dbear-insert-object-section ((schema dbear-schema) &optional hide)
  (magit-insert-section (dbear-schema-section schema)
    (magit-insert-heading (format "%s %s\n" (magit-section-icon 'folder) (eieio-oref schema name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children schema))
        (dbear-insert-object-section child hide)))))

(cl-defmethod dbear-insert-object-section ((table dbear-table) &optional hide)
  (magit-insert-section (dbear-table-section table)
    (magit-insert-heading (format "%s %s\n" (magit-section-icon 'file) (eieio-oref table name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children table))
        (dbear-insert-object-section child hide)))))

(cl-defmethod dbear-insert-object-section ((view dbear-view) &optional hide)
  (magit-insert-section (dbear-view-section view)
    (magit-insert-heading (format "%s %s\n" (magit-section-icon 'file) (eieio-oref view name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children view))
        (dbear-insert-object-section child hide)))))

(cl-defmethod dbear-insert-object-section ((procedure dbear-procedure) &optional hide)
  (magit-insert-section (dbear-procedure-section procedure)
    (magit-insert-heading (format "%s %s\n" (magit-section-icon 'gear) (eieio-oref procedure name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children procedure))
        (dbear-insert-object-section child hide)))))

(cl-defmethod dbear-insert-object-section ((column dbear-column) &optional hide)
  (magit-insert-section (dbear-column-section column)
    (magit-insert-heading (format "%s %s\n" (magit-section-icon 'bullet) (eieio-oref column name)))
    ;; Columns typically don't have children in this view, so no recursive call
    ))

;; ---------------------------------------------------------------------
;; 4. Main function to display the database hierarchy
;; ---------------------------------------------------------------------

(defun dbear-display-database-hierarchy (databases &optional hide-all)
  "Display a list of DBear database objects as a foldable tree in a new buffer.
DATABASES should be a list of `dbear-database' objects.
If HIDE-ALL is non-nil, all sections will be hidden by default."
  (interactive)
  (with-current-buffer (get-buffer-create "*DBear Databases*")
    (magit-mode) ; Use magit-mode for section folding/unfolding
    (erase-buffer)
    (insert "DBear Database Browser\n\n")
    (dolist (db databases)
      (dbear-insert-object-section db hide-all))
    (goto-char (point-min))
    (set-buffer-modified-p nil)
    (display-buffer (current-buffer))))

;; ---------------------------------------------------------------------
;; 5. Example Usage (for testing)
;; ---------------------------------------------------------------------

(defun dbear-create-example-data ()
  "Create some example DBear EIEIO objects for testing."
  (let* ((conn (make-instance 'dbear-connection :id "my-conn-1" :name "Localhost PG"))
         (db1 (make-instance 'dbear-database :name "mydb" :connection conn))
         (schema1 (make-instance 'dbear-schema :name "public" :database db1))
         (schema2 (make-instance 'dbear-schema :name "app" :database db1))
         (table1 (make-instance 'dbear-table :name "users" :schema schema1))
         (table2 (make-instance 'dbear-table :name "products" :schema schema1))
         (view1 (make-instance 'dbear-view :name "active_users" :schema schema1))
         (proc1 (make-instance 'dbear-procedure :name "get_user_data" :schema schema2))
         (col1 (make-instance 'dbear-column :name "id" :table table1))
         (col2 (make-instance 'dbear-column :name "name" :table table1)))

    ;; Link children to parents
    (setf (eieio-oref table1 columns) (list col1 col2))
    (setf (eieio-oref schema1 tables) (list table1 table2))
    (setf (eieio-oref schema1 views) (list view1))
    (setf (eieio-oref schema2 procedures) (list proc1))
    (setf (eieio-oref db1 schemas) (list schema1 schema2))

    (list db1)))

(defun dbear-show-example-tree ()
  "Show an example database tree."
  (interactive)
  (dbear-display-database-hierarchy (dbear-create-example-data)))

(provide 'dbear-tree)
;;; dbear-tree.el ends here
