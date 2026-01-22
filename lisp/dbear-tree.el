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
;; Tree Structure (DBeaver-style):
;;   Connection
;;     Database (Catalog)
;;       Schema
;;         [Tables]
;;           table1
;;             [Columns]
;;             [Indexes]
;;             [Constraints]
;;             [Triggers]
;;         [Views]
;;         [Materialized Views]
;;         [Functions]
;;         [Procedures]
;;         [Sequences]
;;       [Extensions]
;;       [Roles]
;;       [Tablespaces]
;;     [Sessions]
;;     [Locks]
;;

;;; Code:

(require 'eieio)
(require 'magit-section)
(require 'hierarchy)
(require 'dbear-eieio) ; Our EIEIO classes

;; ---------------------------------------------------------------------
;; 0. Icons for tree nodes
;; ---------------------------------------------------------------------

(defgroup dbear-tree nil
  "DBear tree view customization."
  :group 'dbear)

(defcustom dbear-tree-use-icons t
  "Whether to use icons in the tree view.
Requires a font with icon support (e.g., Nerd Fonts, all-the-icons)."
  :type 'boolean
  :group 'dbear-tree)

(defcustom dbear-tree-icon-style 'unicode
  "Icon style to use in tree view.
`unicode' - Use Unicode symbols (works everywhere)
`nerd-font' - Use Nerd Font icons (requires Nerd Font)
`text' - Use text labels only"
  :type '(choice (const :tag "Unicode symbols" unicode)
                 (const :tag "Nerd Font icons" nerd-font)
                 (const :tag "Text only" text))
  :group 'dbear-tree)

(defconst dbear-tree-icons-unicode
  '((connection    . "")
    (database      . "")
    (schema        . "")
    (category      . "")
    (table         . "")
    (view          . "")
    (materialized  . "")
    (column        . "")
    (column-pk     . "")
    (column-fk     . "")
    (index         . "")
    (constraint    . "")
    (trigger       . "")
    (procedure     . "")
    (function      . "")
    (sequence      . "")
    (extension     . "")
    (role          . "")
    (tablespace    . "")
    (session       . "")
    (lock          . ""))
  "Unicode icons for tree nodes.")

(defconst dbear-tree-icons-nerd-font
  '((connection    . "󰆼")  ; nf-md-database
    (database      . "󰆼")  ; nf-md-database
    (schema        . "󰉋")  ; nf-md-folder
    (category      . "󰉖")  ; nf-md-folder_open
    (table         . "󰓫")  ; nf-md-table
    (view          . "󰈈")  ; nf-md-eye
    (materialized  . "󰈉")  ; nf-md-eye_off
    (column        . "󰠵")  ; nf-md-format_columns
    (column-pk     . "󰌆")  ; nf-md-key
    (column-fk     . "󰌇")  ; nf-md-key_link
    (index         . "󰒺")  ; nf-md-sort
    (constraint    . "󰌑")  ; nf-md-link
    (trigger       . "󰘨")  ; nf-md-flash
    (procedure     . "󰊕")  ; nf-md-function
    (function      . "󰊕")  ; nf-md-function
    (sequence      . "󰔡")  ; nf-md-numeric
    (extension     . "󰏓")  ; nf-md-puzzle
    (role          . "󰀄")  ; nf-md-account
    (tablespace    . "󰋊")  ; nf-md-harddisk
    (session       . "󰌘")  ; nf-md-connection
    (lock          . "󰌾"))  ; nf-md-lock
  "Nerd Font icons for tree nodes.")

(defconst dbear-tree-icons-text
  '((connection    . "[C]")
    (database      . "[DB]")
    (schema        . "[S]")
    (category      . "[+]")
    (table         . "[T]")
    (view          . "[V]")
    (materialized  . "[MV]")
    (column        . "  ")
    (column-pk     . "[PK]")
    (column-fk     . "[FK]")
    (index         . "[I]")
    (constraint    . "[K]")
    (trigger       . "[TR]")
    (procedure     . "[P]")
    (function      . "[F]")
    (sequence      . "[SQ]")
    (extension     . "[EX]")
    (role          . "[R]")
    (tablespace    . "[TS]")
    (session       . "[SS]")
    (lock          . "[LK]"))
  "Text labels for tree nodes.")

(defun dbear-tree-icon (type)
  "Get icon for TYPE based on current icon style."
  (let ((icons (pcase dbear-tree-icon-style
                 ('unicode dbear-tree-icons-unicode)
                 ('nerd-font dbear-tree-icons-nerd-font)
                 ('text dbear-tree-icons-text)
                 (_ dbear-tree-icons-unicode))))
    (or (alist-get type icons) "")))

;; ---------------------------------------------------------------------
;; 1. Define magit-section classes for DBear objects
;; ---------------------------------------------------------------------

(defclass dbear-connection-section (magit-section)
  ((connection :initarg :connection
               :type dbear-connection
               :documentation "The dbear-connection object."))
  "Magit section for a DBear connection.")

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

(defclass dbear-category-section (magit-section)
  ((category :initarg :category
             :type dbear-category
             :documentation "The dbear-category object."))
  "Magit section for a DBear category (folder).")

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

(defclass dbear-index-section (magit-section)
  ((index :initarg :index
          :type dbear-index
          :documentation "The dbear-index object."))
  "Magit section for a DBear index.")

(defclass dbear-constraint-section (magit-section)
  ((constraint :initarg :constraint
               :type dbear-constraint
               :documentation "The dbear-constraint object."))
  "Magit section for a DBear constraint.")

(defclass dbear-trigger-section (magit-section)
  ((trigger :initarg :trigger
            :type dbear-trigger
            :documentation "The dbear-trigger object."))
  "Magit section for a DBear trigger.")

(defclass dbear-sequence-section (magit-section)
  ((sequence :initarg :sequence
             :type dbear-sequence
             :documentation "The dbear-sequence object."))
  "Magit section for a DBear sequence.")

(defclass dbear-extension-section (magit-section)
  ((extension :initarg :extension
              :type dbear-extension
              :documentation "The dbear-extension object."))
  "Magit section for a DBear extension.")

(defclass dbear-role-section (magit-section)
  ((role :initarg :role
         :type dbear-role
         :documentation "The dbear-role object."))
  "Magit section for a DBear role.")

(defclass dbear-tablespace-section (magit-section)
  ((tablespace :initarg :tablespace
               :type dbear-tablespace
               :documentation "The dbear-tablespace object."))
  "Magit section for a DBear tablespace.")

(defclass dbear-session-section (magit-section)
  ((session :initarg :session
            :type dbear-session
            :documentation "The dbear-session object."))
  "Magit section for a DBear session.")

(defclass dbear-lock-section (magit-section)
  ((lock :initarg :lock
         :type dbear-lock
         :documentation "The dbear-lock object."))
  "Magit section for a DBear lock.")

;; ---------------------------------------------------------------------
;; 2. Helper functions to get children of DBear EIEIO objects
;; ---------------------------------------------------------------------

(cl-defgeneric dbear-object-children (object)
  "Return a list of child objects for a given DBear object."
  nil)

(cl-defmethod dbear-object-children ((conn dbear-connection))
  "Return databases for CONNECTION."
  (eieio-oref conn databases))

(cl-defmethod dbear-object-children ((database dbear-database))
  "Return schemas for DATABASE."
  (eieio-oref database schemas))

(cl-defmethod dbear-object-children ((schema dbear-schema))
  "Return categories for SCHEMA (DBeaver-style grouping)."
  ;; Return category containers instead of flat list
  (let ((categories nil))
    (when (eieio-oref schema tables)
      (push (dbear-make-category 'tables schema
                                 :items (eieio-oref schema tables))
            categories))
    (when (eieio-oref schema views)
      (push (dbear-make-category 'views schema
                                 :items (eieio-oref schema views))
            categories))
    (when (eieio-oref schema procedures)
      (push (dbear-make-category 'procedures schema
                                 :items (eieio-oref schema procedures))
            categories))
    (when (eieio-oref schema sequences)
      (push (dbear-make-category 'sequences schema
                                 :items (eieio-oref schema sequences))
            categories))
    (nreverse categories)))

(cl-defmethod dbear-object-children ((category dbear-category))
  "Return items in CATEGORY."
  (eieio-oref category items))

(cl-defmethod dbear-object-children ((table dbear-table))
  "Return categories for TABLE (columns, indexes, constraints, triggers)."
  (let ((categories nil))
    (when (eieio-oref table columns)
      (push (dbear-make-category 'columns table
                                 :items (eieio-oref table columns))
            categories))
    (when (eieio-oref table indexes)
      (push (dbear-make-category 'indexes table
                                 :items (eieio-oref table indexes))
            categories))
    (when (eieio-oref table constraints)
      (push (dbear-make-category 'constraints table
                                 :items (eieio-oref table constraints))
            categories))
    (when (eieio-oref table triggers)
      (push (dbear-make-category 'triggers table
                                 :items (eieio-oref table triggers))
            categories))
    (nreverse categories)))

(cl-defmethod dbear-object-children ((view dbear-view))
  "Return columns for VIEW."
  (eieio-oref view columns))

(cl-defmethod dbear-object-children ((_procedure dbear-procedure))
  nil)

(cl-defmethod dbear-object-children ((_column dbear-column))
  nil)

(cl-defmethod dbear-object-children ((_index dbear-index))
  nil)

(cl-defmethod dbear-object-children ((_constraint dbear-constraint))
  nil)

(cl-defmethod dbear-object-children ((_trigger dbear-trigger))
  nil)

(cl-defmethod dbear-object-children ((_sequence dbear-sequence))
  nil)

(cl-defmethod dbear-object-children ((_extension dbear-extension))
  nil)

(cl-defmethod dbear-object-children ((_role dbear-role))
  nil)

(cl-defmethod dbear-object-children ((_tablespace dbear-tablespace))
  nil)

(cl-defmethod dbear-object-children ((_session dbear-session))
  nil)

(cl-defmethod dbear-object-children ((_lock dbear-lock))
  nil)

;; ---------------------------------------------------------------------
;; 3. Function to insert a DBear object as a magit-section
;; ---------------------------------------------------------------------

(cl-defgeneric dbear-insert-object-section (object &optional hide)
  "Insert a DBear object as a magit-section into the current buffer.
If HIDE is non-nil, the section body will be hidden by default."
  nil)

;; Connection
(cl-defmethod dbear-insert-object-section ((conn dbear-connection) &optional hide)
  (magit-insert-section (dbear-connection-section conn)
    (magit-insert-heading
      (format "%s %s %s\n"
              (dbear-tree-icon 'connection)
              (eieio-oref conn name)
              (propertize (format "[%s]" (eieio-oref conn state))
                          'face (if (eq (eieio-oref conn state) 'connected)
                                    'success
                                  'warning))))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children conn))
        (dbear-insert-object-section child hide)))))

;; Database
(cl-defmethod dbear-insert-object-section ((database dbear-database) &optional hide)
  (magit-insert-section (dbear-database-section database)
    (magit-insert-heading
      (format "%s %s\n"
              (dbear-tree-icon 'database)
              (eieio-oref database name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children database))
        (dbear-insert-object-section child hide)))))

;; Schema
(cl-defmethod dbear-insert-object-section ((schema dbear-schema) &optional hide)
  (magit-insert-section (dbear-schema-section schema)
    (magit-insert-heading
      (format "%s %s\n"
              (dbear-tree-icon 'schema)
              (eieio-oref schema name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children schema))
        (dbear-insert-object-section child hide)))))

;; Category (folder)
(cl-defmethod dbear-insert-object-section ((category dbear-category) &optional hide)
  (let* ((cat-type (eieio-oref category category-type))
         (items (eieio-oref category items))
         (count (length items)))
    (magit-insert-section (dbear-category-section category)
      (magit-insert-heading
        (format "%s %s (%d)\n"
                (dbear-tree-icon 'category)
                (eieio-oref category name)
                count))
      (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
        (dolist (item items)
          (dbear-insert-object-section item hide))))))

;; Table
(cl-defmethod dbear-insert-object-section ((table dbear-table) &optional hide)
  (magit-insert-section (dbear-table-section table)
    (magit-insert-heading
      (format "%s %s%s\n"
              (dbear-tree-icon 'table)
              (eieio-oref table name)
              (if-let ((comment (eieio-oref table comment)))
                  (propertize (format " - %s" comment) 'face 'font-lock-comment-face)
                "")))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children table))
        (dbear-insert-object-section child hide)))))

;; View
(cl-defmethod dbear-insert-object-section ((view dbear-view) &optional hide)
  (let ((icon (if (eieio-oref view materialized-p)
                  (dbear-tree-icon 'materialized)
                (dbear-tree-icon 'view))))
    (magit-insert-section (dbear-view-section view)
      (magit-insert-heading
        (format "%s %s\n" icon (eieio-oref view name)))
      (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
        (dolist (child (dbear-object-children view))
          (dbear-insert-object-section child hide))))))

;; Column
(cl-defmethod dbear-insert-object-section ((column dbear-column) &optional _hide)
  (let* ((pk-p (eieio-oref column primary-key-p))
         (icon (cond
                (pk-p (dbear-tree-icon 'column-pk))
                (t (dbear-tree-icon 'column))))
         (type-str (dbear-column-type-display column))
         (nullable (if (eieio-oref column nullable-p) "" " NOT NULL")))
    (magit-insert-section (dbear-column-section column)
      (magit-insert-heading
        (format "%s %s %s%s\n"
                icon
                (propertize (eieio-oref column name)
                            'face (if pk-p 'font-lock-keyword-face 'default))
                (propertize type-str 'face 'font-lock-type-face)
                (propertize nullable 'face 'font-lock-warning-face))))))

;; Index
(cl-defmethod dbear-insert-object-section ((index dbear-index) &optional _hide)
  (let ((unique-str (if (eieio-oref index unique-p) "UNIQUE " ""))
        (cols (string-join (eieio-oref index columns) ", ")))
    (magit-insert-section (dbear-index-section index)
      (magit-insert-heading
        (format "%s %s%s (%s)\n"
                (dbear-tree-icon 'index)
                unique-str
                (eieio-oref index name)
                cols)))))

;; Constraint
(cl-defmethod dbear-insert-object-section ((constraint dbear-constraint) &optional _hide)
  (let* ((ctype (eieio-oref constraint constraint-type))
         (cols (string-join (eieio-oref constraint columns) ", "))
         (ref-table (eieio-oref constraint ref-table))
         (ref-str (if ref-table (format " -> %s" ref-table) "")))
    (magit-insert-section (dbear-constraint-section constraint)
      (magit-insert-heading
        (format "%s %s [%s] (%s)%s\n"
                (dbear-tree-icon 'constraint)
                (eieio-oref constraint name)
                ctype
                cols
                ref-str)))))

;; Trigger
(cl-defmethod dbear-insert-object-section ((trigger dbear-trigger) &optional _hide)
  (let ((timing (eieio-oref trigger timing))
        (event (eieio-oref trigger event)))
    (magit-insert-section (dbear-trigger-section trigger)
      (magit-insert-heading
        (format "%s %s (%s %s)\n"
                (dbear-tree-icon 'trigger)
                (eieio-oref trigger name)
                timing
                event)))))

;; Procedure
(cl-defmethod dbear-insert-object-section ((procedure dbear-procedure) &optional _hide)
  (let* ((ptype (eieio-oref procedure procedure-type))
         (icon (if (string= ptype "FUNCTION")
                   (dbear-tree-icon 'function)
                 (dbear-tree-icon 'procedure)))
         (return-type (eieio-oref procedure return-type)))
    (magit-insert-section (dbear-procedure-section procedure)
      (magit-insert-heading
        (format "%s %s%s\n"
                icon
                (eieio-oref procedure name)
                (if return-type
                    (propertize (format " -> %s" return-type) 'face 'font-lock-type-face)
                  ""))))))

;; Sequence
(cl-defmethod dbear-insert-object-section ((sequence dbear-sequence) &optional _hide)
  (let ((current (eieio-oref sequence current-value)))
    (magit-insert-section (dbear-sequence-section sequence)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'sequence)
                (eieio-oref sequence name)
                (if current
                    (propertize (format " = %d" current) 'face 'font-lock-constant-face)
                  ""))))))

;; Extension
(cl-defmethod dbear-insert-object-section ((extension dbear-extension) &optional _hide)
  (let ((version (eieio-oref extension version)))
    (magit-insert-section (dbear-extension-section extension)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'extension)
                (eieio-oref extension name)
                (if version
                    (propertize (format " v%s" version) 'face 'font-lock-constant-face)
                  ""))))))

;; Role
(cl-defmethod dbear-insert-object-section ((role dbear-role) &optional _hide)
  (let ((flags nil))
    (when (eieio-oref role superuser-p) (push "SUPERUSER" flags))
    (when (eieio-oref role can-login-p) (push "LOGIN" flags))
    (when (eieio-oref role create-db-p) (push "CREATEDB" flags))
    (magit-insert-section (dbear-role-section role)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'role)
                (eieio-oref role name)
                (if flags
                    (propertize (format " [%s]" (string-join flags ", "))
                                'face 'font-lock-keyword-face)
                  ""))))))

;; Tablespace
(cl-defmethod dbear-insert-object-section ((tablespace dbear-tablespace) &optional _hide)
  (let ((location (eieio-oref tablespace location)))
    (magit-insert-section (dbear-tablespace-section tablespace)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'tablespace)
                (eieio-oref tablespace name)
                (if location
                    (propertize (format " @ %s" location) 'face 'font-lock-string-face)
                  ""))))))

;; Session
(cl-defmethod dbear-insert-object-section ((session dbear-session) &optional _hide)
  (let ((user (eieio-oref session user))
        (state (eieio-oref session state))
        (pid (eieio-oref session pid)))
    (magit-insert-section (dbear-session-section session)
      (magit-insert-heading
        (format "%s PID %d - %s [%s]\n"
                (dbear-tree-icon 'session)
                (or pid 0)
                (or user "?")
                (or state "?"))))))

;; Lock
(cl-defmethod dbear-insert-object-section ((lock dbear-lock) &optional _hide)
  (let ((mode (eieio-oref lock mode))
        (relation (eieio-oref lock relation))
        (granted (eieio-oref lock granted-p)))
    (magit-insert-section (dbear-lock-section lock)
      (magit-insert-heading
        (format "%s %s on %s %s\n"
                (dbear-tree-icon 'lock)
                (or mode "?")
                (or relation "?")
                (if granted
                    (propertize "[granted]" 'face 'success)
                  (propertize "[waiting]" 'face 'warning)))))))

;; ---------------------------------------------------------------------
;; 4. Main function to display the database hierarchy
;; ---------------------------------------------------------------------

(defun dbear-display-connection-tree (connection &optional hide-all)
  "Display a DBear CONNECTION as a foldable tree in a new buffer.
If HIDE-ALL is non-nil, all sections will be hidden by default."
  (interactive)
  (with-current-buffer (get-buffer-create "*DBear Browser*")
    (let ((inhibit-read-only t))
      (erase-buffer)
      (magit-section-mode)
      (magit-insert-section (root)
        (insert (propertize "DBear Database Browser\n\n" 'face 'bold))
        (dbear-insert-object-section connection hide-all)))
    (goto-char (point-min))
    (set-buffer-modified-p nil)
    (display-buffer (current-buffer))))

(defun dbear-display-database-hierarchy (databases &optional hide-all)
  "Display a list of DBear database objects as a foldable tree in a new buffer.
DATABASES should be a list of `dbear-database' objects.
If HIDE-ALL is non-nil, all sections will be hidden by default."
  (interactive)
  (with-current-buffer (get-buffer-create "*DBear Browser*")
    (let ((inhibit-read-only t))
      (erase-buffer)
      (magit-section-mode)
      (magit-insert-section (root)
        (insert (propertize "DBear Database Browser\n\n" 'face 'bold))
        (dolist (db databases)
          (dbear-insert-object-section db hide-all))))
    (goto-char (point-min))
    (set-buffer-modified-p nil)
    (display-buffer (current-buffer))))

;; ---------------------------------------------------------------------
;; 5. Example Usage (for testing)
;; ---------------------------------------------------------------------

(defun dbear-create-example-data ()
  "Create some example DBear EIEIO objects for testing."
  (let* ((conn (dbear-make-connection "my-conn-1"
                                      :name "Localhost PG"
                                      :driver "postgresql"
                                      :host "localhost"
                                      :port 5432
                                      :database "mydb"
                                      :state 'connected))
         (db1 (dbear-make-database "mydb" conn))
         (schema1 (dbear-make-schema "public" db1))
         (schema2 (dbear-make-schema "app" db1))
         ;; Tables
         (table1 (dbear-make-table "users" schema1
                                   :comment "User accounts"))
         (table2 (dbear-make-table "products" schema1
                                   :comment "Product catalog"))
         ;; Views
         (view1 (dbear-make-view "active_users" schema1))
         (mv1 (dbear-make-view "user_stats" schema1 :materialized-p t))
         ;; Procedures
         (proc1 (dbear-make-procedure "get_user_data" schema2
                                      :procedure-type "FUNCTION"
                                      :return-type "jsonb"))
         ;; Columns for users table
         (col1 (dbear-make-column "id" table1
                                  :data-type "integer"
                                  :primary-key-p t
                                  :nullable-p nil
                                  :ordinal 1))
         (col2 (dbear-make-column "name" table1
                                  :data-type "varchar"
                                  :size 255
                                  :ordinal 2))
         (col3 (dbear-make-column "email" table1
                                  :data-type "varchar"
                                  :size 255
                                  :nullable-p nil
                                  :ordinal 3))
         (col4 (dbear-make-column "created_at" table1
                                  :data-type "timestamp"
                                  :ordinal 4))
         ;; Indexes
         (idx1 (dbear-make-index "users_pkey" table1
                                 :unique-p t
                                 :primary-p t
                                 :columns '("id")))
         (idx2 (dbear-make-index "users_email_idx" table1
                                 :unique-p t
                                 :columns '("email")))
         ;; Constraints
         (pk1 (dbear-make-constraint "users_pkey" table1
                                     :constraint-type "PRIMARY KEY"
                                     :columns '("id")))
         ;; Sequences
         (seq1 (dbear-make-sequence "users_id_seq" schema1
                                    :current-value 42
                                    :increment 1))
         ;; Extensions (PostgreSQL)
         (ext1 (dbear-make-extension "uuid-ossp" db1 :version "1.1"))
         (ext2 (dbear-make-extension "pg_trgm" db1 :version "1.6")))

    ;; Link children to parents
    (setf (eieio-oref table1 columns) (list col1 col2 col3 col4))
    (setf (eieio-oref table1 indexes) (list idx1 idx2))
    (setf (eieio-oref table1 constraints) (list pk1))
    (setf (eieio-oref schema1 tables) (list table1 table2))
    (setf (eieio-oref schema1 views) (list view1 mv1))
    (setf (eieio-oref schema1 sequences) (list seq1))
    (setf (eieio-oref schema2 procedures) (list proc1))
    (setf (eieio-oref db1 schemas) (list schema1 schema2))
    (setf (eieio-oref conn databases) (list db1))

    conn))

(defun dbear-show-example-tree ()
  "Show an example database tree."
  (interactive)
  (dbear-display-connection-tree (dbear-create-example-data)))

;; ---------------------------------------------------------------------
;; 6. Keybindings
;; ---------------------------------------------------------------------

(defvar dbear-tree-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map magit-section-mode-map)
    (define-key map (kbd "RET") #'dbear-tree-visit)
    (define-key map (kbd "o") #'dbear-tree-open-data)
    (define-key map (kbd "d") #'dbear-tree-show-ddl)
    (define-key map (kbd "r") #'dbear-tree-refresh)
    (define-key map (kbd "q") #'quit-window)
    map)
  "Keymap for `dbear-tree-mode'.")

(define-derived-mode dbear-tree-mode magit-section-mode "DBear-Tree"
  "Major mode for DBear database tree browser."
  :group 'dbear-tree
  (setq-local revert-buffer-function #'dbear-tree-revert))

(defun dbear-tree-visit ()
  "Visit the entity at point."
  (interactive)
  (when-let ((section (magit-current-section)))
    (let ((value (oref section value)))
      (cond
       ((cl-typep value 'dbear-table)
        (dbear-tree-open-data))
       ((cl-typep value 'dbear-view)
        (dbear-tree-open-data))
       ((cl-typep value 'dbear-procedure)
        (dbear-tree-show-ddl))
       (t
        (magit-section-toggle section))))))

(defun dbear-tree-open-data ()
  "Open data view for table/view at point."
  (interactive)
  (when-let ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (or (cl-typep value 'dbear-table)
                (cl-typep value 'dbear-view))
        (message "Opening data for %s..." (dbear-entity-name value))
        ;; TODO: Implement data view
        ))))

(defun dbear-tree-show-ddl ()
  "Show DDL for entity at point."
  (interactive)
  (when-let ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (or (cl-typep value 'dbear-table)
                (cl-typep value 'dbear-view)
                (cl-typep value 'dbear-procedure))
        (message "Getting DDL for %s..." (dbear-entity-name value))
        ;; TODO: Implement DDL view
        ))))

(defun dbear-tree-refresh ()
  "Refresh the current entity."
  (interactive)
  (when-let ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (cl-typep value 'dbear-entity)
        (message "Refreshing %s..." (dbear-entity-name value))
        (dbear-entity-refresh value)))))

(defun dbear-tree-revert (_ignore-auto _noconfirm)
  "Revert the tree buffer."
  (message "Refreshing tree..."))

(provide 'dbear-tree)
;;; dbear-tree.el ends here
