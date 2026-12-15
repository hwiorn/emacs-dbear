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
(require 'dbear-error)

(declare-function dbear-home "dbear-home")
(declare-function dbear-query-open "dbear-query")
(declare-function dbear-tree--show-ddl-buffer "dbear-tree")
(declare-function dbear-tree--ddl-query "dbear-tree")
(declare-function dbear-tabledef-open "dbear-tabledef")
(declare-function dbear-erd-open "dbear-erd")
(declare-function dbear-result-display "dbear-result")
(declare-function dbear-tree--get-or-create-category "dbear-tree")
(declare-function dbear-session-request "dbear-session")

;;; Customization

(defgroup dbear-browser nil
  "DBear database browser settings."
  :group 'dbear
  :prefix "dbear-browser-")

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

(defclass dbear-browser-category-section (dbear-browser-entity-section)
  ()
  "Section representing a database-level category (extensions, roles, etc.).")

(defclass dbear-browser-extension-section (dbear-browser-entity-section)
  ()
  "Section representing an extension.")

(defclass dbear-browser-role-section (dbear-browser-entity-section)
  ()
  "Section representing a role.")

(defclass dbear-browser-tablespace-section (dbear-browser-entity-section)
  ()
  "Section representing a tablespace.")

(defclass dbear-browser-session-section (dbear-browser-entity-section)
  ()
  "Section representing a session.")

(defclass dbear-browser-lock-section (dbear-browser-entity-section)
  ()
  "Section representing a lock.")

;;; Buffer-local Variables

(defvar-local dbear-browser--connection-id nil
  "The connection ID for this browser buffer.")

(defvar-local dbear-browser--connection-entity nil
  "The dbear-connection entity for this browser buffer.")

(defvar-local dbear-browser--refresh-timer nil
  "Timer for pending async refresh, cancelled on new refresh.")

(defvar-local dbear-browser--filter-string nil
  "Current filter string for the browser tree.
When non-nil, only entities matching this string are shown.")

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
    (define-key map "E" #'dbear-browser-open-erd)
    (define-key map "C" #'dbear-browser-create-table)
    (define-key map "D" #'dbear-browser-drop-table)
    (define-key map "R" #'dbear-browser-rename-table)
    (define-key map "T" #'dbear-browser-truncate-table)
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
    ;; Search/filter
    (define-key map "/" #'dbear-browser-filter)
    ;; Help & navigation
    (define-key map "?" #'dbear-browser-help)
    (define-key map "m" #'dbear-menu)
    (define-key map "u" #'dbear-find-usages)
    (define-key map "M" #'dbear-codegen-from-table)
    (define-key map "*" #'dbear-favorite-toggle)
    (define-key map "H" #'dbear-browser-go-home)
    map)
  "Keymap for DBear browser mode.")

(define-derived-mode dbear-browser-mode magit-section-mode "DBear-Browser"
  "Major mode for browsing database objects.

\\{dbear-browser-mode-map}"
  :group 'dbear-browser
  (setq-local revert-buffer-function #'dbear-browser--revert)
  (setq-local bookmark-make-record-function #'dbear-browser--bookmark-make-record)
  (setq-local mode-line-format
              '(:eval (dbear-browser--mode-line)))
  (add-hook 'kill-buffer-hook #'dbear-browser--on-buffer-kill nil t))

(defun dbear-browser--on-buffer-kill ()
  "Clean up timers when browser buffer is killed."
  (when dbear-browser--refresh-timer
    (cancel-timer dbear-browser--refresh-timer)
    (setq dbear-browser--refresh-timer nil)))

(defun dbear-browser--mode-line ()
  "Generate mode-line for browser buffer."
  (let* ((conn-id (or (and (boundp 'dbear-browser--connection-id)
                           dbear-browser--connection-id)
                      "?"))
         (info (and (not (equal conn-id "?"))
                    (fboundp 'dbear-connect-get-active)
                    (dbear-connect-get-active conn-id)))
         (connected-p (not (null info)))
         (driver (or (alist-get 'driver info) "?"))
         (database (or (alist-get 'database info) "?"))
         (host (or (alist-get 'host info) "localhost"))
         (status (if connected-p
                     (propertize "●" 'face 'dbear-connected)
                   (propertize "○" 'face 'dbear-error))))
    (format " DBear-Browser  %s %s@%s/%s"
            status (upcase driver) host database)))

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

;;; Refresh Timer Management

(defun dbear-browser--schedule-refresh (delay)
  "Schedule browser refresh after DELAY seconds.
Cancels any pending refresh timer to prevent concurrent refreshes."
  (when dbear-browser--refresh-timer
    (cancel-timer dbear-browser--refresh-timer)
    (setq dbear-browser--refresh-timer nil))
  (let ((buf (current-buffer)))
    (setq dbear-browser--refresh-timer
          (run-with-timer delay nil
                          (lambda ()
                            (when (buffer-live-p buf)
                              (with-current-buffer buf
                                (setq dbear-browser--refresh-timer nil)
                                (dbear-browser--refresh-content))))))))

;;; Buffer Management

(defun dbear-browser--buffer-name (conn-id)
  "Generate buffer name uniquely scoped to connection CONN-ID."
  (let* ((info (dbear-connect-get-active conn-id))
         (db (alist-get 'database info)))
    (if (and db (not (string-empty-p db)) (not (equal db conn-id)))
        (format "*DBear: %s (%s)*" db conn-id)
      (format "*DBear: %s*" conn-id))))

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
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'sidebar)))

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
    ;; Load or reuse existing loaded databases so re-renders never wipe expanded schemas
    (if (and (dbear-entity-loaded-p conn)
             (dbear-connection-databases conn))
        (dbear-browser--render-databases conn)
      (insert (propertize "[Loading databases...]\n" 'face 'dbear-info))
      (dbear-browser--load-databases conn))))

(defun dbear-browser--on-entity-loaded (entity)
  "Re-render the browser buffer when ENTITY finishes asynchronous child loading."
  (when-let* ((conn (and (fboundp 'dbear-entity-connection)
                         (dbear-entity-connection entity)))
              (conn-id (dbear-connection-id conn))
              (buf (get-buffer (dbear-browser--buffer-name conn-id))))
    (when (buffer-live-p buf)
      (with-current-buffer buf
        (when (and (eq major-mode 'dbear-browser-mode)
                   (equal dbear-browser--connection-id conn-id))
          (if (object-of-class-p entity 'dbear-connection)
              (dbear-browser--render-databases conn)
            (dbear-browser--refresh-content)))))))

(add-hook 'dbear-entity-loaded-hook #'dbear-browser--on-entity-loaded)

(defun dbear-browser--load-databases (conn)
  "Load databases for connection entity CONN."
  (dbear-entity-load-children conn)
  ;; Fallback timer in case a synchronous or legacy loader does not fire the hook
  (let ((buf (current-buffer)))
    (when dbear-browser--refresh-timer
      (cancel-timer dbear-browser--refresh-timer))
    (setq dbear-browser--refresh-timer
          (run-with-timer
           (+ dbear-browser-async-delay 0.2) nil
           (lambda ()
             (when (buffer-live-p buf)
               (with-current-buffer buf
                 (setq dbear-browser--refresh-timer nil)
                 (when (dbear-entity-loaded-p conn)
                   (dbear-browser--render-databases conn)))))))))

(defun dbear-browser--render-databases (conn)
  "Render databases for connection entity CONN."
  (when-let* ((buf (get-buffer (dbear-browser--buffer-name (dbear-connection-id conn)))))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        ;; Remove loading message
        (goto-char (point-min))
        (when (search-forward "[Loading databases...]" nil t)
          (delete-region (line-beginning-position) (1+ (line-end-position))))
        ;; Insert pinned favorites section if any exist
        (goto-char (point-max))
        (when (and (require 'dbear-tools nil t)
                   (fboundp 'dbear-favorites-list))
          (let ((favs (dbear-favorites-list (dbear-connection-id conn))))
            (when favs
              (magit-insert-section (dbear-browser-favorites-section)
                (magit-insert-heading (propertize (format "★ Favorites (%d)" (length favs)) 'face 'dbear-header))
                (dolist (fav favs)
                  (insert (format "  ★ %s\n" fav))))
              (insert "\n"))))
        ;; Insert databases
        (let ((databases (dbear-connection-databases conn)))
          (if databases
              (dolist (db databases)
                (dbear-browser--insert-database db))
            (insert (propertize "No databases found\n" 'face 'dbear-info))))
        ;; Help line
        (insert "\n")
        (insert (propertize "[g]Refresh [c]Query [/]Filter [RET]Data [SPC]DDL [i]Info [d]Disconnect [H]Home [?]Help [q]Quit\n"
                            'face 'dbear-info))
        (goto-char (point-min))))))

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
        (dbear-browser--schedule-refresh dbear-browser-async-delay))
      (let ((schemas (dbear-database-schemas db)))
        (if schemas
            (dolist (schema schemas)
              (dbear-browser--insert-schema schema))
          (insert "  ")
          (insert (propertize "(loading schemas...)\n" 'face 'dbear-info))))
      ;; Database-level categories (extensions, roles, tablespaces, sessions, locks)
      (dbear-browser--insert-db-categories db))))

(defun dbear-browser--insert-schema (schema)
  "Insert a schema section for entity SCHEMA."
  (magit-insert-section (dbear-browser-schema-section (dbear-entity-name schema)
                         :entity schema)
    (magit-insert-heading
      (format "  %s %s\n"
              (propertize dbear-icon-schema 'face 'dbear-schema-name)
              (propertize (if (string-empty-p (dbear-entity-name schema))
                              "(default)"
                            (dbear-entity-name schema))
                          'face 'dbear-schema-name)))
    (magit-insert-section-body
      ;; Load tables/views/procedures on expand
      (unless (dbear-entity-loaded-p schema)
        (dbear-entity-load-children schema)
        (dbear-browser--schedule-refresh dbear-browser-async-delay))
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
              (if-let* ((val (dbear-sequence-current-value seq)))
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
      (format "      ⚡ %s%s%s\n"
              (propertize (dbear-entity-name trig) 'face 'dbear-warning)
              (let ((timing (dbear-trigger-timing trig))
                    (event (dbear-trigger-event trig)))
                (if (and timing event
                         (not (string-empty-p timing))
                         (not (string-empty-p event)))
                    (propertize (format " (%s %s)" timing event)
                                'face 'font-lock-comment-face)
                  ""))
              (if-let* ((tbl (dbear-trigger-table-name trig)))
                  (propertize (format " on %s" tbl) 'face 'font-lock-string-face)
                "")))))

(defun dbear-browser--insert-db-categories (db)
  "Insert database-level categories for DB entity.
Categories are lazy-loaded: they fetch metadata on first expand."
  (require 'dbear-tree)
  (dolist (cat-type '(extensions roles tablespaces sessions locks))
    (let* ((category (dbear-tree--get-or-create-category db cat-type))
           (items (dbear-category-items category))
           (label (pcase cat-type
                    ('extensions "Extensions")
                    ('roles "Roles")
                    ('tablespaces "Tablespaces")
                    ('sessions "Sessions")
                    ('locks "Locks")))
           (icon (pcase cat-type
                   ('extensions "🧩")
                   ('roles "👤")
                   ('tablespaces "💾")
                   ('sessions "🔌")
                   ('locks "🔒"))))
      (magit-insert-section (dbear-browser-category-section cat-type
                             :entity category)
        (magit-insert-heading
          (format "  %s %s%s\n"
                  icon
                  (propertize label 'face 'dbear-database-name)
                  (if items
                      (propertize (format " (%d)" (length items))
                                  'face 'font-lock-comment-face)
                    "")))
        (magit-insert-section-body
          ;; Trigger lazy load on expand
          (unless (dbear-entity-loaded-p category)
            (dbear-entity-load-children category)
            (dbear-browser--schedule-refresh dbear-browser-async-delay))
          (when items
            (dolist (item items)
              (dbear-browser--insert-db-category-item item cat-type))))))))

(defun dbear-browser--insert-db-category-item (item cat-type)
  "Insert a single ITEM for database-level category CAT-TYPE."
  (let ((name (dbear-entity-name item)))
    (pcase cat-type
      ('extensions
       (magit-insert-section (dbear-browser-extension-section name :entity item)
         (magit-insert-heading
           (format "    🧩 %s%s\n"
                   (propertize name 'face 'dbear-column-name)
                   (if-let* ((ver (dbear-extension-version item)))
                       (propertize (format " v%s" ver) 'face 'font-lock-constant-face)
                     "")))))
      ('roles
       (magit-insert-section (dbear-browser-role-section name :entity item)
         (let ((flags nil))
           (when (dbear-role-superuser-p item) (push "SUPER" flags))
           (when (dbear-role-can-login-p item) (push "LOGIN" flags))
           (magit-insert-heading
             (format "    👤 %s%s\n"
                     (propertize name 'face 'dbear-column-name)
                     (if flags
                         (propertize (format " [%s]" (string-join flags ", "))
                                     'face 'font-lock-keyword-face)
                       ""))))))
      ('tablespaces
       (magit-insert-section (dbear-browser-tablespace-section name :entity item)
         (magit-insert-heading
           (format "    💾 %s%s\n"
                   (propertize name 'face 'dbear-column-name)
                   (if-let* ((loc (dbear-tablespace-location item)))
                       (propertize (format " @ %s" loc) 'face 'font-lock-string-face)
                     "")))))
      ('sessions
       (magit-insert-section (dbear-browser-session-section name :entity item)
         (magit-insert-heading
           (format "    🔌 %s%s\n"
                   (propertize name 'face 'dbear-column-name)
                   (if-let* ((state (dbear-session-state item)))
                       (propertize (format " [%s]" state) 'face 'font-lock-comment-face)
                     "")))))
      ('locks
       (magit-insert-section (dbear-browser-lock-section name :entity item)
         (magit-insert-heading
           (format "    🔒 %s%s\n"
                   (propertize name 'face 'dbear-column-name)
                   (if (dbear-lock-granted-p item)
                       (propertize " [granted]" 'face 'success)
                     (propertize " [waiting]" 'face 'warning)))))))))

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
        (dbear-browser--schedule-refresh dbear-browser-async-delay))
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
  "Refresh the database browser.
Cancels any pending refresh timer to prevent concurrent buffer mutations."
  (interactive)
  (when dbear-browser--connection-entity
    ;; Cancel pending timer first
    (when dbear-browser--refresh-timer
      (cancel-timer dbear-browser--refresh-timer)
      (setq dbear-browser--refresh-timer nil))
    (dbear-entity-refresh dbear-browser--connection-entity)
    (dbear-browser--schedule-refresh (+ dbear-browser-async-delay 0.2))))

(defun dbear-browser-quit ()
  "Quit the database browser.
The database connection remains active."
  (interactive)
  (quit-window))

(defun dbear-browser--select-preview-sql (safe-name conn-id &optional limit table-type)
  "Build dialect-aware SELECT preview SQL for SAFE-NAME on CONN-ID.
When TABLE-TYPE is \"PARTITIONED TABLE\", omit PostgreSQL ONLY so rows from
child partitions are returned."
  (let* ((n (or limit 100))
         (info (and conn-id (fboundp 'dbear-connect-get-active)
                    (dbear-connect-get-active conn-id)))
         (driver (downcase (or (alist-get 'driver info) "")))
         (is-partitioned (and (stringp table-type)
                              (string-match-p "partitioned" (downcase table-type)))))
    (cond
     ((string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" driver)
      (format "SELECT TOP %d * FROM %s" n safe-name))
     ((string-match-p "\\`\\(?:oracle\\|db2\\|derby\\|informix\\)" driver)
      (format "SELECT * FROM %s FETCH FIRST %d ROWS ONLY" safe-name n))
     ((and (not is-partitioned)
           (string-match-p "\\`\\(?:postgres\\|postgresql\\|timescaledb\\|cockroachdb\\|redshift\\|greenplum\\)" driver))
      (format "SELECT * FROM ONLY %s LIMIT %d" safe-name n))
     (t
      (format "SELECT * FROM %s LIMIT %d" safe-name n)))))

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
             (safe-name (dbear-entity-quoted-full-name entity))
             (table-type (and (cl-typep entity 'dbear-table)
                              (slot-boundp entity 'table-type)
                              (oref entity table-type)))
             (conn-id dbear-browser--connection-id)
             (sql (dbear-browser--select-preview-sql safe-name conn-id 100 table-type))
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
                         (let* ((has-more (eq (alist-get 'has_more query-result) t))
                                (cursor-id (alist-get 'cursor_id query-result))
                                (bin-cells (alist-get 'binary_cells query-result))
                                (bin-present (and (assq 'binary_cells query-result) t)))
                           (dbear-result-display columns rows
                                                :title (format "%s (%d rows)" table-name (length rows))
                                                :sql sql
                                                :connection-id conn-id
                                                :cursor-id cursor-id
                                                :has-more has-more
                                                :source-buffer browser-buf
                                                :source-table safe-name
                                                :table-type table-type
                                                :binary-cells bin-cells
                                                :binary-cells-present bin-present)))))
         :error-callback (lambda (err)
                           (dbear-error-handle err (format "Loading %s" table-name))))))
     (t
      (message "Cannot show data for this object type")))))

(defun dbear-browser-show-definition ()
  "Show definition for the selected object.
For tables, opens the table definition viewer (columns, indexes, constraints).
For views and procedures, shows the DDL (CREATE statement)."
  (interactive)
  (when-let* ((section (magit-current-section))
              (entity (and (cl-typep section 'dbear-browser-entity-section)
                           (oref section entity))))
    (cond
     ;; Tables: open tabledef viewer
     ((cl-typep entity 'dbear-table)
      (require 'dbear-tabledef)
      (let* ((schema (dbear-entity-parent entity))
             (schema-name (when schema (dbear-entity-name schema))))
        (dbear-tabledef-open dbear-browser--connection-id
                             schema-name
                             (dbear-entity-name entity))))
     ;; Views and procedures: show DDL using tree's query approach
     ((or (cl-typep entity 'dbear-view)
          (cl-typep entity 'dbear-procedure))
      (require 'dbear-tree)
      (let* ((conn (dbear-entity-connection entity))
             (conn-id (dbear-connection-id conn))
             (driver (dbear-connection-driver conn))
             (entity-name (dbear-entity-name entity))
             (full-name (dbear-entity-full-name entity))
             (sql (dbear-tree--ddl-query driver entity full-name)))
        (if sql
            (progn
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
          (message "DDL retrieval not supported for driver: %s" driver))))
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
      (require 'dbear-layout)
      (dbear-layout-pop-to-buffer buf 'bottom dbear-browser--connection-id))))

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
    (when-let* ((parent (dbear-entity-parent entity)))
      (insert (propertize "Parent:      " 'face label-face))
      (insert (propertize (dbear-entity-name parent) 'face value-face) "\n"))
    (insert "\n")
    ;; Type-specific properties
    (cond
     ((cl-typep entity 'dbear-table)
      (insert (propertize "Table Type:  " 'face label-face))
      (insert (dbear-table-type entity) "\n")
      (when-let* ((comment (dbear-table-comment entity)))
        (insert (propertize "Comment:     " 'face label-face))
        (insert comment "\n"))
      (when-let* ((rows (dbear-table-row-count entity)))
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
      (when-let* ((defval (dbear-column-default-value entity)))
        (insert (propertize "Default:     " 'face label-face))
        (insert (format "%s" defval) "\n"))
      (insert (propertize "Ordinal:     " 'face label-face))
      (insert (format "%d" (dbear-column-ordinal entity)) "\n")
      (when-let* ((comment (dbear-column-comment entity)))
        (insert (propertize "Comment:     " 'face label-face))
        (insert comment "\n")))
     ((cl-typep entity 'dbear-trigger)
      (insert (propertize "Event:       " 'face label-face))
      (insert (dbear-trigger-event entity) "\n")
      (insert (propertize "Timing:      " 'face label-face))
      (insert (dbear-trigger-timing entity) "\n")
      (when-let* ((tbl (dbear-trigger-table-name entity)))
        (insert (propertize "Table:       " 'face label-face))
        (insert tbl "\n"))
      (when-let* ((defn (dbear-trigger-definition entity)))
        (insert (propertize "Definition:  " 'face label-face))
        (insert defn "\n")))
     ((cl-typep entity 'dbear-procedure)
      (insert (propertize "Proc Type:   " 'face label-face))
      (insert (dbear-procedure-type entity) "\n")
      (when-let* ((ret (dbear-procedure-return-type entity)))
        (insert (propertize "Return Type: " 'face label-face))
        (insert ret "\n")))
     ((cl-typep entity 'dbear-extension)
      (when-let* ((ver (dbear-extension-version entity)))
        (insert (propertize "Version:     " 'face label-face))
        (insert ver "\n"))
      (when-let* ((sch (dbear-extension-schema entity)))
        (insert (propertize "Schema:      " 'face label-face))
        (insert sch "\n"))
      (when (alist-get 'relocatable (dbear-entity-metadata entity))
        (insert (propertize "Relocatable: " 'face label-face))
        (insert "Yes\n")))
     ((cl-typep entity 'dbear-role)
      (insert (propertize "Superuser:   " 'face label-face))
      (insert (if (dbear-role-superuser-p entity) "Yes" "No") "\n")
      (insert (propertize "Can Login:   " 'face label-face))
      (insert (if (dbear-role-can-login-p entity) "Yes" "No") "\n")
      (insert (propertize "Create DB:   " 'face label-face))
      (insert (if (dbear-role-create-db-p entity) "Yes" "No") "\n")
      (insert (propertize "Create Role: " 'face label-face))
      (insert (if (dbear-role-create-role-p entity) "Yes" "No") "\n")
      (when (alist-get 'replication (dbear-entity-metadata entity))
        (insert (propertize "Replication: " 'face label-face))
        (insert "Yes\n"))
      (when-let* ((limit (dbear-role-connection-limit entity)))
        (insert (propertize "Conn Limit:  " 'face label-face))
        (insert (format "%d" limit) "\n")))
     ((cl-typep entity 'dbear-tablespace)
      (when-let* ((loc (dbear-tablespace-location entity)))
        (insert (propertize "Location:    " 'face label-face))
        (insert loc "\n"))
      (when-let* ((owner (dbear-tablespace-owner entity)))
        (insert (propertize "Owner:       " 'face label-face))
        (insert owner "\n"))
      (when-let* ((size (dbear-tablespace-size entity)))
        (insert (propertize "Size:        " 'face label-face))
        (insert (format "%d bytes" size) "\n")))
     ((cl-typep entity 'dbear-session)
      (when-let* ((pid (dbear-session-pid entity)))
        (insert (propertize "PID:         " 'face label-face))
        (insert (format "%d" pid) "\n"))
      (when-let* ((user (dbear-session-user entity)))
        (insert (propertize "User:        " 'face label-face))
        (insert user "\n"))
      (when-let* ((db (dbear-session-database entity)))
        (insert (propertize "Database:    " 'face label-face))
        (insert db "\n"))
      (when-let* ((addr (dbear-session-client-addr entity)))
        (insert (propertize "Client:      " 'face label-face))
        (insert addr "\n"))
      (when-let* ((state (dbear-session-state entity)))
        (insert (propertize "State:       " 'face label-face))
        (insert state "\n"))
      (when-let* ((query (dbear-session-query entity)))
        (insert (propertize "Query:       " 'face label-face))
        (insert query "\n"))
      (when-let* ((start (dbear-session-backend-start entity)))
        (insert (propertize "Started:     " 'face label-face))
        (insert start "\n")))
     ((cl-typep entity 'dbear-lock)
      (when-let* ((pid (dbear-lock-pid entity)))
        (insert (propertize "PID:         " 'face label-face))
        (insert (format "%d" pid) "\n"))
      (when-let* ((ltype (dbear-lock-type entity)))
        (insert (propertize "Lock Type:   " 'face label-face))
        (insert ltype "\n"))
      (when-let* ((mode (dbear-lock-mode entity)))
        (insert (propertize "Mode:        " 'face label-face))
        (insert mode "\n"))
      (insert (propertize "Granted:     " 'face label-face))
      (insert (if (dbear-lock-granted-p entity) "Yes" "No") "\n")
      (when-let* ((rel (dbear-lock-relation entity)))
        (insert (propertize "Relation:    " 'face label-face))
        (insert rel "\n"))
      (when-let* ((db (alist-get 'database (dbear-entity-metadata entity))))
        (insert (propertize "Database:    " 'face label-face))
        (insert db "\n")))
     ((cl-typep entity 'dbear-sequence)
      (when-let* ((val (dbear-sequence-current-value entity)))
        (insert (propertize "Current:     " 'face label-face))
        (insert (format "%d" val) "\n"))
      (when-let* ((inc (dbear-sequence-increment entity)))
        (insert (propertize "Increment:   " 'face label-face))
        (insert (format "%d" inc) "\n"))
      (when-let* ((start (dbear-sequence-start-value entity)))
        (insert (propertize "Start Value: " 'face label-face))
        (insert (format "%d" start) "\n"))
      (when-let* ((min (dbear-sequence-min-value entity)))
        (insert (propertize "Min Value:   " 'face label-face))
        (insert (format "%d" min) "\n"))
      (when-let* ((max (dbear-sequence-max-value entity)))
        (insert (propertize "Max Value:   " 'face label-face))
        (insert (format "%d" max) "\n"))
      (when-let* ((dtype (alist-get 'data-type (dbear-entity-metadata entity))))
        (insert (propertize "Data Type:   " 'face label-face))
        (insert (format "%s" dtype) "\n"))
      (when (alist-get 'cyclic (dbear-entity-metadata entity))
        (insert (propertize "Cyclic:      " 'face label-face))
        (insert "Yes\n"))))
    ;; Metadata alist
    (when-let* ((meta (dbear-entity-metadata entity)))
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

(defun dbear-browser-open-erd ()
  "Open ERD diagram for the current connection and schema."
  (interactive)
  (require 'dbear-erd)
  (dbear-erd-open dbear-browser--connection-id (dbear-browser--current-schema)))

;;; DDL Operations

(defun dbear-browser--current-schema ()
  "Return the schema name for the current section hierarchy, or nil."
  (let ((section (magit-current-section)))
    (while (and section
                (not (cl-typep section 'dbear-browser-schema-section)))
      (setq section (oref section parent)))
    (when (and section (cl-typep section 'dbear-browser-schema-section))
      (oref section value))))

(defun dbear-browser-create-table ()
  "Create a new table using a template in the query editor."
  (interactive)
  (let* ((schema (dbear-browser--current-schema))
         (conn-id dbear-browser--connection-id)
         (template (format "CREATE TABLE %s.new_table (\n  id SERIAL PRIMARY KEY,\n  name VARCHAR(255) NOT NULL,\n  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP\n);" (or schema "public"))))
    (require 'dbear-query)
    (let ((buf (dbear-query-open conn-id)))
      (when (buffer-live-p buf)
        (with-current-buffer buf
          (goto-char (point-max))
          (insert template)
          (goto-char (point-min))
          (search-forward "new_table" nil t)
          (replace-match "" t t))))))

(defun dbear-browser--current-table-entity ()
  "Return the `dbear-table' entity at point, or signal `user-error'."
  (let* ((section (magit-current-section))
         (entity (and section
                      (cl-typep section 'dbear-browser-entity-section)
                      (oref section entity))))
    (unless (and entity (cl-typep entity 'dbear-table))
      (user-error "No table at point"))
    entity))

(defun dbear-browser--rename-table-sql (safe-old new-name driver)
  "Build dialect-appropriate table rename SQL for SAFE-OLD to NEW-NAME."
  (let* ((d (downcase (or driver "")))
         (safe-new (dbear-core-quote-identifier new-name driver)))
    (cond
     ((string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" d)
      (format "EXEC sp_rename '%s', '%s'"
              (replace-regexp-in-string "'" "''" safe-old)
              (replace-regexp-in-string "'" "''" new-name)))
     ((and (not (string-match-p "oceanbase_oracle" d))
           (string-match-p "\\(?:mysql\\|mariadb\\|starrocks\\|tidb\\|doris\\|oceanbase\\|singlestore\\|polardb\\)" d))
      (let* ((parts (progn (require 'dbear-result)
                           (dbear-result--split-qualified-name safe-old)))
             (prefix (when (> (length parts) 1)
                       (concat (mapconcat #'identity (butlast parts) ".") ".")))
             (qualified-new (if prefix (concat prefix safe-new) safe-new)))
        (format "RENAME TABLE %s TO %s" safe-old qualified-new)))
     (t
      (format "ALTER TABLE %s RENAME TO %s" safe-old safe-new)))))

(defun dbear-browser-drop-table ()
  "Drop the table at point after confirmation."
  (interactive)
  (let* ((entity (dbear-browser--current-table-entity))
         (safe-name (dbear-entity-quoted-full-name entity))
         (conn-id dbear-browser--connection-id)
         (browser-buf (current-buffer))
         (sql (format "DROP TABLE %s" safe-name)))
    (require 'dbear-query)
    (require 'dbear-safety)
    (dbear-query--ensure-tx-ready conn-id)
    (dbear-safety-check-execution conn-id sql)
    (when (yes-or-no-p (format "DROP TABLE %s? This cannot be undone! " safe-name))
      (require 'dbear-core)
      (dbear-query--begin-conn-op conn-id)
      (dbear-core-request "query"
        `((connection_id . ,conn-id)
          (sql . ,sql))
        :callback (lambda (_response)
                    (dbear-query--end-conn-op conn-id)
                    (message "Table %s dropped successfully" safe-name)
                    (when (buffer-live-p browser-buf)
                      (with-current-buffer browser-buf
                        (dbear-browser-refresh))))
        :error-callback (lambda (err)
                          (dbear-query--end-conn-op conn-id)
                          (message "Failed to drop table: %s" err))))))

(defun dbear-browser-rename-table ()
  "Rename the table at point."
  (interactive)
  (let* ((entity (dbear-browser--current-table-entity))
         (table-name (dbear-entity-name entity))
         (safe-name (dbear-entity-quoted-full-name entity))
         (conn (dbear-entity-connection entity))
         (driver (and conn (dbear-connection-driver conn)))
         (conn-id dbear-browser--connection-id)
         (browser-buf (current-buffer))
         (new-name (read-string (format "Rename '%s' to: " table-name) table-name)))
    (when (and new-name (not (string-empty-p new-name))
               (not (equal new-name table-name)))
      (let ((sql (dbear-browser--rename-table-sql safe-name new-name driver)))
        (require 'dbear-query)
        (require 'dbear-safety)
        (dbear-query--ensure-tx-ready conn-id)
        (dbear-safety-check-execution conn-id sql)
        (require 'dbear-core)
        (dbear-query--begin-conn-op conn-id)
        (dbear-core-request "query"
          `((connection_id . ,conn-id)
            (sql . ,sql))
          :callback (lambda (_response)
                      (dbear-query--end-conn-op conn-id)
                      (message "Table renamed: %s -> %s" safe-name new-name)
                      (when (buffer-live-p browser-buf)
                        (with-current-buffer browser-buf
                          (dbear-browser-refresh))))
          :error-callback (lambda (err)
                            (dbear-query--end-conn-op conn-id)
                            (message "Failed to rename table: %s" err)))))))

(defun dbear-browser-truncate-table ()
  "Truncate the table at point after confirmation."
  (interactive)
  (let* ((entity (dbear-browser--current-table-entity))
         (safe-name (dbear-entity-quoted-full-name entity))
         (conn-id dbear-browser--connection-id)
         (driver (downcase (or (dbear-browser--connection-driver) "")))
         (browser-buf (current-buffer))
         (sql (if (string-match-p "\\`\\(?:sqlite\\|libsql\\)" driver)
                  (format "DELETE FROM %s" safe-name)
                (format "TRUNCATE TABLE %s" safe-name))))
    (require 'dbear-query)
    (require 'dbear-safety)
    (dbear-query--ensure-tx-ready conn-id)
    (dbear-safety-check-execution conn-id sql)
    (when (yes-or-no-p (format "TRUNCATE TABLE %s? All data will be deleted! " safe-name))
      (require 'dbear-core)
      (dbear-query--begin-conn-op conn-id)
      (dbear-core-request "query"
        `((connection_id . ,conn-id)
          (sql . ,sql))
        :callback (lambda (_response)
                    (dbear-query--end-conn-op conn-id)
                    (message "Table %s truncated" safe-name)
                    (when (buffer-live-p browser-buf)
                      (with-current-buffer browser-buf
                        (dbear-browser-refresh))))
        :error-callback (lambda (err)
                          (dbear-query--end-conn-op conn-id)
                          (message "Failed to truncate table: %s" err))))))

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

;;; Search / Filter

(defun dbear-browser-filter ()
  "Filter the browser tree by name.
Only entities whose name matches the filter string (case-insensitive)
will be shown.  Enter empty string to clear the filter."
  (interactive)
  (let ((filter (read-string
                 (format "Filter%s: "
                         (if dbear-browser--filter-string
                             (format " [current: %s]" dbear-browser--filter-string)
                           ""))
                 nil nil "")))
    (setq dbear-browser--filter-string
          (if (string-empty-p filter) nil filter))
    (if dbear-browser--filter-string
        (dbear-browser--apply-filter)
      (dbear-browser--refresh-content))))

(defun dbear-browser--apply-filter ()
  "Apply the current filter string to hide non-matching sections."
  (when dbear-browser--filter-string
    (let ((inhibit-read-only t)
          (pattern (regexp-quote (downcase dbear-browser--filter-string)))
          (hidden-count 0))
      (save-excursion
        (goto-char (point-min))
        (magit-map-sections
         (lambda (section)
           (when (cl-typep section 'dbear-browser-entity-section)
             (let* ((entity (oref section entity))
                    (name (when entity (downcase (dbear-entity-name entity))))
                    (match (and name (string-match-p pattern name))))
               ;; Only filter leaf-level entity sections (tables, views, etc.)
               ;; Skip connection/database/schema containers
               (when (and (not match)
                          (not (cl-typep section 'dbear-browser-connection-section))
                          (not (cl-typep section 'dbear-browser-database-section))
                          (not (cl-typep section 'dbear-browser-schema-section))
                          (not (cl-typep section 'dbear-browser-category-section)))
                 (magit-section-hide section)
                 (cl-incf hidden-count)))))
         (magit-current-section)))
      (message "Filter: \"%s\" (%d hidden)"
               dbear-browser--filter-string hidden-count))))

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
    (princ "  C            Create new table (opens template in query editor)\n")
    (princ "  D            Drop table at point (with confirmation)\n")
    (princ "  R            Rename table at point\n")
    (princ "  T            Truncate table at point (with confirmation)\n")
    (princ "  g            Refresh browser\n\n")
    (princ "Connections\n")
    (princ "  s            Switch to another connection\n")
    (princ "  d            Disconnect current connection\n")
    (princ "  l            List all active connections\n\n")
    (princ "Search\n")
    (princ "  /            Filter tree by name\n\n")
    (princ "Other\n")
    (princ "  H            Go to DBear home screen\n")
    (princ "  ?            Show this help\n")
    (princ "  q            Quit browser (connection stays active)\n")))

(defun dbear-browser-go-home ()
  "Switch to the DBear home screen."
  (interactive)
  (require 'dbear-home)
  (dbear-home))

;;; Connection Loss Awareness

(defun dbear-browser--on-connection-lost (conn-id)
  "Handle connection loss for CONN-ID."
  (dolist (buf (buffer-list))
    (with-current-buffer buf
      (when (and (eq major-mode 'dbear-browser-mode)
                 (equal dbear-browser--connection-id conn-id))
        (force-mode-line-update)
        (message "DBear: Connection %s lost" conn-id)))))

(add-hook 'dbear-connect--connection-lost-hook #'dbear-browser--on-connection-lost)

(provide 'dbear-browser)
;;; dbear-browser.el ends here
