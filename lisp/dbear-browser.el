;;; dbear-browser.el --- DBear Database Browser -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, tools

;;; Commentary:
;;
;; This file implements the database browser using magit-section.
;; It provides a tree view of database objects (schemas, tables, views, etc.)
;; with lazy loading and keyboard navigation.

;;; Code:

(require 'cl-lib)
(require 'eieio)
(require 'magit-section)
(require 'dbear-core)
(require 'dbear-faces)
(require 'dbear-connect)
(require 'dbear-eieio)

;;; Customization

(defgroup dbear-browser nil
  "DBear database browser settings."
  :group 'dbear
  :prefix "dbear-browser-")

(defcustom dbear-browser-show-row-counts t
  "Whether to show row counts for tables."
  :type 'boolean
  :group 'dbear-browser)

(defcustom dbear-browser-default-schema-expanded t
  "Whether to expand schemas by default."
  :type 'boolean
  :group 'dbear-browser)

(defcustom dbear-browser-async-delay 0.3
  "Delay in seconds before refreshing after async load.
Lower values make the UI more responsive but may cause flickering.
Higher values reduce flickering but make the UI feel slower."
  :type 'number
  :group 'dbear-browser)

;;; Section Classes

(defclass dbear-browser-entity-section (magit-section)
  ((entity :initarg :entity
           :documentation "The dbear-entity object for this section."))
  "Base section class that holds a dbear-entity object.")

(defclass dbear-browser-connection-section (dbear-browser-entity-section)
  ()
  "Section representing a database connection.")

(defclass dbear-browser-database-section (dbear-browser-entity-section)
  ()
  "Section representing a database/catalog.")

(defclass dbear-browser-schema-section (dbear-browser-entity-section)
  ()
  "Section representing a database schema.")

(defclass dbear-browser-tables-section (magit-section)
  ()
  "Section containing tables.")

(defclass dbear-browser-views-section (magit-section)
  ()
  "Section containing views.")

(defclass dbear-browser-procedures-section (magit-section)
  ()
  "Section containing procedures.")

(defclass dbear-browser-table-section (dbear-browser-entity-section)
  ()
  "Section representing a table.")

(defclass dbear-browser-view-section (dbear-browser-entity-section)
  ()
  "Section representing a view.")

(defclass dbear-browser-procedure-section (dbear-browser-entity-section)
  ()
  "Section representing a procedure.")

(defclass dbear-browser-column-section (dbear-browser-entity-section)
  ()
  "Section representing a column.")

(defclass dbear-browser-sequences-section (magit-section)
  ()
  "Section containing sequences.")

(defclass dbear-browser-sequence-section (dbear-browser-entity-section)
  ()
  "Section representing a sequence.")

(defclass dbear-browser-triggers-section (magit-section)
  ()
  "Section containing triggers.")

(defclass dbear-browser-trigger-section (dbear-browser-entity-section)
  ()
  "Section representing a trigger.")

;;; Buffer-local Variables

(defvar-local dbear-browser--connection-id nil
  "The connection ID for this browser buffer.")

(defvar-local dbear-browser--connection-entity nil
  "The dbear-connection entity for this browser buffer.")

;;; Mode Definition

(defvar dbear-browser-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map magit-section-mode-map)
    ;; Navigation
    (define-key map "n" #'dbear-browser-section-forward)
    (define-key map "p" #'dbear-browser-section-backward)
    (define-key map "j" #'dbear-browser-section-forward)
    (define-key map "k" #'dbear-browser-section-backward)
    ;; Actions
    (define-key map (kbd "RET") #'dbear-browser-show-data)
    (define-key map (kbd "SPC") #'dbear-browser-show-definition)
    (define-key map "c" #'dbear-browser-open-query)
    (define-key map "C" #'dbear-browser-open-query-new)
    (define-key map "g" #'dbear-browser-refresh)
    (define-key map "q" #'dbear-browser-quit)
    ;; Info
    (define-key map "i" #'dbear-browser-show-info)
    ;; Connection management
    (define-key map "s" #'dbear-browser-switch-connection)
    (define-key map "d" #'dbear-browser-disconnect)
    (define-key map "l" #'dbear-browser-list-connections)
    ;; Expand/collapse
    (define-key map (kbd "TAB") #'magit-section-toggle)
    ;; Help & navigation
    (define-key map "?" #'dbear-browser-help)
    (define-key map "H" #'dbear-browser-go-home)
    map)
  "Keymap for DBear browser mode.")

(define-derived-mode dbear-browser-mode magit-section-mode "DBear-Browser"
  "Major mode for browsing database objects.

\\{dbear-browser-mode-map}"
  :group 'dbear-browser
  (setq-local revert-buffer-function #'dbear-browser--revert)
  (setq-local bookmark-make-record-function #'dbear-browser--bookmark-make-record))

(defun dbear-browser-section-forward ()
  "Move to next section when available."
  (interactive)
  (if (magit-current-section)
      (magit-section-forward)
    (message "No section to move to")))

(defun dbear-browser-section-backward ()
  "Move to previous section when available."
  (interactive)
  (if (magit-current-section)
      (magit-section-backward)
    (message "No section to move to")))

;;; Buffer Management

(defun dbear-browser--buffer-name (conn-id)
  "Generate buffer name for connection CONN-ID."
  (let ((info (dbear-connect-get-active conn-id)))
    (format "*DBear: %s*"
            (or (alist-get 'database info)
                conn-id))))

(defun dbear-browser-open (conn-id)
  "Open a database browser for connection CONN-ID."
  (let* ((buf-name (dbear-browser--buffer-name conn-id))
         (buf (get-buffer-create buf-name))
         (info (dbear-connect-get-active conn-id)))
    (with-current-buffer buf
      (unless (eq major-mode 'dbear-browser-mode)
        (dbear-browser-mode))
      (setq dbear-browser--connection-id conn-id)
      ;; Create connection entity from active connection info
      (setq dbear-browser--connection-entity
            (dbear-make-connection
             conn-id
             :name (or (alist-get 'database info) conn-id)
             :driver (or (alist-get 'driver info) "unknown")
             :host (or (alist-get 'host info) "localhost")
             :port (alist-get 'port info)
             :database (or (alist-get 'database info) "")
             :user (alist-get 'user info)
             :state 'connected))
      (dbear-browser--refresh-content))
    (pop-to-buffer buf)))

(defun dbear-browser--revert (_ignore-auto _noconfirm)
  "Revert the browser buffer."
  (dbear-browser-refresh))

;;; Content Rendering

(defun dbear-browser--refresh-content ()
  "Refresh the browser content."
  (let ((inhibit-read-only t)
        (conn dbear-browser--connection-entity))
    (erase-buffer)
    ;; Header
    (insert (propertize "DBear Database Browser\n" 'face 'dbear-title))
    (insert "\n")
    ;; Connection info
    (insert (propertize (format "%s %s\n"
                                dbear-icon-connected
                                (dbear-connection-database conn))
                        'face 'dbear-connected))
    (insert (format "Driver: %s | Host: %s:%s | User: %s\n"
                    (dbear-connection-driver conn)
                    (dbear-connection-host conn)
                    (or (dbear-connection-port conn) "?")
                    (or (dbear-connection-user conn) "?")))
    (insert "\n")
    ;; Load and display databases
    (insert (propertize "[Loading databases...]\n" 'face 'dbear-info))
    (dbear-browser--load-databases conn)))

(defun dbear-browser--load-databases (conn)
  "Load databases for connection entity CONN."
  (dbear-entity-load-children conn)
  ;; Wait a bit for async load, then render
  (run-with-timer
   (+ dbear-browser-async-delay 0.2) nil
   (lambda ()
     (when (buffer-live-p (current-buffer))
       (dbear-browser--render-databases conn)))))

(defun dbear-browser--render-databases (conn)
  "Render databases for connection entity CONN."
  (with-current-buffer (dbear-browser--buffer-name (dbear-connection-id conn))
    (let ((inhibit-read-only t))
      ;; Remove loading message
      (goto-char (point-min))
      (when (search-forward "[Loading databases...]" nil t)
        (delete-region (line-beginning-position) (1+ (line-end-position))))
      ;; Insert databases
      (goto-char (point-max))
      (let ((databases (dbear-connection-databases conn)))
        (if databases
            (dolist (db databases)
              (dbear-browser--insert-database db))
          (insert (propertize "No databases found\n" 'face 'dbear-info))))
      ;; Help line
      (insert "\n")
      (insert (propertize "[g]Refresh [c]Query [RET]Data [SPC]DDL [i]Info [d]Disconnect [H]Home [?]Help [q]Quit\n"
                          'face 'dbear-info))
      (goto-char (point-min)))))

(defun dbear-browser--insert-database (db)
  "Insert a database section for entity DB."
  (magit-insert-section (dbear-browser-database-section (dbear-entity-name db)
                         :entity db)
    (magit-insert-heading
      (format "%s %s\n"
              (propertize dbear-icon-database 'face 'dbear-database-name)
              (propertize (dbear-entity-name db) 'face 'dbear-database-name)))
    (magit-insert-section-body
      ;; Load schemas on expand
      (unless (dbear-entity-loaded-p db)
        (dbear-entity-load-children db)
        (run-with-timer dbear-browser-async-delay nil
                        (lambda ()
                          (when (buffer-live-p (current-buffer))
                            (dbear-browser-refresh)))))
      (let ((schemas (dbear-database-schemas db)))
        (if schemas
            (dolist (schema schemas)
              (dbear-browser--insert-schema schema))
          (insert "  ")
          (insert (propertize "(loading schemas...)\n" 'face 'dbear-info)))))))

(defun dbear-browser--insert-schema (schema)
  "Insert a schema section for entity SCHEMA."
  (magit-insert-section (dbear-browser-schema-section (dbear-entity-name schema)
                         :entity schema)
    (magit-insert-heading
      (format "  %s %s\n"
              (propertize dbear-icon-schema 'face 'dbear-schema-name)
              (propertize (dbear-entity-name schema) 'face 'dbear-schema-name)))
    (magit-insert-section-body
      ;; Load tables/views/procedures on expand
      (unless (dbear-entity-loaded-p schema)
        (dbear-entity-load-children schema)
        (run-with-timer dbear-browser-async-delay nil
                        (lambda ()
                          (when (buffer-live-p (current-buffer))
                            (dbear-browser-refresh)))))
      ;; Tables
      (dbear-browser--insert-tables-group schema)
      ;; Views
      (dbear-browser--insert-views-group schema)
      ;; Procedures
      (dbear-browser--insert-procedures-group schema)
      ;; Sequences
      (dbear-browser--insert-sequences-group schema)
      ;; Triggers (schema-level)
      (dbear-browser--insert-triggers-group schema))))

(defun dbear-browser--insert-tables-group (schema)
  "Insert tables group for SCHEMA entity."
  (let ((tables (dbear-schema-tables schema)))
    (when tables
      (magit-insert-section (dbear-browser-tables-section)
        (magit-insert-heading
          (format "    %s Tables (%d)\n"
                  (propertize dbear-icon-table 'face 'dbear-table-name)
                  (length tables)))
        (dolist (table tables)
          (dbear-browser--insert-table table))))))

(defun dbear-browser--insert-views-group (schema)
  "Insert views group for SCHEMA entity."
  (let ((views (dbear-schema-views schema)))
    (when views
      (magit-insert-section (dbear-browser-views-section)
        (magit-insert-heading
          (format "    %s Views (%d)\n"
                  (propertize dbear-icon-view 'face 'dbear-view-name)
                  (length views)))
        (dolist (view views)
          (dbear-browser--insert-view view))))))

(defun dbear-browser--insert-procedures-group (schema)
  "Insert procedures group for SCHEMA entity."
  (let ((procedures (dbear-schema-procedures schema)))
    (if procedures
        (magit-insert-section (dbear-browser-procedures-section)
          (magit-insert-heading
            (format "    %s Procedures (%d)\n"
                    (propertize dbear-icon-procedure 'face 'dbear-procedure-name)
                    (length procedures)))
          (dolist (proc procedures)
            (dbear-browser--insert-procedure proc))))))

(defun dbear-browser--insert-sequences-group (schema)
  "Insert sequences group for SCHEMA entity."
  (let ((sequences (dbear-schema-sequences schema)))
    (when sequences
      (magit-insert-section (dbear-browser-sequences-section)
        (magit-insert-heading
          (format "    %s Sequences (%d)\n"
                  (propertize "🔢" 'face 'dbear-procedure-name)
                  (length sequences)))
        (dolist (seq sequences)
          (dbear-browser--insert-sequence seq))))))

(defun dbear-browser--insert-sequence (seq)
  "Insert a sequence entry for SEQ entity."
  (magit-insert-section (dbear-browser-sequence-section (dbear-entity-name seq)
                         :entity seq)
    (magit-insert-heading
      (format "      🔢 %s%s\n"
              (propertize (dbear-entity-name seq) 'face 'dbear-procedure-name)
              (if-let ((val (dbear-sequence-current-value seq)))
                  (propertize (format " = %d" val) 'face 'font-lock-constant-face)
                "")))))

(defun dbear-browser--insert-triggers-group (schema)
  "Insert triggers group for SCHEMA entity.
Uses the lazy-loaded triggers category from the tree helper."
  (require 'dbear-tree)
  (let* ((category (dbear-tree--get-or-create-category schema 'triggers))
         (triggers (dbear-category-items category)))
    (when triggers
      (magit-insert-section (dbear-browser-triggers-section)
        (magit-insert-heading
          (format "    %s Triggers (%d)\n"
                  (propertize "⚡" 'face 'dbear-warning)
                  (length triggers)))
        (dolist (trig triggers)
          (dbear-browser--insert-trigger trig))))))

(defun dbear-browser--insert-trigger (trig)
  "Insert a trigger entry for TRIG entity."
  (magit-insert-section (dbear-browser-trigger-section (dbear-entity-name trig)
                         :entity trig)
    (magit-insert-heading
      (format "      ⚡ %s%s\n"
              (propertize (dbear-entity-name trig) 'face 'dbear-warning)
              (let ((timing (dbear-trigger-timing trig))
                    (event (dbear-trigger-event trig)))
                (if (and timing event
                         (not (string-empty-p timing))
                         (not (string-empty-p event)))
                    (propertize (format " (%s %s)" timing event)
                                'face 'font-lock-comment-face)
                  ""))))))

(defun dbear-browser--insert-table (table)
  "Insert a table entry for TABLE entity."
  (magit-insert-section (dbear-browser-table-section (dbear-entity-name table)
                         :entity table)
    (magit-insert-heading
      (format "      %s %s\n"
              dbear-icon-table
              (propertize (dbear-entity-name table) 'face 'dbear-table-name)))
    (magit-insert-section-body
      ;; Load columns on expand
      (unless (dbear-entity-loaded-p table)
        (dbear-entity-load-children table)
        (run-with-timer dbear-browser-async-delay nil
                        (lambda ()
                          (when (buffer-live-p (current-buffer))
                            (dbear-browser-refresh)))))
      (let ((columns (dbear-table-columns table)))
        (when columns
          (dolist (col columns)
            (dbear-browser--insert-column col)))))))

(defun dbear-browser--insert-view (view)
  "Insert a view entry for VIEW entity."
  (magit-insert-section (dbear-browser-view-section (dbear-entity-name view)
                         :entity view)
    (magit-insert-heading
      (format "      %s %s\n"
              dbear-icon-view
              (propertize (dbear-entity-name view) 'face 'dbear-view-name)))))

(defun dbear-browser--insert-procedure (proc)
  "Insert a procedure entry for PROC entity."
  (magit-insert-section (dbear-browser-procedure-section (dbear-entity-name proc)
                         :entity proc)
    (magit-insert-heading
      (format "      %s %s\n"
              dbear-icon-procedure
              (propertize (dbear-entity-name proc) 'face 'dbear-procedure-name)))))

(defun dbear-browser--insert-column (col)
  "Insert a column entry for COL entity."
  (magit-insert-section (dbear-browser-column-section (dbear-entity-name col)
                         :entity col)
    (insert (format "        %s %s %s%s\n"
                    (if (dbear-column-primary-key-p col)
                        (propertize "🔑" 'face 'dbear-key)
                      "  ")
                    (propertize (dbear-entity-name col) 'face 'dbear-column-name)
                    (propertize (dbear-column-type-display col) 'face 'dbear-type)
                    (if (dbear-column-nullable-p col) "" " NOT NULL")))))



(defun dbear-browser--render-error (err)
  "Render an error message ERR."
  (let ((inhibit-read-only t))
    (goto-char (point-max))
    (insert (propertize (format "\nError: %s\n" err) 'face 'dbear-error))))

;;; Commands

(defun dbear-browser-refresh ()
  "Refresh the database browser."
  (interactive)
  (when dbear-browser--connection-entity
    (dbear-entity-refresh dbear-browser--connection-entity)
    (run-with-timer (+ dbear-browser-async-delay 0.2) nil
                    (lambda ()
                      (when (buffer-live-p (current-buffer))
                        (dbear-browser--refresh-content))))))

(defun dbear-browser-quit ()
  "Quit the database browser.
The database connection remains active."
  (interactive)
  (quit-window))

(defun dbear-browser-show-data ()
  "Show data for the selected table or view."
  (interactive)
  (when-let* ((section (magit-current-section))
              (entity (and (cl-typep section 'dbear-browser-entity-section)
                           (oref section entity))))
    (cond
     ((or (cl-typep entity 'dbear-table)
          (cl-typep entity 'dbear-view))
      (let* ((table-name (dbear-entity-full-name entity))
             (sql (format "SELECT * FROM %s LIMIT 100" table-name))
             (conn-id dbear-browser--connection-id)
             (browser-buf (current-buffer)))
        (message "Loading %s..." table-name)
        (dbear-core-query
         conn-id sql
         :callback (lambda (response)
                     (let* ((data (alist-get 'data response))
                            (query-result (or (alist-get 'query_result data) data))
                            (columns (alist-get 'columns query-result))
                            (rows (alist-get 'rows query-result)))
                       (when (vectorp columns)
                         (setq columns (append columns nil)))
                       (cond
                        ((vectorp rows) (setq rows (append rows nil)))
                        ((and rows (not (listp rows))) (setq rows nil)))
                       (when (and columns (listp rows))
                         (require 'dbear-result)
                         (dbear-result-display columns rows
                                              :title (format "%s (%d rows)" table-name (length rows))
                                              :sql sql
                                              :connection-id conn-id
                                              :source-buffer browser-buf
                                              :source-table table-name))))
         :error-callback (lambda (err)
                           (message "Failed to load %s: %s" table-name err)))))
     (t
      (message "Cannot show data for this object type")))))

(defun dbear-browser-show-definition ()
  "Show DDL definition for the selected object."
  (interactive)
  (when-let* ((section (magit-current-section))
              (entity (and (cl-typep section 'dbear-browser-entity-section)
                           (oref section entity))))
    (cond
     ((or (cl-typep entity 'dbear-table)
          (cl-typep entity 'dbear-view))
      (dbear-entity-get-ddl entity
                            :callback
                            (lambda (response)
                              (let ((ddl (alist-get 'data response)))
                                (with-current-buffer (get-buffer-create "*DBear DDL*")
                                  (erase-buffer)
                                  (sql-mode)
                                  (insert ddl)
                                  (goto-char (point-min))
                                  (pop-to-buffer (current-buffer)))))
                            :error-callback
                            (lambda (err)
                              (message "Failed to get DDL: %s" err))))
     (t
      (message "Cannot show definition for this object type")))))

(defun dbear-browser-show-info ()
  "Show properties/info for the entity at point."
  (interactive)
  (when-let* ((section (magit-current-section))
              (entity (and (cl-typep section 'dbear-browser-entity-section)
                           (oref section entity))))
    (let ((buf (get-buffer-create
                (format "*DBear Info: %s*" (dbear-entity-name entity)))))
      (with-current-buffer buf
        (let ((inhibit-read-only t))
          (erase-buffer)
          (insert (propertize (format "%s Properties\n" (dbear-entity-name entity))
                              'face 'dbear-title))
          (insert "\n")
          (dbear-browser--insert-entity-info entity)
          (goto-char (point-min)))
        (special-mode))
      (pop-to-buffer buf))))

(defun dbear-browser--insert-entity-info (entity)
  "Insert formatted property info for ENTITY."
  (let ((label-face 'dbear-form-label)
        (value-face 'default))
    ;; Common properties
    (insert (propertize "Name:        " 'face label-face))
    (insert (propertize (dbear-entity-name entity) 'face value-face) "\n")
    (insert (propertize "Full Name:   " 'face label-face))
    (insert (propertize (dbear-entity-full-name entity) 'face value-face) "\n")
    (insert (propertize "Type:        " 'face label-face))
    (insert (propertize (symbol-name (eieio-object-class-name entity)) 'face value-face) "\n")
    (when-let ((parent (dbear-entity-parent entity)))
      (insert (propertize "Parent:      " 'face label-face))
      (insert (propertize (dbear-entity-name parent) 'face value-face) "\n"))
    (insert "\n")
    ;; Type-specific properties
    (cond
     ((cl-typep entity 'dbear-table)
      (insert (propertize "Table Type:  " 'face label-face))
      (insert (dbear-table-type entity) "\n")
      (when-let ((comment (dbear-table-comment entity)))
        (insert (propertize "Comment:     " 'face label-face))
        (insert comment "\n"))
      (when-let ((rows (dbear-table-row-count entity)))
        (insert (propertize "Row Count:   " 'face label-face))
        (insert (format "%d" rows) "\n"))
      (insert (propertize "Columns:     " 'face label-face))
      (insert (format "%d" (length (dbear-table-columns entity))) "\n")
      (insert (propertize "Indexes:     " 'face label-face))
      (insert (format "%d" (length (dbear-table-indexes entity))) "\n")
      (insert (propertize "Constraints: " 'face label-face))
      (insert (format "%d" (length (dbear-table-constraints entity))) "\n")
      (insert (propertize "Triggers:    " 'face label-face))
      (insert (format "%d" (length (dbear-table-triggers entity))) "\n"))
     ((cl-typep entity 'dbear-view)
      (insert (propertize "Materialized:" 'face label-face))
      (insert (if (dbear-view-materialized-p entity) " Yes" " No") "\n")
      (insert (propertize "Columns:     " 'face label-face))
      (insert (format "%d" (length (dbear-view-columns entity))) "\n"))
     ((cl-typep entity 'dbear-column)
      (insert (propertize "Data Type:   " 'face label-face))
      (insert (dbear-column-type-display entity) "\n")
      (insert (propertize "Nullable:    " 'face label-face))
      (insert (if (dbear-column-nullable-p entity) "Yes" "No") "\n")
      (insert (propertize "Primary Key: " 'face label-face))
      (insert (if (dbear-column-primary-key-p entity) "Yes" "No") "\n")
      (insert (propertize "Auto Incr:   " 'face label-face))
      (insert (if (dbear-column-auto-increment-p entity) "Yes" "No") "\n")
      (when-let ((defval (dbear-column-default-value entity)))
        (insert (propertize "Default:     " 'face label-face))
        (insert (format "%s" defval) "\n"))
      (insert (propertize "Ordinal:     " 'face label-face))
      (insert (format "%d" (dbear-column-ordinal entity)) "\n")
      (when-let ((comment (dbear-column-comment entity)))
        (insert (propertize "Comment:     " 'face label-face))
        (insert comment "\n")))
     ((cl-typep entity 'dbear-procedure)
      (insert (propertize "Proc Type:   " 'face label-face))
      (insert (dbear-procedure-type entity) "\n")
      (when-let ((ret (dbear-procedure-return-type entity)))
        (insert (propertize "Return Type: " 'face label-face))
        (insert ret "\n")))
     ((cl-typep entity 'dbear-sequence)
      (when-let ((val (dbear-sequence-current-value entity)))
        (insert (propertize "Current:     " 'face label-face))
        (insert (format "%d" val) "\n"))
      (when-let ((inc (dbear-sequence-increment entity)))
        (insert (propertize "Increment:   " 'face label-face))
        (insert (format "%d" inc) "\n"))
      (when-let ((min (dbear-sequence-min-value entity)))
        (insert (propertize "Min Value:   " 'face label-face))
        (insert (format "%d" min) "\n"))
      (when-let ((max (dbear-sequence-max-value entity)))
        (insert (propertize "Max Value:   " 'face label-face))
        (insert (format "%d" max) "\n"))))
    ;; Metadata alist
    (when-let ((meta (dbear-entity-metadata entity)))
      (insert "\n")
      (insert (propertize "Additional Metadata\n" 'face 'dbear-header))
      (dolist (pair meta)
        (unless (string-prefix-p ":category-" (symbol-name (car pair)))
          (insert (propertize (format "  %s: " (car pair)) 'face label-face))
          (insert (format "%s\n" (cdr pair))))))))

(defun dbear-browser-open-query ()
  "Open a query editor for this connection."
  (interactive)
  (require 'dbear-query)
  (dbear-query-open dbear-browser--connection-id))

(defun dbear-browser-open-query-new ()
  "Open a new query editor for this connection."
  (interactive)
  (require 'dbear-query)
  (dbear-query-open dbear-browser--connection-id t))

;;; Connection Management

(defun dbear-browser-switch-connection ()
  "Switch to a different active connection."
  (interactive)
  (dbear-connect-switch))

(defun dbear-browser-disconnect ()
  "Disconnect the current connection."
  (interactive)
  (when (yes-or-no-p (format "Disconnect from %s? "
                             (dbear-connection-database dbear-browser--connection-entity)))
    (dbear-connect-disconnect dbear-browser--connection-id)
    (kill-buffer)))

(defun dbear-browser-list-connections ()
  "List all active connections."
  (interactive)
  (dbear-connect-list))

;;; Bookmark Support

(defun dbear-browser--bookmark-make-record ()
  "Create a bookmark record for the current browser."
  `(,(buffer-name)
    (handler . dbear-browser--bookmark-handler)
    (connection-id . ,dbear-browser--connection-id)))

(defun dbear-browser--bookmark-handler (bookmark)
  "Handle BOOKMARK for DBear browser."
  (let ((conn-id (alist-get 'connection-id (cdr bookmark))))
    (if (dbear-connect-get-active conn-id)
        (dbear-browser-open conn-id)
      (message "Connection %s is not active" conn-id))))

;;; Help & Navigation

(defun dbear-browser-help ()
  "Show help for DBear browser."
  (interactive)
  (with-help-window "*DBear Browser Help*"
    (princ "DBear Database Browser\n\n")
    (princ "Navigation\n")
    (princ "  n/j, p/k     Move between sections\n")
    (princ "  TAB          Toggle section expand/collapse\n\n")
    (princ "Actions\n")
    (princ "  RET          Show table/view data (SELECT * LIMIT 100)\n")
    (princ "  SPC          Show DDL definition\n")
    (princ "  i            Show entity properties/info\n")
    (princ "  c            Open SQL query editor\n")
    (princ "  C            Open new SQL query editor\n")
    (princ "  g            Refresh browser\n\n")
    (princ "Connections\n")
    (princ "  s            Switch to another connection\n")
    (princ "  d            Disconnect current connection\n")
    (princ "  l            List all active connections\n\n")
    (princ "Other\n")
    (princ "  H            Go to DBear home screen\n")
    (princ "  ?            Show this help\n")
    (princ "  q            Quit browser (connection stays active)\n")))

(defun dbear-browser-go-home ()
  "Switch to the DBear home screen."
  (interactive)
  (require 'dbear-home)
  (dbear-home))

(provide 'dbear-browser)
;;; dbear-browser.el ends here
