;;; dbear-bookmarks.el --- Persistent SQL Query Bookmarks Library -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, sql, bookmarks

;; This file is part of DBear.

;;; Commentary:
;;
;; Stores reusable SQL queries with names, tags, and descriptions in
;; `~/.dbear/bookmarks.eld' so users can save, search, insert, and delete
;; operational/analytics queries across Emacs sessions.

;;; Code:

(require 'cl-lib)
(require 'subr-x)

(defgroup dbear-bookmarks nil
  "Persistent SQL query bookmarks for DBear."
  :group 'dbear
  :prefix "dbear-bookmarks-")

(defcustom dbear-bookmarks-file (expand-file-name "~/.dbear/bookmarks.eld")
  "Path to the persistent DBear SQL bookmarks file."
  :type 'file
  :group 'dbear-bookmarks)

(defun dbear-bookmarks--load ()
  "Load bookmark plists from `dbear-bookmarks-file'."
  (if (file-exists-p dbear-bookmarks-file)
      (with-temp-buffer
        (insert-file-contents dbear-bookmarks-file)
        (if (zerop (buffer-size))
            nil
          (read (current-buffer))))
    nil))

(defun dbear-bookmarks--persist (entries)
  "Write bookmark ENTRIES list to `dbear-bookmarks-file'."
  (make-directory (file-name-directory dbear-bookmarks-file) t)
  (with-temp-file dbear-bookmarks-file
    (let ((print-length nil)
          (print-level nil))
      (prin1 entries (current-buffer))
      (insert "\n"))))

(defun dbear-bookmarks-add (name sql &optional tags description)
  "Save or update SQL bookmark NAME with optional TAGS list and DESCRIPTION."
  (let* ((entries (cl-remove-if (lambda (e) (equal (plist-get e :name) name))
                                (dbear-bookmarks--load)))
         (item (list :name name
                     :sql sql
                     :tags (or tags nil)
                     :description (or description "")
                     :updated-at (format-time-string "%Y-%m-%dT%H:%M:%S%z"))))
    (setq entries (cons item entries))
    (dbear-bookmarks--persist entries)
    item))

(defun dbear-bookmarks-get (name)
  "Retrieve bookmark plist by NAME, or nil."
  (cl-find-if (lambda (e) (equal (plist-get e :name) name))
              (dbear-bookmarks--load)))

(defun dbear-bookmarks-remove (name)
  "Remove bookmark NAME from storage."
  (let ((entries (cl-remove-if (lambda (e) (equal (plist-get e :name) name))
                               (dbear-bookmarks--load))))
    (dbear-bookmarks--persist entries)
    entries))

(defun dbear-bookmarks-search (&optional tag)
  "Return all bookmarks, optionally filtered to those containing TAG."
  (let ((entries (dbear-bookmarks--load)))
    (if (and tag (not (string-empty-p tag)))
        (cl-remove-if-not (lambda (e) (member tag (plist-get e :tags))) entries)
      entries)))

;;;###autoload
(defun dbear-bookmark-save (name tags description)
  "Save the current region (or entire buffer) as a named SQL bookmark."
  (interactive
   (list (read-string "Bookmark name: ")
         (split-string (read-string "Tags (comma-separated, optional): ") "," t "[ \t]+")
         (read-string "Description (optional): ")))
  (let ((sql (string-trim
              (if (use-region-p)
                  (buffer-substring-no-properties (region-beginning) (region-end))
                (buffer-substring-no-properties (point-min) (point-max))))))
    (when (string-empty-p sql)
      (user-error "Cannot save an empty SQL bookmark"))
    (dbear-bookmarks-add name sql tags description)
    (message "Saved SQL bookmark: %s" name)))

;;;###autoload
(defun dbear-bookmark-insert ()
  "Search and insert a saved SQL bookmark at point."
  (interactive)
  (let ((entries (dbear-bookmarks--load)))
    (when (null entries)
      (user-error "No SQL bookmarks saved yet (use M-x dbear-bookmark-save)"))
    (let* ((choices (mapcar (lambda (e)
                              (let ((tags (plist-get e :tags)))
                                (cons (if tags
                                          (format "%s [%s]" (plist-get e :name)
                                                  (string-join tags ","))
                                        (plist-get e :name))
                                      e)))
                            entries))
           (picked (completing-read "Insert SQL bookmark: " (mapcar #'car choices) nil t))
           (entry (cdr (assoc picked choices))))
      (when entry
        (insert (plist-get entry :sql))))))

;;;###autoload
(defun dbear-bookmark-delete ()
  "Delete a saved SQL bookmark."
  (interactive)
  (let* ((entries (dbear-bookmarks--load))
         (names (mapcar (lambda (e) (plist-get e :name)) entries)))
    (when (null names)
      (user-error "No SQL bookmarks to delete"))
    (let ((choice (completing-read "Delete SQL bookmark: " names nil t)))
      (dbear-bookmarks-remove choice)
      (message "Deleted SQL bookmark: %s" choice))))

(provide 'dbear-bookmarks)
;;; dbear-bookmarks.el ends here
