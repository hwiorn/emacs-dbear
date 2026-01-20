;;; dbear-connect.el --- DBear Connection Wizard -*- lexical-binding: t; -*-

;; Copyright (C) 2026  Tim Lee

;; Author: Tim Lee <tim.lee@example.com>
;; Keywords: db, tools, ui, transient

;; This file is not part of GNU Emacs.

;;; Commentary:
;;
;; This file implements a database connection wizard using transient.el.
;;

;;; Code:

(require 'transient)
(require 'dbear-eieio) ; Our EIEIO classes

;; ---------------------------------------------------------------------
;; 1. Helper function to create/update a connection object
;; ---------------------------------------------------------------------

(defvar dbear-connections-list nil
  "A list of active DBear connection objects.")

(defun dbear--create-or-update-connection (type host port database user password &rest props)
  "Create or update a `dbear-connection' object with the given parameters."
  (let* ((conn-id (format "%s-%s-%s" type host database))
         (existing-conn (cl-find conn-id dbear-connections-list :key (lambda (c) (eieio-oref c id))))
         (connection (if existing-conn
                         existing-conn
                       (make-instance 'dbear-connection :id conn-id :name (format "%s (%s)" database host)))))
    (setf (eieio-oref connection driver) type)
    ;; In a real implementation, these would be stored in a config slot
    ;; For simplicity, we'll just store them as properties for now
    (cl-loop for (key val) on props by 'cddr
             do (setf (eieio-oref connection key) val))
    (unless existing-conn
      (setq dbear-connections-list (cons connection dbear-connections-list)))
    connection))

;; ---------------------------------------------------------------------
;; 2. Define transient prefix commands for connection wizard
;; ---------------------------------------------------------------------

(transient-define-prefix dbear-connect ()
  "Database connection wizard for DBear."
  ["Connection Type"
   ("p" "PostgreSQL" dbear-connect-postgresql)
   ("m" "MySQL" dbear-connect-mysql)
   ("s" "SQLite" dbear-connect-sqlite)]
  ["Actions"
   ("c" "Connect" dbear-do-connect)
   ("t" "Test" dbear-test-connection)])

;; ---------------------------------------------------------------------
;; 3. Define sub-transients for specific database types
;; ---------------------------------------------------------------------

(transient-define-prefix dbear-connect-postgresql ()
  "PostgreSQL connection options."
  :transient-args '(("host" . "localhost")
                    ("port" . "5432")
                    ("database" . "postgres")
                    ("user" . "postgres")
                    ("password" . ""))
  ["Server"
   ("h" "Host" "--host=" :action (lambda (arg) (transient-set-arg 'host (read-string "Host: " arg))))
   ("p" "Port" "--port=" :action (lambda (arg) (transient-set-arg 'port (read-string "Port: " arg))))
   ("d" "Database" "--database=" :action (lambda (arg) (transient-set-arg 'database (read-string "Database: " arg))))]
  ["Authentication"
   ("u" "User" "--user=" :action (lambda (arg) (transient-set-arg 'user (read-string "User: " arg))))
   ("P" "Password" "--password=" :action (lambda (arg) (transient-set-arg 'password (read-string "Password: " arg) t)))] ; t for sensitive input
  ["Actions"
   ("c" "Connect" dbear-do-connect)
   ("t" "Test" dbear-test-connection)])

(transient-define-prefix dbear-connect-mysql ()
  "MySQL connection options."
  :transient-args '(("host" . "localhost")
                    ("port" . "3306")
                    ("database" . "mysql")
                    ("user" . "root")
                    ("password" . ""))
  ["Server"
   ("h" "Host" "--host=" :action (lambda (arg) (transient-set-arg 'host (read-string "Host: " arg))))
   ("p" "Port" "--port=" :action (lambda (arg) (transient-set-arg 'port (read-string "Port: " arg))))
   ("d" "Database" "--database=" :action (lambda (arg) (transient-set-arg 'database (read-string "Database: " arg))))]
  ["Authentication"
   ("u" "User" "--user=" :action (lambda (arg) (transient-set-arg 'user (read-string "User: " arg))))
   ("P" "Password" "--password=" :action (lambda (arg) (transient-set-arg 'password (read-string "Password: " arg) t)))]
  ["Actions"
   ("c" "Connect" dbear-do-connect)
   ("t" "Test" dbear-test-connection)])

(transient-define-prefix dbear-connect-sqlite ()
  "SQLite connection options."
  :transient-args '(("path" . ":memory:"))
  ["Database"
   ("f" "File Path" "--file=" :action (lambda (arg) (transient-set-arg 'path (read-file-name "SQLite Database File: " nil nil nil arg))))]
  ["Actions"
   ("c" "Connect" dbear-do-connect)
   ("t" "Test" dbear-test-connection)])

;; ---------------------------------------------------------------------
;; 4. Implement suffix commands
;; ---------------------------------------------------------------------

(transient-define-suffix dbear-do-connect ()
  "Connect to the database using the current transient arguments."
  (interactive)
  (let* ((args (transient-args 'dbear-connect-postgresql)) ; Use the current transient's args
         (type (cond ((transient-current-prefix-key-p 'dbear-connect-postgresql) "postgresql")
                     ((transient-current-prefix-key-p 'dbear-connect-mysql) "mysql")
                     ((transient-current-prefix-key-p 'dbear-connect-sqlite) "sqlite")
                     (t (error "Unknown connection type"))))
         (host (cdr (assoc 'host args)))
         (port (cdr (assoc 'port args)))
         (database (cdr (assoc 'database args)))
         (user (cdr (assoc 'user args)))
         (password (cdr (assoc 'password args)))
         (path (cdr (assoc 'path args)))
         (connection nil))

    (cond
     ((string= type "sqlite")
      (setq connection (dbear--create-or-update-connection type nil nil path nil nil :path path)))
     (t
      (setq connection (dbear--create-or-update-connection type host port database user password
                                                          :host host :port port :database database :user user :password password))))

    (message "Connecting to %s: %S" type connection)
    ;; In a real implementation, this would initiate the actual connection
    ;; and update the connection object's state.
    (transient-quit)))

(transient-define-suffix dbear-test-connection ()
  "Test the database connection using the current transient arguments."
  (interactive)
  (let* ((args (transient-args 'dbear-connect-postgresql)) ; Use the current transient's args
         (type (cond ((transient-current-prefix-key-p 'dbear-connect-postgresql) "postgresql")
                     ((transient-current-prefix-key-p 'dbear-connect-mysql) "mysql")
                     ((transient-current-prefix-key-p 'dbear-connect-sqlite) "sqlite")
                     (t (error "Unknown connection type"))))
         (host (cdr (assoc 'host args)))
         (port (cdr (assoc 'port args)))
         (database (cdr (assoc 'database args)))
         (user (cdr (assoc 'user args)))
         (password (cdr (assoc 'password args)))
         (path (cdr (assoc 'path args))))

    (message "Testing connection to %s: Host=%s, Port=%s, DB=%s, User=%s, Path=%s"
             type host port database user path)
    ;; In a real implementation, this would send a test connection request
    ;; to the Rust core and display the result.
    (transient-quit)))

(provide 'dbear-connect)
;;; dbear-connect.el ends here
