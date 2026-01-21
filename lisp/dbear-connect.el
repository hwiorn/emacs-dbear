;;; dbear-connect.el --- DBear Connection Wizard -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Code:

(require 'transient)
(require 'dbear-core)
(require 'dbear-faces)

(declare-function dbear-session-connect "dbear-session")
(declare-function dbear-session-disconnect "dbear-session")
(declare-function dbear-session-request "dbear-session")

(defgroup dbear-connect nil
  "DBear connection settings."
  :group 'dbear
  :prefix "dbear-connect-")

(defvar dbear-connect--current-params nil
  "Current connection parameters being edited.")

(defvar dbear-connect--active-connections (make-hash-table :test 'equal)
  "Hash table of active connections: id -> connection-info.")

(defvar dbear-connect--saved-connections-cache nil
  "Cache of saved connections from Rust backend.")

;;; Transient Infixes

(defclass dbear-connect--option (transient-option)
  ((always-read :initform t)))

(cl-defmethod transient-init-value ((obj dbear-connect--option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--\\|=$" "" arg))))
    (oset obj value (alist-get key dbear-connect--current-params))))

(cl-defmethod transient-infix-read ((obj dbear-connect--option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--\\|=$" "" arg)))
         (prompt (format "%s: " (capitalize (symbol-name key))))
         (default (alist-get key dbear-connect--current-params)))
    (if (eq key 'password)
        (read-passwd prompt)
      (read-string prompt (when default (format "%s" default))))))

(cl-defmethod transient-infix-set ((obj dbear-connect--option) value)
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--\\|=$" "" arg))))
    (setf (alist-get key dbear-connect--current-params) value)
    (oset obj value value)))

(cl-defmethod transient-format-value ((obj dbear-connect--option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--\\|=$" "" arg)))
         (value (oref obj value)))
    (if value
        (if (eq key 'password)
            (propertize "********" 'face 'transient-value)
          (propertize (format "%s" value) 'face 'transient-value))
      (propertize "unset" 'face 'transient-inactive-value))))

;;; Transient Definitions

(transient-define-prefix dbear-connect ()
  "DBear database connection wizard."
  :value (lambda () dbear-connect--current-params)
  ["Database Type"
   ("p" "PostgreSQL" dbear-connect-postgresql)
   ("m" "MySQL/MariaDB" dbear-connect-mysql)
   ("s" "SQLite" dbear-connect-sqlite)]
  ["Saved Connections"
   :if (lambda () dbear-connect--saved-connections-cache)
   :class transient-row
   ("1" dbear-connect--saved-1 :if (lambda () (nth 0 dbear-connect--saved-connections-cache)))
   ("2" dbear-connect--saved-2 :if (lambda () (nth 1 dbear-connect--saved-connections-cache)))
   ("3" dbear-connect--saved-3 :if (lambda () (nth 2 dbear-connect--saved-connections-cache)))]
  ["Actions"
   ("r" "Refresh Saved" dbear-connect-refresh-saved)
   ("q" "Quit" transient-quit-one)]
  (interactive)
  (dbear-connect--load-saved-connections)
  (transient-setup 'dbear-connect))

(defun dbear-connect--load-saved-connections ()
  "Load saved connections from Rust backend."
  (dbear-core-list-saved-connections
   :callback (lambda (response)
               (let ((data (alist-get 'data response)))
                 (setq dbear-connect--saved-connections-cache
                       (alist-get 'connections data))))
   :error-callback (lambda (err)
                     (message "Failed to load saved connections: %s" err))))

(defun dbear-connect--format-saved-entry (entry)
  "Format saved connection ENTRY for display."
  (format "%s: %s" 
          (upcase (or (alist-get 'driver entry) "?"))
          (or (alist-get 'name entry) "?")))

(transient-define-suffix dbear-connect--saved-1 ()
  :description (lambda ()
                 (when-let ((entry (nth 0 dbear-connect--saved-connections-cache)))
                   (dbear-connect--format-saved-entry entry)))
  (interactive)
  (dbear-connect--use-saved 0))

(transient-define-suffix dbear-connect--saved-2 ()
  :description (lambda ()
                 (when-let ((entry (nth 1 dbear-connect--saved-connections-cache)))
                   (dbear-connect--format-saved-entry entry)))
  (interactive)
  (dbear-connect--use-saved 1))

(transient-define-suffix dbear-connect--saved-3 ()
  :description (lambda ()
                 (when-let ((entry (nth 2 dbear-connect--saved-connections-cache)))
                   (dbear-connect--format-saved-entry entry)))
  (interactive)
  (dbear-connect--use-saved 2))

(defun dbear-connect--use-saved (index)
  "Use saved connection at INDEX."
  (when-let ((entry (nth index dbear-connect--saved-connections-cache)))
    (let ((id (alist-get 'id entry)))
      (dbear-core-get-saved-connection
       id
       :callback (lambda (response)
                   (let ((data (alist-get 'data response)))
                     (setq dbear-connect--current-params
                           `((driver . ,(alist-get 'driver data))
                             (host . ,(alist-get 'host data))
                             (port . ,(alist-get 'port data))
                             (database . ,(alist-get 'database data))
                             (user . ,(alist-get 'user data))))
                     (when (alist-get 'has_password data)
                       (dbear-connect--do-connect-with-saved-password id))))
       :error-callback (lambda (err)
                         (message "Failed to load connection: %s" err))))))

(defun dbear-connect--do-connect-with-saved-password (saved-id)
  "Connect using saved connection SAVED-ID (password stored in Rust)."
  (let* ((params dbear-connect--current-params)
         (driver (alist-get 'driver params))
         (database (alist-get 'database params)))
    (message "Connecting to %s..." database)
    (dbear-core-request
     "connect"
     `((id . ,saved-id)
       (driver . ,driver)
       (host . ,(alist-get 'host params))
       (port . ,(alist-get 'port params))
       (database . ,database)
       (user . ,(alist-get 'user params)))
     :callback (lambda (response)
                 (let ((data (alist-get 'data response)))
                   (puthash saved-id data dbear-connect--active-connections)
                   (message "Connected to %s" database)
                   (require 'dbear-browser)
                   (dbear-browser-open saved-id)))
     :error-callback (lambda (err)
                       (message "Connection failed: %s" err)))))

(transient-define-suffix dbear-connect-refresh-saved ()
  "Refresh saved connections from backend."
  :transient t
  (interactive)
  (dbear-connect--load-saved-connections)
  (message "Refreshing saved connections..."))

;;; PostgreSQL

(transient-define-prefix dbear-connect-postgresql ()
  "PostgreSQL connection options."
  :value (lambda ()
           (unless dbear-connect--current-params
             (setq dbear-connect--current-params
                   '((driver . "postgresql")
                     (name . "")
                     (host . "localhost")
                     (port . 5432)
                     (database . "postgres")
                     (user . "postgres"))))
           (setf (alist-get 'driver dbear-connect--current-params) "postgresql")
           dbear-connect--current-params)
  ["PostgreSQL Connection"
   ("n" "Name" "--name=" :class dbear-connect--option)
   ("h" "Host" "--host=" :class dbear-connect--option)
   ("P" "Port" "--port=" :class dbear-connect--option)
   ("d" "Database" "--database=" :class dbear-connect--option)
   ("u" "User" "--user=" :class dbear-connect--option)
   ("p" "Password" "--password=" :class dbear-connect--option)]
  ["Options"
   ("s" "Save password" "--save-password" :class transient-switch)]
  ["Actions"
   ("c" "Connect" dbear-connect--do-connect)
   ("t" "Test Connection" dbear-connect--test-connection)
   ("q" "Back" transient-quit-one)])

;;; MySQL

(transient-define-prefix dbear-connect-mysql ()
  "MySQL/MariaDB connection options."
  :value (lambda ()
           (unless dbear-connect--current-params
             (setq dbear-connect--current-params
                   '((driver . "mysql")
                     (name . "")
                     (host . "localhost")
                     (port . 3306)
                     (database . "mysql")
                     (user . "root"))))
           (setf (alist-get 'driver dbear-connect--current-params) "mysql")
           dbear-connect--current-params)
  ["MySQL Connection"
   ("n" "Name" "--name=" :class dbear-connect--option)
   ("h" "Host" "--host=" :class dbear-connect--option)
   ("P" "Port" "--port=" :class dbear-connect--option)
   ("d" "Database" "--database=" :class dbear-connect--option)
   ("u" "User" "--user=" :class dbear-connect--option)
   ("p" "Password" "--password=" :class dbear-connect--option)]
  ["Options"
   ("s" "Save password" "--save-password" :class transient-switch)]
  ["Actions"
   ("c" "Connect" dbear-connect--do-connect)
   ("t" "Test Connection" dbear-connect--test-connection)
   ("q" "Back" transient-quit-one)])

;;; SQLite

(transient-define-prefix dbear-connect-sqlite ()
  "SQLite connection options."
  :value (lambda ()
           (unless dbear-connect--current-params
             (setq dbear-connect--current-params
                   '((driver . "sqlite")
                     (name . "")
                     (database . ":memory:"))))
           (setf (alist-get 'driver dbear-connect--current-params) "sqlite")
           dbear-connect--current-params)
  ["SQLite Connection"
   ("n" "Name" "--name=" :class dbear-connect--option)
   ("f" "Database File" "--database=" :class dbear-connect--option
    :reader (lambda (_prompt _initial _history)
              (read-file-name "SQLite database: " nil nil nil
                              (alist-get 'database dbear-connect--current-params))))]
  ["Actions"
   ("c" "Connect" dbear-connect--do-connect)
   ("t" "Test Connection" dbear-connect--test-connection)
   ("q" "Back" transient-quit-one)])

;;; Connection Actions

(defun dbear-connect--generate-id ()
  "Generate a unique connection ID."
  (format "conn-%s-%04x"
          (format-time-string "%Y%m%d%H%M%S")
          (random #xffff)))

(defun dbear-connect--build-jdbc-url (driver host port database)
  "Build JDBC URL from DRIVER, HOST, PORT, DATABASE."
  (pcase driver
    ("postgresql" (format "jdbc:postgresql://%s:%s/%s" host (or port 5432) database))
    ("mysql" (format "jdbc:mysql://%s:%s/%s" host (or port 3306) database))
    ("sqlite" (format "jdbc:sqlite:%s" database))
    (_ (format "%s://%s:%s/%s" driver host port database))))

(transient-define-suffix dbear-connect--do-connect ()
  "Connect to the database."
  :transient nil
  (interactive)
  (let* ((args (transient-args transient-current-command))
         (save-password (member "--save-password" args))
         (params dbear-connect--current-params)
         (driver (alist-get 'driver params))
         (name (alist-get 'name params))
         (host (alist-get 'host params))
         (port (alist-get 'port params))
         (database (alist-get 'database params))
         (user (alist-get 'user params))
         (password (alist-get 'password params))
         (conn-id (dbear-connect--generate-id))
         (url (dbear-connect--build-jdbc-url driver host port database))
         (display-name (if (and name (not (string-empty-p name)))
                           name
                         (or database conn-id))))
    (message "Connecting to %s..." display-name)
    (dbear-core-connect
     :id conn-id
     :driver driver
     :host host
     :port (when port (if (stringp port) (string-to-number port) port))
     :database database
     :user user
     :password password
     :save-password save-password
     :callback (lambda (response)
                 (let ((data (alist-get 'data response)))
                   (puthash conn-id
                            `((name . ,display-name)
                              (driver . ,driver)
                              (host . ,host)
                              (port . ,port)
                              (database . ,database)
                              (user . ,user)
                              (url . ,url)
                              ,@data)
                            dbear-connect--active-connections)
                   (message "Connected to %s" display-name)
                   (require 'dbear-browser)
                   (dbear-browser-open conn-id)))
     :error-callback (lambda (err)
                       (message "Connection failed: %s" err)))))

(transient-define-suffix dbear-connect--test-connection ()
  "Test the database connection."
  :transient t
  (interactive)
  (let* ((params dbear-connect--current-params)
         (driver (alist-get 'driver params))
         (host (alist-get 'host params))
         (port (alist-get 'port params))
         (database (alist-get 'database params))
         (user (alist-get 'user params))
         (password (alist-get 'password params)))
    (message "Testing connection to %s..." database)
    (dbear-core-test-connection
     :driver driver
     :host host
     :port (when port (if (stringp port) (string-to-number port) port))
     :database database
     :user user
     :password password
     :callback (lambda (response)
                 (message "✓ Connection successful!"))
     :error-callback (lambda (err)
                       (message "✗ Connection failed: %s" err)))))

;;; Public API

(defun dbear-connect-get-active (conn-id)
  "Get active connection info for CONN-ID."
  (gethash conn-id dbear-connect--active-connections))

(defun dbear-connect-list-active ()
  "Return list of active connection IDs."
  (let (ids)
    (maphash (lambda (k _v) (push k ids)) dbear-connect--active-connections)
    ids))

(defun dbear-connect-disconnect (conn-id)
  "Disconnect connection CONN-ID."
  (interactive
   (list (completing-read "Disconnect: " (dbear-connect-list-active) nil t)))
  (dbear-core-disconnect
   conn-id
   :callback (lambda (_response)
               (remhash conn-id dbear-connect--active-connections)
               (message "Disconnected: %s" conn-id))
   :error-callback (lambda (err)
                     (message "Disconnect failed: %s" err))))

(defun dbear-connect-from-saved (saved-id)
  "Connect using saved connection SAVED-ID."
  (interactive
   (list (completing-read "Connect saved: "
                          (mapcar (lambda (c) (alist-get 'id c))
                                  dbear-connect--saved-connections-cache)
                          nil t)))
  (dbear-core-get-saved-connection
   saved-id
   :callback (lambda (response)
               (let* ((data (alist-get 'data response))
                      (driver (alist-get 'driver data))
                      (host (alist-get 'host data))
                      (port (alist-get 'port data))
                      (database (alist-get 'database data))
                      (user (alist-get 'user data)))
                 (setq dbear-connect--current-params
                       `((driver . ,driver)
                         (host . ,host)
                         (port . ,port)
                         (database . ,database)
                         (user . ,user)))
                 (let ((password (read-passwd (format "Password for %s@%s: " user host))))
                   (dbear-core-connect
                    :id saved-id
                    :driver driver
                    :host host
                    :port port
                    :database database
                    :user user
                    :password password
                    :callback (lambda (resp)
                                (let ((conn-data (alist-get 'data resp)))
                                  (puthash saved-id conn-data dbear-connect--active-connections)
                                  (message "Connected to %s" database)
                                  (require 'dbear-browser)
                                  (dbear-browser-open saved-id)))
                    :error-callback (lambda (err)
                                      (message "Connection failed: %s" err))))))
   :error-callback (lambda (err)
                     (message "Failed to load saved connection: %s" err))))

(provide 'dbear-connect)
;;; dbear-connect.el ends here
