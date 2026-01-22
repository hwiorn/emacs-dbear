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

(defvar dbear-connect--ssh-params nil
  "Current SSH tunnel parameters being edited.")

(defvar dbear-connect--ssh-jump-hosts nil
  "List of jump hosts for multi-hop SSH tunneling.
Each element is an alist with keys: host, port, user, auth-type, password, private-key-path, passphrase.")

(defvar dbear-connect--active-connections (make-hash-table :test 'equal)
  "Hash table of active connections: id -> connection-info.")

(defvar dbear-connect--saved-connections-cache nil
  "Cache of saved connections from Rust backend.")

(defvar dbear-connect--drivers-cache nil
  "Cache of available drivers from Rust backend.")

(defun dbear-connect--load-drivers ()
  "Load available drivers from Rust backend."
  (dbear-core-list-drivers
   :callback (lambda (response)
               (let ((data (alist-get 'data response)))
                 (setq dbear-connect--drivers-cache
                       (alist-get 'drivers data))))
   :error-callback (lambda (err)
                     (message "Failed to load drivers: %s" err))))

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
   ("s" "SQLite" dbear-connect-sqlite)
   ("o" "Other..." dbear-connect-select-driver)]
  ["Saved Connections"
   :if (lambda () dbear-connect--saved-connections-cache)
   :class transient-row
   ("1" dbear-connect--saved-1 :if (lambda () (nth 0 dbear-connect--saved-connections-cache)))
   ("2" dbear-connect--saved-2 :if (lambda () (nth 1 dbear-connect--saved-connections-cache)))
   ("3" dbear-connect--saved-3 :if (lambda () (nth 2 dbear-connect--saved-connections-cache)))]
  ["Actions"
   ("e" "Edit Connection" dbear-connect-edit)
   ("r" "Refresh" dbear-connect-refresh-all)
   ("q" "Quit" transient-quit-one)]
  (interactive)
  (dbear-connect--load-saved-connections)
  (dbear-connect--load-drivers)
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

(transient-define-suffix dbear-connect-refresh-all ()
  "Refresh saved connections and drivers from backend."
  :transient t
  (interactive)
  (dbear-connect--load-saved-connections)
  (dbear-connect--load-drivers)
  (message "Refreshing..."))

(transient-define-suffix dbear-connect-edit ()
  "Edit an existing saved or active connection."
  :transient nil
  (interactive)
  (let* ((saved (mapcar (lambda (c)
                          (cons (format "[saved] %s (%s)"
                                        (alist-get 'name c)
                                        (upcase (alist-get 'driver c)))
                                (cons 'saved (alist-get 'id c))))
                        (or dbear-connect--saved-connections-cache '())))
         (active (let (result)
                   (maphash (lambda (id info)
                              (push (cons (format "[active] %s (%s)"
                                                  (or (alist-get 'name info) id)
                                                  (upcase (or (alist-get 'driver info) "?")))
                                          (cons 'active id))
                                    result))
                            dbear-connect--active-connections)
                   result))
         (all-connections (append saved active)))
    (if (null all-connections)
        (message "No connections to edit. Create a new connection first.")
      (let* ((selection (completing-read "Edit connection: " all-connections nil t))
             (conn-data (cdr (assoc selection all-connections)))
             (conn-type (car conn-data))
             (conn-id (cdr conn-data)))
        (pcase conn-type
          ('saved (dbear-connect--edit-saved-connection conn-id))
          ('active (dbear-connect--edit-active-connection conn-id)))))))

(defun dbear-connect--edit-saved-connection (conn-id)
  "Edit saved connection CONN-ID."
  (dbear-core-get-saved-connection
   conn-id
   :callback (lambda (response)
               (let* ((data (alist-get 'data response))
                      (driver (alist-get 'driver data)))
                 (setq dbear-connect--current-params
                       `((driver . ,driver)
                         (name . ,(alist-get 'name data))
                         (host . ,(alist-get 'host data))
                         (port . ,(alist-get 'port data))
                         (database . ,(alist-get 'database data))
                         (user . ,(alist-get 'user data))
                         (editing-id . ,conn-id)))
                 (setq dbear-connect--ssh-params nil)
                 (setq dbear-connect--ssh-jump-hosts nil)
                 (pcase driver
                   ("postgresql" (dbear-connect-postgresql))
                   ("mysql" (dbear-connect-mysql))
                   ("sqlite" (dbear-connect-sqlite))
                   (_ (dbear-connect-generic)))))
   :error-callback (lambda (err)
                     (message "Failed to load connection: %s" err))))

(defun dbear-connect--edit-active-connection (conn-id)
  "Edit active connection CONN-ID."
  (let* ((info (gethash conn-id dbear-connect--active-connections))
         (driver (alist-get 'driver info)))
    (setq dbear-connect--current-params
          `((driver . ,driver)
            (name . ,(alist-get 'name info))
            (host . ,(alist-get 'host info))
            (port . ,(alist-get 'port info))
            (database . ,(alist-get 'database info))
            (user . ,(alist-get 'user info))
            (editing-id . ,conn-id)))
    (if (alist-get 'ssh-enabled info)
        (progn
          (setq dbear-connect--ssh-params
                `((enabled . t)
                  (host . ,(alist-get 'ssh-host info))
                  (port . ,(or (alist-get 'ssh-port info) 22))
                  (user . ,(alist-get 'ssh-user info))
                  (auth-type . ,(or (alist-get 'ssh-auth-type info) "password"))))
          (setq dbear-connect--ssh-jump-hosts (alist-get 'ssh-jump-hosts info)))
      (setq dbear-connect--ssh-params nil)
      (setq dbear-connect--ssh-jump-hosts nil))
    (pcase driver
      ("postgresql" (dbear-connect-postgresql))
      ("mysql" (dbear-connect-mysql))
      ("sqlite" (dbear-connect-sqlite))
      (_ (dbear-connect-generic)))))

(transient-define-suffix dbear-connect-select-driver ()
  "Select from available drivers."
  :transient nil
  (interactive)
  (unless dbear-connect--drivers-cache
    (message "Loading drivers...")
    (let ((response (dbear-core-request "list_drivers" nil :sync t)))
      (when (equal (alist-get 'type response) "success")
        (setq dbear-connect--drivers-cache
              (alist-get 'drivers (alist-get 'data response))))))
  (if (not dbear-connect--drivers-cache)
      (message "No drivers available")
    (let* ((driver-names (mapcar (lambda (d)
                                   (cons (format "%s (%s)"
                                                 (alist-get 'name d)
                                                 (alist-get 'id d))
                                         d))
                                 dbear-connect--drivers-cache))
           (selection (completing-read "Select driver: " driver-names nil t))
           (driver (cdr (assoc selection driver-names))))
      (when driver
        (dbear-connect-generic-driver driver)))))

;;; SSH Tunnel Configuration

(defclass dbear-connect--ssh-option (transient-option)
  ((always-read :initform t)))

(cl-defmethod transient-init-value ((obj dbear-connect--ssh-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssh-\\|=$" "" arg))))
    (oset obj value (alist-get key dbear-connect--ssh-params))))

(cl-defmethod transient-infix-read ((obj dbear-connect--ssh-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssh-\\|=$" "" arg)))
         (prompt (format "SSH %s: " (capitalize (symbol-name key))))
         (default (alist-get key dbear-connect--ssh-params)))
    (pcase key
      ('password (read-passwd prompt))
      ('passphrase (read-passwd prompt))
      ('private-key-path
       (read-file-name "SSH private key: " "~/.ssh/" nil nil
                       (or default "id_rsa")))
      ('auth-type
       (completing-read prompt '("password" "public-key" "agent") nil t
                        (or default "password")))
      (_ (read-string prompt (when default (format "%s" default)))))))

(cl-defmethod transient-infix-set ((obj dbear-connect--ssh-option) value)
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssh-\\|=$" "" arg))))
    (setf (alist-get key dbear-connect--ssh-params) value)
    (oset obj value value)))

(cl-defmethod transient-format-value ((obj dbear-connect--ssh-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssh-\\|=$" "" arg)))
         (value (oref obj value)))
    (if value
        (pcase key
          ((or 'password 'passphrase)
           (propertize "********" 'face 'transient-value))
          ('private-key-path
           (propertize (abbreviate-file-name value) 'face 'transient-value))
          (_ (propertize (format "%s" value) 'face 'transient-value)))
      (propertize "unset" 'face 'transient-inactive-value))))

(transient-define-prefix dbear-connect-ssh ()
  "SSH tunnel configuration."
  :value (lambda ()
           (unless dbear-connect--ssh-params
             (setq dbear-connect--ssh-params
                   '((enabled . nil)
                     (host . "")
                     (port . 22)
                     (user . "")
                     (auth-type . "password"))))
           dbear-connect--ssh-params)
  ["Final SSH Host (closest to database)"
   ("e" "Enable SSH Tunnel" "--ssh-enabled"
    :class transient-switch
    :init-value (lambda (obj)
                  (oset obj value (alist-get 'enabled dbear-connect--ssh-params)))
    :set-value (lambda (_obj value)
                 (setf (alist-get 'enabled dbear-connect--ssh-params) value)))
   ("h" "SSH Host" "--ssh-host=" :class dbear-connect--ssh-option)
   ("P" "SSH Port" "--ssh-port=" :class dbear-connect--ssh-option)
   ("u" "SSH User" "--ssh-user=" :class dbear-connect--ssh-option)]
  ["Final Host Authentication"
   ("a" "Auth Type" "--ssh-auth-type=" :class dbear-connect--ssh-option)
   ("p" "Password" "--ssh-password=" :class dbear-connect--ssh-option
    :if (lambda () (equal (alist-get 'auth-type dbear-connect--ssh-params) "password")))
   ("k" "Private Key" "--ssh-private-key-path=" :class dbear-connect--ssh-option
    :if (lambda () (equal (alist-get 'auth-type dbear-connect--ssh-params) "public-key")))
   ("s" "Passphrase" "--ssh-passphrase=" :class dbear-connect--ssh-option
    :if (lambda () (equal (alist-get 'auth-type dbear-connect--ssh-params) "public-key")))]
  ["Jump Hosts (Multi-hop)"
   ("j" dbear-connect-ssh--jump-hosts-suffix)
   ("+" "Add Jump Host" dbear-connect-ssh--add-jump-host)]
  ["Actions"
   ("RET" "Apply" dbear-connect-ssh--apply)
   ("c" "Clear All" dbear-connect-ssh--clear)
   ("q" "Back" transient-quit-one)])

(transient-define-suffix dbear-connect-ssh--jump-hosts-suffix ()
  "Show jump hosts status."
  :description (lambda ()
                 (let ((count (length dbear-connect--ssh-jump-hosts)))
                   (if (> count 0)
                       (format "Jump Hosts: %d configured" count)
                     "Jump Hosts: none")))
  :transient t
  (interactive)
  (if dbear-connect--ssh-jump-hosts
      (dbear-connect-ssh--list-jump-hosts)
    (message "No jump hosts configured. Press '+' to add one.")))

(transient-define-suffix dbear-connect-ssh--add-jump-host ()
  "Add a new jump host."
  :transient t
  (interactive)
  (let ((host (read-string "Jump host: "))
        (port (read-number "Port: " 22))
        (user (read-string "User: " (user-login-name)))
        (auth-type (completing-read "Auth type: " '("password" "public-key" "agent") nil t "password")))
    (let ((jump `((host . ,host)
                  (port . ,port)
                  (user . ,user)
                  (auth-type . ,auth-type))))
      (pcase auth-type
        ("password"
         (setf (alist-get 'password jump) (read-passwd "Password: ")))
        ("public-key"
         (setf (alist-get 'private-key-path jump)
               (read-file-name "Private key: " "~/.ssh/" nil nil "id_rsa"))
         (let ((passphrase (read-passwd "Passphrase (empty if none): ")))
           (unless (string-empty-p passphrase)
             (setf (alist-get 'passphrase jump) passphrase)))))
      (push jump dbear-connect--ssh-jump-hosts)
      (setq dbear-connect--ssh-jump-hosts (nreverse dbear-connect--ssh-jump-hosts))
      (message "Added jump host: %s@%s:%d (total: %d)"
               user host port (length dbear-connect--ssh-jump-hosts)))))

(defun dbear-connect-ssh--list-jump-hosts ()
  "Display list of configured jump hosts."
  (with-current-buffer (get-buffer-create "*DBear SSH Jump Hosts*")
    (let ((inhibit-read-only t))
      (erase-buffer)
      (insert (propertize "SSH Jump Hosts (Multi-hop)\n\n" 'face 'bold))
      (insert "Connection path:\n")
      (insert "  [Your Machine]\n")
      (cl-loop for jump in dbear-connect--ssh-jump-hosts
               for i from 1
               do (insert (format "    ↓ hop %d\n  [%s@%s:%d]\n"
                                  i
                                  (alist-get 'user jump)
                                  (alist-get 'host jump)
                                  (alist-get 'port jump))))
      (insert "    ↓ final\n")
      (insert (format "  [%s@%s:%d] (SSH to database network)\n"
                      (or (alist-get 'user dbear-connect--ssh-params) "?")
                      (or (alist-get 'host dbear-connect--ssh-params) "?")
                      (or (alist-get 'port dbear-connect--ssh-params) 22)))
      (insert "    ↓\n")
      (insert "  [Database]\n\n")
      (insert "Commands:\n")
      (insert "  d - Delete jump host at point\n")
      (insert "  q - Close this buffer\n")
      (goto-char (point-min))
      (special-mode)
      (local-set-key (kbd "d") #'dbear-connect-ssh--delete-jump-host-interactive)
      (local-set-key (kbd "q") #'quit-window))
    (pop-to-buffer (current-buffer))))

(defun dbear-connect-ssh--delete-jump-host-interactive ()
  "Delete a jump host interactively."
  (interactive)
  (if (null dbear-connect--ssh-jump-hosts)
      (message "No jump hosts to delete")
    (let* ((choices (cl-loop for jump in dbear-connect--ssh-jump-hosts
                             for i from 0
                             collect (cons (format "%d: %s@%s:%d"
                                                   (1+ i)
                                                   (alist-get 'user jump)
                                                   (alist-get 'host jump)
                                                   (alist-get 'port jump))
                                           i)))
           (selection (completing-read "Delete jump host: " choices nil t))
           (index (cdr (assoc selection choices))))
      (when index
        (setq dbear-connect--ssh-jump-hosts
              (cl-remove-if (lambda (_) nil)
                            dbear-connect--ssh-jump-hosts
                            :start index :end (1+ index) :count 1))
        (setq dbear-connect--ssh-jump-hosts
              (append (cl-subseq dbear-connect--ssh-jump-hosts 0 index)
                      (cl-subseq dbear-connect--ssh-jump-hosts (1+ index))))
        (message "Deleted jump host %d" (1+ index))
        (dbear-connect-ssh--list-jump-hosts)))))

(transient-define-suffix dbear-connect-ssh--apply ()
  "Apply SSH settings and return to connection wizard."
  :transient nil
  (interactive)
  (let ((jump-count (length dbear-connect--ssh-jump-hosts)))
    (message "SSH tunnel %s"
             (if (alist-get 'enabled dbear-connect--ssh-params)
                 (format "enabled: %s@%s:%s%s"
                         (or (alist-get 'user dbear-connect--ssh-params) "?")
                         (or (alist-get 'host dbear-connect--ssh-params) "?")
                         (or (alist-get 'port dbear-connect--ssh-params) 22)
                         (if (> jump-count 0)
                             (format " (via %d jump host%s)"
                                     jump-count
                                     (if (> jump-count 1) "s" ""))
                           ""))
               "disabled"))))

(transient-define-suffix dbear-connect-ssh--clear ()
  "Clear all SSH settings including jump hosts."
  :transient t
  (interactive)
  (setq dbear-connect--ssh-params
        '((enabled . nil)
          (host . "")
          (port . 22)
          (user . "")
          (auth-type . "password")))
  (setq dbear-connect--ssh-jump-hosts nil)
  (message "SSH settings cleared (including jump hosts)"))

(defun dbear-connect--build-ssh-config ()
  "Build a dbear-ssh-config object from current SSH params."
  (when (and dbear-connect--ssh-params
             (alist-get 'enabled dbear-connect--ssh-params))
    (require 'dbear-eieio)
    (let ((jump-host-objects
           (mapcar (lambda (jump)
                     (dbear-make-ssh-jump-host
                      :host (alist-get 'host jump)
                      :port (let ((p (alist-get 'port jump)))
                              (if (stringp p) (string-to-number p) (or p 22)))
                      :user (alist-get 'user jump)
                      :auth-type (pcase (alist-get 'auth-type jump)
                                   ("public-key" 'public-key)
                                   ("agent" 'agent)
                                   (_ 'password))
                      :password (alist-get 'password jump)
                      :private-key-path (alist-get 'private-key-path jump)
                      :passphrase (alist-get 'passphrase jump)))
                   dbear-connect--ssh-jump-hosts)))
      (dbear-make-ssh-config
       :enabled t
       :host (alist-get 'host dbear-connect--ssh-params)
       :port (let ((p (alist-get 'port dbear-connect--ssh-params)))
               (if (stringp p) (string-to-number p) (or p 22)))
       :user (alist-get 'user dbear-connect--ssh-params)
       :auth-type (pcase (alist-get 'auth-type dbear-connect--ssh-params)
                    ("public-key" 'public-key)
                    ("agent" 'agent)
                    (_ 'password))
       :password (alist-get 'password dbear-connect--ssh-params)
       :private-key-path (alist-get 'private-key-path dbear-connect--ssh-params)
       :passphrase (alist-get 'passphrase dbear-connect--ssh-params)
       :jump-hosts jump-host-objects))))

(defun dbear-connect--ssh-status ()
  "Return SSH tunnel status string for display."
  (if (and dbear-connect--ssh-params
           (alist-get 'enabled dbear-connect--ssh-params))
      (let ((jump-count (length dbear-connect--ssh-jump-hosts)))
        (format "SSH: %s@%s:%s%s"
                (or (alist-get 'user dbear-connect--ssh-params) "?")
                (or (alist-get 'host dbear-connect--ssh-params) "?")
                (or (alist-get 'port dbear-connect--ssh-params) 22)
                (if (> jump-count 0)
                    (format " [%d hop%s]" jump-count (if (> jump-count 1) "s" ""))
                  "")))
    "SSH: disabled"))

(transient-define-suffix dbear-connect--ssh-suffix ()
  "Configure SSH tunnel."
  :description #'dbear-connect--ssh-status
  :transient nil
  (interactive)
  (dbear-connect-ssh))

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
   ("s" "Save password" "--save-password" :class transient-switch)
   ("S" dbear-connect--ssh-suffix)]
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
   ("s" "Save password" "--save-password" :class transient-switch)
   ("S" dbear-connect--ssh-suffix)]
  ["Actions"
   ("c" "Connect" dbear-connect--do-connect)
   ("t" "Test Connection" dbear-connect--test-connection)
   ("q" "Back" transient-quit-one)])

;;; Generic Driver

(defun dbear-connect-generic-driver (driver-info)
  "Open connection dialog for DRIVER-INFO."
  (let* ((driver-id (alist-get 'id driver-info))
         (driver-name (alist-get 'name driver-info))
         (default-port (alist-get 'default_port driver-info))
         (url-template (alist-get 'url_template driver-info)))
    (setq dbear-connect--current-params
          `((driver . ,driver-id)
            (name . "")
            (host . "localhost")
            (port . ,(or default-port 0))
            (database . "")
            (user . "")))
    (dbear-connect-generic)))

(transient-define-prefix dbear-connect-generic ()
  "Generic database connection options."
  :value (lambda () dbear-connect--current-params)
  ["Connection"
   ("n" "Name" "--name=" :class dbear-connect--option)
   ("h" "Host" "--host=" :class dbear-connect--option)
   ("P" "Port" "--port=" :class dbear-connect--option)
   ("d" "Database" "--database=" :class dbear-connect--option)
   ("u" "User" "--user=" :class dbear-connect--option)
   ("p" "Password" "--password=" :class dbear-connect--option)]
  ["Options"
   ("s" "Save password" "--save-password" :class transient-switch)
   ("S" dbear-connect--ssh-suffix)]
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

(defun dbear-connect--handle-driver-required (data conn-id display-name)
  "Handle driver_required response DATA for CONN-ID with DISPLAY-NAME."
  (let* ((driver-id (alist-get 'driver_id data))
         (driver-name (alist-get 'driver_name data))
         (artifacts (alist-get 'maven_artifacts data)))
    (if (yes-or-no-p (format "Driver '%s' not installed. Download it? " driver-name))
        (progn
          (message "Downloading driver %s (this may take a moment)..." driver-name)
          (dbear-core-download-driver
           driver-id
           :callback (lambda (response)
                       (let* ((dl-data (alist-get 'data response))
                              (status (alist-get 'status dl-data))
                              (driver-path (alist-get 'driver_path dl-data)))
                         (cond
                          ((equal status "success")
                           (message "Driver %s installed to %s. Retrying connection..." 
                                    driver-name driver-path)
                           (run-with-timer 0.5 nil #'dbear-connect--do-connect))
                          ((equal status "partial_failure")
                           (message "Some artifacts failed to download. Check logs."))
                          (t
                           (message "Driver download status: %s" status)))))
           :error-callback (lambda (err)
                             (message "Driver download failed: %s" err))))
      (message "Connection cancelled - driver not available"))))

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
         (ssh-config (dbear-connect--build-ssh-config))
         (display-name (if (and name (not (string-empty-p name)))
                           name
                         (or database conn-id))))
    (message "Connecting to %s%s..."
             display-name
             (if ssh-config " (via SSH tunnel)" ""))
    (dbear-core-connect
     :id conn-id
     :driver driver
     :host host
     :port (when port (if (stringp port) (string-to-number port) port))
     :database database
     :user user
     :password password
     :save-password save-password
     :ssh-config ssh-config
     :callback (lambda (response)
                 (let* ((data (alist-get 'data response))
                        (status (alist-get 'status data)))
                   (cond
                    ((equal status "driver_required")
                     (dbear-connect--handle-driver-required data conn-id display-name))
                    ((equal status "connected")
                     (puthash conn-id
                              `((name . ,display-name)
                                (driver . ,driver)
                                (host . ,host)
                                (port . ,port)
                                (database . ,database)
                                (user . ,user)
                                (url . ,url)
                                (ssh-enabled . ,(and ssh-config t))
                                ,@data)
                              dbear-connect--active-connections)
                     (message "Connected to %s%s"
                              display-name
                              (if ssh-config " (via SSH tunnel)" ""))
                     (require 'dbear-browser)
                     (dbear-browser-open conn-id))
                    (t
                     (message "Connection response: %s" status)))))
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

;;; Connection Switching

(defvar dbear-connect--current-connection nil
  "Currently active connection ID for the current buffer context.")

(defun dbear-connect-switch ()
  "Switch to a different active connection."
  (interactive)
  (let ((connections (dbear-connect-list-active)))
    (if (null connections)
        (message "No active connections. Use M-x dbear-connect to create one.")
      (let* ((choices (mapcar (lambda (id)
                                (let ((info (dbear-connect-get-active id)))
                                  (cons (format "%s [%s] %s"
                                                (or (alist-get 'name info) id)
                                                (upcase (or (alist-get 'driver info) "?"))
                                                (or (alist-get 'database info) ""))
                                        id)))
                              connections))
             (selection (completing-read "Switch to connection: " choices nil t))
             (conn-id (cdr (assoc selection choices))))
        (when conn-id
          (setq dbear-connect--current-connection conn-id)
          (message "Switched to: %s" (car (assoc selection choices)))
          (require 'dbear-browser)
          (dbear-browser-open conn-id))))))

(defun dbear-connect-list ()
  "Display a list of all active connections."
  (interactive)
  (let ((connections (dbear-connect-list-active)))
    (if (null connections)
        (message "No active connections")
      (with-current-buffer (get-buffer-create "*DBear Connections*")
        (let ((inhibit-read-only t))
          (erase-buffer)
          (insert (propertize "Active Database Connections\n\n" 'face 'bold))
          (dolist (id connections)
            (let ((info (dbear-connect-get-active id)))
              (insert (format "  %s %s\n"
                              (if (equal id dbear-connect--current-connection)
                                  "*" " ")
                              (or (alist-get 'name info) id)))
              (insert (format "    Driver: %s\n" (or (alist-get 'driver info) "?")))
              (insert (format "    Host: %s:%s\n"
                              (or (alist-get 'host info) "?")
                              (or (alist-get 'port info) "?")))
              (insert (format "    Database: %s\n" (or (alist-get 'database info) "?")))
              (insert (format "    User: %s\n\n" (or (alist-get 'user info) "?")))))
          (goto-char (point-min))
          (special-mode))
        (pop-to-buffer (current-buffer))))))

(provide 'dbear-connect)
;;; dbear-connect.el ends here
