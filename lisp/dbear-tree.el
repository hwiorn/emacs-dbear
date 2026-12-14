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
(require 'dbear-error)

;; Declare external functions
(declare-function dbear-query-open "dbear-query")
(declare-function dbear-browser--insert-entity-info "dbear-browser")
(declare-function dbear-result-display "dbear-result")
(declare-function dbear-core-query "dbear-core")
(declare-function magit-section-expanded-p "magit-section")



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

(defun dbear-tree--get-or-create-category (parent cat-type)
  "Get or create a lazy-loaded category of CAT-TYPE under PARENT.
Categories are cached in the parent's metadata alist so they persist
across `dbear-object-children' calls (preserving loaded items)."
  (let* ((meta (dbear-entity-metadata parent))
         (key (intern (format ":category-%s" cat-type)))
         (existing (alist-get key meta)))
    (unless existing
      (setq existing (dbear-make-category cat-type parent))
      (setf (dbear-entity-metadata parent)
            (cons (cons key existing) (dbear-entity-metadata parent))))
    existing))

(cl-defgeneric dbear-object-children (_object)
  "Return a list of child objects for a given DBear object."
  nil)

(cl-defmethod dbear-object-children ((conn dbear-connection))
  "Return databases for CONNECTION."
  (oref conn databases))

(cl-defmethod dbear-object-children ((database dbear-database))
  "Return schemas and database-level categories for DATABASE.
Categories (Extensions, Roles, Tablespaces, Sessions, Locks) are
lazy-loaded virtual containers that fetch metadata on expand."
  (let ((children nil))
    ;; Schemas first
    (when (oref database schemas)
      (setq children (append children (oref database schemas))))
    ;; Database-level lazy-loaded categories
    (dolist (cat-type '(extensions roles tablespaces sessions locks))
      (push (dbear-tree--get-or-create-category database cat-type) children))
    (nreverse children)))

(cl-defmethod dbear-object-children ((schema dbear-schema))
  "Return categories for SCHEMA (DBeaver-style grouping).
Tables, Views, Procedures are populated from schema slots.
Sequences and Triggers are lazy-loaded categories."
  (let ((categories nil))
    (when (oref schema tables)
      (push (dbear-make-category 'tables schema
                                 :items (oref schema tables))
            categories))
    (when (oref schema views)
      (push (dbear-make-category 'views schema
                                 :items (oref schema views))
            categories))
    (when (oref schema procedures)
      (push (dbear-make-category 'procedures schema
                                 :items (oref schema procedures))
            categories))
    (when (oref schema sequences)
      (push (dbear-make-category 'sequences schema
                                 :items (oref schema sequences))
            categories))
    ;; Triggers as a schema-level lazy-loaded category
    (push (dbear-tree--get-or-create-category schema 'triggers) categories)
    (nreverse categories)))

(cl-defmethod dbear-object-children ((category dbear-category))
  "Return items in CATEGORY."
  (oref category items))

(cl-defmethod dbear-object-children ((table dbear-table))
  "Return categories for TABLE (columns, indexes, constraints, triggers)."
  (let ((categories nil))
    (when (oref table columns)
      (push (dbear-make-category 'columns table
                                 :items (oref table columns))
            categories))
    (when (oref table indexes)
      (push (dbear-make-category 'indexes table
                                 :items (oref table indexes))
            categories))
    (when (oref table constraints)
      (push (dbear-make-category 'constraints table
                                 :items (oref table constraints))
            categories))
    (when (oref table triggers)
      (push (dbear-make-category 'triggers table
                                 :items (oref table triggers))
            categories))
    (nreverse categories)))

(cl-defmethod dbear-object-children ((view dbear-view))
  "Return columns for VIEW."
  (oref view columns))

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

(cl-defgeneric dbear-insert-object-section (_object &optional _hide)
  "Insert a DBear object as a magit-section into the current buffer.
If HIDE is non-nil, the section body will be hidden by default."
  nil)

;; Connection
(cl-defmethod dbear-insert-object-section ((conn dbear-connection) &optional hide)
  (magit-insert-section (dbear-connection-section conn)
    (magit-insert-heading
      (format "%s %s %s\n"
              (dbear-tree-icon 'connection)
              (oref conn name)
              (propertize (format "[%s]" (oref conn state))
                          'face (if (eq (oref conn state) 'connected)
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
              (oref database name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children database))
        (dbear-insert-object-section child hide)))))

;; Schema
(cl-defmethod dbear-insert-object-section ((schema dbear-schema) &optional hide)
  (magit-insert-section (dbear-schema-section schema)
    (magit-insert-heading
      (format "%s %s\n"
              (dbear-tree-icon 'schema)
              (oref schema name)))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children schema))
        (dbear-insert-object-section child hide)))))

;; Category (folder)
(cl-defmethod dbear-insert-object-section ((category dbear-category) &optional hide)
  (let* ((_category-type (oref category category-type))
         (items (oref category items))
         (count (length items)))
    (magit-insert-section (dbear-category-section category)
      (magit-insert-heading
        (format "%s %s (%d)\n"
                (dbear-tree-icon 'category)
                (oref category name)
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
              (oref table name)
              (if-let* ((comment (oref table comment)))
                  (propertize (format " - %s" comment) 'face 'font-lock-comment-face)
                "")))
    (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
      (dolist (child (dbear-object-children table))
        (dbear-insert-object-section child hide)))))

;; View
(cl-defmethod dbear-insert-object-section ((view dbear-view) &optional hide)
  (let ((icon (if (oref view materialized-p)
                  (dbear-tree-icon 'materialized)
                (dbear-tree-icon 'view))))
    (magit-insert-section (dbear-view-section view)
      (magit-insert-heading
        (format "%s %s\n" icon (oref view name)))
      (when (or (not hide) (magit-section-expanded-p (magit-current-section)))
        (dolist (child (dbear-object-children view))
          (dbear-insert-object-section child hide))))))

;; Column
(cl-defmethod dbear-insert-object-section ((column dbear-column) &optional _hide)
  (let* ((pk-p (oref column primary-key-p))
         (icon (cond
                (pk-p (dbear-tree-icon 'column-pk))
                (t (dbear-tree-icon 'column))))
         (type-str (dbear-column-type-display column))
         (nullable (if (oref column nullable-p) "" " NOT NULL")))
    (magit-insert-section (dbear-column-section column)
      (magit-insert-heading
        (format "%s %s %s%s\n"
                icon
                (propertize (oref column name)
                            'face (if pk-p 'font-lock-keyword-face 'default))
                (propertize type-str 'face 'font-lock-type-face)
                (propertize nullable 'face 'font-lock-warning-face))))))

;; Index
(cl-defmethod dbear-insert-object-section ((index dbear-index) &optional _hide)
  (let ((unique-str (if (oref index unique-p) "UNIQUE " ""))
        (cols (string-join (oref index columns) ", ")))
    (magit-insert-section (dbear-index-section index)
      (magit-insert-heading
        (format "%s %s%s (%s)\n"
                (dbear-tree-icon 'index)
                unique-str
                (oref index name)
                cols)))))

;; Constraint
(cl-defmethod dbear-insert-object-section ((constraint dbear-constraint) &optional _hide)
  (let* ((ctype (oref constraint constraint-type))
         (cols (string-join (oref constraint columns) ", "))
         (ref-table (oref constraint ref-table))
         (ref-str (if ref-table (format " -> %s" ref-table) "")))
    (magit-insert-section (dbear-constraint-section constraint)
      (magit-insert-heading
        (format "%s %s [%s] (%s)%s\n"
                (dbear-tree-icon 'constraint)
                (oref constraint name)
                ctype
                cols
                ref-str)))))

;; Trigger
(cl-defmethod dbear-insert-object-section ((trigger dbear-trigger) &optional _hide)
  (let ((timing (oref trigger timing))
        (event (oref trigger event))
        (tbl-name (oref trigger table-name)))
    (magit-insert-section (dbear-trigger-section trigger)
      (magit-insert-heading
        (format "%s %s (%s %s)%s\n"
                (dbear-tree-icon 'trigger)
                (oref trigger name)
                timing
                event
                (if tbl-name
                    (propertize (format " on %s" tbl-name)
                                'face 'font-lock-string-face)
                  ""))))))

;; Procedure
(cl-defmethod dbear-insert-object-section ((procedure dbear-procedure) &optional _hide)
  (let* ((ptype (oref procedure procedure-type))
         (icon (if (string= ptype "FUNCTION")
                   (dbear-tree-icon 'function)
                 (dbear-tree-icon 'procedure)))
         (return-type (oref procedure return-type)))
    (magit-insert-section (dbear-procedure-section procedure)
      (magit-insert-heading
        (format "%s %s%s\n"
                icon
                (oref procedure name)
                (if return-type
                    (propertize (format " -> %s" return-type) 'face 'font-lock-type-face)
                  ""))))))

;; Sequence
(cl-defmethod dbear-insert-object-section ((sequence dbear-sequence) &optional _hide)
  (let ((current (oref sequence current-value)))
    (magit-insert-section (dbear-sequence-section sequence)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'sequence)
                (oref sequence name)
                (if current
                    (propertize (format " = %d" current) 'face 'font-lock-constant-face)
                  ""))))))

;; Extension
(cl-defmethod dbear-insert-object-section ((extension dbear-extension) &optional _hide)
  (let ((version (oref extension version)))
    (magit-insert-section (dbear-extension-section extension)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'extension)
                (oref extension name)
                (if version
                    (propertize (format " v%s" version) 'face 'font-lock-constant-face)
                  ""))))))

;; Role
(cl-defmethod dbear-insert-object-section ((role dbear-role) &optional _hide)
  (let ((flags nil))
    (when (oref role superuser-p) (push "SUPERUSER" flags))
    (when (oref role can-login-p) (push "LOGIN" flags))
    (when (oref role create-db-p) (push "CREATEDB" flags))
    (magit-insert-section (dbear-role-section role)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'role)
                (oref role name)
                (if flags
                    (propertize (format " [%s]" (string-join flags ", "))
                                'face 'font-lock-keyword-face)
                  ""))))))

;; Tablespace
(cl-defmethod dbear-insert-object-section ((tablespace dbear-tablespace) &optional _hide)
  (let ((location (oref tablespace location)))
    (magit-insert-section (dbear-tablespace-section tablespace)
      (magit-insert-heading
        (format "%s %s%s\n"
                (dbear-tree-icon 'tablespace)
                (oref tablespace name)
                (if location
                    (propertize (format " @ %s" location) 'face 'font-lock-string-face)
                  ""))))))

;; Session
(cl-defmethod dbear-insert-object-section ((session dbear-session) &optional _hide)
  (let ((user (oref session user))
        (state (oref session state))
        (pid (oref session pid)))
    (magit-insert-section (dbear-session-section session)
      (magit-insert-heading
        (format "%s PID %d - %s [%s]\n"
                (dbear-tree-icon 'session)
                (or pid 0)
                (or user "?")
                (or state "?"))))))

;; Lock
(cl-defmethod dbear-insert-object-section ((lock dbear-lock) &optional _hide)
  (let ((mode (oref lock mode))
        (relation (oref lock relation))
        (granted (oref lock granted-p)))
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
          (_ext1 (dbear-make-extension "uuid-ossp" db1 :version "1.1"))
          (_ext2 (dbear-make-extension "pg_trgm" db1 :version "1.6")))

    ;; Link children to parents
    (setf (oref table1 columns) (list col1 col2 col3 col4))
    (setf (oref table1 indexes) (list idx1 idx2))
    (setf (oref table1 constraints) (list pk1))
    (setf (oref schema1 tables) (list table1 table2))
    (setf (oref schema1 views) (list view1 mv1))
    (setf (oref schema1 sequences) (list seq1))
    (setf (oref schema2 procedures) (list proc1))
    (setf (oref db1 schemas) (list schema1 schema2))
    (setf (oref conn databases) (list db1))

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
    (define-key map (kbd "e") #'dbear-tree-open-query)
    (define-key map (kbd "c") #'dbear-tree-copy-name)
    (define-key map (kbd "C") #'dbear-tree-copy-qualified-name)
    (define-key map (kbd "i") #'dbear-tree-show-info)
    (define-key map (kbd "r") #'dbear-tree-refresh)
    (define-key map (kbd "g") #'dbear-tree-refresh)
    (define-key map (kbd "?") #'dbear-tree-help)
    (define-key map (kbd "j") #'magit-section-forward)
    (define-key map (kbd "k") #'magit-section-backward)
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
  (when-let* ((section (magit-current-section)))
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
  (when-let* ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (or (cl-typep value 'dbear-table)
                (cl-typep value 'dbear-view))
        (let* ((conn (dbear-entity-connection value))
               (conn-id (dbear-connection-id conn))
               (driver (downcase (or (dbear-connection-driver conn) "")))
               (full-name (dbear-entity-full-name value))
               (safe-name (dbear-entity-quoted-full-name value))
               (table-type (and (cl-typep value 'dbear-table)
                                (slot-boundp value 'table-type)
                                (oref value table-type)))
               (is-partitioned (and (stringp table-type)
                                    (string-match-p "partitioned" (downcase table-type))))
               (select-sql
                (cond
                 ((string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" driver)
                  (format "SELECT TOP 1000 * FROM %s" safe-name))
                 ((string-match-p "\\`oracle" driver)
                  (format "SELECT * FROM %s FETCH FIRST 1000 ROWS ONLY" safe-name))
                 ((and (not is-partitioned)
                       (string-match-p "\\`\\(?:postgres\\|postgresql\\|timescaledb\\|cockroachdb\\|redshift\\|greenplum\\)" driver))
                  (format "SELECT * FROM ONLY %s LIMIT 1000" safe-name))
                 (t
                  (format "SELECT * FROM %s LIMIT 1000" safe-name)))))
          (require 'dbear-core)
          (require 'dbear-result)
          (message "Loading data from %s..." full-name)
          (dbear-core-query
           conn-id
           select-sql
           :callback
           (lambda (response)
             (let* ((data (alist-get 'data response))
                    (qr (or (alist-get 'query_result data) data))
                    (columns (alist-get 'columns qr))
                    (rows (alist-get 'rows qr))
                    (cursor-id (alist-get 'cursor_id qr))
                    (has-more (eq (alist-get 'has_more qr) t))
                    (bin-cells (alist-get 'binary_cells qr))
                    (bin-present (and (listp qr) (assq 'binary_cells qr) t)))
               (if (and columns rows)
                   (dbear-result-display
                    columns rows
                    :title (format "Data: %s" full-name)
                    :sql select-sql
                    :connection-id conn-id
                    :cursor-id cursor-id
                    :has-more has-more
                    :source-table safe-name
                    :table-type table-type
                    :binary-cells bin-cells
                    :binary-cells-present bin-present)
                 (when (and has-more cursor-id (dbear-core-running-p))
                   (ignore-errors
                     (dbear-core-request "close_cursor"
                                         `((connection_id . ,conn-id)
                                           (cursor_id . ,cursor-id))
                                         :callback #'ignore
                                         :error-callback #'ignore
                                         :timeout 5)))
                 (message "No data returned for %s" full-name))))
           :error-callback
           (lambda (err)
             (dbear-error-handle err "Loading data"))))))))

(defun dbear-tree-show-ddl ()
  "Show DDL for entity at point."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (or (cl-typep value 'dbear-table)
                (cl-typep value 'dbear-view)
                (cl-typep value 'dbear-procedure))
        (let* ((conn (dbear-entity-connection value))
               (conn-id (dbear-connection-id conn))
               (driver (dbear-connection-driver conn))
               (entity-name (dbear-entity-name value))
               (full-name (dbear-entity-full-name value))
               (sql (dbear-tree--ddl-query driver value full-name)))
          (if sql
              (progn
                (require 'dbear-core)
                (message "Getting DDL for %s..." entity-name)
                (dbear-core-query
                 conn-id sql
                 :callback
                 (lambda (response)
                   (let* ((data (alist-get 'data response))
                          (qr (alist-get 'query_result data))
                          (rows (or (alist-get 'rows qr)
                                    (alist-get 'rows data)))
                          (ddl (when rows
                                 (if (listp (car rows))
                                     (caar rows)
                                   (car rows)))))
                     (if ddl
                         (dbear-tree--show-ddl-buffer entity-name ddl driver)
                       (message "No DDL returned for %s" entity-name))))
                 :error-callback
                 (lambda (err)
                   (dbear-error-handle err "Getting DDL"))))
            (message "DDL retrieval not supported for driver: %s" driver)))))))

(defun dbear-tree--ddl-query (driver entity full-name)
  "Generate DDL query for ENTITY with FULL-NAME based on DRIVER.
FULL-NAME is used for display only; SQL uses safe quoting."
  (require 'dbear-core)
  (let* ((driver-lower (downcase (or driver "")))
         (safe-name (dbear-entity-quoted-full-name entity))
         (escaped-name (replace-regexp-in-string
                        "'" "''" (dbear-entity-name entity)))
         (escaped-full (replace-regexp-in-string "'" "''" full-name)))
    (cond
     ;; PostgreSQL
     ((string-match-p "postgres" driver-lower)
      (cond
       ((cl-typep entity 'dbear-table)
        (format "SELECT
  'CREATE TABLE ' || quote_ident(schemaname) || '.' || quote_ident(tablename) || ' (' ||
  string_agg(
    quote_ident(attname) || ' ' ||
    pg_catalog.format_type(atttypid, atttypmod) ||
    CASE WHEN attnotnull THEN ' NOT NULL' ELSE '' END ||
    CASE WHEN atthasdef THEN ' DEFAULT ' || pg_get_expr(adbin, adrelid) ELSE '' END,
    ', ' ORDER BY attnum
  ) || ');'
FROM pg_tables t
JOIN pg_class c ON c.relname = t.tablename
JOIN pg_namespace n ON n.nspname = t.schemaname AND n.oid = c.relnamespace
JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
LEFT JOIN pg_attrdef d ON d.adrelid = c.oid AND d.adnum = a.attnum
WHERE t.schemaname || '.' || t.tablename = '%s'
GROUP BY schemaname, tablename" escaped-full))
       ((cl-typep entity 'dbear-view)
        (format "SELECT pg_get_viewdef('%s'::regclass, true)" escaped-full))
       ((cl-typep entity 'dbear-procedure)
        (format "SELECT pg_get_functiondef(oid) FROM pg_proc WHERE proname = '%s'"
                escaped-name))))
     ;; MySQL/MariaDB
     ((or (string-match-p "mysql" driver-lower)
          (string-match-p "mariadb" driver-lower))
      (cond
       ((cl-typep entity 'dbear-table)
        (format "SHOW CREATE TABLE %s" safe-name))
       ((cl-typep entity 'dbear-view)
        (format "SHOW CREATE VIEW %s" safe-name))
       ((cl-typep entity 'dbear-procedure)
        (format "SHOW CREATE PROCEDURE %s"
                (dbear-core-quote-identifier (dbear-entity-name entity))))))
     ;; SQLite
     ((string-match-p "sqlite" driver-lower)
      (cond
       ((cl-typep entity 'dbear-table)
        (format "SELECT sql FROM sqlite_master WHERE type='table' AND name='%s'"
                escaped-name))
       ((cl-typep entity 'dbear-view)
        (format "SELECT sql FROM sqlite_master WHERE type='view' AND name='%s'"
                escaped-name))))
     ;; SQL Server
     ((or (string-match-p "sqlserver" driver-lower)
          (string-match-p "mssql" driver-lower))
      (cond
       ((cl-typep entity 'dbear-table)
        (format "EXEC sp_helptext '%s'" escaped-full))
       ((cl-typep entity 'dbear-view)
        (format "EXEC sp_helptext '%s'" escaped-full))
       ((cl-typep entity 'dbear-procedure)
        (format "EXEC sp_helptext '%s'" escaped-name))))
     ;; H2
     ((string-match-p "h2" driver-lower)
      (format "SCRIPT NODATA TABLE %s" safe-name))
     ;; DuckDB
     ((string-match-p "duckdb" driver-lower)
      (cond
       ((cl-typep entity 'dbear-table)
        (format "SELECT sql FROM duckdb_tables() WHERE table_name = '%s'"
                escaped-name))
       ((cl-typep entity 'dbear-view)
        (format "SELECT sql FROM duckdb_views() WHERE view_name = '%s'"
                escaped-name))))
     (t nil))))

(defun dbear-tree--show-ddl-buffer (name ddl driver)
  "Show DDL in a buffer for entity NAME with content DDL and DRIVER."
  (let ((buf (get-buffer-create (format "*DBear DDL: %s*" name))))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "-- DDL for %s\n" name))
        (insert (format "-- Driver: %s\n\n" driver))
        (insert (if (stringp ddl) ddl (format "%s" ddl)))
        (goto-char (point-min)))
      (sql-mode)
      (view-mode 1))
    (pop-to-buffer buf)))

(defun dbear-tree-show-info ()
  "Show properties/info for the entity at point."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (cl-typep value 'dbear-entity)
        (require 'dbear-browser)
        (let ((buf (get-buffer-create
                    (format "*DBear Info: %s*" (dbear-entity-name value)))))
          (with-current-buffer buf
            (let ((inhibit-read-only t))
              (erase-buffer)
              (insert (propertize (format "%s Properties\n" (dbear-entity-name value))
                                  'face 'bold))
              (insert "\n")
              (dbear-browser--insert-entity-info value)
              (goto-char (point-min)))
            (special-mode))
          (pop-to-buffer buf))))))

(defun dbear-tree-refresh ()
  "Refresh the current entity."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (cl-typep value 'dbear-entity)
        (message "Refreshing %s..." (dbear-entity-name value))
        (dbear-entity-refresh value)
        (dbear-tree--redisplay-section section)))))

(defun dbear-tree--redisplay-section (section)
  "Redisplay SECTION after refresh."
  (let ((inhibit-read-only t)
        (start (oref section start))
        (end (oref section end)))
    (when (and start end)
      (save-excursion
        (goto-char start)
        (delete-region start end)
        (dbear-insert-object-section (oref section value))))))

(defun dbear-tree-revert (_ignore-auto _noconfirm)
  "Revert the tree buffer."
  (message "Refreshing tree..."))

(defun dbear-tree-open-query ()
  "Open a query editor for the connection at point."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (let* ((value (oref section value))
         (conn (if (object-of-class-p value 'dbear-connection)
                   value
                 (dbear-entity-connection value))))
      (when conn
        (require 'dbear-query)
        (let ((conn-id (dbear-connection-id conn)))
          (dbear-query-open conn-id t))))))

(defun dbear-tree-copy-name ()
  "Copy the name of the entity at point."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (cl-typep value 'dbear-entity)
        (let ((name (dbear-entity-name value)))
          (kill-new name)
          (message "Copied: %s" name))))))

(defun dbear-tree-copy-qualified-name ()
  "Copy the fully qualified name of the entity at point."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (let ((value (oref section value)))
      (when (cl-typep value 'dbear-entity)
        (let ((name (dbear-entity-full-name value)))
          (kill-new name)
          (message "Copied: %s" name))))))

(defun dbear-tree-help ()
  "Show help for tree mode keybindings."
  (interactive)
  (let ((buf (get-buffer-create "*DBear Tree Help*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "DBear Tree Browser - Keybindings\n\n" 'face 'bold))
        (insert "Navigation:\n")
        (insert "  TAB       Toggle section expand/collapse\n")
        (insert "  n/p       Next/previous line\n")
        (insert "  M-n/M-p   Next/previous sibling section\n")
        (insert "  ^         Go to parent section\n\n")
        (insert "Actions:\n")
        (insert "  RET       Visit entity (open data for tables, DDL for procedures)\n")
        (insert "  o         Open data view (SELECT * LIMIT 1000)\n")
        (insert "  d         Show DDL (CREATE statement)\n")
        (insert "  i         Show entity properties/info\n")
        (insert "  e         Open SQL query editor\n")
        (insert "  c         Copy entity name\n")
        (insert "  C         Copy fully qualified name\n")
        (insert "  r/g       Refresh entity\n\n")
        (insert "Other:\n")
        (insert "  ?         Show this help\n")
        (insert "  q         Quit\n")
        (goto-char (point-min)))
      (special-mode))
    (pop-to-buffer buf)))

(provide 'dbear-tree)
;;; dbear-tree.el ends here
