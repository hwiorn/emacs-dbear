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

;;; Section Classes

(defclass dbear-browser-connection-section (magit-section)
  ((connection-id :initarg :connection-id))
  "Section representing a database connection.")

(defclass dbear-browser-schema-section (magit-section)
  ((schema-name :initarg :schema-name))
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

(defclass dbear-browser-table-section (magit-section)
  ((table-name :initarg :table-name)
   (schema-name :initarg :schema-name))
  "Section representing a table.")

(defclass dbear-browser-view-section (magit-section)
  ((view-name :initarg :view-name)
   (schema-name :initarg :schema-name))
  "Section representing a view.")

(defclass dbear-browser-procedure-section (magit-section)
  ((procedure-name :initarg :procedure-name)
   (schema-name :initarg :schema-name))
  "Section representing a procedure.")

(defclass dbear-browser-column-section (magit-section)
  ((column-name :initarg :column-name)
   (column-type :initarg :column-type)
   (nullable :initarg :nullable)
   (primary-key :initarg :primary-key))
  "Section representing a column.")

;;; Buffer-local Variables

(defvar-local dbear-browser--connection-id nil
  "The connection ID for this browser buffer.")

(defvar-local dbear-browser--metadata-cache nil
  "Cache of metadata for this connection.")

;;; Mode Definition

(defvar dbear-browser-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map magit-section-mode-map)
    ;; Navigation
    (define-key map "n" #'magit-section-forward)
    (define-key map "p" #'magit-section-backward)
    (define-key map "j" #'magit-section-forward)
    (define-key map "k" #'magit-section-backward)
    ;; Actions
    (define-key map (kbd "RET") #'dbear-browser-show-data)
    (define-key map (kbd "SPC") #'dbear-browser-show-definition)
    (define-key map "c" #'dbear-browser-open-query)
    (define-key map "C" #'dbear-browser-open-query-new)
    (define-key map "g" #'dbear-browser-refresh)
    (define-key map "q" #'dbear-browser-quit)
    ;; Expand/collapse
    (define-key map (kbd "TAB") #'magit-section-toggle)
    map)
  "Keymap for DBear browser mode.")

(define-derived-mode dbear-browser-mode magit-section-mode "DBear-Browser"
  "Major mode for browsing database objects.

\\{dbear-browser-mode-map}"
  :group 'dbear-browser
  (setq-local revert-buffer-function #'dbear-browser--revert)
  (setq-local bookmark-make-record-function #'dbear-browser--bookmark-make-record))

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
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (unless (eq major-mode 'dbear-browser-mode)
        (dbear-browser-mode))
      (setq dbear-browser--connection-id conn-id)
      (setq dbear-browser--metadata-cache (make-hash-table :test 'equal))
      (dbear-browser--refresh-content))
    (pop-to-buffer buf)))

(defun dbear-browser--revert (_ignore-auto _noconfirm)
  "Revert the browser buffer."
  (dbear-browser-refresh))

;;; Content Rendering

(defun dbear-browser--refresh-content ()
  "Refresh the browser content."
  (let ((inhibit-read-only t)
        (conn-id dbear-browser--connection-id)
        (info (dbear-connect-get-active dbear-browser--connection-id)))
    (erase-buffer)
    ;; Header
    (insert (propertize "DBear Database Browser\n" 'face 'dbear-title))
    (insert "\n")
    ;; Connection info
    (insert (propertize (format "%s %s\n"
                                dbear-icon-connected
                                (or (alist-get 'database info) "Unknown"))
                        'face 'dbear-connected))
    (insert (format "Driver: %s | Host: %s:%s | User: %s\n"
                    (or (alist-get 'driver info) "?")
                    (or (alist-get 'host info) "localhost")
                    (or (alist-get 'port info) "?")
                    (or (alist-get 'user info) "?")))
    (insert "\n")
    ;; Fetch and display schemas
    (insert (propertize "[Loading...]\n" 'face 'dbear-info))
    (dbear-browser--fetch-schemas conn-id)))

(defun dbear-browser--fetch-schemas (conn-id)
  "Fetch schemas for connection CONN-ID."
  (dbear-core-metadata
   conn-id "schemas"
   :callback (lambda (response)
               (let ((data (alist-get 'data response)))
                 (dbear-browser--render-schemas conn-id data)))
   :error-callback (lambda (err)
                     (dbear-browser--render-error err))))

(defun dbear-browser--render-schemas (conn-id schemas-data)
  "Render SCHEMAS-DATA for connection CONN-ID."
  (with-current-buffer (dbear-browser--buffer-name conn-id)
    (let ((inhibit-read-only t)
          (pos (point)))
      ;; Remove loading message
      (goto-char (point-min))
      (when (search-forward "[Loading...]" nil t)
        (delete-region (line-beginning-position) (1+ (line-end-position))))
      ;; Insert schemas
      (goto-char (point-max))
      (magit-insert-section (dbear-browser-connection-section conn-id)
        ;; For now, show a default schema structure
        ;; In real implementation, this would come from metadata
        (let ((schemas (or (alist-get 'schemas schemas-data)
                           '(((name . "public"))))))
          (if schemas
              (dolist (schema schemas)
                (dbear-browser--insert-schema conn-id schema))
            ;; No schemas - show tables directly
            (dbear-browser--insert-tables-section conn-id nil))))
      ;; Help line
      (insert "\n")
      (insert (propertize "[g]Refresh [c]Query [RET]Data [SPC]Definition [q]Quit\n"
                          'face 'dbear-info))
      (goto-char (point-min)))))

(defun dbear-browser--insert-schema (conn-id schema)
  "Insert a schema section for SCHEMA in connection CONN-ID."
  (let ((schema-name (alist-get 'name schema)))
    (magit-insert-section (dbear-browser-schema-section schema-name
                           :schema-name schema-name)
      (magit-insert-heading
        (format "%s %s\n"
                (propertize dbear-icon-schema 'face 'dbear-schema-name)
                (propertize schema-name 'face 'dbear-schema-name)))
      ;; Tables section
      (dbear-browser--insert-tables-section conn-id schema-name)
      ;; Views section
      (dbear-browser--insert-views-section conn-id schema-name)
      ;; Procedures section
      (dbear-browser--insert-procedures-section conn-id schema-name))))

(defun dbear-browser--insert-tables-section (conn-id schema-name)
  "Insert tables section for SCHEMA-NAME in connection CONN-ID."
  (magit-insert-section (dbear-browser-tables-section)
    (magit-insert-heading
      (format "  %s Tables\n"
              (propertize dbear-icon-table 'face 'dbear-table-name)))
    ;; Placeholder tables - will be fetched lazily
    (let ((tables (dbear-browser--get-cached-tables conn-id schema-name)))
      (if tables
          (dolist (table tables)
            (dbear-browser--insert-table conn-id schema-name table))
        ;; Show loading or fetch
        (insert "    ")
        (insert (propertize "(loading...)\n" 'face 'dbear-info))
        (dbear-browser--fetch-tables conn-id schema-name)))))

(defun dbear-browser--insert-views-section (conn-id schema-name)
  "Insert views section for SCHEMA-NAME in connection CONN-ID."
  (magit-insert-section (dbear-browser-views-section)
    (magit-insert-heading
      (format "  %s Views\n"
              (propertize dbear-icon-view 'face 'dbear-view-name)))
    (insert "    ")
    (insert (propertize "(none)\n" 'face 'dbear-info))))

(defun dbear-browser--insert-procedures-section (conn-id schema-name)
  "Insert procedures section for SCHEMA-NAME in connection CONN-ID."
  (magit-insert-section (dbear-browser-procedures-section)
    (magit-insert-heading
      (format "  %s Procedures\n"
              (propertize dbear-icon-procedure 'face 'dbear-procedure-name)))
    (insert "    ")
    (insert (propertize "(none)\n" 'face 'dbear-info))))

(defun dbear-browser--insert-table (conn-id schema-name table)
  "Insert a table entry for TABLE in SCHEMA-NAME."
  (let ((table-name (if (stringp table) table (alist-get 'name table))))
    (magit-insert-section (dbear-browser-table-section table-name
                           :table-name table-name
                           :schema-name schema-name)
      (magit-insert-heading
        (format "    %s %s\n"
                dbear-icon-table
                (propertize table-name 'face 'dbear-table-name))))))

(defun dbear-browser--fetch-tables (conn-id schema-name)
  "Fetch tables for SCHEMA-NAME in connection CONN-ID."
  (dbear-core-metadata
   conn-id "tables"
   :schema schema-name
   :callback (lambda (response)
               (let ((data (alist-get 'data response)))
                 (dbear-browser--cache-tables conn-id schema-name data)
                 (dbear-browser--update-tables-section conn-id schema-name data)))
   :error-callback (lambda (err)
                     (message "Failed to fetch tables: %s" err))))

(defun dbear-browser--cache-tables (conn-id schema-name tables)
  "Cache TABLES for SCHEMA-NAME in connection CONN-ID."
  (with-current-buffer (dbear-browser--buffer-name conn-id)
    (puthash (format "tables:%s" (or schema-name ""))
             tables
             dbear-browser--metadata-cache)))

(defun dbear-browser--get-cached-tables (conn-id schema-name)
  "Get cached tables for SCHEMA-NAME in connection CONN-ID."
  (when-let ((buf (get-buffer (dbear-browser--buffer-name conn-id))))
    (with-current-buffer buf
      (gethash (format "tables:%s" (or schema-name ""))
               dbear-browser--metadata-cache))))

(defun dbear-browser--update-tables-section (conn-id schema-name tables-data)
  "Update tables section with TABLES-DATA."
  (with-current-buffer (dbear-browser--buffer-name conn-id)
    ;; For now, just refresh the whole buffer
    ;; A more sophisticated implementation would update just the tables section
    (dbear-browser--refresh-content)))

(defun dbear-browser--render-error (err)
  "Render an error message ERR."
  (let ((inhibit-read-only t))
    (goto-char (point-max))
    (insert (propertize (format "\nError: %s\n" err) 'face 'dbear-error))))

;;; Commands

(defun dbear-browser-refresh ()
  "Refresh the database browser."
  (interactive)
  (when dbear-browser--connection-id
    (clrhash dbear-browser--metadata-cache)
    (dbear-browser--refresh-content)))

(defun dbear-browser-quit ()
  "Quit the database browser and optionally disconnect."
  (interactive)
  (when (yes-or-no-p "Disconnect from database? ")
    (dbear-connect-disconnect dbear-browser--connection-id))
  (quit-window t))

(defun dbear-browser-show-data ()
  "Show data for the selected table."
  (interactive)
  (when-let* ((section (magit-current-section))
              (table-name (and (cl-typep section 'dbear-browser-table-section)
                               (oref section table-name)))
              (schema-name (oref section schema-name)))
    (require 'dbear-query)
    (let ((sql (if schema-name
                   (format "SELECT * FROM %s.%s LIMIT 100" schema-name table-name)
                 (format "SELECT * FROM %s LIMIT 100" table-name))))
      (dbear-query-execute-sql dbear-browser--connection-id sql))))

(defun dbear-browser-show-definition ()
  "Show definition for the selected object."
  (interactive)
  (when-let* ((section (magit-current-section))
              (table-name (and (cl-typep section 'dbear-browser-table-section)
                               (oref section table-name)))
              (schema-name (oref section schema-name)))
    (require 'dbear-tabledef)
    (dbear-tabledef-open dbear-browser--connection-id schema-name table-name)))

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

(provide 'dbear-browser)
;;; dbear-browser.el ends here
