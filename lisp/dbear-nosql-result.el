;;; dbear-nosql-result.el --- DBear NoSQL Result Viewer -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, nosql, mongodb, redis

;;; Commentary:
;;
;; This file implements the NoSQL result viewer for DBear.
;; Displays query results in a formatted, navigable buffer.

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'vtable)
(require 'dbear-core)
(require 'dbear-nosql)

;;; Customization

(defgroup dbear-nosql-result nil
  "DBear NoSQL result viewer settings."
  :group 'dbear
  :prefix "dbear-nosql-result-")

(defcustom dbear-nosql-result-json-indent 2
  "Number of spaces for JSON indentation."
  :type 'integer
  :group 'dbear-nosql-result)

(defcustom dbear-nosql-result-max-string-length 500
  "Maximum string length to display before truncation."
  :type 'integer
  :group 'dbear-nosql-result)

;;; Faces

(defface dbear-nosql-result-key-face
  '((t :inherit font-lock-keyword-face))
  "Face for JSON keys."
  :group 'dbear-nosql-result)

(defface dbear-nosql-result-string-face
  '((t :inherit font-lock-string-face))
  "Face for JSON strings."
  :group 'dbear-nosql-result)

(defface dbear-nosql-result-number-face
  '((t :inherit font-lock-constant-face))
  "Face for JSON numbers."
  :group 'dbear-nosql-result)

(defface dbear-nosql-result-boolean-face
  '((t :inherit font-lock-builtin-face))
  "Face for JSON booleans."
  :group 'dbear-nosql-result)

(defface dbear-nosql-result-null-face
  '((t :inherit font-lock-comment-face))
  "Face for JSON null."
  :group 'dbear-nosql-result)

;;; Buffer-local Variables

(defvar-local dbear-nosql-result--documents nil
  "List of documents in the result.")

(defvar-local dbear-nosql-result--pending-deletes 0
  "Number of in-flight document delete requests for this buffer.")

(defvar-local dbear-nosql-result--total-count 0
  "Total count of matching documents.")

(defvar-local dbear-nosql-result--has-more nil
  "Whether there are more documents to load.")

(defvar-local dbear-nosql-result--connection-id nil
  "Connection ID for loading more results.")

(defvar-local dbear-nosql-result--origin-connection nil
  "Connection object that supplied these documents; IDs can be reused.")

(defvar-local dbear-nosql-result--database nil
  "Database name for loading more results.")

(defvar-local dbear-nosql-result--collection nil
  "Collection name for loading more results.")

(defvar-local dbear-nosql-result--current-index 0
  "Index of currently displayed document.")

(defvar-local dbear-nosql-result--current-filter "{}"
  "The filter/query used for the current result set.")

(defvar-local dbear-nosql-result--view-mode 'single
  "Current view mode: single or table.")

(defvar-local dbear-nosql-result--generation 0
  "Monotonic query generation counter for this NoSQL result buffer.")

;;; Mode Definition

(defvar dbear-nosql-result-mode-map
  (let ((map (make-sparse-keymap)))
    (define-key map "n" #'dbear-nosql-result-next)
    (define-key map "p" #'dbear-nosql-result-prev)
    (define-key map "j" #'dbear-nosql-result-next)
    (define-key map "k" #'dbear-nosql-result-prev)
    (define-key map "g" #'dbear-nosql-result-refresh)
    (define-key map (kbd "M-<") #'dbear-nosql-result-first)
    (define-key map (kbd "M->") #'dbear-nosql-result-last)
    (define-key map (kbd "RET") #'dbear-nosql-result-expand-at-point)
    (define-key map "c" #'dbear-nosql-result-copy)
    (define-key map "C" #'dbear-nosql-result-copy-all)
    (define-key map "e" #'dbear-nosql-result-export-json)
    (define-key map "L" #'dbear-nosql-result-load-more)
    (define-key map "t" #'dbear-nosql-result-toggle-view)
    (define-key map "D" #'dbear-nosql-result-delete-current)
    (define-key map "m" #'dbear-menu)
    (define-key map "?" #'dbear-nosql-result-help)
    (define-key map "q" #'dbear-nosql-result-quit)
    map)
  "Keymap for DBear NoSQL result mode.")

(define-derived-mode dbear-nosql-result-mode special-mode "DBear-NoSQL-Result"
  "Major mode for viewing NoSQL query results.

\\{dbear-nosql-result-mode-map}"
  :group 'dbear-nosql-result
  (setq-local truncate-lines t)
  (setq-local buffer-read-only t))

;;; Result Display

;;;###autoload
(defun dbear-nosql-result-show (documents total-count has-more
                                          &optional conn-id database collection filter)
  "Show DOCUMENTS in a result buffer.
TOTAL-COUNT is the total number of matching documents.
HAS-MORE indicates if more documents are available.
CONN-ID, DATABASE, COLLECTION, and FILTER are for loading more."
  (let* ((buf-name "*DBear NoSQL Results*")
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (let ((next-gen (1+ (or dbear-nosql-result--generation 0))))
        (dbear-nosql-result-mode)
        (setq dbear-nosql-result--generation next-gen)
        (setq dbear-nosql-result--documents documents)
        (setq dbear-nosql-result--total-count total-count)
        (setq dbear-nosql-result--has-more has-more)
        (setq dbear-nosql-result--connection-id conn-id)
        (setq dbear-nosql-result--origin-connection (dbear-nosql-result--delete-source conn-id))
        (setq dbear-nosql-result--database database)
        (setq dbear-nosql-result--collection collection)
        (setq dbear-nosql-result--current-filter (or filter "{}"))
        (setq dbear-nosql-result--current-index 0)
        (dbear-nosql-result--render)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom conn-id)))

;;;###autoload
(defun dbear-nosql-result-show-value (key value)
  "Show a single KEY-VALUE pair in a result buffer."
  (let* ((buf-name "*DBear NoSQL Value*")
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (dbear-nosql-result-mode)
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "Key: " 'face 'bold))
        (insert key)
        (insert "\n\n")
        (insert (propertize "Value:\n" 'face 'bold))
        (if value
            (dbear-nosql-result--insert-formatted-value value)
          (insert (propertize "(nil)" 'face 'dbear-nosql-result-null-face)))
        (goto-char (point-min))))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

;;;###autoload
(defun dbear-nosql-result-show-keys (keys)
  "Show a list of KEYS in a result buffer."
  (let* ((buf-name "*DBear NoSQL Keys*")
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (dbear-nosql-result-mode)
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize (format "Keys (%d)\n\n" (length keys)) 'face 'bold))
        (dolist (key keys)
          (insert "  " key "\n"))
        (goto-char (point-min))))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(defun dbear-nosql-result--render ()
  "Render the result buffer."
  (let ((inhibit-read-only t))
    (erase-buffer)
    (dbear-nosql-result--insert-header)
    (if (null dbear-nosql-result--documents)
        (insert "\nNo documents found.\n")
      (pcase dbear-nosql-result--view-mode
        ('single
         (dbear-nosql-result--insert-document
          (nth dbear-nosql-result--current-index dbear-nosql-result--documents)))
        ('table
         (dbear-nosql-result--render-table))))
    (goto-char (point-min))))

(defun dbear-nosql-result--insert-header ()
  "Insert the result header."
  (insert (propertize "NoSQL Query Results\n" 'face 'bold))
  (insert (format "Showing %d of %d documents"
                  (length dbear-nosql-result--documents)
                  dbear-nosql-result--total-count))
  (when dbear-nosql-result--has-more
    (insert " (more available, press L to load)"))
  (insert "\n")
  (when dbear-nosql-result--documents
    (insert (format "Document %d of %d\n"
                    (1+ dbear-nosql-result--current-index)
                    (length dbear-nosql-result--documents))))
  (insert (make-string 60 ?─))
  (insert "\n\n"))

(defun dbear-nosql-result--insert-document (doc)
  "Insert formatted DOC."
  (let* ((id (dbear-nosql-document-id doc))
         (json-str (dbear-nosql-document-json doc)))
    (when (and id (not (string-empty-p id)))
      (insert (propertize "_id: " 'face 'dbear-nosql-result-key-face))
      (insert id)
      (insert "\n\n"))
    (dbear-nosql-result--insert-formatted-json json-str)))

(defun dbear-nosql-result--parse-json-lossless (json-str)
  "Parse JSON-STR preserving distinct types for {}, [], null, false, and true."
  (json-parse-string json-str
                     :object-type 'hash-table
                     :array-type 'array
                     :null-object :null
                     :false-object :false))

(defun dbear-nosql-result--insert-pretty-json-raw (json-str)
  "Pretty-print JSON-STR with syntax faces directly from raw JSON tokens.
Never deserializes JSON numbers through IEEE-754 float64, so high-precision
numeric literals (e.g. `9007199254740993.0') and escaped strings are displayed
verbatim with zero precision loss."
  ;; Validate JSON syntax first; on invalid JSON fall back to raw text.
  (dbear-nosql-result--parse-json-lossless json-str)
  (let ((len (length json-str))
        (i 0)
        (indent 0)
        (step dbear-nosql-result-json-indent))
    (cl-labels ((skip-ws ()
                  (while (and (< i len) (memq (aref json-str i) '(?\s ?\t ?\n ?\r)))
                    (setq i (1+ i))))
                (emit-indent ()
                  (insert (make-string (* indent step) ?\s)))
                (scan-string ()
                  (let ((start i))
                    (setq i (1+ i))
                    (while (and (< i len) (not (= (aref json-str i) ?\")))
                      (if (= (aref json-str i) ?\\)
                          (setq i (min len (+ i 2)))
                        (setq i (1+ i))))
                    (when (< i len) (setq i (1+ i)))
                    (substring json-str start i))))
      (skip-ws)
      (while (< i len)
        (let ((ch (aref json-str i)))
          (cond
           ((or (= ch ?{) (= ch ?\[))
            (let ((close-ch (if (= ch ?{) ?} ?\])))
              (setq i (1+ i))
              (skip-ws)
              (if (and (< i len) (= (aref json-str i) close-ch))
                  (progn
                    (insert (char-to-string ch) (char-to-string close-ch))
                    (setq i (1+ i)))
                (insert (char-to-string ch) "\n")
                (setq indent (1+ indent))
                (emit-indent))))
           ((or (= ch ?}) (= ch ?\]))
            (setq indent (max 0 (1- indent)))
            (insert "\n")
            (emit-indent)
            (insert (char-to-string ch))
            (setq i (1+ i)))
           ((= ch ?,)
            (insert ",\n")
            (setq i (1+ i))
            (emit-indent))
           ((= ch ?:)
            (insert ": ")
            (setq i (1+ i)))
           ((= ch ?\")
            (let ((tok (scan-string)))
              (skip-ws)
              (let ((is-key (and (< i len) (= (aref json-str i) ?:))))
                (if is-key
                    (insert (propertize tok 'face 'dbear-nosql-result-key-face))
                  (let ((disp (if (> (length tok) (+ dbear-nosql-result-max-string-length 2))
                                  (concat (substring tok 0 (1+ dbear-nosql-result-max-string-length)) "...\"")
                                tok)))
                    (insert (propertize disp 'face 'dbear-nosql-result-string-face)))))))
           ((or (= ch ?-) (and (>= ch ?0) (<= ch ?9)))
            (let ((start i))
              (while (and (< i len)
                          (not (memq (aref json-str i) '(?\s ?\t ?\n ?\r ?, ?} ?\]))))
                (setq i (1+ i)))
              (insert (propertize (substring json-str start i)
                                  'face 'dbear-nosql-result-number-face))))
           ((and (<= (+ i 4) len) (string= (substring json-str i (+ i 4)) "null"))
            (insert (propertize "null" 'face 'dbear-nosql-result-null-face))
            (setq i (+ i 4)))
           ((and (<= (+ i 4) len) (string= (substring json-str i (+ i 4)) "true"))
            (insert (propertize "true" 'face 'dbear-nosql-result-boolean-face))
            (setq i (+ i 4)))
           ((and (<= (+ i 5) len) (string= (substring json-str i (+ i 5)) "false"))
            (insert (propertize "false" 'face 'dbear-nosql-result-boolean-face))
            (setq i (+ i 5)))
           (t
            (insert (char-to-string ch))
            (setq i (1+ i)))))
        (skip-ws)))))

(defun dbear-nosql-result--insert-formatted-value (value)
  "Insert formatted VALUE, pretty-printing only JSON objects/arrays (`{...}' or `[...]').
Scalar KV strings and JSON numeric literals are preserved verbatim with zero
float64 precision loss."
  (if (and (stringp value) (string-match-p "\\`[ \t\n\r]*[{\\[]" value))
      (condition-case nil
          (dbear-nosql-result--insert-pretty-json-raw value)
        (error
         (insert value)))
    (insert (if (stringp value) value (format "%s" value)))))

(defun dbear-nosql-result--insert-formatted-json (json-str)
  "Insert formatted JSON-STR with syntax highlighting and verbatim numbers."
  (condition-case _err
      (dbear-nosql-result--insert-pretty-json-raw json-str)
    (error
     (insert json-str))))

(defun dbear-nosql-result--insert-json-value (value indent)
  "Insert JSON VALUE with INDENT level."
  (let ((indent-str (make-string (* indent dbear-nosql-result-json-indent) ?\s)))
    (cond
     ((or (eq value :null) (null value))
      (insert (propertize "null" 'face 'dbear-nosql-result-null-face)))
     ((eq value t)
      (insert (propertize "true" 'face 'dbear-nosql-result-boolean-face)))
     ((eq value :false)
      (insert (propertize "false" 'face 'dbear-nosql-result-boolean-face)))
     ((numberp value)
      (insert (propertize (number-to-string value) 'face 'dbear-nosql-result-number-face)))
     ((stringp value)
      (let ((display-value (if (> (length value) dbear-nosql-result-max-string-length)
                               (concat (substring value 0 dbear-nosql-result-max-string-length) "...")
                             value)))
        (insert (propertize (json-serialize display-value) 'face 'dbear-nosql-result-string-face))))
     ((vectorp value)
      (if (= (length value) 0)
          (insert "[]")
        (insert "[\n")
        (let ((first t))
          (cl-loop for item across value do
                   (unless first (insert ",\n"))
                   (setq first nil)
                   (insert indent-str "  ")
                   (dbear-nosql-result--insert-json-value item (1+ indent))))
        (insert "\n" indent-str "]")))
     ((hash-table-p value)
      (if (= (hash-table-count value) 0)
          (insert "{}")
        (insert "{\n")
        (let ((first t))
          (maphash (lambda (k v)
                     (unless first (insert ",\n"))
                     (setq first nil)
                     (insert indent-str "  ")
                     (insert (propertize (json-serialize (format "%s" k)) 'face 'dbear-nosql-result-key-face))
                     (insert ": ")
                     (dbear-nosql-result--insert-json-value v (1+ indent)))
                   value))
        (insert "\n" indent-str "}")))
     ((listp value)
      (insert "{\n")
      (let ((first t))
        (dolist (pair value)
          (unless first (insert ",\n"))
          (setq first nil)
          (insert indent-str "  ")
          (insert (propertize (json-serialize (format "%s" (car pair))) 'face 'dbear-nosql-result-key-face))
          (insert ": ")
          (dbear-nosql-result--insert-json-value (cdr pair) (1+ indent))))
      (insert "\n" indent-str "}"))
     (t
      (insert (format "%S" value))))))

;;; Navigation

(defun dbear-nosql-result-next ()
  "Show next document."
  (interactive)
  (when (< dbear-nosql-result--current-index
           (1- (length dbear-nosql-result--documents)))
    (cl-incf dbear-nosql-result--current-index)
    (dbear-nosql-result--render)))

(defun dbear-nosql-result-prev ()
  "Show previous document."
  (interactive)
  (when (> dbear-nosql-result--current-index 0)
    (cl-decf dbear-nosql-result--current-index)
    (dbear-nosql-result--render)))

(defun dbear-nosql-result-first ()
  "Show first document."
  (interactive)
  (setq dbear-nosql-result--current-index 0)
  (dbear-nosql-result--render))

(defun dbear-nosql-result-last ()
  "Show last document."
  (interactive)
  (setq dbear-nosql-result--current-index
        (1- (length dbear-nosql-result--documents)))
  (dbear-nosql-result--render))

;;; Actions

(defun dbear-nosql-result-refresh ()
  "Refresh / re-render the current result buffer."
  (interactive)
  (dbear-nosql-result--render)
  (message "Refreshed"))

(defun dbear-nosql-result-help ()
  "Show keybindings for DBear NoSQL result mode."
  (interactive)
  (let ((buf (get-buffer-create "*DBear NoSQL Result Help*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (propertize "DBear NoSQL Result Mode — Keybindings\n\n" 'face 'bold))
        (insert (propertize "Navigation\n" 'face 'underline))
        (insert "  n / j      Next document\n")
        (insert "  p / k      Previous document\n")
        (insert "  M-<        First document\n")
        (insert "  M->        Last document\n")
        (insert "\n")
        (insert (propertize "View\n" 'face 'underline))
        (insert "  RET        View document details\n")
        (insert "  t          Toggle single/table view\n")
        (insert "  g          Refresh buffer\n")
        (insert "  L          Load more documents\n")
        (insert "\n")
        (insert (propertize "Copy / Export\n" 'face 'underline))
        (insert "  c          Copy current document\n")
        (insert "  C          Copy all documents\n")
        (insert "  e          Export to JSON file\n")
        (insert "\n")
        (insert (propertize "Other\n" 'face 'underline))
        (insert "  ?          Show this help\n")
        (insert "  q          Quit result viewer\n")
        (goto-char (point-min)))
      (special-mode))
    (pop-to-buffer buf)))

(defun dbear-nosql-result-expand-at-point ()
  "View the current document in a dedicated detail buffer."
  (interactive)
  (let ((doc (dbear-nosql-result--current-document)))
    (if (null doc)
        (message "No documents to view")
      (let* ((idx (or (cl-position doc dbear-nosql-result--documents :test #'eq)
                      dbear-nosql-result--current-index))
             (json-str (dbear-nosql-document-json doc))
             (buf (get-buffer-create "*DBear NoSQL Document*")))
        (with-current-buffer buf
          (let ((inhibit-read-only t))
            (erase-buffer)
            (insert (propertize
                     (format "Document %d of %d\n\n"
                             (1+ idx)
                             (length dbear-nosql-result--documents))
                     'face 'bold))
            (condition-case nil
                (insert
                 (with-temp-buffer
                   (insert json-str)
                   (goto-char (point-min))
                   (json-pretty-print (point-min) (point-max))
                   (buffer-string)))
              (error
               (insert json-str)))
            (goto-char (point-min)))
          (special-mode))
        (pop-to-buffer buf)))))

(defun dbear-nosql-result-copy ()
  "Copy current document to clipboard."
  (interactive)
  (when-let* ((doc (dbear-nosql-result--current-document))
              (json-str (dbear-nosql-document-json doc)))
    (kill-new json-str)
    (message "Document copied to clipboard")))

(defun dbear-nosql-result-copy-all ()
  "Copy all documents to clipboard as JSON array."
  (interactive)
  (when dbear-nosql-result--documents
    (let ((json-array (format "[%s]"
                              (mapconcat #'dbear-nosql-document-json
                                         dbear-nosql-result--documents
                                         ","))))
      (kill-new json-array)
      (message "All documents copied to clipboard"))))

(defun dbear-nosql-result-export-json (filename)
  "Export results to FILENAME as JSON."
  (interactive "FExport to file: ")
  (when dbear-nosql-result--documents
    (let ((json-array (format "[\n%s\n]"
                              (mapconcat (lambda (doc)
                                           (concat "  " (dbear-nosql-document-json doc)))
                                         dbear-nosql-result--documents
                                         ",\n"))))
      (with-temp-file filename
        (insert json-array))
      (message "Exported %d documents to %s"
               (length dbear-nosql-result--documents)
               filename))))

(defvar-local dbear-nosql-result--loading nil
  "Non-nil while a load-more document fetch is in flight.")

(defun dbear-nosql-result-load-more ()
  "Load more documents."
  (interactive)
  (cond
   ((not dbear-nosql-result--has-more)
    (message "No more documents to load"))
   (dbear-nosql-result--loading
    (message "Already loading more documents..."))
   ((> dbear-nosql-result--pending-deletes 0)
    (message "Waiting for pending delete to complete before loading more..."))
   ((and dbear-nosql-result--connection-id
         dbear-nosql-result--database
         dbear-nosql-result--collection)
    (let ((skip (length dbear-nosql-result--documents))
          (result-buf (current-buffer))
          (expected-gen dbear-nosql-result--generation))
      (setq dbear-nosql-result--loading t)
      (dbear-nosql-find
       dbear-nosql-result--connection-id
       dbear-nosql-result--database
       dbear-nosql-result--collection
       dbear-nosql-result--current-filter nil skip 100
       (lambda (docs total has-more)
         (when (buffer-live-p result-buf)
           (with-current-buffer result-buf
             (when (= dbear-nosql-result--generation expected-gen)
               (setq dbear-nosql-result--loading nil)
               (setq dbear-nosql-result--documents
                     (append dbear-nosql-result--documents docs))
               (setq dbear-nosql-result--total-count total)
               (setq dbear-nosql-result--has-more has-more)
               (dbear-nosql-result--render)
               (message "Loaded %d more documents" (length docs))))))
       (lambda (_err)
         (when (buffer-live-p result-buf)
           (with-current-buffer result-buf
             (when (= dbear-nosql-result--generation expected-gen)
               (setq dbear-nosql-result--loading nil))))))))))

(defun dbear-nosql-result--extract-all-keys (docs)
  "Return a deduplicated ordered list of all top-level keys across DOCS.
DOCS is a list of `dbear-nosql-document' structs."
  (let ((seen (make-hash-table :test 'equal))
        (keys nil))
    (dolist (doc docs)
      (let* ((json-str (dbear-nosql-document-json doc))
             (parsed (condition-case nil
                         (let ((json-object-type 'alist)
                               (json-array-type 'list)
                               (json-key-type 'string))
                           (json-read-from-string json-str))
                       (error nil))))
        (when (and parsed (listp parsed))
          (dolist (pair parsed)
            (let ((k (car pair)))
              (unless (gethash k seen)
                (puthash k t seen)
                (push k keys)))))))
    (nreverse keys)))

(defun dbear-nosql-result--extract-raw-fields (json-str)
  "Extract top-level JSON object fields from JSON-STR as a hash-table of
KEY -> display string without converting JSON numbers through IEEE-754 float64."
  (let ((ht (make-hash-table :test 'equal))
        (len (length json-str))
        (i 0))
    (cl-labels ((skip-ws ()
                  (while (and (< i len) (memq (aref json-str i) '(?\s ?\t ?\n ?\r)))
                    (setq i (1+ i))))
                (scan-str-end ()
                  (setq i (1+ i))
                  (while (and (< i len) (not (= (aref json-str i) ?\")))
                    (if (= (aref json-str i) ?\\)
                        (setq i (min len (+ i 2)))
                      (setq i (1+ i))))
                  (when (< i len) (setq i (1+ i))))
                (scan-val ()
                  (skip-ws)
                  (let ((start i))
                    (when (< i len)
                      (let ((ch (aref json-str i)))
                        (cond
                         ((= ch ?\")
                          (scan-str-end)
                          (condition-case nil
                              (json-parse-string (substring json-str start i))
                            (error (substring json-str start i))))
                         ((or (= ch ?{) (= ch ?\[))
                          (let ((depth 0)
                                (done nil))
                            (while (and (< i len) (not done))
                              (let ((c2 (aref json-str i)))
                                (cond
                                 ((= c2 ?\") (scan-str-end))
                                 ((or (= c2 ?{) (= c2 ?\[)) (setq depth (1+ depth) i (1+ i)))
                                 ((or (= c2 ?}) (= c2 ?\]))
                                  (setq depth (1- depth) i (1+ i))
                                  (when (= depth 0) (setq done t)))
                                 (t (setq i (1+ i))))))
                            (substring json-str start i)))
                         (t
                          (while (and (< i len)
                                      (not (memq (aref json-str i) '(?\s ?\t ?\n ?\r ?, ?}))))
                            (setq i (1+ i)))
                          (substring json-str start i))))))))
      (skip-ws)
      (when (and (< i len) (= (aref json-str i) ?{))
        (setq i (1+ i))
        (skip-ws)
        (while (and (< i len) (not (= (aref json-str i) ?})))
          (when (= (aref json-str i) ?\")
            (let ((kstart i))
              (scan-str-end)
              (let ((key (condition-case nil
                             (json-parse-string (substring json-str kstart i))
                           (error (substring json-str kstart i)))))
                (skip-ws)
                (when (and (< i len) (= (aref json-str i) ?:))
                  (setq i (1+ i))
                  (puthash key (scan-val) ht)))))
          (skip-ws)
          (when (and (< i len) (= (aref json-str i) ?,))
            (setq i (1+ i))
            (skip-ws)))))
    ht))

(defun dbear-nosql-result--render-table ()
  "Render all documents as a vtable grid."
  (let* ((docs dbear-nosql-result--documents)
         (all-keys (dbear-nosql-result--extract-all-keys docs))
         (columns (mapcar (lambda (key)
                            (make-vtable-column
                             :name key
                             :width (min 30 (max 8 (+ 2 (length key))))))
                          all-keys))
         (rows (mapcar
                (lambda (doc)
                  (let* ((json-str (dbear-nosql-document-json doc))
                         (raw-fields (when (stringp json-str)
                                       (dbear-nosql-result--extract-raw-fields json-str)))
                         (cells
                          (mapcar (lambda (key)
                                    (let ((val (if (hash-table-p raw-fields)
                                                   (gethash key raw-fields :dbear-missing)
                                                 :dbear-missing)))
                                      (if (eq val :dbear-missing)
                                          "—"
                                        (let ((s (format "%s" val)))
                                          (if (> (length s) 30)
                                              (concat (substring s 0 27) "...")
                                            s)))))
                                  all-keys)))
                    (cons doc cells)))
                docs)))
    (if (null all-keys)
        (insert "\n(No structured fields found — documents may not be JSON objects.)\n")
      (make-vtable
       :columns columns
       :objects rows
       :getter (lambda (row col _vtable) (nth col (cdr row)))))))

(defun dbear-nosql-result-toggle-view ()
  "Toggle between single document and table view."
  (interactive)
  (setq dbear-nosql-result--view-mode
        (if (eq dbear-nosql-result--view-mode 'single) 'table 'single))
  (dbear-nosql-result--render)
  (message "View mode: %s" dbear-nosql-result--view-mode))

(defun dbear-nosql-result-quit ()
  "Quit the result viewer."
  (interactive)
  (quit-window t))

;;; Graph Result Display

(defvar-local dbear-nosql-result--graph-result nil
  "Graph query result.")

;;;###autoload
(defun dbear-nosql-result-show-graph (result &optional conn-id)
  "Show graph query RESULT in a result buffer.
CONN-ID is the connection ID for further operations."
  (let* ((buf-name "*DBear Graph Results*")
         (buf (get-buffer-create buf-name)))
    (with-current-buffer buf
      (dbear-nosql-result-mode)
      (setq dbear-nosql-result--graph-result result)
      (setq dbear-nosql-result--connection-id conn-id)
      (setq dbear-nosql-result--current-index 0)
      (dbear-nosql-result--render-graph))
    (pop-to-buffer buf)))

(defun dbear-nosql-result--render-graph ()
  "Render graph result buffer."
  (let ((inhibit-read-only t)
        (result dbear-nosql-result--graph-result))
    (erase-buffer)
    (insert (propertize "Cypher Query Results\n" 'face 'bold))
    (insert (make-string 60 ?─))
    (insert "\n\n")
    (if (null result)
        (insert "No results.\n")
      (let ((records (dbear-nosql-graph-result-records result))
            (keys (dbear-nosql-graph-result-keys result))
            (total (dbear-nosql-graph-result-total-count result)))
        (insert (format "Columns: %s\n" (string-join keys ", ")))
        (insert (format "Rows: %d\n\n" total))
        (if (zerop (length records))
            (insert "No records returned.\n")
          (dbear-nosql-result--render-graph-records records keys))))
    (goto-char (point-min))))

(defun dbear-nosql-result--graph-get (obj key &optional default)
  "Look up KEY (string or symbol) in graph OBJ (hash-table or alist)."
  (let* ((key-str (if (stringp key) key (symbol-name key)))
         (key-sym (if (symbolp key) key (intern key-str))))
    (cond
     ((hash-table-p obj)
      (let ((v (gethash key-str obj :dbear-missing)))
        (if (not (eq v :dbear-missing))
            v
          (gethash key-sym obj default))))
     ((listp obj)
      (let ((cell (or (assoc key-str obj)
                      (assq key-sym obj)
                      (assoc key obj))))
        (if cell (cdr cell) default)))
     (t default))))

(defun dbear-nosql-result--render-graph-records (records keys)
  "Render graph RECORDS with KEYS."
  (let ((index 0))
    (dolist (record records)
      (insert (propertize (format "─── Record %d ───\n" (1+ index))
                          'face 'font-lock-comment-face))
      (dolist (key keys)
        (let* ((key-str (if (stringp key) key (format "%s" key)))
               (value (dbear-nosql-result--graph-get record key-str :null)))
          (insert (propertize (format "%s: " key-str) 'face 'dbear-nosql-result-key-face))
          (dbear-nosql-result--insert-graph-value value)
          (insert "\n")))
      (insert "\n")
      (cl-incf index))))

(defun dbear-nosql-result--graph-entity-kind (value)
  "Return `node' or `relationship' only when VALUE is an actual serialized graph entity.
Plain Cypher MAP values that merely happen to contain `_type' are NOT treated
as graph entities so user fields are never dropped."
  (when (and (or (hash-table-p value) (listp value))
             (eq (dbear-nosql-result--graph-get value "__dbear_graph_entity") t))
    (let ((type (dbear-nosql-result--graph-get value "_type"))
          (key-count (if (hash-table-p value) (hash-table-count value) (length value))))
      (cond
       ((and (stringp type) (string= type "node")
             (= key-count 5)
             (not (eq (dbear-nosql-result--graph-get value "id" :dbear-missing) :dbear-missing))
             (let ((labels (dbear-nosql-result--graph-get value "labels" :dbear-missing)))
               (or (vectorp labels) (listp labels)))
             (let ((props (dbear-nosql-result--graph-get value "properties" :dbear-missing)))
               (or (hash-table-p props) (listp props))))
        'node)
       ((and (stringp type) (string= type "relationship")
             (= key-count 7)
             (not (eq (dbear-nosql-result--graph-get value "id" :dbear-missing) :dbear-missing))
             (not (eq (dbear-nosql-result--graph-get value "type" :dbear-missing) :dbear-missing))
             (not (eq (dbear-nosql-result--graph-get value "startNodeId" :dbear-missing) :dbear-missing))
             (not (eq (dbear-nosql-result--graph-get value "endNodeId" :dbear-missing) :dbear-missing))
             (let ((props (dbear-nosql-result--graph-get value "properties" :dbear-missing)))
               (or (hash-table-p props) (listp props))))
        'relationship)))))

(defun dbear-nosql-result--insert-graph-value (value)
  "Insert graph VALUE with appropriate formatting."
  (let ((entity-kind (dbear-nosql-result--graph-entity-kind value)))
    (cond
     ((or (eq value :null) (null value))
      (insert (propertize "null" 'face 'dbear-nosql-result-null-face)))
     ((or (eq value t) (eq value :false))
      (dbear-nosql-result--insert-json-value value 0))
     ((eq entity-kind 'node)
      (dbear-nosql-result--insert-graph-node value))
     ((eq entity-kind 'relationship)
      (dbear-nosql-result--insert-graph-relationship value))
     ((or (hash-table-p value) (listp value) (vectorp value))
      (dbear-nosql-result--insert-json-value value 0))
     ((stringp value)
      (insert (propertize (json-serialize value) 'face 'dbear-nosql-result-string-face)))
     ((numberp value)
      (insert (propertize (number-to-string value) 'face 'dbear-nosql-result-number-face)))
     (t
      (insert (format "%S" value))))))

(defun dbear-nosql-result--insert-graph-node (node)
  "Insert formatted graph NODE."
  (let ((id (dbear-nosql-result--graph-get node "id"))
        (labels (dbear-nosql-result--graph-get node "labels"))
        (props (dbear-nosql-result--graph-get node "properties")))
    (insert (propertize "(Node" 'face 'font-lock-type-face))
    (insert (format " id=%s" id))
    (when (and labels (not (eq labels :null)))
      (insert " ")
      (insert (propertize (mapconcat (lambda (l) (format ":%s" l))
                                     (if (vectorp labels) (append labels nil) labels)
                                     "")
                          'face 'font-lock-constant-face)))
    (when (and props (not (eq props :null)))
      (insert " ")
      (insert (propertize (if (hash-table-p props)
                              (json-serialize props :null-object :null :false-object :false)
                            (json-encode props))
                          'face 'font-lock-string-face)))
    (insert (propertize ")" 'face 'font-lock-type-face))))

(defun dbear-nosql-result--insert-graph-relationship (rel)
  "Insert formatted graph RELATIONSHIP."
  (let ((id (dbear-nosql-result--graph-get rel "id"))
        (type (dbear-nosql-result--graph-get rel "type"))
        (start (dbear-nosql-result--graph-get rel "startNodeId"))
        (end (dbear-nosql-result--graph-get rel "endNodeId"))
        (props (dbear-nosql-result--graph-get rel "properties")))
    (insert (propertize "[Relationship" 'face 'font-lock-type-face))
    (insert (format " id=%s" id))
    (insert " ")
    (insert (propertize (format ":%s" type) 'face 'font-lock-constant-face))
    (insert (format " (%s)->(%s)" start end))
    (when (and props (not (eq props :null)))
      (insert " ")
      (insert (propertize (if (hash-table-p props)
                              (json-serialize props :null-object :null :false-object :false)
                            (json-encode props))
                          'face 'font-lock-string-face)))
    (insert (propertize "]" 'face 'font-lock-type-face))))

(defun dbear-nosql-result--current-document ()
  "Return the currently selected `dbear-nosql-document' struct, or nil.
In table view, uses the vtable row at point rather than the stale single-view index."
  (cond
   ((and (eq dbear-nosql-result--view-mode 'table)
         (fboundp 'vtable-current-object))
    (let ((row (ignore-errors (vtable-current-object))))
      (when (consp row) (car row))))
   ((and dbear-nosql-result--documents
         (< dbear-nosql-result--current-index (length dbear-nosql-result--documents)))
    (nth dbear-nosql-result--current-index dbear-nosql-result--documents))))

(defun dbear-nosql-result--delete-source (conn-id)
  "Return the live connection object or connection info for CONN-ID."
  (or (gethash conn-id dbear-nosql--connections)
      (and (boundp 'dbear-connect--active-connections)
           (hash-table-p dbear-connect--active-connections)
           (gethash conn-id dbear-connect--active-connections))))

(defun dbear-nosql-result--delete-body (doc)
  "Read typed identity fields from DOC, refusing malformed documents."
  (let ((body (condition-case nil
                  (dbear-nosql-result--parse-json-lossless (dbear-nosql-document-json doc))
                (error nil))))
    (unless (hash-table-p body)
      (user-error "Cannot verify document identity"))
    body))

(defun dbear-nosql-result--mongo-id (doc id)
  "Preserve a MongoDB typed ID only when it agrees with DOC's canonical ID."
  (let ((value (gethash "_id" (dbear-nosql-result--delete-body doc))))
    (unless (equal id
                   (cond ((stringp value) value)
                         ((integerp value) (number-to-string value))
                         ((eq value t) "true")
                         ((eq value :false) "false")
                         ;; Arbitrary objects could be MongoDB query operators.
                         ((and (hash-table-p value) (= (hash-table-count value) 1)
                               (string-match-p "\\`[[:xdigit:]]\\{24\\}\\'" id))
                          (gethash "$oid" value))))
      (user-error "Cannot verify typed MongoDB _id"))
    value))

(defun dbear-nosql-result--delete-filter (doc id driver)
  "Return a single-row selector for DOC using the canonical ID and DRIVER."
  (let ((selector
         (pcase driver
           ("mongodb" `((_id . ,(dbear-nosql-result--mongo-id doc id))))
           ("couchdb"
            (let* ((body (dbear-nosql-result--delete-body doc))
                   (rev (gethash "_rev" body)))
              (unless (and (equal id (gethash "_id" body))
                           (stringp rev) (not (string-blank-p rev)))
                (user-error "Cannot verify CouchDB document revision"))
              `((_id . ,id) (_rev . ,rev))))
           ("influxdb2"
            (unless (string-match "\\`\\([^@]+\\)@\\([^@]+Z\\)\\'" id)
              (user-error "Expected an InfluxDB id@timestamp key"))
            `((id . ,(match-string 1 id)) (timestamp . ,(match-string 2 id))))
           ("manticore-http"
            (unless (and (string-match-p "\\`[1-9][0-9]*\\'" id)
                         (<= (string-to-number id) 9223372036854775807))
              (user-error "Expected a positive Manticore integer ID"))
            `((_id . ,(string-to-number id))))
           ("arangodb" `((_key . ,id)))
           ((or "surrealdb" "cratedb-http" "duckdb-http" "meilisearch" "typesense")
            `((id . ,id)))
           ((or "datastax" "elasticsearch-doc" "opensearch-doc" "vespa") `((_id . ,id)))
           (_ (user-error "Cannot verify single-document deletes for driver %s" driver)))))
    (json-serialize selector :null-object :null :false-object :false)))

(defun dbear-nosql-result--finish-delete (buffer generation &optional doc)
  "Release the pending delete in BUFFER at GENERATION, removing DOC on success."
  (when (buffer-live-p buffer)
    (with-current-buffer buffer
      (when (= dbear-nosql-result--generation generation)
        (setq dbear-nosql-result--pending-deletes 0)
        (when doc
          ;; Invalidate any in-flight load-more whose skip offset is now stale.
          (cl-incf dbear-nosql-result--generation)
          (setq dbear-nosql-result--loading nil
                dbear-nosql-result--documents (delq doc dbear-nosql-result--documents)
                dbear-nosql-result--current-index
                (max 0 (min dbear-nosql-result--current-index
                            (1- (length dbear-nosql-result--documents)))))
          (when (and (numberp dbear-nosql-result--total-count)
                     (> dbear-nosql-result--total-count 0))
            (cl-decf dbear-nosql-result--total-count))
          (dbear-nosql-result--render))))))

(defun dbear-nosql-result-delete-current ()
  "Delete the selected document by verified provider identity."
  (interactive)
  (when (> dbear-nosql-result--pending-deletes 0)
    (user-error "A NoSQL document delete is already in progress; please wait"))
  (let* ((doc (dbear-nosql-result--current-document))
         (id (and doc (dbear-nosql-document-id doc)))
         (conn-id dbear-nosql-result--connection-id)
         (database dbear-nosql-result--database)
         (collection dbear-nosql-result--collection)
         (source (dbear-nosql-result--delete-source conn-id))
         (driver (if (dbear-nosql-connection-p source)
                     (dbear-nosql-connection-driver source)
                   (alist-get 'driver source)))
         (buffer (current-buffer))
         (generation dbear-nosql-result--generation))
    (unless (and source (eq source dbear-nosql-result--origin-connection)
                 (stringp database)
                 (cl-every (lambda (v) (and (stringp v) (not (string-blank-p v))))
                           (list conn-id collection id)))
      (user-error "No verified NoSQL document/connection to delete"))
    (dbear-nosql--ensure-writable conn-id)
    (let ((filter (dbear-nosql-result--delete-filter doc id driver)))
      (when (yes-or-no-p (format "Delete document %s from %s / %s.%s? "
                                 id conn-id database collection))
        (unless (and (eq buffer (current-buffer))
                     (= generation dbear-nosql-result--generation)
                     (zerop dbear-nosql-result--pending-deletes)
                     (equal conn-id dbear-nosql-result--connection-id)
                     (eq source (dbear-nosql-result--delete-source conn-id))
                     (equal database dbear-nosql-result--database)
                     (equal collection dbear-nosql-result--collection)
                     (eq doc (dbear-nosql-result--current-document)))
          (user-error "Result or connection changed while confirming delete; aborted"))
        (dbear-nosql--ensure-writable conn-id)
        (cl-incf dbear-nosql-result--pending-deletes)
        ;; The typed delete wrapper cannot release our pending state on errors.
        (condition-case err
            (dbear-core-request
             "nosql_document_delete"
             `((connectionId . ,conn-id) (database . ,database) (collection . ,collection)
               (filter . ,filter) (multi . :false))
             :callback
             (lambda (resp)
               (let* ((data (dbear-nosql--unwrap resp))
                      (deleted (and (listp data)
                                    (or (alist-get 'deletedCount data)
                                        (alist-get 'deleted_count data)
                                        (alist-get 'deleted data)))))
                 (dbear-nosql-result--finish-delete buffer generation (and (eql deleted 1) doc))
                 (if (eql deleted 1)
                     (message "Deleted NoSQL document %s" id)
                   (message "No confirmed single deletion for %s; refresh to verify" id))))
             :error-callback
             (lambda (failure)
               (dbear-nosql-result--finish-delete buffer generation)
               (message "NoSQL delete failed: %s" failure)))
          ((error quit)
           (dbear-nosql-result--finish-delete buffer generation)
           (signal (car err) (cdr err))))))))

(provide 'dbear-nosql-result)

;;; dbear-nosql-result.el ends here
