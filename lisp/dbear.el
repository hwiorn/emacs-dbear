;;; dbear.el --- Database manager for Emacs -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team
;; Author: DBear Team
;; Version: 0.1.0
;; Package-Requires: ((emacs "29.1") (magit-section "3.3.0") (transient "0.5.0"))
;; Keywords: database, tools
;; URL: https://github.com/dbear/emacs-dbear

;;; Commentary:
;; DBear is a modern database management tool for Emacs.

;;; Code:

(require 'eieio)
(require 'cl-lib)

(defgroup dbear nil
  "Database manager for Emacs."
  :group 'tools
  :prefix "dbear-")

(defcustom dbear-master-key nil
  "Master key for encrypting database credentials.
If nil, user will be prompted on first use."
  :type '(choice (const :tag "Prompt" nil)
                 (string :tag "Key"))
  :group 'dbear)

(defcustom dbear-core-path nil
  "Path to the dbear-core binary."
  :type '(choice (const :tag "Auto-detect" nil)
                 (file :tag "Path"))
  :group 'dbear)

(defvar dbear--process nil)
(defvar dbear--connections (make-hash-table :test 'equal))

(defclass dbear-driver ()
  ((id :initarg :id :type string)
   (name :initarg :name :type string)
   (icon :initarg :icon :type (or null string) :initform nil)
   (default-port :initarg :default-port :type (or null integer) :initform nil)
   (url-template :initarg :url-template :type string)))

(defclass dbear-connection ()
  ((id :initarg :id :type string)
   (name :initarg :name :type string)
   (driver :initarg :driver :type dbear-driver)
   (host :initarg :host :type (or null string) :initform nil)
   (port :initarg :port :type (or null integer) :initform nil)
   (database :initarg :database :type string)
   (user :initarg :user :type (or null string) :initform nil)
   (state :initarg :state :initform 'disconnected)))

(defclass dbear-database ()
  ((name :initarg :name :type string)
   (schemas :initarg :schemas :type list :initform nil)))

(defclass dbear-schema ()
  ((name :initarg :name :type string)
   (tables :initarg :tables :type list :initform nil)
   (views :initarg :views :type list :initform nil)
   (procedures :initarg :procedures :type list :initform nil)))

(defclass dbear-table ()
  ((name :initarg :name :type string)
   (columns :initarg :columns :type list :initform nil)
   (indexes :initarg :indexes :type list :initform nil)
   (constraints :initarg :constraints :type list :initform nil)))

(defclass dbear-column ()
  ((name :initarg :name :type string)
   (type :initarg :type :type string)
   (nullable :initarg :nullable :type boolean :initform t)
   (primary-key :initarg :primary-key :type boolean :initform nil)))

(defvar dbear--drivers
  (list
   (dbear-driver :id "postgresql"
                 :name "PostgreSQL"
                 :icon "postgresql"
                 :default-port 5432
                 :url-template "jdbc:postgresql://{host}:{port}/{database}")
   (dbear-driver :id "mysql"
                 :name "MySQL"
                 :icon "mysql"
                 :default-port 3306
                 :url-template "jdbc:mysql://{host}:{port}/{database}")
   (dbear-driver :id "sqlite"
                 :name "SQLite"
                 :icon "sqlite"
                 :default-port nil
                 :url-template "jdbc:sqlite:{database}")))

(defun dbear-get-driver (id)
  "Get driver by ID."
  (cl-find id dbear--drivers :key (lambda (d) (oref d id)) :test #'equal))

(defun dbear--get-master-key ()
  "Get or prompt for master key."
  (or dbear-master-key
      (let ((key (read-passwd "DBear master key: ")))
        (when (string-empty-p key)
          (user-error "Master key cannot be empty"))
        (when (y-or-n-p "Save key for this session? ")
          (setq dbear-master-key key))
        key)))

(defun dbear-connection-create (&rest args)
  "Create a new connection with ARGS."
  (apply #'make-instance 'dbear-connection args))

(defun dbear-connection-p (obj)
  "Return t if OBJ is a dbear-connection."
  (cl-typep obj 'dbear-connection))

;;;###autoload
(defun dbear ()
  "Open DBear database manager."
  (interactive)
  (require 'dbear-tree)
  (dbear-tree-open))

(provide 'dbear)
;;; dbear.el ends here
