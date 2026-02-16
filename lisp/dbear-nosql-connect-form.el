;;; dbear-nosql-connect-form.el --- DBear NoSQL Connection Form (widget.el) -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Widget.el-based connection forms for NoSQL databases.
;; Replaces sequential minibuffer prompts with a proper form buffer.
;;
;; Supported: MongoDB, Redis, Neo4j.

;;; Code:

(require 'dbear-widget)
(require 'dbear-faces)

(declare-function dbear-nosql-connect "dbear-nosql")
(declare-function dbear-nosql-connection-id "dbear-nosql")

;;; Driver Definitions

(defconst dbear-nosql-connect-form--driver-defaults
  '(("mongodb" . ((host . "localhost")
                  (port . 27017)
                  (database . "")
                  (user . "")
                  (password . "")))
    ("redis"   . ((host . "localhost")
                  (port . 6379)
                  (password . "")))
    ("neo4j"   . ((host . "localhost")
                  (port . 7687)
                  (user . "neo4j")
                  (password . ""))))
  "Default NoSQL connection parameters per driver.")

(defconst dbear-nosql-connect-form--driver-titles
  '(("mongodb" . "MongoDB Connection")
    ("redis"   . "Redis Connection")
    ("neo4j"   . "Neo4j Connection"))
  "Form title per NoSQL driver.")

;;; Buffer-local State

(defvar-local dbear-nosql-connect-form--driver nil
  "NoSQL driver type for this form buffer.")

;;; Form Creation

(defun dbear-nosql-connect-form-open (driver)
  "Open a widget form for NoSQL DRIVER connection.
DRIVER is one of \"mongodb\", \"redis\", \"neo4j\"."
  (let* ((title (or (cdr (assoc driver dbear-nosql-connect-form--driver-titles))
                    (format "%s Connection" (capitalize driver))))
         (buf-name (format "*DBear: %s*" title)))
    (dbear-widget-form-create
     buf-name title
     (lambda () (dbear-nosql-connect-form--insert-fields driver))
     (lambda (values) (dbear-nosql-connect-form--on-submit driver values))
     #'dbear-nosql-connect-form--on-cancel
     14)
    (setq dbear-nosql-connect-form--driver driver)))

;;; Field Insertion

(defun dbear-nosql-connect-form--insert-fields (driver)
  "Insert form fields for NoSQL DRIVER."
  (pcase driver
    ("mongodb" (dbear-nosql-connect-form--insert-mongodb-fields))
    ("redis"   (dbear-nosql-connect-form--insert-redis-fields))
    ("neo4j"   (dbear-nosql-connect-form--insert-neo4j-fields))
    (_         (dbear-nosql-connect-form--insert-generic-fields driver))))

(defun dbear-nosql-connect-form--insert-mongodb-fields ()
  "Insert MongoDB connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 27017 nil nil 'port)
  (dbear-widget-text-field "Database" "" nil nil 'database)
  (dbear-widget-text-field "User" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-redis-fields ()
  "Insert Redis connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 6379 nil nil 'port)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-neo4j-fields ()
  "Insert Neo4j connection form fields."
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" 7687 nil nil 'port)
  (dbear-widget-text-field "User" "neo4j" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
   (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-nosql-connect-form--insert-generic-fields (driver)
  "Insert generic NoSQL connection form fields for DRIVER."
  (let ((defaults (cdr (assoc driver dbear-nosql-connect-form--driver-defaults))))
    (dbear-widget-text-field "Host" (or (alist-get 'host defaults) "localhost") nil nil 'host)
    (dbear-widget-number-field "Port" (or (alist-get 'port defaults) 0) nil nil 'port)
    (when (assq 'database defaults)
      (dbear-widget-text-field "Database" "" nil nil 'database))
    (when (assq 'user defaults)
      (dbear-widget-text-field "User" (or (alist-get 'user defaults) "") nil nil 'user))
    (dbear-widget-password-field "Password" nil nil 'password)
    (dbear-widget-blank-line)
    (dbear-widget-button-row
     (list "Connect" #'dbear-nosql-connect-form--do-connect 'dbear-form-button-primary)
     (list "Cancel" #'dbear-nosql-connect-form--on-cancel))
    (dbear-widget-blank-line)
    (dbear-widget--insert-label-spacer)
    (insert (propertize "C-c C-c" 'face 'dbear-form-status))
    (insert (propertize " connect  " 'face 'dbear-form-status))
    (insert (propertize "C-c C-k" 'face 'dbear-form-status))
    (insert (propertize " cancel" 'face 'dbear-form-status))
    (insert "\n")))

;;; Actions

(defun dbear-nosql-connect-form--do-connect ()
  "Connect from the NoSQL widget form."
  (interactive)
  (let* ((driver dbear-nosql-connect-form--driver)
         (values (dbear-widget-form-read (current-buffer)))
         (host (or (alist-get 'host values) "localhost"))
         (port (let ((p (alist-get 'port values)))
                 (if (stringp p) (string-to-number p) (or p 0))))
         (database (alist-get 'database values))
         (user (let ((u (alist-get 'user values)))
                 (when (and u (not (string-empty-p u))) u)))
         (password (let ((p (alist-get 'password values)))
                     (when (and p (not (string-empty-p p))) p)))
         (url (dbear-nosql-connect-form--build-url driver host port database))
         (buf (current-buffer)))
    (require 'dbear-nosql)
    (dbear-nosql-connect driver url user password nil
                         (lambda (conn)
                           (message "Connected to %s: %s"
                                    (capitalize driver)
                                    (dbear-nosql-connection-id conn))
                           (when (buffer-live-p buf)
                             (kill-buffer buf))))))

(defun dbear-nosql-connect-form--build-url (driver host port database)
  "Build connection URL for DRIVER from HOST, PORT, DATABASE."
  (pcase driver
    ("mongodb"
     (if (and database (not (string-empty-p database)))
         (format "mongodb://%s:%d/%s" host port database)
       (format "mongodb://%s:%d" host port)))
    ("redis"
     (format "redis://%s:%d" host port))
    ("neo4j"
     (format "bolt://%s:%d" host port))
    (_
     (format "%s://%s:%d" driver host port))))

(defun dbear-nosql-connect-form--on-submit (driver values)
  "Handle form submission for DRIVER with VALUES."
  (ignore driver values)
  (dbear-nosql-connect-form--do-connect))

(defun dbear-nosql-connect-form--on-cancel ()
  "Handle form cancellation."
  (interactive)
  (kill-buffer))

(provide 'dbear-nosql-connect-form)
;;; dbear-nosql-connect-form.el ends here
