;;; dbear-history.el --- Persistent SQL Query History & Explain Diff -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, sql, history

;; This file is part of DBear.

;;; Commentary:
;;
;; Persistent query execution history browser (`M-x dbear-history-open')
;; with filter/search, one-key replay, copy, and bookmark promotion, plus
;; EXPLAIN plan before/after cost comparison helpers.

;;; Code:

(require 'cl-lib)
(require 'subr-x)

(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))
(declare-function dbear-query-execute-sql "dbear-query" (conn-id sql))
(declare-function dbear-bookmarks-add "dbear-bookmarks" (name sql &optional tags description))

(defgroup dbear-history nil
  "Persistent SQL query history settings for DBear."
  :group 'dbear
  :prefix "dbear-history-")

(defcustom dbear-history-file (expand-file-name "~/.dbear/query-history.eld")
  "Path to the persistent DBear SQL query history file."
  :type 'file
  :group 'dbear-history)

(defcustom dbear-history-max-entries 500
  "Maximum number of history entries retained."
  :type 'integer
  :group 'dbear-history)

(defun dbear-history--load ()
  "Load query history plists from `dbear-history-file'."
  (if (file-exists-p dbear-history-file)
      (with-temp-buffer
        (insert-file-contents dbear-history-file)
        (if (zerop (buffer-size)) nil (read (current-buffer))))
    nil))

(defun dbear-history--persist (entries)
  "Write history ENTRIES to `dbear-history-file'."
  (make-directory (file-name-directory dbear-history-file) t)
  (with-temp-file dbear-history-file
    (let ((print-length nil)
          (print-level nil))
      (prin1 entries (current-buffer))
      (insert "\n"))))

(defun dbear-history-record (conn-id sql &optional duration-ms row-count status)
  "Record an executed SQL query on CONN-ID into persistent history."
  (let* ((entries (dbear-history--load))
         (item (list :timestamp (format-time-string "%Y-%m-%d %H:%M:%S")
                     :conn-id (or conn-id "unknown")
                     :sql (string-trim (or sql ""))
                     :duration-ms (or duration-ms 0.0)
                     :rows (or row-count 0)
                     :status (or status 'ok))))
    (setq entries (cons item entries))
    (when (> (length entries) dbear-history-max-entries)
      (setq entries (cl-subseq entries 0 dbear-history-max-entries)))
    (dbear-history--persist entries)
    item))

(defun dbear-history-filter (&optional query conn-id)
  "Return history entries matching substring QUERY and optional CONN-ID."
  (let ((q (and query (downcase query))))
    (cl-remove-if-not
     (lambda (e)
       (and (or (null conn-id) (string-empty-p conn-id)
                (equal (plist-get e :conn-id) conn-id))
            (or (null q) (string-empty-p q)
                (string-match-p (regexp-quote q)
                                (downcase (or (plist-get e :sql) ""))))))
     (dbear-history--load))))

(defun dbear-history-clear ()
  "Clear all persisted DBear SQL query history."
  (interactive)
  (dbear-history--persist nil)
  (message "DBear query history cleared"))

;;; EXPLAIN Plan Before/After Comparison

(defun dbear-history--compare-explain (before after)
  "Compare two EXPLAIN summary plists BEFORE and AFTER.
Each plist accepts `:cost', `:time-ms', `:seq-scans', `:rows'.
Returns a comparison plist with deltas and percentage improvement."
  (let* ((c1 (float (or (plist-get before :cost) 0)))
         (c2 (float (or (plist-get after :cost) 0)))
         (t1 (float (or (plist-get before :time-ms) 0)))
         (t2 (float (or (plist-get after :time-ms) 0)))
         (s1 (or (plist-get before :seq-scans) 0))
         (s2 (or (plist-get after :seq-scans) 0))
         (cost-delta (- c2 c1))
         (cost-pct (if (> c1 0.0) (* 100.0 (/ (- c1 c2) c1)) 0.0))
         (time-pct (if (> t1 0.0) (* 100.0 (/ (- t1 t2) t1)) 0.0)))
    (list :cost-delta cost-delta
          :cost-reduction-pct cost-pct
          :time-delta-ms (- t2 t1)
          :time-reduction-pct time-pct
          :seq-scan-delta (- s2 s1)
          :improved (or (< c2 c1) (< t2 t1) (< s2 s1)))))

;;; Interactive History Browser

(defvar-local dbear-history--entries nil)

(defvar dbear-history-mode-map
  (let ((map (make-sparse-keymap)))
    (define-key map (kbd "RET") #'dbear-history-replay-at-point)
    (define-key map "w" #'dbear-history-copy-at-point)
    (define-key map "b" #'dbear-history-bookmark-at-point)
    (define-key map "g" #'dbear-history-open)
    (define-key map "C" #'dbear-history-clear)
    (define-key map "q" #'quit-window)
    map)
  "Keymap for `dbear-history-mode'.")

(define-derived-mode dbear-history-mode special-mode "DBear-History"
  "Major mode for browsing and replaying DBear SQL query history.")

(defun dbear-history--entry-at-point ()
  "Return the history entry plist on the current line."
  (get-text-property (line-beginning-position) 'dbear-history-entry))

(defun dbear-history-replay-at-point ()
  "Re-execute the SQL history entry at point."
  (interactive)
  (let ((entry (dbear-history--entry-at-point)))
    (unless entry (user-error "No history entry on this line"))
    (require 'dbear-query)
    (dbear-query-execute-sql (plist-get entry :conn-id) (plist-get entry :sql))))

(defun dbear-history-copy-at-point ()
  "Copy the SQL history entry at point to `kill-ring'."
  (interactive)
  (let ((entry (dbear-history--entry-at-point)))
    (unless entry (user-error "No history entry on this line"))
    (kill-new (plist-get entry :sql))
    (message "Copied SQL from history")))

(defun dbear-history-bookmark-at-point (name)
  "Promote the SQL history entry at point into a saved bookmark named NAME."
  (interactive "sBookmark name: ")
  (let ((entry (dbear-history--entry-at-point)))
    (unless entry (user-error "No history entry on this line"))
    (require 'dbear-bookmarks)
    (dbear-bookmarks-add name (plist-get entry :sql) '("from-history"))
    (message "Bookmarked history entry as %s" name)))

;;;###autoload
(defun dbear-history-open (&optional filter)
  "Open the DBear SQL query history browser, optionally filtered by FILTER."
  (interactive)
  (let ((entries (dbear-history-filter filter))
        (buf (get-buffer-create "*DBear History*")))
    (with-current-buffer buf
      (dbear-history-mode)
      (setq dbear-history--entries entries)
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "DBear Query History (%d entries) — RET:replay  w:copy  b:bookmark  q:quit\n\n"
                        (length entries)))
        (dolist (e entries)
          (let* ((start (point))
                 (preview (replace-regexp-in-string "[\n\r\t]+" " " (plist-get e :sql))))
            (insert (format "%s  [%-12s]  %6.1fms  %s\n"
                            (plist-get e :timestamp)
                            (plist-get e :conn-id)
                            (float (or (plist-get e :duration-ms) 0))
                            (truncate-string-to-width preview 90 nil nil "...")))
            (put-text-property start (point) 'dbear-history-entry e))))
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(provide 'dbear-history)
;;; dbear-history.el ends here
