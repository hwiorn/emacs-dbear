;;; dbear-nosql-browser.el --- DBear NoSQL Database Browser -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, nosql, mongodb, redis

;;; Commentary:
;;
;; This file implements the NoSQL database browser using magit-section.
;; It provides a tree view of NoSQL database objects (databases, collections,
;; keys) with lazy loading and keyboard navigation.
;;
;; Supported database types:
;; - Document stores: MongoDB, Firestore, CouchDB
;; - Key-value stores: Redis, Valkey, KeyDB
;; - Graph databases: Neo4j
;; - Vector databases: Milvus, Qdrant

;;; Code:

(require 'cl-lib)
(require 'eieio)
(require 'magit-section)
(require 'json)
(require 'dbear-core)
(require 'dbear-faces)
(require 'dbear-nosql)
(require 'dbear-nosql-result)

(declare-function dbear-nosql-query-open "dbear-nosql-query")
(declare-function dbear-nosql-result-show-value "dbear-nosql-result")
(declare-function dbear-nosql-result-show "dbear-nosql-result")
(declare-function dbear-nosql-browser--view-document "dbear-nosql-browser")
(declare-function dbear-home "dbear-home")

;;; Customization

(defgroup dbear-nosql-browser nil
  "DBear NoSQL database browser settings."
  :group 'dbear
  :prefix "dbear-nosql-browser-")

(defcustom dbear-nosql-browser-show-counts t
  "Whether to show document/key counts."
  :type 'boolean
  :group 'dbear-nosql-browser)

(defcustom dbear-nosql-browser-key-scan-count 100
  "Number of keys to scan at a time for key-value stores."
  :type 'integer
  :group 'dbear-nosql-browser)

(defcustom dbear-nosql-browser-document-preview-length 80
  "Maximum length of document preview in browser."
  :type 'integer
  :group 'dbear-nosql-browser)

;;; Faces

(defface dbear-nosql-database-face
  '((t :inherit font-lock-type-face :weight bold))
  "Face for database names."
  :group 'dbear-nosql-browser)

(defface dbear-nosql-collection-face
  '((t :inherit font-lock-function-name-face))
  "Face for collection names."
  :group 'dbear-nosql-browser)

(defface dbear-nosql-key-face
  '((t :inherit font-lock-variable-name-face))
  "Face for key names."
  :group 'dbear-nosql-browser)

(defface dbear-nosql-count-face
  '((t :inherit font-lock-comment-face))
  "Face for counts."
  :group 'dbear-nosql-browser)

(defface dbear-nosql-type-face
  '((t :inherit font-lock-keyword-face))
  "Face for type indicators."
  :group 'dbear-nosql-browser)

;;; Section Classes

(defclass dbear-nosql-connection-section (magit-section)
  ((connection :initarg :connection))
  "Section representing a NoSQL connection.")

(defclass dbear-nosql-database-section (magit-section)
  ((database-name :initarg :database-name)
   (connection-id :initarg :connection-id))
  "Section representing a database.")

(defclass dbear-nosql-collection-section (magit-section)
  ((collection :initarg :collection)
   (database-name :initarg :database-name)
   (connection-id :initarg :connection-id))
  "Section representing a collection.")

(defclass dbear-nosql-document-section (magit-section)
  ((document :initarg :document)
   (collection-name :initarg :collection-name)
   (database-name :initarg :database-name)
   (connection-id :initarg :connection-id))
  "Section representing a document.")

(defclass dbear-nosql-keys-section (magit-section)
  ((pattern :initarg :pattern)
   (connection-id :initarg :connection-id))
  "Section containing keys.")

(defclass dbear-nosql-key-section (magit-section)
  ((key :initarg :key)
   (key-type :initarg :key-type)
   (connection-id :initarg :connection-id))
  "Section representing a key.")

(defclass dbear-nosql-vector-collection-section (magit-section)
  ((collection-name :initarg :collection-name)
   (connection-id :initarg :connection-id))
  "Section representing a vector collection.")

(defclass dbear-nosql-graph-labels-section (magit-section)
  ((connection-id :initarg :connection-id))
  "Section containing graph node labels.")

(defclass dbear-nosql-graph-label-section (magit-section)
  ((label :initarg :label)
   (connection-id :initarg :connection-id))
  "Section representing a graph node label.")

(defclass dbear-nosql-graph-reltypes-section (magit-section)
  ((connection-id :initarg :connection-id))
  "Section containing graph relationship types.")

(defclass dbear-nosql-graph-reltype-section (magit-section)
  ((reltype :initarg :reltype)
   (connection-id :initarg :connection-id))
  "Section representing a graph relationship type.")

(defclass dbear-nosql-graph-propkeys-section (magit-section)
  ((connection-id :initarg :connection-id))
  "Section containing graph property keys.")

;;; Buffer-local Variables

(defvar-local dbear-nosql-browser--connection-id nil
  "The NoSQL connection ID for this browser buffer.")

(defvar-local dbear-nosql-browser--render-generation 0
  "Monotonically increasing counter incremented on each render start.
Async callbacks compare against this to avoid inserting stale content.")

(defvar-local dbear-nosql-browser--connection nil
  "The NoSQL connection struct for this browser buffer.")

(defvar-local dbear-nosql-browser--category nil
  "The NoSQL category (document, key-value, etc.) for this buffer.")

;;; Helper Macros

(defmacro dbear-nosql-browser--with-buffer (buf gen &rest body)
  "Execute BODY in BUF if it is live and still at render generation GEN."
  (declare (indent 2))
  `(when (buffer-live-p ,buf)
     (with-current-buffer ,buf
       (when (= dbear-nosql-browser--render-generation ,gen)
         ,@body))))

;;; Mode Definition

(defvar dbear-nosql-browser-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map magit-section-mode-map)
    (define-key map "n" #'dbear-nosql-browser-section-forward)
    (define-key map "p" #'dbear-nosql-browser-section-backward)
    (define-key map "j" #'dbear-nosql-browser-section-forward)
    (define-key map "k" #'dbear-nosql-browser-section-backward)
    (define-key map (kbd "RET") #'dbear-nosql-browser-view-item)
    (define-key map (kbd "SPC") #'dbear-nosql-browser-preview-item)
    (define-key map "c" #'dbear-nosql-browser-open-query)
    (define-key map "g" #'dbear-nosql-browser-refresh)
    (define-key map "q" #'dbear-nosql-browser-quit)
    (define-key map "d" #'dbear-nosql-browser-delete-item)
    (define-key map "e" #'dbear-nosql-browser-edit-item)
    (define-key map "i" #'dbear-nosql-browser-insert-item)
    (define-key map "s" #'dbear-nosql-browser-search)
    (define-key map (kbd "TAB") #'magit-section-toggle)
    (define-key map "L" #'dbear-nosql-browser-load-more)
    (define-key map "?" #'dbear-nosql-browser-help)
    (define-key map "H" #'dbear-nosql-browser-go-home)
    (define-key map "/" #'dbear-nosql-browser-filter)
    map)
  "Keymap for DBear NoSQL browser mode.")

(define-derived-mode dbear-nosql-browser-mode magit-section-mode "DBear-NoSQL"
  "Major mode for browsing NoSQL database objects.

\\{dbear-nosql-browser-mode-map}"
  :group 'dbear-nosql-browser
  (setq-local revert-buffer-function #'dbear-nosql-browser--revert))

(defun dbear-nosql-browser-section-forward ()
  "Move to next section when available."
  (interactive)
  (if (magit-current-section)
      (magit-section-forward)
    (message "No section to move to")))

(defun dbear-nosql-browser-section-backward ()
  "Move to previous section when available."
  (interactive)
  (if (magit-current-section)
      (magit-section-backward)
    (message "No section to move to")))

;;; Buffer Management

(defun dbear-nosql-browser--buffer-name (conn-id driver)
  "Generate buffer name for NoSQL connection CONN-ID with DRIVER."
  (format "*DBear NoSQL: %s (%s)*" driver conn-id))

;;;###autoload
(defun dbear-nosql-browser-open (connection)
  "Open a NoSQL browser for CONNECTION struct."
  (let* ((conn-id (dbear-nosql-connection-id connection))
         (driver (dbear-nosql-connection-driver connection))
         (category (dbear-nosql-connection-category connection))
         (buf-name (dbear-nosql-browser--buffer-name conn-id driver))
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (dbear-nosql-browser-mode)
      (setq dbear-nosql-browser--connection-id conn-id)
      (setq dbear-nosql-browser--connection connection)
      (setq dbear-nosql-browser--category category)
      (dbear-nosql-browser--render))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'sidebar conn-id)))

(defun dbear-nosql-browser--render ()
  "Render the NoSQL browser content."
  (cl-incf dbear-nosql-browser--render-generation)
  (let ((inhibit-read-only t))
    (erase-buffer)
    (magit-insert-section (root)
      (dbear-nosql-browser--insert-header)
      (pcase dbear-nosql-browser--category
        ("DOCUMENT" (dbear-nosql-browser--render-document-store))
        ("KEY_VALUE" (dbear-nosql-browser--render-key-value-store))
        ("WIDE_COLUMN" (dbear-nosql-browser--render-wide-column-store))
        ("GRAPH" (dbear-nosql-browser--render-graph-store))
        ("VECTOR" (dbear-nosql-browser--render-vector-store))
        ("DISTRIBUTED_SQL" (dbear-nosql-browser--render-distributed-sql-store))
        (_ (insert (format "Unsupported NoSQL category: %s\n" dbear-nosql-browser--category)))))
    (goto-char (point-min))))

(defun dbear-nosql-browser--render-distributed-sql-store ()
  "Render distributed SQL store (e.g. Turso) databases."
  (let ((conn-id dbear-nosql-browser--connection-id)
        (buf (current-buffer))
        (gen dbear-nosql-browser--render-generation))
    (magit-insert-section (databases)
      (magit-insert-heading "Databases")
      (insert "  Loading databases...\n"))
    (dbear-nosql-list-databases
     conn-id
     (lambda (dbs)
       (dbear-nosql-browser--with-buffer buf gen
         (let ((inhibit-read-only t))
           (save-excursion
             (goto-char (point-min))
             (when (search-forward "  Loading databases...\n" nil t)
               (replace-match
                (if dbs
                    (mapconcat (lambda (d)
                                 (format "  - %s\n"
                                         (if (listp d) (or (alist-get 'name d) d) d)))
                               dbs "")
                  "  (No databases found)\n")
                t t)))))))))

(defun dbear-nosql-browser--insert-header ()
  "Insert the browser header."
  (let* ((conn dbear-nosql-browser--connection)
         (driver (dbear-nosql-connection-driver conn))
         (host (dbear-nosql-connection-host conn))
         (port (dbear-nosql-connection-port conn))
         (state (dbear-nosql-connection-state conn)))
    (insert (propertize (format "%s Connection\n" (upcase driver))
                        'face 'magit-section-heading))
    (insert (format "  Host: %s:%d\n" host port))
    (insert (format "  State: %s\n" (propertize state 'face 
                                                (if (string= state "CONNECTED")
                                                    'success
                                                  'error))))
    (insert "\n")))

;;; Document Store Rendering

(defun dbear-nosql-browser--render-document-store ()
  "Render document store (MongoDB, etc.) content."
  (insert (propertize "Databases\n" 'face 'magit-section-heading))
  (let ((gen dbear-nosql-browser--render-generation)
        (buf (current-buffer)))
    (dbear-nosql-list-databases
     dbear-nosql-browser--connection-id
     (lambda (databases)
       (when (and (buffer-live-p buf)
                  (= gen (buffer-local-value 'dbear-nosql-browser--render-generation buf)))
         (with-current-buffer buf
           (let ((inhibit-read-only t))
             (save-excursion
               (goto-char (point-max))
               (dolist (db databases)
                 (dbear-nosql-browser--insert-database db))))))))))

(defun dbear-nosql-browser--insert-database (db-name)
  "Insert a database section for DB-NAME."
  (magit-insert-section (dbear-nosql-database-section
                         :database-name db-name
                         :connection-id dbear-nosql-browser--connection-id)
    (insert (propertize (format "  📁 %s" db-name) 'face 'dbear-nosql-database-face))
    (insert "\n")
    (magit-insert-heading)
    (when (oref magit-insert-section--current washer)
      (funcall (oref magit-insert-section--current washer)))
    (oset magit-insert-section--current washer
          (lambda ()
            (dbear-nosql-browser--load-collections db-name)))))

(defun dbear-nosql-browser--load-collections (db-name)
  "Load collections for database DB-NAME."
  (let ((buf (current-buffer))
        (gen dbear-nosql-browser--render-generation))
    (dbear-nosql-list-collections
     dbear-nosql-browser--connection-id
     db-name
     (lambda (collections)
       (dbear-nosql-browser--with-buffer buf gen
         (let ((inhibit-read-only t))
           (dolist (coll collections)
             (dbear-nosql-browser--insert-collection db-name coll))))))))

(defun dbear-nosql-browser--insert-collection (db-name collection)
  "Insert a collection section for COLLECTION in DB-NAME."
  (let ((name (dbear-nosql-collection-name collection))
        (count (dbear-nosql-collection-document-count collection))
        (size (dbear-nosql-collection-size-bytes collection)))
    (magit-insert-section (dbear-nosql-collection-section
                           :collection collection
                           :database-name db-name
                           :connection-id dbear-nosql-browser--connection-id)
      (insert (format "    📄 %s" (propertize name 'face 'dbear-nosql-collection-face)))
      (when (and dbear-nosql-browser-show-counts (>= count 0))
        (insert (propertize (format " (%d docs" count) 'face 'dbear-nosql-count-face))
        (when (> size 0)
          (insert (propertize (format ", %s" (dbear-nosql-format-size size))
                              'face 'dbear-nosql-count-face)))
        (insert (propertize ")" 'face 'dbear-nosql-count-face)))
      (insert "\n"))))

;;; Key-Value Store Rendering

(defun dbear-nosql-browser--render-key-value-store ()
  "Render key-value store (Redis, etc.) content."
  (insert (propertize "Keys\n" 'face 'magit-section-heading))
  (magit-insert-section (dbear-nosql-keys-section
                         :pattern "*"
                         :connection-id dbear-nosql-browser--connection-id)
    (insert "  ")
    (insert (propertize "🔑 All Keys (*)" 'face 'dbear-nosql-key-face))
    (insert "\n")
    (magit-insert-heading)
    (oset magit-insert-section--current washer
          (lambda ()
            (dbear-nosql-browser--load-keys "*")))))

(defun dbear-nosql-browser--load-keys (pattern)
  "Load keys matching PATTERN."
  (let ((buf (current-buffer))
        (gen dbear-nosql-browser--render-generation))
    (dbear-nosql-kv-scan
     dbear-nosql-browser--connection-id
     pattern
     dbear-nosql-browser-key-scan-count
     "0"
     (lambda (keys cursor has-more)
       (dbear-nosql-browser--with-buffer buf gen
         (let ((inhibit-read-only t))
           (dolist (key keys)
             (dbear-nosql-browser--insert-key key))
           (when has-more
             (dbear-nosql-browser--insert-load-more-button cursor pattern))))))))

(defun dbear-nosql-browser--format-ttl (ttl)
  "Format TTL value as a human-readable string.
Returns empty string when TTL is unavailable or not set."
  (cond
   ((or (null ttl) (equal ttl -2)) "")
   ((equal ttl -1) "  TTL: no expiry")
   ((numberp ttl) (format "  TTL: %ds" ttl))
   (t "")))

(defun dbear-nosql-browser--insert-key (key)
  "Insert a key section for KEY, then async-fetch type and TTL."
  (let* ((conn-id dbear-nosql-browser--connection-id)
         (gen dbear-nosql-browser--render-generation)
         (buf (current-buffer))
         type-marker)
    (magit-insert-section (dbear-nosql-key-section
                           :key key
                           :connection-id conn-id)
      (insert "    ")
      (insert (propertize key 'face 'dbear-nosql-key-face))
      ;; Capture insertion point for async type/TTL suffix
      (setq type-marker (point-marker))
      (insert "\n"))
    ;; Async: fetch type, then TTL on success
    (condition-case nil
        (dbear-nosql-kv-type
         conn-id key
         (lambda (type-val)
           (when (and (buffer-live-p buf)
                      (= gen (buffer-local-value
                              'dbear-nosql-browser--render-generation buf)))
             (with-current-buffer buf
               (let ((inhibit-read-only t)
                     (type-str (when (and type-val
                                          (not (string-empty-p
                                                (format "%s" type-val))))
                                 (format "%s" type-val))))
                 (when type-str
                   (save-excursion
                     (goto-char (marker-position type-marker))
                     (insert (propertize (format "  [%s]" type-str)
                                         'face 'dbear-nosql-type-face)))))
               (condition-case nil
                   (dbear-nosql-kv-ttl
                    conn-id key
                    (lambda (ttl-val)
                      (when (and (buffer-live-p buf)
                                 (= gen (buffer-local-value
                                         'dbear-nosql-browser--render-generation buf)))
                        (with-current-buffer buf
                          (let* ((inhibit-read-only t)
                                 (ttl-str (dbear-nosql-browser--format-ttl ttl-val)))
                            (unless (string-empty-p ttl-str)
                              (save-excursion
                                (goto-char (marker-position type-marker))
                                (insert (propertize ttl-str
                                                    'face 'dbear-nosql-count-face)))))))))
                 (error nil))))))
      (error nil))))

(defun dbear-nosql-browser--insert-load-more-button (cursor pattern)
  "Insert a Load More button with CURSOR and PATTERN."
  (insert "\n")
  (let ((start (point)))
    (insert "    [Load More...]\n")
    (put-text-property start (point) 'dbear-load-more t)
    (put-text-property start (point) 'dbear-load-more-cursor cursor)
    (put-text-property start (point) 'dbear-load-more-pattern pattern)))

(defun dbear-nosql-browser--load-more-keys (cursor pattern)
  "Load more keys from CURSOR matching PATTERN."
  (let ((buf (current-buffer))
        (gen dbear-nosql-browser--render-generation))
    (dbear-nosql-kv-scan
     dbear-nosql-browser--connection-id
     pattern
     dbear-nosql-browser-key-scan-count
     cursor
     (lambda (keys next-cursor has-more)
       (dbear-nosql-browser--with-buffer buf gen
         (let ((inhibit-read-only t))
        (save-excursion
          (goto-char (point-min))
          (let ((btn-start (text-property-any (point-min) (point-max) 'dbear-load-more t)))
            (when btn-start
              (let ((btn-end (or (next-single-property-change btn-start 'dbear-load-more)
                                 (point-max))))
                (delete-region btn-start btn-end))))
          (goto-char (point-max))
          (dolist (key keys)
            (dbear-nosql-browser--insert-key key))
          (when has-more
            (dbear-nosql-browser--insert-load-more-button next-cursor pattern)))))))))

;;; Graph Store Rendering

(defun dbear-nosql-browser--render-graph-store ()
  "Render graph store (Neo4j, etc.) content."
  (let* ((conn dbear-nosql-browser--connection)
         (conn-name (or (dbear-nosql-connection-driver conn) "Graph"))
         (gen dbear-nosql-browser--render-generation)
         (buf (current-buffer)))
    (insert (propertize (format "Graph Database: %s\n\n" conn-name)
                        'face 'magit-section-heading))
    ;; Node Labels section
    (magit-insert-section (dbear-nosql-graph-labels-section
                           :connection-id dbear-nosql-browser--connection-id)
      (insert (propertize "Node Labels" 'face 'magit-section-heading))
      (insert " (...)\n")
      (magit-insert-heading)
      (oset magit-insert-section--current washer
            (lambda ()
              (dbear-nosql-browser--load-graph-labels gen buf))))
    ;; Relationship Types section
    (magit-insert-section (dbear-nosql-graph-reltypes-section
                           :connection-id dbear-nosql-browser--connection-id)
      (insert (propertize "Relationship Types" 'face 'magit-section-heading))
      (insert " (...)\n")
      (magit-insert-heading)
      (oset magit-insert-section--current washer
            (lambda ()
              (dbear-nosql-browser--load-graph-reltypes gen buf))))
    ;; Property Keys section
    (magit-insert-section (dbear-nosql-graph-propkeys-section
                           :connection-id dbear-nosql-browser--connection-id)
      (insert (propertize "Property Keys" 'face 'magit-section-heading))
      (insert " (...)\n")
      (magit-insert-heading)
      (oset magit-insert-section--current washer
            (lambda ()
              (dbear-nosql-browser--load-graph-propkeys gen buf))))))

(defun dbear-nosql-browser--load-graph-labels (gen buf)
  "Load graph node labels for render generation GEN into BUF."
  (dbear-nosql-graph-list-labels
   (buffer-local-value 'dbear-nosql-browser--connection-id buf)
   (lambda (labels)
     (when (and (buffer-live-p buf)
                (= gen (buffer-local-value
                        'dbear-nosql-browser--render-generation buf)))
       (with-current-buffer buf
         (let ((inhibit-read-only t))
           ;; Update the heading count
           (save-excursion
             (goto-char (point-min))
             (when (re-search-forward "Node Labels (\\.\\.\\.)" nil t)
               (replace-match
                (concat "Node Labels "
                        (propertize (format "(%d)" (length labels))
                                    'face 'dbear-nosql-count-face)))))
           (dolist (label labels)
             (dbear-nosql-browser--insert-graph-label label))))))))

(defun dbear-nosql-browser--insert-graph-label (label)
  "Insert a graph label section for LABEL."
  (magit-insert-section (dbear-nosql-graph-label-section
                         :label label
                         :connection-id dbear-nosql-browser--connection-id)
    (insert (format "    %s\n"
                    (propertize (format ":%s" label)
                                'face 'dbear-nosql-collection-face)))))

(defun dbear-nosql-browser--load-graph-reltypes (gen buf)
  "Load graph relationship types for render generation GEN into BUF."
  (dbear-nosql-graph-list-relationship-types
   (buffer-local-value 'dbear-nosql-browser--connection-id buf)
   (lambda (types)
     (when (and (buffer-live-p buf)
                (= gen (buffer-local-value
                        'dbear-nosql-browser--render-generation buf)))
       (with-current-buffer buf
         (let ((inhibit-read-only t))
           (save-excursion
             (goto-char (point-min))
             (when (re-search-forward "Relationship Types (\\.\\.\\.)" nil t)
               (replace-match
                (concat "Relationship Types "
                        (propertize (format "(%d)" (length types))
                                    'face 'dbear-nosql-count-face)))))
           (dolist (reltype types)
             (dbear-nosql-browser--insert-graph-reltype reltype))))))))

(defun dbear-nosql-browser--insert-graph-reltype (reltype)
  "Insert a graph relationship type section for RELTYPE."
  (magit-insert-section (dbear-nosql-graph-reltype-section
                         :reltype reltype
                         :connection-id dbear-nosql-browser--connection-id)
    (insert (format "    %s\n"
                    (propertize reltype 'face 'dbear-nosql-type-face)))))

(defun dbear-nosql-browser--load-graph-propkeys (gen buf)
  "Load graph property keys for render generation GEN into BUF."
  (dbear-nosql-graph-list-property-keys
   (buffer-local-value 'dbear-nosql-browser--connection-id buf)
   (lambda (keys)
     (when (and (buffer-live-p buf)
                (= gen (buffer-local-value
                        'dbear-nosql-browser--render-generation buf)))
       (with-current-buffer buf
         (let ((inhibit-read-only t))
           (save-excursion
             (goto-char (point-min))
             (when (re-search-forward "Property Keys (\\.\\.\\.)" nil t)
               (replace-match
                (concat "Property Keys "
                        (propertize (format "(%d)" (length keys))
                                    'face 'dbear-nosql-count-face)))))
           (dbear-nosql-browser--insert-graph-propkeys keys))))))  )

(defun dbear-nosql-browser--insert-graph-propkeys (keys)
  "Insert property KEYS as wrapped lines inside a propkeys section."
  (let* ((line-width 60)
         (key-list (if (vectorp keys) (append keys nil) keys))
         ;; build comma-separated chunks that fit within line-width
         (lines nil)
         (current-parts nil)
         (current-len 0))
    (dolist (k key-list)
      (let* ((kstr (if (symbolp k) (symbol-name k) (format "%s" k)))
             (added (if current-parts (+ current-len 2 (length kstr))
                      (length kstr))))
        (if (and current-parts (> added line-width))
            (progn
              (push (string-join (nreverse current-parts) ", ") lines)
              (setq current-parts (list kstr)
                    current-len (length kstr)))
          (push kstr current-parts)
          (setq current-len added))))
    (when current-parts
      (push (string-join (nreverse current-parts) ", ") lines))
    (dolist (line (nreverse lines))
      (insert (format "    %s\n"
                      (propertize line 'face 'dbear-nosql-key-face))))))

;;; Wide-Column Store Rendering

(defun dbear-nosql-browser--render-wide-column-store ()
  "Render wide-column store (Cassandra, etc.) content."
  (insert (propertize "Keyspaces\n" 'face 'magit-section-heading))
  (let ((gen dbear-nosql-browser--render-generation)
        (buf (current-buffer)))
    (dbear-nosql-list-databases
     dbear-nosql-browser--connection-id
     (lambda (keyspaces)
       (when (and (buffer-live-p buf)
                  (= gen (buffer-local-value 'dbear-nosql-browser--render-generation buf)))
         (with-current-buffer buf
           (let ((inhibit-read-only t))
             (save-excursion
               (goto-char (point-max))
               (dolist (ks keyspaces)
                 (dbear-nosql-browser--insert-keyspace ks))))))))))

(defun dbear-nosql-browser--insert-keyspace (keyspace-name)
  "Insert a keyspace section for KEYSPACE-NAME."
  (magit-insert-section (dbear-nosql-database-section
                         :database-name keyspace-name
                         :connection-id dbear-nosql-browser--connection-id)
    (insert (propertize (format "  %s" keyspace-name) 'face 'dbear-nosql-database-face))
    (insert "\n")
    (magit-insert-heading)
    (oset magit-insert-section--current washer
          (lambda ()
            (dbear-nosql-browser--load-tables keyspace-name)))))

(defun dbear-nosql-browser--load-tables (keyspace-name)
  "Load tables for KEYSPACE-NAME."
  (let ((buf (current-buffer))
        (gen dbear-nosql-browser--render-generation))
    (dbear-nosql-list-collections
     dbear-nosql-browser--connection-id
     keyspace-name
     (lambda (tables)
       (dbear-nosql-browser--with-buffer buf gen
         (let ((inhibit-read-only t))
           (dolist (tbl tables)
             (dbear-nosql-browser--insert-table keyspace-name tbl))))))))

(defun dbear-nosql-browser--insert-table (keyspace-name table)
  "Insert a table entry for TABLE in KEYSPACE-NAME."
  (let ((name (dbear-nosql-collection-name table)))
    (magit-insert-section (dbear-nosql-collection-section
                           :collection table
                           :database-name keyspace-name
                           :connection-id dbear-nosql-browser--connection-id)
      (insert (format "    %s" (propertize name 'face 'dbear-nosql-collection-face)))
      (insert "\n"))))

;;; Vector Store Rendering

(defun dbear-nosql-browser--render-vector-store ()
  "Render vector store (Milvus, Qdrant, etc.) content."
  (insert (propertize "Collections\n" 'face 'magit-section-heading))
  (let ((gen dbear-nosql-browser--render-generation)
        (buf (current-buffer)))
    (dbear-nosql-vector-list-collections
     dbear-nosql-browser--connection-id
     (lambda (collections)
       (when (and (buffer-live-p buf)
                  (= gen (buffer-local-value 'dbear-nosql-browser--render-generation buf)))
         (with-current-buffer buf
           (let ((inhibit-read-only t))
             (save-excursion
               (goto-char (point-max))
               (if collections
                   (dolist (coll collections)
                     (dbear-nosql-browser--insert-vector-collection coll))
                 (insert "  (no collections found)\n"))))))))))

(defun dbear-nosql-browser--insert-vector-collection (coll)
  "Insert a vector collection section for COLL alist."
  (let* ((name (or (alist-get 'name coll)
                   (alist-get 'collectionName coll)
                   "unknown"))
         (dim  (alist-get 'dimension coll))
         (cnt  (alist-get 'count coll)))
    (magit-insert-section (dbear-nosql-vector-collection-section
                           :collection-name name
                           :connection-id dbear-nosql-browser--connection-id)
      (insert (format "  %s" (propertize name 'face 'dbear-nosql-collection-face)))
      (when (or dim cnt)
        (insert (propertize
                 (concat " ("
                         (when dim (format "dim=%d" dim))
                         (when (and dim cnt) ", ")
                         (when cnt (format "count=%d" cnt))
                         ")")
                 'face 'dbear-nosql-count-face)))
      (insert "\n"))))

;;; Interactive Commands

(defun dbear-nosql-browser-view-item ()
  "View the item at point."
  (interactive)
  (let ((section (magit-current-section)))
    (cond
     ((dbear-nosql-collection-section-p section)
      (dbear-nosql-browser--view-collection section))
     ((dbear-nosql-key-section-p section)
      (dbear-nosql-browser--view-key section))
     ((dbear-nosql-document-section-p section)
      (dbear-nosql-browser--view-document section))
     ((dbear-nosql-graph-label-section-p section)
      (dbear-nosql-browser--view-graph-label section))
     ((dbear-nosql-graph-reltype-section-p section)
      (dbear-nosql-browser--view-graph-reltype section))
     (t (magit-section-toggle section)))))

(defun dbear-nosql-browser--view-document (section)
  "View a single NoSQL document SECTION in the result viewer."
  (let* ((doc (and (slot-boundp section 'document) (oref section document)))
         (db-name (and (slot-boundp section 'database-name) (oref section database-name)))
         (coll-name (and (slot-boundp section 'collection-name) (oref section collection-name)))
         (conn-id (or (and (slot-boundp section 'connection-id) (oref section connection-id))
                      dbear-nosql-browser--connection-id)))
    (if doc
        (dbear-nosql-result-show (list doc) 1 nil conn-id db-name coll-name)
      (message "No document payload available for this section"))))

(defun dbear-nosql-browser--quote-cql-ident (name)
  "Quote CQL identifier NAME with double quotes."
  (format "\"%s\"" (replace-regexp-in-string "\"" "\"\"" (format "%s" name) t t)))

(defun dbear-nosql-browser--quote-cypher-ident (name)
  "Quote Cypher label or relationship type NAME with backticks."
  (format "`%s`" (replace-regexp-in-string "`" "``" (format "%s" name) t t)))

(defun dbear-nosql-browser--view-collection (section)
  "View documents or rows in collection/table SECTION."
  (let* ((db-name (oref section database-name))
         (coll (oref section collection))
         (coll-name (dbear-nosql-collection-name coll))
         (conn-id (oref section connection-id))
         (conn (and conn-id (boundp 'dbear-nosql--connections)
                    (gethash conn-id dbear-nosql--connections)))
         (category (and conn (fboundp 'dbear-nosql-connection-category)
                        (dbear-nosql-connection-category conn))))
    (if (equal category "WIDE_COLUMN")
        (let ((cql (format "SELECT * FROM %s.%s LIMIT %d"
                           (dbear-nosql-browser--quote-cql-ident db-name)
                           (dbear-nosql-browser--quote-cql-ident coll-name)
                           dbear-nosql-default-limit)))
          (dbear-nosql-wide-column-query
           conn-id cql
           (lambda (data)
             (let ((result (dbear-nosql--parse-graph-result data)))
               (dbear-nosql-result-show-graph result conn-id)))))
      (dbear-nosql-find
       conn-id db-name coll-name
       nil nil 0 dbear-nosql-default-limit
       (lambda (docs total has-more)
         (dbear-nosql-result-show docs total has-more
                                  conn-id db-name coll-name))))))

(defun dbear-nosql-browser--view-key (section)
  "View value of key in SECTION."
  (let ((key (oref section key))
        (conn-id (oref section connection-id)))
    (dbear-nosql-kv-get
     conn-id key
     (lambda (value)
       (dbear-nosql-result-show-value key value)))))

(defun dbear-nosql-browser--view-graph-label (section)
  "Query nodes for the label in SECTION."
  (let* ((label (oref section label))
         (conn-id (oref section connection-id))
         (query (format "MATCH (n:%s) RETURN n LIMIT %d"
                        (dbear-nosql-browser--quote-cypher-ident label)
                        dbear-nosql-default-limit)))
    (dbear-nosql-graph-query
     conn-id query nil
     (lambda (result)
       (message "Label :%s — %d record(s) returned"
                label
                (length (dbear-nosql-graph-result-records result)))))))

(defun dbear-nosql-browser--view-graph-reltype (section)
  "Query relationships for the type in SECTION."
  (let* ((reltype (oref section reltype))
         (conn-id (oref section connection-id))
         (query (format "MATCH ()-[r:%s]->() RETURN r LIMIT %d"
                        (dbear-nosql-browser--quote-cypher-ident reltype)
                        dbear-nosql-default-limit)))
    (dbear-nosql-graph-query
     conn-id query nil
     (lambda (result)
       (message "Type %s — %d record(s) returned"
                reltype
                (length (dbear-nosql-graph-result-records result)))))))

(defun dbear-nosql-browser-preview-item ()
  "Preview the item at point."
  (interactive)
  (let ((section (magit-current-section)))
    (cond
     ((dbear-nosql-key-section-p section)
      (let ((key (oref section key))
            (conn-id (oref section connection-id)))
        (dbear-nosql-kv-get
         conn-id key
         (lambda (value)
           (message "%s = %s" key (truncate-string-to-width
                                   (or value "(nil)")
                                   dbear-nosql-browser-document-preview-length))))))
     (t (message "No preview available")))))

(defun dbear-nosql-browser-open-query ()
  "Open a query editor for the current connection."
  (interactive)
  (let* ((info (and (fboundp 'dbear-connect-get-active)
                    (dbear-connect-get-active dbear-nosql-browser--connection-id)))
         (driver (or (alist-get 'driver info)
                     (alist-get 'driver_id info))))
    (dbear-nosql-query-open dbear-nosql-browser--connection-id
                            dbear-nosql-browser--category
                            nil nil driver)))

(defun dbear-nosql-browser-refresh ()
  "Refresh the browser."
  (interactive)
  (dbear-nosql-browser--render))

(defun dbear-nosql-browser-quit ()
  "Quit the browser."
  (interactive)
  (quit-window))

(defun dbear-nosql-browser-delete-item ()
  "Delete the item at point."
  (interactive)
  (let ((section (magit-current-section)))
    (cond
     ((dbear-nosql-key-section-p section)
      (let ((key (oref section key))
            (conn-id (oref section connection-id)))
        (when (yes-or-no-p (format "Delete key '%s'? " key))
          (dbear-nosql-kv-delete
           conn-id (list key)
           (lambda (_)
             (dbear-nosql-browser-refresh))))))
     (t (message "Cannot delete this item")))))

(defun dbear-nosql-browser-edit-item ()
  "Edit the item at point."
  (interactive)
  (let ((section (magit-current-section)))
    (cond
     ((dbear-nosql-key-section-p section)
      (dbear-nosql-browser--edit-key section))
     (t (message "Cannot edit this item")))))

(defun dbear-nosql-browser--edit-key (section)
  "Edit the existing key in SECTION atomically (SET ... XX KEEPTTL)."
  (let ((key (oref section key))
        (conn-id (oref section connection-id)))
    (dbear-nosql-kv-get
     conn-id key
     (lambda (value)
       (let ((new-value (read-string (format "Value for %s: " key) value)))
         ;; Sentinel TTL -2 instructs backend to update existing key atomically with XX KEEPTTL
         (dbear-nosql-kv-set conn-id key new-value -2))))))

(defun dbear-nosql-browser-insert-item ()
  "Insert a new item."
  (interactive)
  (pcase dbear-nosql-browser--category
    ("KEY_VALUE"
     (let ((key (read-string "Key: "))
           (value (read-string "Value: ")))
       ;; Pass sentinel TTL -3 so backend uses atomic NX (create-if-absent)
       ;; and never overwrites an existing key or strips its TTL/type.
       (dbear-nosql-kv-set dbear-nosql-browser--connection-id key value
                           -3
                           (lambda ()
                             (dbear-nosql-browser-refresh)))))
    ("DOCUMENT"
     (message "Use 'c' to open query editor for document insertion"))
    (_ (message "Insert not supported for this database type"))))

(defun dbear-nosql-browser-search ()
  "Search for items across all NoSQL categories."
  (interactive)
  (pcase dbear-nosql-browser--category
    ("KEY_VALUE"
     (let ((pattern (read-string "Key pattern (e.g., user:*): " "*")))
       (dbear-nosql-kv-scan
        dbear-nosql-browser--connection-id
        pattern
        dbear-nosql-browser-key-scan-count
        "0"
        (lambda (keys _cursor has-more)
          (message "Found %d keys%s" (length keys)
                   (if has-more " (more available)" ""))))))
    ("DOCUMENT"
     (let ((filter (read-string "MongoDB JSON filter (e.g., {\"status\":\"active\"}): " "{}")))
       (dbear-nosql-browser-open-query)
       (insert filter)
       (message "Filter inserted in Document query editor")))
    ("GRAPH"
     (let ((label (read-string "Graph label or property filter: " "")))
       (dbear-nosql-browser-open-query)
       (insert (if (string-empty-p label)
                   "MATCH (n) RETURN n LIMIT 25;"
                 (format "MATCH (n:%s) RETURN n LIMIT 25;" label)))
       (message "Cypher search template inserted")))
    ("WIDE_COLUMN"
     (let ((table (read-string "Table name to search: " "")))
       (dbear-nosql-browser-open-query)
       (insert (if (string-empty-p table)
                   "SELECT keyspace_name, table_name FROM system_schema.tables;"
                 (format "SELECT * FROM %s LIMIT 50;" table)))
       (message "CQL search template inserted")))
    ("VECTOR"
     (let ((collection (read-string "Vector collection name: " "")))
       (dbear-nosql-browser-open-query)
       (insert (format "{\"collection\": \"%s\", \"top_k\": 10, \"vector\": []}" collection))
       (message "Vector search template inserted")))
    (_
     (let ((term (read-string "Filter browser buffer: " "")))
       (occur term)))))

(defun dbear-nosql-browser-extended-actions ()
  "Run a database-category-specific extended NoSQL action."
  (interactive)
  (let* ((cat (or dbear-nosql-browser--category "DOCUMENT"))
         (actions
          (pcase cat
            ("KEY_VALUE" '(("Inspect Key TTL" . "TTL <key>")
                           ("Check Key Type" . "TYPE <key>")
                           ("Stream Info" . "XINFO STREAM <stream>")
                           ("PubSub Channels" . "PUBSUB CHANNELS *")))
            ("DOCUMENT" '(("List Indexes" . "db.collection.getIndexes()")
                          ("Aggregation Pipeline" . "[{\"$match\": {}}, {\"$limit\": 25}]")
                          ("Explain Query" . "{\"explain\": {\"find\": \"collection\", \"filter\": {}}}")))
            ("GRAPH" '(("Profile Query" . "PROFILE MATCH (n) RETURN n LIMIT 10;")
                       ("Show Indexes" . "SHOW INDEXES;")
                       ("Show Constraints" . "SHOW CONSTRAINTS;")))
            ("WIDE_COLUMN" '(("Show Keyspaces" . "SELECT * FROM system_schema.keyspaces;")
                             ("Show Cluster" . "SELECT cluster_name, release_version FROM system.local;")))
            ("VECTOR" '(("Collection Stats" . "{\"action\": \"stats\"}")
                        ("Hybrid Search" . "{\"action\": \"hybrid_search\", \"top_k\": 10}")))
            (_ '(("Ping" . "PING")))))
         (choice (completing-read (format "Extended %s action: " cat)
                                  (mapcar #'car actions) nil t))
         (snippet (cdr (assoc choice actions))))
    (when snippet
      (dbear-nosql-browser-open-query)
      (insert snippet)
      (message "Inserted %s snippet" choice))))

(defun dbear-nosql-browser-load-more ()
  "Load more items if available."
  (interactive)
  (let* ((pos (point))
         (load-more (get-text-property pos 'dbear-load-more)))
    (if load-more
        (let ((cursor (get-text-property pos 'dbear-load-more-cursor))
              (pattern (get-text-property pos 'dbear-load-more-pattern)))
          (dbear-nosql-browser--load-more-keys cursor pattern))
      (message "No Load More button at point"))))

(defun dbear-nosql-browser-help ()
  "Show keybindings for DBear NoSQL browser mode."
  (interactive)
  (let ((buf (get-buffer-create "*DBear NoSQL Browser Help*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "DBear NoSQL Browser Mode — Keybindings\n\n" 'face 'bold))
        (insert (propertize "Navigation\n" 'face 'underline))
        (insert "  n / j      Next section\n")
        (insert "  p / k      Previous section\n")
        (insert "  TAB        Toggle section expand/collapse\n")
        (insert "\n")
        (insert (propertize "Actions\n" 'face 'underline))
        (insert "  RET        View item\n")
        (insert "  SPC        Preview item\n")
        (insert "  c          Open query editor\n")
        (insert "  e          Edit item\n")
        (insert "  i          Insert new item\n")
        (insert "  d          Delete item (with confirmation)\n")
        (insert "  L          Load more items\n")
        (insert "\n")
        (insert (propertize "Search / Filter\n" 'face 'underline))
        (insert "  s          Search items\n")
        (insert "  /          Filter items\n")
        (insert "\n")
        (insert (propertize "Other\n" 'face 'underline))
        (insert "  g          Refresh browser\n")
        (insert "  H          Go to DBear home\n")
        (insert "  ?          Show this help\n")
        (insert "  q          Quit browser\n")
        (goto-char (point-min)))
      (special-mode))
    (pop-to-buffer buf)))

(defun dbear-nosql-browser-go-home ()
  "Go to the DBear home screen."
  (interactive)
  (require 'dbear-home)
  (dbear-home))

(defun dbear-nosql-browser-filter ()
  "Filter/search items in the browser."
  (interactive)
  (dbear-nosql-browser-search))

;;; Helper Functions

(defun dbear-nosql-browser--revert (_ignore-auto _noconfirm)
  "Revert the NoSQL browser buffer."
  (dbear-nosql-browser--render))

(provide 'dbear-nosql-browser)

;;; dbear-nosql-browser.el ends here
