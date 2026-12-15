;;; dbear-connect.el --- DBear Connection Wizard -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Code:

(require 'transient)
(require 'dbear-eieio)
(require 'dbear-core)
(require 'dbear-faces)
(require 'dbear-error)
(require 'dbear-remote nil t)
(require 'dbear-connect-form)
(require 'dbear-connect-hop-form)

(declare-function dbear-session-connect "dbear-session")
(declare-function dbear-session-disconnect "dbear-session")
(declare-function dbear-session-request "dbear-session")
(declare-function dbear-browser-open "dbear-browser")

(defgroup dbear-connect nil
  "DBear connection settings."
  :group 'dbear
  :prefix "dbear-connect-")

(defvar dbear-connect--current-params nil
  "Current connection parameters being edited.")

(defvar dbear-connect--ssh-params nil
  "Current SSH tunnel parameters being edited (legacy).")

(defvar dbear-connect--ssh-jump-hosts nil
  "List of jump hosts for multi-hop SSH tunneling (legacy).")

(defvar dbear-connect--proxy-params nil
  "Current proxy parameters (legacy).")

(defvar dbear-connect--network-hops nil
  "List of network hops for connection path.")

(defvar dbear-connect--pool-params nil
  "Current connection pool parameters.")

(defvar dbear-connect--ssl-params nil
  "Current SSL/TLS parameters.")

(defconst dbear-connect--hop-types
  '(("ssh" . "SSH")
    ("socks4" . "SOCKS4 Proxy")
    ("socks5" . "SOCKS5 Proxy")
    ("http" . "HTTP Proxy"))
  "Supported hop types for network path.")

(defconst dbear-connect--proxy-types
  '(("none" . "None")
    ("socks4" . "SOCKS4 Proxy")
    ("socks5" . "SOCKS5 Proxy")
    ("http" . "HTTP Proxy"))
  "Supported proxy types for network configuration.")

;;; List display mode (for SSH jump hosts, network path)

(defvar-local dbear-connect--list-delete-function nil
  "Buffer-local delete function for the current list display.")

(defvar dbear-connect--list-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map special-mode-map)
    (define-key map "d" #'dbear-connect--list-delete-dispatch)
    map)
  "Keymap for DBear connection list buffers.")

(define-derived-mode dbear-connect--list-mode special-mode "DBear-List"
  "Minor mode for DBear list display buffers (SSH hops, network path).")

(defun dbear-connect--list-delete-dispatch ()
  "Dispatch to the buffer-local delete function."
  (interactive)
  (if dbear-connect--list-delete-function
      (funcall dbear-connect--list-delete-function)
    (message "No delete action available")))

(defvar dbear-connect--active-connections (make-hash-table :test 'equal)
  "Hash table of active connections: id -> connection-info.")

(defvar dbear-connect--connection-added-hook nil
  "Hook run when a new connection is added.
Functions are called with the connection ID as argument.")

(defvar dbear-connect--connection-removed-hook nil
  "Hook run when a connection is removed.
Functions are called with the connection ID as argument.")

(defvar dbear-connect--saved-connections-cache nil
  "Cache of saved connections from Rust backend.")

(defvar dbear-connect--drivers-cache nil
  "Cache of available drivers from Rust backend.")

(defun dbear-connect--clear-active-connections ()
  "Clear cached active connections and notify hooks." 
  (maphash (lambda (conn-id _info)
             (run-hook-with-args 'dbear-connect--connection-removed-hook conn-id))
           dbear-connect--active-connections)
  (clrhash dbear-connect--active-connections))

(defun dbear-connect--on-core-started ()
  "Refresh cached data when dbear-core starts."
  (dbear-connect--clear-active-connections)
  (dbear-connect--load-saved-connections)
  (dbear-connect--load-drivers))

(defun dbear-connect--on-core-stopped ()
  "Clear cached active connections when dbear-core stops."
  (dbear-connect--clear-active-connections))

(add-hook 'dbear-core--started-hook #'dbear-connect--on-core-started)
(add-hook 'dbear-core--stopped-hook #'dbear-connect--on-core-stopped)

;;; Connection Health Check

(defvar dbear-connect-heartbeat-interval 60
  "Interval in seconds between connection health checks.
Set to nil to disable heartbeat.")

(defvar dbear-connect--heartbeat-timer nil
  "Timer for periodic connection health checks.")

(defvar dbear-connect--connection-lost-hook nil
  "Hook run when a connection is detected as lost.
Functions are called with the connection ID as argument.")

(defun dbear-connect--heartbeat ()
  "Ping all active connections and mark dead ones."
  (when (and (fboundp 'dbear-core-running-p)
             (dbear-core-running-p)
             (> (hash-table-count dbear-connect--active-connections) 0))
    (maphash
     (lambda (conn-id _info)
       (dbear-core-connection-ping
        conn-id
        :callback (lambda (_response))
        :error-callback
        (lambda (_err)
          (message "DBear: connection %s lost" conn-id)
          (remhash conn-id dbear-connect--active-connections)
          (when (fboundp 'dbear-notify-connection-lost)
            (dbear-notify-connection-lost conn-id))
          (run-hook-with-args 'dbear-connect--connection-lost-hook conn-id)
          (run-hook-with-args 'dbear-connect--connection-removed-hook conn-id))))
     dbear-connect--active-connections)))

(defun dbear-connect-start-heartbeat ()
  "Start the connection heartbeat timer."
  (interactive)
  (dbear-connect-stop-heartbeat)
  (when dbear-connect-heartbeat-interval
    (setq dbear-connect--heartbeat-timer
          (run-with-timer dbear-connect-heartbeat-interval
                          dbear-connect-heartbeat-interval
                          #'dbear-connect--heartbeat))))

(defun dbear-connect-stop-heartbeat ()
  "Stop the connection heartbeat timer."
  (interactive)
  (when dbear-connect--heartbeat-timer
    (cancel-timer dbear-connect--heartbeat-timer)
    (setq dbear-connect--heartbeat-timer nil)))

(defun dbear-connect--on-core-started-heartbeat ()
  "Start heartbeat when core starts."
  (dbear-connect-start-heartbeat))

(defun dbear-connect--on-core-stopped-heartbeat ()
  "Stop heartbeat when core stops."
  (dbear-connect-stop-heartbeat))

(add-hook 'dbear-core--started-hook #'dbear-connect--on-core-started-heartbeat)
(add-hook 'dbear-core--stopped-hook #'dbear-connect--on-core-stopped-heartbeat)

(defun dbear-connect--load-drivers ()
  "Load available drivers from Rust backend."
  (dbear-core-list-drivers
   :callback (lambda (response)
               (let ((data (alist-get 'data response)))
                 (setq dbear-connect--drivers-cache
                       (alist-get 'drivers data))))
   :error-callback (lambda (err)
                     (dbear-error-handle (format "Failed to load drivers: %s" err)
                                         "Loading database drivers" t))))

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
  [:description "Saved Connections"
   :class transient-column
   :if (lambda () dbear-connect--saved-connections-cache)
   :setup-children dbear-connect--setup-saved-children]
  ["Remote Execution"
   :if (lambda () (featurep 'dbear-remote))
   ("R" dbear-connect-remote-host)
   ("J" "SSH Jump Hops (-J)" dbear-connect-configure-jump-hosts)
   ("B" "Bootstrap Remote DBear" dbear-remote-bootstrap)]
  ["Actions"
   ("e" "Edit Connection" dbear-connect-edit)
   ("r" "Refresh" dbear-connect-refresh-all)
   ("u" "Quick Connect (URL)" dbear-connect-url)
   ("P" "Manage Plugins..." dbear-plugin-manager)
   ("q" "Quit" transient-quit-one)]
  (interactive)
  (dbear-connect--load-saved-connections)
  (dbear-connect--load-drivers)
  (transient-setup 'dbear-connect))

(defun dbear-connect-configure-jump-hosts ()
  "Interactively configure ordered SSH ProxyJump hops (`dbear-remote-jump-hosts')."
  (interactive)
  (require 'dbear-remote)
  (let* ((current (if (bound-and-true-p dbear-remote-jump-hosts)
                      (mapconcat #'identity dbear-remote-jump-hosts ",")
                    ""))
         (input (read-string "SSH jump hops (comma-separated, empty to clear): " current))
         (hops (unless (string-empty-p (string-trim input))
                 (split-string input "," t "[ \t]+"))))
    (setq dbear-remote-jump-hosts hops)
    (message "DBear SSH jump hops: %s"
             (if hops (mapconcat #'identity hops " -> ") "(none)"))
    hops))

(defun dbear-connect--load-saved-connections ()
  "Load saved connections from Rust backend."
  (dbear-core-list-saved-connections
   :callback (lambda (response)
               (let ((data (alist-get 'data response)))
                 (setq dbear-connect--saved-connections-cache
                       (alist-get 'connections data))))
   :error-callback (lambda (err)
                     (dbear-error-handle (format "Failed to load saved connections: %s" err)
                                         "Loading saved connections" t))))

(defun dbear-connect--format-saved-entry (entry)
  "Format saved connection ENTRY for display."
  (let* ((driver (upcase (or (alist-get 'driver entry) "?")))
         (name (or (alist-get 'name entry) "?"))
         (props (alist-get 'properties entry))
         (tags nil))
    (when (and props
               (> (dbear-connect--properties-number props "network.hops.count" 0) 0))
      (push "net" tags))
    (when (and props (equal (dbear-connect--properties-get props "ssh.enabled") "true"))
      (push "ssh" tags))
    (let ((proxy-type (and props (dbear-connect--properties-get props "proxy.type"))))
      (when (and proxy-type (not (equal proxy-type "none")))
        (push "proxy" tags)))
    (format "%s: %s%s"
            driver
            name
            (if tags
                (format " [%s]" (mapconcat #'identity (nreverse tags) ","))
              ""))))

(defun dbear-connect--properties-get (props key)
  "Return property value for KEY from PROPS alist, matching string or symbol keys."
  (when (listp props)
    (let* ((str-key (if (stringp key) key (symbol-name key)))
           (sym-key (intern str-key)))
      (or (cdr (assoc str-key props))
          (cdr (assq sym-key props))))))

(defun dbear-connect--properties-number (props key default)
  "Return numeric property KEY from PROPS or DEFAULT."
  (let ((value (dbear-connect--properties-get props key)))
    (cond
     ((numberp value) value)
     ((and (stringp value) (> (length value) 0)) (string-to-number value))
     (t default))))

(defun dbear-connect--properties-auth-type (value)
  "Normalize auth type VALUE to connection params string."
  (pcase value
    ((or "publicKey" "public-key") "public-key")
    ("agent" "agent")
    (_ "password")))

(defun dbear-connect--properties-to-network-hops (props)
  "Convert network hop properties PROPS to hop alists."
  (let ((count (dbear-connect--properties-number props "network.hops.count" 0))
        hops)
    (dotimes (i count)
      (let* ((prefix (format "network.hops.%d." i))
             (type (dbear-connect--properties-get props (concat prefix "type")))
             (host (dbear-connect--properties-get props (concat prefix "host")))
             (port (dbear-connect--properties-get props (concat prefix "port")))
             (user (dbear-connect--properties-get props (concat prefix "user")))
             (password (dbear-connect--properties-get props (concat prefix "password")))
             (auth-type (dbear-connect--properties-auth-type
                         (dbear-connect--properties-get props (concat prefix "authType"))))
             (private-key-path (dbear-connect--properties-get props (concat prefix "privateKeyPath")))
             (passphrase (dbear-connect--properties-get props (concat prefix "passphrase")))
             (hop `((type . ,(or type "ssh"))
                    (host . ,host)
                    (port . ,port)
                    (user . ,user)
                    (password . ,password))))
        (when (equal type "ssh")
          (setq hop (append hop
                            `((auth-type . ,auth-type)
                              (private-key-path . ,private-key-path)
                              (passphrase . ,passphrase)))))
        (push hop hops)))
    (nreverse hops)))

(defun dbear-connect--properties-to-ssh-params (props)
  "Convert SSH properties PROPS to ssh param alist."
  (when (equal (dbear-connect--properties-get props "ssh.enabled") "true")
    `((enabled . t)
      (host . ,(dbear-connect--properties-get props "ssh.host"))
      (port . ,(dbear-connect--properties-get props "ssh.port"))
      (user . ,(dbear-connect--properties-get props "ssh.user"))
      (auth-type . ,(dbear-connect--properties-auth-type
                     (dbear-connect--properties-get props "ssh.authType")))
      (password . ,(dbear-connect--properties-get props "ssh.password"))
      (private-key-path . ,(dbear-connect--properties-get props "ssh.privateKeyPath"))
      (passphrase . ,(dbear-connect--properties-get props "ssh.passphrase"))
      (local-port . ,(dbear-connect--properties-get props "ssh.localPort"))
      (keep-alive-interval . ,(dbear-connect--properties-get props "ssh.keepAliveInterval"))
      (connection-timeout . ,(dbear-connect--properties-get props "ssh.connectionTimeout")))))

(defun dbear-connect--properties-to-ssh-jumps (props)
  "Convert SSH jump host properties PROPS to jump host alists."
  (let ((count (dbear-connect--properties-number props "ssh.jumpHosts.count" 0))
        jumps)
    (dotimes (i count)
      (let* ((prefix (format "ssh.jumpHosts.%d." i))
             (host (dbear-connect--properties-get props (concat prefix "host")))
             (port (dbear-connect--properties-get props (concat prefix "port")))
             (user (dbear-connect--properties-get props (concat prefix "user")))
             (auth-type (dbear-connect--properties-auth-type
                         (dbear-connect--properties-get props (concat prefix "authType"))))
             (password (dbear-connect--properties-get props (concat prefix "password")))
             (private-key-path (dbear-connect--properties-get props (concat prefix "privateKeyPath")))
             (passphrase (dbear-connect--properties-get props (concat prefix "passphrase"))))
        (push `((host . ,host)
                (port . ,port)
                (user . ,user)
                (auth-type . ,auth-type)
                (password . ,password)
                (private-key-path . ,private-key-path)
                (passphrase . ,passphrase))
              jumps)))
    (nreverse jumps)))

(defun dbear-connect--properties-to-proxy (props)
  "Convert proxy properties PROPS to proxy param alist."
  (let ((type (dbear-connect--properties-get props "proxy.type")))
    (when (and type (not (equal type "none")))
      `((type . ,type)
        (host . ,(dbear-connect--properties-get props "proxy.host"))
        (port . ,(dbear-connect--properties-get props "proxy.port"))
        (user . ,(dbear-connect--properties-get props "proxy.user"))
        (password . ,(dbear-connect--properties-get props "proxy.password"))))))

(defun dbear-connect--properties-to-ssl-params (props)
  "Convert SSL properties PROPS to SSL param alist."
  (let ((mode (dbear-connect--properties-get props "ssl.mode")))
    (when (and mode (not (equal mode "disable")))
      (delq nil
            `((mode . ,mode)
              ,(when-let* ((v (dbear-connect--properties-get props "ssl.ca"))) `(ca . ,v))
              ,(when-let* ((v (dbear-connect--properties-get props "ssl.key"))) `(key . ,v))
              ,(when-let* ((v (dbear-connect--properties-get props "ssl.cert"))) `(cert . ,v)))))))

(defun dbear-connect--properties-to-pool-params (props)
  "Convert pool properties PROPS to pool param alist."
  (when (equal (dbear-connect--properties-get props "pool.enabled") "true")
    (delq nil
          `((enabled . t)
            ,(when-let* ((v (dbear-connect--properties-get props "pool.maxSize")))
               `(max-size . ,(if (stringp v) (string-to-number v) v)))
            ,(when-let* ((v (dbear-connect--properties-get props "pool.minIdle")))
               `(min-idle . ,(if (stringp v) (string-to-number v) v)))
            ,(when-let* ((v (dbear-connect--properties-get props "pool.connectionTimeout")))
               `(connection-timeout . ,(if (stringp v) (string-to-number v) v)))
            ,(when-let* ((v (dbear-connect--properties-get props "pool.idleTimeout")))
               `(idle-timeout . ,(if (stringp v) (string-to-number v) v)))
            ,(when-let* ((v (dbear-connect--properties-get props "pool.maxLifetime")))
               `(max-lifetime . ,(if (stringp v) (string-to-number v) v)))))))

(defun dbear-connect--apply-saved-properties (props)
  "Apply saved connection PROPS to connection wizard state."
  (setq dbear-connect--network-hops nil)
  (setq dbear-connect--ssh-params nil)
  (setq dbear-connect--ssh-jump-hosts nil)
  (setq dbear-connect--proxy-params nil)
  (setq dbear-connect--ssl-params nil)
  (setq dbear-connect--pool-params nil)
  (when props
    (let ((network-hops (dbear-connect--properties-to-network-hops props)))
      (if (and network-hops (> (length network-hops) 0))
          (setq dbear-connect--network-hops network-hops)
        (setq dbear-connect--ssh-params (dbear-connect--properties-to-ssh-params props))
        (setq dbear-connect--ssh-jump-hosts (dbear-connect--properties-to-ssh-jumps props))
        (setq dbear-connect--proxy-params (dbear-connect--properties-to-proxy props))))
    (setq dbear-connect--ssl-params (dbear-connect--properties-to-ssl-params props))
    (setq dbear-connect--pool-params (dbear-connect--properties-to-pool-params props))))

(defun dbear-connect--saved-key (index)
  "Return key string for saved connection at INDEX (0-based).
Keys: 1-9, then a-z (skipping keys used by other transient groups)."
  (if (< index 9)
      (char-to-string (+ ?1 index))
    (let ((offset (- index 9))
          (candidates '(?a ?b ?c ?d ?f ?g ?h ?i ?j ?k ?l ?n ?t ?u ?v ?w ?x ?y ?z)))
      (when (< offset (length candidates))
        (char-to-string (nth offset candidates))))))

(defun dbear-connect--setup-saved-children (_)
  "Dynamically create transient suffixes for all saved connections."
  (let ((children '())
        (index 0))
    (dolist (entry dbear-connect--saved-connections-cache)
      (when-let* ((key (dbear-connect--saved-key index)))
        (let ((idx index)
              (desc (dbear-connect--format-saved-entry entry)))
          (push (transient-parse-suffix
                 (oref transient--prefix command)
                 (list key desc (lambda () (interactive) (dbear-connect--use-saved idx))))
                children)))
      (cl-incf index))
    (nreverse children)))

(defun dbear-connect--use-saved (index)
  "Use saved connection at INDEX."
  (when-let* ((entry (nth index dbear-connect--saved-connections-cache)))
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
                              (user . ,(alist-get 'user data))
                              (properties . ,(alist-get 'properties data))))
                      (dbear-connect--apply-saved-properties (alist-get 'properties data))
                      (if (eq (alist-get 'has_password data) t)
                          (dbear-connect--do-connect-with-saved-password id)
                        (let ((password (read-passwd
                                         (format "Password for %s@%s: "
                                                 (or (alist-get 'user data) "")
                                                 (or (alist-get 'host data) "localhost")))))
                          (dbear-connect--do-connect-with-explicit-password id password)))))
       :error-callback (lambda (err)
                         (dbear-error-handle (format "Failed to load connection: %s" err)
                                             "Loading saved connection" t))))))

(defun dbear-connect--do-connect-with-saved-password (saved-id)
  "Connect using saved connection SAVED-ID (password stored in Rust)."
  (let* ((params dbear-connect--current-params)
         (driver (alist-get 'driver params))
         (database (alist-get 'database params)))
    (message "Connecting to %s..." database)
     (dbear-core-request
      "connect"
      (delq nil
            `((id . ,saved-id)
              (driver . ,driver)
              (host . ,(alist-get 'host params))
              (port . ,(alist-get 'port params))
              (database . ,database)
              (user . ,(alist-get 'user params))
              ,(when (alist-get 'properties params)
                 `(properties . ,(alist-get 'properties params)))))
      :callback (lambda (response)
                  (let ((data (alist-get 'data response)))
                    (puthash saved-id data dbear-connect--active-connections)
                    (run-with-timer 0 nil (lambda () (run-hook-with-args 'dbear-connect--connection-added-hook saved-id)))
                    (message "Connected to %s" database)
                    (when (fboundp 'dbear-notify-connection-established)
                      (dbear-notify-connection-established saved-id))
                    (require 'dbear-browser)
                    (dbear-browser-open saved-id)))
     :error-callback (lambda (err)
                       (dbear-error-handle (format "Connection failed: %s" err)
                                           (format "Connecting to %s" database))))))

(transient-define-suffix dbear-connect-refresh-all ()
  "Refresh saved connections and drivers from backend."
  :transient t
  (interactive)
  (dbear-connect--load-saved-connections)
  (dbear-connect--load-drivers)
  (message "Refreshing..."))

(transient-define-suffix dbear-connect-remote-host ()
  "Configure remote host for DBear execution."
  :description (lambda ()
                 (let ((host (and (fboundp 'dbear-remote-current-host)
                                  (dbear-remote-current-host))))
                   (if host
                       (format "Remote: %s" (propertize host 'face 'transient-value))
                     "Remote: local")))
  :transient t
  (interactive)
  (unless (featurep 'dbear-remote)
    (require 'dbear-remote))
  (let* ((current (and (boundp 'dbear-remote-host) dbear-remote-host))
         (detected (and (fboundp 'dbear-remote-detect-host)
                        (let ((dbear-remote-host nil))
                          (dbear-remote-detect-host))))
         (prompt (if detected
                     (format "Remote host (detected: %s): " detected)
                   "Remote host (empty for local): "))
         (input (read-string prompt current))
         (new-host (if (string-empty-p input) nil input))
         (active-host (and (boundp 'dbear-core--active-remote-host)
                           dbear-core--active-remote-host)))
    (if (and (dbear-core-running-p)
             (not (equal active-host new-host)))
        (if (y-or-n-p
             (format "DBear core is running on %s. Restart core to switch to %s? "
                     (or active-host "local")
                     (or new-host "local")))
            (progn
              (setq dbear-remote-host new-host)
              (dbear-core-restart)
              (message "DBear is now running on: %s" (or new-host "local")))
          (message "Host switch cancelled; DBear core remains running on: %s"
                   (or active-host "local")))
      (setq dbear-remote-host new-host)
      (if dbear-remote-host
          (message "DBear will run on: %s" dbear-remote-host)
        (message "DBear will run locally")))))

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
                        (properties . ,(alist-get 'properties data))
                        (editing-id . ,conn-id)))
                 (dbear-connect--apply-saved-properties (alist-get 'properties data))
                 (let ((edit-params (copy-tree dbear-connect--current-params)))
                   (pcase driver
                     ("postgresql" (dbear-connect-postgresql edit-params))
                     ("mysql" (dbear-connect-mysql edit-params))
                     ("sqlite" (dbear-connect-sqlite edit-params))
                     (_ (dbear-connect-generic edit-params))))))
   :error-callback (lambda (err)
                     (dbear-error-handle (format "Failed to load connection: %s" err)
                                         "Loading saved connection" t))))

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
    (let ((edit-params (copy-tree dbear-connect--current-params)))
      (pcase driver
        ("postgresql" (dbear-connect-postgresql edit-params))
        ("mysql" (dbear-connect-mysql edit-params))
        ("sqlite" (dbear-connect-sqlite edit-params))
        (_ (dbear-connect-generic edit-params))))))

(defun dbear-connect-clone (conn-id)
  "Clone saved connection CONN-ID as a new connection."
  (interactive
   (list (let* ((saved (mapcar (lambda (c)
                                 (cons (format "%s (%s)"
                                               (alist-get 'name c)
                                               (upcase (alist-get 'driver c)))
                                       (alist-get 'id c)))
                               (or dbear-connect--saved-connections-cache '())))
                (selection (completing-read "Clone connection: " saved nil t)))
           (cdr (assoc selection saved)))))
  (dbear-core-get-saved-connection
   conn-id
   :callback (lambda (response)
               (let* ((data (alist-get 'data response))
                      (driver (alist-get 'driver data)))
                 (setq dbear-connect--current-params
                       `((driver . ,driver)
                         (name . ,(format "%s (copy)" (or (alist-get 'name data) "")))
                         (host . ,(alist-get 'host data))
                         (port . ,(alist-get 'port data))
                         (database . ,(alist-get 'database data))
                         (user . ,(alist-get 'user data))
                         (properties . ,(alist-get 'properties data))))
                 (dbear-connect--apply-saved-properties (alist-get 'properties data))
                 ;; Open the appropriate form WITHOUT editing-id (so it creates new)
                 (let ((clone-params (copy-tree dbear-connect--current-params)))
                   (pcase driver
                     ("postgresql" (dbear-connect-postgresql clone-params))
                     ("mysql" (dbear-connect-mysql clone-params))
                     ("sqlite" (dbear-connect-sqlite clone-params))
                     (_ (dbear-connect-generic clone-params))))))
   :error-callback (lambda (err)
                     (message "Failed to clone: %s" err))))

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
  "Add a new jump host via widget form."
  :transient t
  (interactive)
  (dbear-connect-hop-form-open-ssh-jump))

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
      (dbear-connect--list-mode)
      (setq dbear-connect--list-delete-function
            #'dbear-connect-ssh--delete-jump-host-interactive))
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
              (append (cl-subseq dbear-connect--ssh-jump-hosts 0 index)
                      (cl-subseq dbear-connect--ssh-jump-hosts (1+ index))))
        (message "Deleted jump host %d" (1+ index))
        (dbear-connect-ssh--list-jump-hosts)))))

;;; Proxy Configuration

(defun dbear-connect--proxy-status ()
  "Return proxy status string for display."
  (if (and dbear-connect--proxy-params
           (not (equal (alist-get 'type dbear-connect--proxy-params) "none"))
           (alist-get 'host dbear-connect--proxy-params))
      (let ((type (alist-get 'type dbear-connect--proxy-params))
            (host (alist-get 'host dbear-connect--proxy-params))
            (port (alist-get 'port dbear-connect--proxy-params)))
        (format "Proxy: %s %s:%s"
                (upcase (or type "?"))
                (or host "?")
                (or port "?")))
    "Proxy: disabled"))

(transient-define-suffix dbear-connect--proxy-suffix ()
  "Configure network proxy."
  :description #'dbear-connect--proxy-status
  :transient nil
   (interactive)
   (call-interactively #'dbear-connect-proxy))

(defclass dbear-connect--proxy-option (transient-option)
  ((always-read :initform t)))

(cl-defmethod transient-init-value ((obj dbear-connect--proxy-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--proxy-\\|=$" "" arg))))
    (oset obj value (alist-get key dbear-connect--proxy-params))))

(cl-defmethod transient-infix-read ((obj dbear-connect--proxy-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--proxy-\\|=$" "" arg)))
         (prompt (format "Proxy %s: " (capitalize (symbol-name key))))
         (default (alist-get key dbear-connect--proxy-params)))
    (pcase key
      ('password (read-passwd prompt))
      ('type
       (let* ((choices (mapcar #'car dbear-connect--proxy-types))
              (labels (mapcar (lambda (c)
                               (cons (cdr (assoc c dbear-connect--proxy-types)) c))
                             choices)))
         (cdr (assoc (completing-read "Proxy type: " labels nil t
                                      (cdr (assoc (or default "none") dbear-connect--proxy-types)))
                     labels))))
      (_ (read-string prompt (when default (format "%s" default)))))))

(cl-defmethod transient-infix-set ((obj dbear-connect--proxy-option) value)
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--proxy-\\|=$" "" arg))))
    (setf (alist-get key dbear-connect--proxy-params) value)
    (oset obj value value)))

(cl-defmethod transient-format-value ((obj dbear-connect--proxy-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--proxy-\\|=$" "" arg)))
         (value (oref obj value)))
    (if value
        (pcase key
          ('password (propertize "********" 'face 'transient-value))
          ('type (propertize (upcase value) 'face 'transient-value))
          (_ (propertize (format "%s" value) 'face 'transient-value)))
      (propertize "unset" 'face 'transient-inactive-value))))

(transient-define-prefix dbear-connect-proxy ()
  "Network proxy configuration.
Proxy can be used for:
- Direct database connections through a proxy
- SSH connections through a proxy (when SSH tunnel is also enabled)"
  :value (lambda ()
           (unless dbear-connect--proxy-params
             (setq dbear-connect--proxy-params
                   '((type . "none")
                     (host . "")
                     (port . 1080)
                     (user . "")
                     (password . ""))))
           dbear-connect--proxy-params)
  ["Proxy Settings"
   ("t" "Type" "--proxy-type=" :class dbear-connect--proxy-option)
   ("h" "Host" "--proxy-host=" :class dbear-connect--proxy-option
    :if (lambda () (not (equal (alist-get 'type dbear-connect--proxy-params) "none"))))
   ("P" "Port" "--proxy-port=" :class dbear-connect--proxy-option
    :if (lambda () (not (equal (alist-get 'type dbear-connect--proxy-params) "none"))))]
  ["Authentication (optional)"
   :if (lambda () (not (equal (alist-get 'type dbear-connect--proxy-params) "none")))
   ("u" "User" "--proxy-user=" :class dbear-connect--proxy-option)
   ("p" "Password" "--proxy-password=" :class dbear-connect--proxy-option)]
  ["Supported Proxy Types"
   :class transient-row
   ("" "SOCKS4, SOCKS5, HTTP/HTTPS" ignore :format " %d")]
  ["Actions"
   ("RET" "Apply" dbear-connect-proxy--apply)
   ("c" "Clear" dbear-connect-proxy--clear)
   ("q" "Back" transient-quit-one)])

(transient-define-suffix dbear-connect-proxy--apply ()
  "Apply proxy settings and return to connection wizard."
  :transient nil
  (interactive)
  (let ((type (alist-get 'type dbear-connect--proxy-params)))
    (message "Proxy %s"
             (if (and type (not (equal type "none")))
                 (format "configured: %s %s:%s"
                         (upcase type)
                         (or (alist-get 'host dbear-connect--proxy-params) "?")
                         (or (alist-get 'port dbear-connect--proxy-params) "?"))
               "disabled"))))

(transient-define-suffix dbear-connect-proxy--clear ()
  "Clear proxy settings."
  :transient t
  (interactive)
  (setq dbear-connect--proxy-params
        '((type . "none")
          (host . "")
          (port . 1080)
          (user . "")
          (password . "")))
  (message "Proxy settings cleared"))

;;; Network Path Configuration (unified hop management)

(defun dbear-connect--network-path-status ()
  "Return network path status string for display."
  (if dbear-connect--network-hops
      (let ((count (length dbear-connect--network-hops)))
        (format "Network: %d hop%s" count (if (> count 1) "s" "")))
    "Network: direct"))

(transient-define-suffix dbear-connect--network-path-suffix ()
  "Configure network path (SSH/Proxy chain)."
  :description #'dbear-connect--network-path-status
  :transient nil
   (interactive)
   (call-interactively #'dbear-connect-network-path))

(transient-define-prefix dbear-connect-network-path ()
  "Network path configuration (SSH and Proxy chaining)."
  ["Network Path"
   ("l" dbear-connect-network--list-hops-suffix)
   ("+" "Add SSH Hop" dbear-connect-network--add-ssh-hop)
   ("p" "Add Proxy Hop" dbear-connect-network--add-proxy-hop)
   ("d" "Delete Hop" dbear-connect-network--delete-hop
    :if (lambda () dbear-connect--network-hops))]
  ["Reorder"
   ("^" "Move hop up" dbear-connect-network--move-hop-up
    :if (lambda () (> (length dbear-connect--network-hops) 1)))
   ("v" "Move hop down" dbear-connect-network--move-hop-down
    :if (lambda () (> (length dbear-connect--network-hops) 1)))]
  ["Actions"
   ("RET" "Apply" dbear-connect-network--apply)
   ("c" "Clear All" dbear-connect-network--clear)
   ("q" "Back" transient-quit-one)])

(transient-define-suffix dbear-connect-network--list-hops-suffix ()
  "Show current network path."
  :description (lambda ()
                 (if dbear-connect--network-hops
                     (format "Path: %s"
                             (mapconcat
                              (lambda (hop)
                                (let ((type (alist-get 'type hop))
                                      (host (alist-get 'host hop)))
                                  (format "%s:%s" (upcase type) (or host "?"))))
                              dbear-connect--network-hops
                              " -> "))
                   "Path: (empty - direct connection)"))
  :transient t
  (interactive)
  (if dbear-connect--network-hops
      (dbear-connect-network--show-path)
    (message "No hops configured. Press '+' to add SSH or 'p' to add Proxy.")))

(defun dbear-connect-network--show-path ()
  "Display the current network path."
  (with-current-buffer (get-buffer-create "*DBear Network Path*")
    (let ((inhibit-read-only t))
      (erase-buffer)
      (insert (propertize "Network Path Configuration\n\n" 'face 'bold))
      (insert "Connection path:\n")
      (insert "  [Your Machine]\n")
      (cl-loop for hop in dbear-connect--network-hops
               for i from 1
               do (let ((type (alist-get 'type hop))
                        (host (alist-get 'host hop))
                        (port (alist-get 'port hop))
                        (user (alist-get 'user hop)))
                    (insert (format "    | hop %d\n" i))
                    (if (equal type "ssh")
                        (insert (format "  [SSH %s@%s:%s]\n" (or user "?") (or host "?") (or port 22)))
                      (insert (format "  [%s %s:%s]\n" (upcase type) (or host "?") (or port "?"))))))
      (insert "    |\n")
      (insert "  [Database]\n\n")
      (insert "Commands:\n")
      (insert "  d - Delete a hop\n")
      (insert "  q - Close this buffer\n")
      (goto-char (point-min))
      (dbear-connect--list-mode)
      (setq dbear-connect--list-delete-function
            #'dbear-connect-network--delete-hop-interactive))
    (pop-to-buffer (current-buffer))))

(transient-define-suffix dbear-connect-network--add-ssh-hop ()
  "Add an SSH hop to the network path via widget form."
  :transient t
  (interactive)
  (dbear-connect-hop-form-open-ssh))

(transient-define-suffix dbear-connect-network--add-proxy-hop ()
  "Add a proxy hop to the network path via widget form."
  :transient t
  (interactive)
  (dbear-connect-hop-form-open-proxy))

(transient-define-suffix dbear-connect-network--delete-hop ()
  "Delete a hop from the network path."
  :transient t
  (interactive)
  (dbear-connect-network--delete-hop-interactive))

(defun dbear-connect-network--delete-hop-interactive ()
  "Delete a hop interactively."
  (interactive)
  (if (null dbear-connect--network-hops)
      (message "No hops to delete")
    (let* ((choices (cl-loop for hop in dbear-connect--network-hops
                             for i from 0
                             collect (cons (format "%d: %s %s:%s"
                                                   (1+ i)
                                                   (upcase (alist-get 'type hop))
                                                   (alist-get 'host hop)
                                                   (alist-get 'port hop))
                                           i)))
           (selection (completing-read "Delete hop: " choices nil t))
           (index (cdr (assoc selection choices))))
      (when index
        (setq dbear-connect--network-hops
              (append (cl-subseq dbear-connect--network-hops 0 index)
                      (cl-subseq dbear-connect--network-hops (1+ index))))
        (message "Deleted hop %d (remaining: %d)" (1+ index) (length dbear-connect--network-hops))))))

(transient-define-suffix dbear-connect-network--move-hop-up ()
  "Move a selected network hop one position earlier in the chain."
  :transient t
  (interactive)
  (if (< (length dbear-connect--network-hops) 2)
      (message "Need at least 2 hops to reorder")
    (let* ((choices (cl-loop for hop in dbear-connect--network-hops
                             for i from 0
                             collect (cons (format "%d: %s %s:%s"
                                                   (1+ i)
                                                   (upcase (alist-get 'type hop))
                                                   (alist-get 'host hop)
                                                   (alist-get 'port hop))
                                           i)))
           (selection (completing-read "Move up: " choices nil t))
           (index (cdr (assoc selection choices))))
      (when (and index (> index 0))
        (let ((item (nth index dbear-connect--network-hops)))
          (setq dbear-connect--network-hops
                (append (cl-subseq dbear-connect--network-hops 0 (1- index))
                        (list item)
                        (list (nth (1- index) dbear-connect--network-hops))
                        (cl-subseq dbear-connect--network-hops (1+ index))))
          (message "Moved hop %d up" (1+ index)))))))

(transient-define-suffix dbear-connect-network--move-hop-down ()
  "Move a selected network hop one position later in the chain."
  :transient t
  (interactive)
  (let ((count (length dbear-connect--network-hops)))
    (if (< count 2)
        (message "Need at least 2 hops to reorder")
      (let* ((choices (cl-loop for hop in dbear-connect--network-hops
                               for i from 0
                               collect (cons (format "%d: %s %s:%s"
                                                     (1+ i)
                                                     (upcase (alist-get 'type hop))
                                                     (alist-get 'host hop)
                                                     (alist-get 'port hop))
                                             i)))
             (selection (completing-read "Move down: " choices nil t))
             (index (cdr (assoc selection choices))))
        (when (and index (< index (1- count)))
          (let ((item (nth index dbear-connect--network-hops)))
            (setq dbear-connect--network-hops
                  (append (cl-subseq dbear-connect--network-hops 0 index)
                          (list (nth (1+ index) dbear-connect--network-hops))
                          (list item)
                          (cl-subseq dbear-connect--network-hops (+ index 2))))
            (message "Moved hop %d down" (1+ index))))))))

(transient-define-suffix dbear-connect-network--apply ()
  "Apply network path settings."
  :transient nil
  (interactive)
  (when (fboundp 'dbear-connect-form--sync-subdialog-state)
    (dbear-connect-form--sync-subdialog-state 'network))
  (let ((count (length dbear-connect--network-hops)))
    (message "Network path: %s"
             (if (> count 0)
                 (format "%d hop%s configured" count (if (> count 1) "s" ""))
               "direct connection"))))

(transient-define-suffix dbear-connect-network--clear ()
  "Clear all network path hops."
  :transient t
  (interactive)
  (setq dbear-connect--network-hops nil)
  (when (fboundp 'dbear-connect-form--sync-subdialog-state)
    (dbear-connect-form--sync-subdialog-state 'network))
  (message "Network path cleared"))

;;; Connection Pool Configuration

(defun dbear-connect--pool-status ()
  "Return pool status string for display."
  (if (and dbear-connect--pool-params
           (alist-get 'enabled dbear-connect--pool-params))
      (format "Pool: %d-%d"
              (or (alist-get 'min-idle dbear-connect--pool-params) 1)
              (or (alist-get 'max-size dbear-connect--pool-params) 10))
    "Pool: disabled"))

(transient-define-suffix dbear-connect--pool-suffix ()
  "Configure connection pool."
  :description #'dbear-connect--pool-status
  :transient nil
   (interactive)
   (call-interactively #'dbear-connect-pool))

(defclass dbear-connect--pool-option (transient-option)
  ((always-read :initform t)))

(cl-defmethod transient-init-value ((obj dbear-connect--pool-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--pool-\\|=$" "" arg))))
    (oset obj value (alist-get key dbear-connect--pool-params))))

(cl-defmethod transient-infix-read ((obj dbear-connect--pool-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--pool-\\|=$" "" arg)))
         (prompt (format "Pool %s: " (capitalize (symbol-name key))))
         (default (alist-get key dbear-connect--pool-params)))
    (pcase key
      ((or 'min-idle 'max-size)
       (read-number prompt (or default (if (eq key 'min-idle) 1 10))))
      ((or 'connection-timeout 'idle-timeout 'max-lifetime 'keepalive-time)
       (read-number prompt (or default
                               (pcase key
                                 ('connection-timeout 30000)
                                 ('idle-timeout 600000)
                                 ('max-lifetime 1800000)
                                 ('keepalive-time 0)))))
      (_ (read-string prompt (when default (format "%s" default)))))))

(cl-defmethod transient-infix-set ((obj dbear-connect--pool-option) value)
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--pool-\\|=$" "" arg))))
    (setf (alist-get key dbear-connect--pool-params) value)
    (oset obj value value)))

(cl-defmethod transient-format-value ((obj dbear-connect--pool-option))
  (let* ((arg (oref obj argument))
         (_key (intern (replace-regexp-in-string "^--pool-\\|=$" "" arg)))
         (value (oref obj value)))
    (if value
        (propertize (format "%s" value) 'face 'transient-value)
      (propertize "default" 'face 'transient-inactive-value))))

(transient-define-prefix dbear-connect-pool ()
  "Connection pool configuration."
  :value (lambda ()
           (unless dbear-connect--pool-params
             (setq dbear-connect--pool-params
                   '((enabled . nil)
                     (min-idle . 1)
                     (max-size . 10)
                     (connection-timeout . 30000)
                     (idle-timeout . 600000)
                     (max-lifetime . 1800000)
                     (keepalive-time . 0))))
           dbear-connect--pool-params)
  ["Pool Settings"
   ("e" "Enable Pool" "--pool-enabled"
    :class transient-switch
    :init-value (lambda (obj)
                  (oset obj value (alist-get 'enabled dbear-connect--pool-params)))
    :set-value (lambda (_obj value)
                 (setf (alist-get 'enabled dbear-connect--pool-params) value)))]
  ["Pool Size"
   :if (lambda () (alist-get 'enabled dbear-connect--pool-params))
   ("m" "Min Idle" "--pool-min-idle=" :class dbear-connect--pool-option)
   ("M" "Max Size" "--pool-max-size=" :class dbear-connect--pool-option)]
  ["Timeouts (ms)"
   :if (lambda () (alist-get 'enabled dbear-connect--pool-params))
   ("c" "Connection Timeout" "--pool-connection-timeout=" :class dbear-connect--pool-option)
   ("i" "Idle Timeout" "--pool-idle-timeout=" :class dbear-connect--pool-option)
   ("l" "Max Lifetime" "--pool-max-lifetime=" :class dbear-connect--pool-option)
   ("k" "Keepalive Time" "--pool-keepalive-time=" :class dbear-connect--pool-option)]
  ["Actions"
   ("RET" "Apply" dbear-connect-pool--apply)
   ("d" "Defaults" dbear-connect-pool--defaults)
   ("q" "Back" transient-quit-one)])

(transient-define-suffix dbear-connect-pool--apply ()
  "Apply pool settings."
  :transient nil
  (interactive)
  (when (fboundp 'dbear-connect-form--sync-subdialog-state)
    (dbear-connect-form--sync-subdialog-state 'pool))
  (message "Pool %s"
           (if (alist-get 'enabled dbear-connect--pool-params)
               (format "enabled: %d-%d connections"
                       (or (alist-get 'min-idle dbear-connect--pool-params) 1)
                       (or (alist-get 'max-size dbear-connect--pool-params) 10))
             "disabled")))

(transient-define-suffix dbear-connect-pool--defaults ()
  "Reset pool settings to defaults."
  :transient t
  (interactive)
  (setq dbear-connect--pool-params
        '((enabled . t)
          (min-idle . 1)
          (max-size . 10)
          (connection-timeout . 30000)
          (idle-timeout . 600000)
          (max-lifetime . 1800000)
          (keepalive-time . 0)))
  (message "Pool settings reset to defaults"))

(defun dbear-connect--build-pool-properties ()
  "Build pool properties map from current pool params."
  (when (and dbear-connect--pool-params
             (alist-get 'enabled dbear-connect--pool-params))
    `(("pool.enabled" . "true")
      ("pool.minIdle" . ,(number-to-string (or (alist-get 'min-idle dbear-connect--pool-params) 1)))
      ("pool.maxSize" . ,(number-to-string (or (alist-get 'max-size dbear-connect--pool-params) 10)))
      ("pool.connectionTimeout" . ,(number-to-string (or (alist-get 'connection-timeout dbear-connect--pool-params) 30000)))
      ("pool.idleTimeout" . ,(number-to-string (or (alist-get 'idle-timeout dbear-connect--pool-params) 600000)))
      ("pool.maxLifetime" . ,(number-to-string (or (alist-get 'max-lifetime dbear-connect--pool-params) 1800000)))
      ("pool.keepaliveTime" . ,(number-to-string (or (alist-get 'keepalive-time dbear-connect--pool-params) 0))))))

(defun dbear-connect--build-network-path ()
  "Build a dbear-network-path object from current hops."
  (when dbear-connect--network-hops
    (require 'dbear-eieio)
    (let ((hop-objects
           (mapcar (lambda (hop)
                     (let ((type (intern (alist-get 'type hop))))
                       (dbear-make-network-hop
                        :hop-type type
                        :host (alist-get 'host hop)
                        :port (let ((p (alist-get 'port hop)))
                                (if (stringp p) (string-to-number p)
                                  (or p (if (eq type 'ssh) 22 1080))))
                        :user (alist-get 'user hop)
                        :password (alist-get 'password hop)
                        :auth-type (pcase (alist-get 'auth-type hop)
                                     ("public-key" 'public-key)
                                     ("agent" 'agent)
                                     (_ 'password))
                        :private-key-path (alist-get 'private-key-path hop)
                        :passphrase (alist-get 'passphrase hop))))
                   dbear-connect--network-hops)))
      (dbear-make-network-path :hops hop-objects))))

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
  "Clear all SSH settings including jump hosts and proxy."
  :transient t
  (interactive)
  (setq dbear-connect--ssh-params
        '((enabled . nil)
          (host . "")
          (port . 22)
          (user . "")
          (auth-type . "password")))
  (setq dbear-connect--ssh-jump-hosts nil)
  (setq dbear-connect--proxy-params nil)
  (message "SSH settings cleared (including jump hosts and proxy)"))

(defun dbear-connect--build-proxy-config ()
  "Build a dbear-proxy-config object from current proxy params."
  (when (and dbear-connect--proxy-params
             (not (equal (alist-get 'type dbear-connect--proxy-params) "none"))
             (alist-get 'host dbear-connect--proxy-params))
    (require 'dbear-eieio)
    (dbear-make-proxy-config
     :type (intern (or (alist-get 'type dbear-connect--proxy-params) "none"))
     :host (alist-get 'host dbear-connect--proxy-params)
     :port (let ((p (alist-get 'port dbear-connect--proxy-params)))
             (if (stringp p) (string-to-number p) (or p 1080)))
     :user (alist-get 'user dbear-connect--proxy-params)
     :password (alist-get 'password dbear-connect--proxy-params))))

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
                   dbear-connect--ssh-jump-hosts))
          (proxy-config (dbear-connect--build-proxy-config)))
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
       :jump-hosts jump-host-objects
       :proxy proxy-config))))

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
   (call-interactively #'dbear-connect-ssh))

;;; SSL/TLS Configuration

(defclass dbear-connect--ssl-option (transient-option)
  ((always-read :initform t)))

(cl-defmethod transient-init-value ((obj dbear-connect--ssl-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssl-\\|=$" "" arg))))
    (oset obj value (alist-get key dbear-connect--ssl-params))))

(cl-defmethod transient-infix-read ((obj dbear-connect--ssl-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssl-\\|=$" "" arg)))
         (prompt (format "SSL %s: " (capitalize (symbol-name key))))
         (default (alist-get key dbear-connect--ssl-params)))
    (pcase key
      ('mode
       (completing-read prompt '("disable" "require" "verify-ca" "verify-full") nil t
                        (or default "disable")))
      ('ca
       (read-file-name "CA certificate file: " "~/" nil nil (or default "")))
      ('key
       (read-file-name "Client key file: " "~/" nil nil (or default "")))
      ('cert
       (read-file-name "Client certificate file: " "~/" nil nil (or default "")))
      (_ (read-string prompt (when default (format "%s" default)))))))

(cl-defmethod transient-infix-set ((obj dbear-connect--ssl-option) value)
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssl-\\|=$" "" arg))))
    (setf (alist-get key dbear-connect--ssl-params) value)
    (oset obj value value)))

(cl-defmethod transient-format-value ((obj dbear-connect--ssl-option))
  (let* ((arg (oref obj argument))
         (key (intern (replace-regexp-in-string "^--ssl-\\|=$" "" arg)))
         (value (oref obj value)))
    (if value
        (pcase key
          ((or 'ca 'key 'cert)
           (propertize (abbreviate-file-name value) 'face 'transient-value))
          (_ (propertize (format "%s" value) 'face 'transient-value)))
      (propertize "unset" 'face 'transient-inactive-value))))

(transient-define-prefix dbear-connect-ssl ()
  "SSL/TLS configuration."
  :value (lambda ()
           (unless dbear-connect--ssl-params
             (setq dbear-connect--ssl-params
                   '((mode . "disable"))))
           dbear-connect--ssl-params)
  ["SSL/TLS Settings"
   ("m" "SSL Mode" "--ssl-mode=" :class dbear-connect--ssl-option)
   ("c" "CA Certificate" "--ssl-ca=" :class dbear-connect--ssl-option)
   ("k" "Client Key" "--ssl-key=" :class dbear-connect--ssl-option)
   ("t" "Client Certificate" "--ssl-cert=" :class dbear-connect--ssl-option)]
  ["Actions"
   ("RET" "Apply" dbear-connect-ssl--apply)
   ("C" "Clear All" dbear-connect-ssl--clear)
   ("q" "Back" transient-quit-one)])

(transient-define-suffix dbear-connect-ssl--apply ()
  "Apply SSL settings and return to previous transient."
  :transient nil
  (interactive)
  (when (fboundp 'dbear-connect-form--sync-subdialog-state)
    (dbear-connect-form--sync-subdialog-state 'ssl))
  (message "SSL settings applied (mode: %s)"
           (or (alist-get 'mode dbear-connect--ssl-params) "disable"))
  (transient-quit-one))

(transient-define-suffix dbear-connect-ssl--clear ()
  "Clear all SSL settings."
  :transient t
  (interactive)
  (setq dbear-connect--ssl-params '((mode . "disable")))
  (when (fboundp 'dbear-connect-form--sync-subdialog-state)
    (dbear-connect-form--sync-subdialog-state 'ssl))
  (message "SSL settings cleared"))

(defun dbear-connect--ssl-status ()
  "Return SSL status string for display."
  (let ((mode (and dbear-connect--ssl-params
                   (alist-get 'mode dbear-connect--ssl-params))))
    (if (and mode (not (equal mode "disable")))
        (format "SSL: %s" mode)
      "SSL: disabled")))

(transient-define-suffix dbear-connect--ssl-suffix ()
  "Configure SSL/TLS."
  :description #'dbear-connect--ssl-status
  :transient nil
  (interactive)
  (call-interactively #'dbear-connect-ssl))

;;; PostgreSQL

(defun dbear-connect-postgresql (&optional initial-params)
  "Open PostgreSQL connection form."
  (interactive)
  (dbear-connect-form-open "postgresql" initial-params))

;;; MySQL

(defun dbear-connect-mysql (&optional initial-params)
  "Open MySQL/MariaDB connection form."
  (interactive)
  (dbear-connect-form-open "mysql" initial-params))

;;; Generic Driver

(defun dbear-connect-generic-driver (driver-info)
  "Open connection dialog for DRIVER-INFO."
  (let* ((driver-id (alist-get 'id driver-info))
         (_driver-name (alist-get 'name driver-info))
         (default-port (alist-get 'default_port driver-info))
         (_url-template (alist-get 'url_template driver-info))
         (init-params `((driver . ,driver-id)
                        (name . "")
                        (host . "localhost")
                        (port . ,(or default-port 0))
                        (database . "")
                        (user . ""))))
    (setq dbear-connect--current-params (copy-tree init-params))
    (dbear-connect-generic init-params)))

(defun dbear-connect-generic (&optional initial-params)
  "Open generic database connection form."
  (interactive)
  (dbear-connect-form-open
   (or (and initial-params (alist-get 'driver initial-params)) "generic")
   initial-params))

;;; SQLite

(defun dbear-connect-sqlite (&optional initial-params)
  "Open SQLite connection form."
  (interactive)
  (dbear-connect-form-open "sqlite" initial-params))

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

(defun dbear-connect--handle-driver-required (data _conn-id _display-name)
  "Handle driver_required response DATA for CONN-ID with DISPLAY-NAME."
  (let* ((driver-id (alist-get 'driver_id data))
         (driver-name (alist-get 'driver_name data))
         (_artifacts (alist-get 'maven_artifacts data)))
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
                             (dbear-error-driver-missing driver-id)
                             (message "Driver download failed: %s" err))))
      (message "Connection cancelled - driver not available"))))

(defun dbear-connect--handle-driver-not-installed (driver-id _conn-id _display-name)
  "Handle DRIVER_NOT_INSTALLED error for DRIVER-ID.
CONN-ID and DISPLAY-NAME are used for retry after download."
  (if (yes-or-no-p (format "Driver '%s' not installed. Download it? " driver-id))
      (progn
        (message "Downloading driver %s (this may take a moment)..." driver-id)
        (dbear-core-download-driver
         driver-id
         :callback (lambda (response)
                     (let* ((data (alist-get 'data response))
                            (available (alist-get 'available data)))
                       (if available
                           (progn
                             (message "Driver %s installed. Retrying connection..." driver-id)
                             (run-with-timer 0.5 nil #'dbear-connect--do-connect))
                         (message "Driver download completed but driver not available"))))
         :error-callback (lambda (err)
                           (message "Driver download failed: %s" err))))
    (message "Connection cancelled - driver not available")))

(defun dbear-connect--do-connect ()
  "Connect to the database.
Reads connection parameters from `dbear-connect--current-params'.
Save flags are read from the params alist (keys: save-connection, save-password)
or from transient args if called from a transient context."
  (interactive)
   (let* ((args (and (fboundp 'transient-args)
                     (condition-case nil
                         (transient-args transient-current-command)
                       (error nil))))
          (save-connection (or (alist-get 'save-connection dbear-connect--current-params)
                               (member "--save-connection" (or args '()))))
          (save-password (or (alist-get 'save-password dbear-connect--current-params)
                             (member "--save-password" (or args '()))))
          (params dbear-connect--current-params)
         (driver (alist-get 'driver params))
         (name (alist-get 'name params))
         (host (alist-get 'host params))
         (port (alist-get 'port params))
         (database (alist-get 'database params))
         (user (alist-get 'user params))
         (password (alist-get 'password params))
         (editing-id (alist-get 'editing-id params))
         (conn-id (or editing-id (dbear-connect--generate-id)))
         (url (dbear-connect--build-jdbc-url driver host port database))
         (network-path (dbear-connect--build-network-path))
         (ssh-config (unless network-path (dbear-connect--build-ssh-config)))
         (pool-props (dbear-connect--build-pool-properties))
         (display-name (if (and name (not (string-empty-p name)))
                           name
                         (or database conn-id))))
    (message "Connecting to %s%s%s..."
             display-name
             (cond (network-path (format " (via %d hops)" (length dbear-connect--network-hops)))
                   (ssh-config " (via SSH tunnel)")
                   (t ""))
             (if pool-props " (pooled)" ""))
    (dbear-core-connect
     :id conn-id
     :name (when (and name (not (string-empty-p name))) name)
     :driver driver
     :host host
     :port (when port (if (stringp port) (string-to-number port) port))
     :database database
     :user user
     :password password
     :save-connection (and (or save-connection save-password editing-id) t)
     :save-password (and save-password t)
     :network-path network-path
     :ssh-config ssh-config
     :properties (dbear-connect--build-all-properties)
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
                                 (network-path . ,(and network-path t))
                                 (ssh-enabled . ,(and ssh-config t))
                                 (pooled . ,(and pool-props t))
                                 ,@data)
                               dbear-connect--active-connections)
                      (run-with-timer 0 nil (lambda () (run-hook-with-args 'dbear-connect--connection-added-hook conn-id)))
                      (let ((save-err (alist-get 'save_error data)))
                        (if (and save-err (not (eq save-err :null)))
                            (progn
                              (display-warning 'dbear
                                               (format "Connected to %s, but failed to save connection: %s"
                                                       display-name save-err)
                                               :warning)
                              (message "Connected to %s (WARNING: save failed: %s)" display-name save-err))
                          (message "Connected to %s%s%s"
                                   display-name
                                   (cond (network-path (format " (via %d hops)" (length dbear-connect--network-hops)))
                                         (ssh-config " (via SSH tunnel)")
                                         (t ""))
                                   (if pool-props " (pooled)" ""))))
                      (when (fboundp 'dbear-notify-connection-established)
                        (dbear-notify-connection-established conn-id))
                      (require 'dbear-browser)
                      (dbear-browser-open conn-id))
                    (t
                     (message "Connection response: %s" status)))))
     :error-callback (lambda (err)
                       (let ((err-str (format "%s" err)))
                         (if (string-match-p "DRIVER_NOT_INSTALLED" err-str)
                             ;; Trigger driver download flow
                             (dbear-connect--handle-driver-not-installed driver conn-id display-name)
                           (dbear-error-connection-failed 
                            (or host "localhost")
                            (or port 0)
                            err-str)))))))

(defun dbear-connect--build-all-properties ()
  "Build combined properties alist from pool and SSL params.
Network path and SSH config are passed as dedicated arguments to
`dbear-core-connect' and are intentionally excluded here to avoid
duplication."
  (let ((props nil))
    ;; Connection pool
    (let ((pool-props (dbear-connect--build-pool-properties)))
      (when pool-props
        (setq props (append pool-props props))))
    ;; SSL/TLS
    (let ((ssl-mode (and dbear-connect--ssl-params
                         (alist-get 'mode dbear-connect--ssl-params))))
      (when (and ssl-mode (not (equal ssl-mode "disable")))
        (push `("ssl.mode" . ,ssl-mode) props)
        (when (alist-get 'ca dbear-connect--ssl-params)
          (push `("ssl.ca" . ,(alist-get 'ca dbear-connect--ssl-params)) props))
        (when (alist-get 'key dbear-connect--ssl-params)
          (push `("ssl.key" . ,(alist-get 'key dbear-connect--ssl-params)) props))
        (when (alist-get 'cert dbear-connect--ssl-params)
          (push `("ssl.cert" . ,(alist-get 'cert dbear-connect--ssl-params)) props))))
    ;; Existing custom properties from saved connection (excluding managed
    ;; network/SSH/pool/SSL keys so cleared settings are never resurrected)
    (let ((existing (alist-get 'properties dbear-connect--current-params)))
      (when existing
        (dolist (pair existing)
          (let ((k (format "%s" (car pair))))
            (unless (or (assoc (car pair) props)
                        (string-match-p "\\`\\(?:network\\.hops\\.\\|ssh\\.\\|pool\\.\\|ssl\\.\\)" k))
              (push pair props))))))
    props))

(defun dbear-connect--test-connection ()
  "Test the database connection.
Reads parameters from `dbear-connect--current-params' and includes
network path / SSH / proxy properties so the test uses the full
connection path."
  (interactive)
  (let* ((params dbear-connect--current-params)
         (driver (alist-get 'driver params))
         (host (alist-get 'host params))
         (port (alist-get 'port params))
         (database (alist-get 'database params))
         (user (alist-get 'user params))
         (password (alist-get 'password params))
         ;; Collect network properties
         (network-path (dbear-connect--build-network-path))
         (ssh-config (unless network-path (dbear-connect--build-ssh-config)))
         (properties (dbear-connect--build-all-properties))
         (start-time (float-time)))
    (message "Testing connection to %s..." database)
    (dbear-core-test-connection
     :driver driver
     :host host
     :port (when port (if (stringp port) (string-to-number port) port))
     :database database
     :user user
     :password password
     :network-path network-path
     :ssh-config ssh-config
     :properties properties
     :callback (lambda (_response)
                 (let ((elapsed (- (float-time) start-time)))
                   (message "Connection successful! (%.1fs)" elapsed)))
     :error-callback (lambda (err)
                       (dbear-error-connection-failed 
                        (or host "localhost")
                        (or port 0)
                        (format "%s" err))))))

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
               (run-with-timer 0 nil (lambda () (run-hook-with-args 'dbear-connect--connection-removed-hook conn-id)))
               (when (fboundp 'dbear-notify-connection-lost)
                 (dbear-notify-connection-lost conn-id))
               (message "Disconnected: %s" conn-id))
   :error-callback (lambda (err)
                     (message "Disconnect failed: %s" err))))

(defun dbear-connect-from-saved (saved-id)
  "Connect using saved connection SAVED-ID.
If the connection has a saved password, uses it directly.
Otherwise prompts for password."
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
                      (database (alist-get 'database data)))
                 (setq dbear-connect--current-params
                       `((driver . ,driver)
                         (host . ,(alist-get 'host data))
                         (port . ,(alist-get 'port data))
                         (database . ,database)
                         (user . ,(alist-get 'user data))
                         (properties . ,(alist-get 'properties data))))
                 (dbear-connect--apply-saved-properties (alist-get 'properties data))
                 (if (eq (alist-get 'has_password data) t)
                     (dbear-connect--do-connect-with-saved-password saved-id)
                   (let ((password (read-passwd
                                    (format "Password for %s@%s: "
                                            (alist-get 'user data)
                                            (alist-get 'host data)))))
                     (dbear-connect--do-connect-with-explicit-password
                      saved-id password)))))
   :error-callback (lambda (err)
                     (message "Failed to load saved connection: %s" err))))

(defun dbear-connect--do-connect-with-explicit-password (saved-id password)
  "Connect using saved connection SAVED-ID with explicit PASSWORD."
  (let* ((params dbear-connect--current-params)
         (database (alist-get 'database params)))
    (message "Connecting to %s..." database)
    (dbear-core-connect
     :id saved-id
     :driver (alist-get 'driver params)
     :host (alist-get 'host params)
     :port (alist-get 'port params)
     :database database
     :user (alist-get 'user params)
     :password password
     :properties (alist-get 'properties params)
     :callback (lambda (resp)
                 (let ((conn-data (alist-get 'data resp)))
                   (puthash saved-id conn-data dbear-connect--active-connections)
                   (run-with-timer 0 nil (lambda () (run-hook-with-args 'dbear-connect--connection-added-hook saved-id)))
                   (message "Connected to %s" database)
                   (when (fboundp 'dbear-notify-connection-established)
                     (dbear-notify-connection-established saved-id))
                   (require 'dbear-browser)
                   (dbear-browser-open saved-id)))
     :error-callback (lambda (err)
                       (dbear-error-handle (format "Connection failed: %s" err)
                                           (format "Connecting to %s" database))))))

;;; Connection Switching

(defvar dbear-connect--current-connection nil
  "The last-selected connection ID.
Used as default for new operations (query, browser) when no
buffer-local connection-id is available.  Set by `dbear-connect-switch'.")

(defun dbear-connect-current-connection ()
  "Return the current default connection ID, or nil."
  dbear-connect--current-connection)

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

;;; URL-based Quick Connect

(defun dbear-connect-url (url)
  "Connect using a database URL.
Supports formats: postgresql://user:pass@host:port/db
                  mysql://user:pass@host:port/db
                  sqlite:///path/to/db"
  (interactive "sDatabase URL: ")
  (let ((parsed (dbear-connect--parse-url url)))
    (if parsed
        (progn
          (setq dbear-connect--current-params parsed)
          (dbear-connect--do-connect))
      (user-error "Could not parse URL: %s" url))))

(defun dbear-connect--parse-url (url)
  "Parse a database URL into connection parameters."
  (when (string-match
         "\\`\\([a-z]+\\)://\\(?:\\([^:@]+\\)\\(?::\\([^@]*\\)\\)?@\\)?\\([^/:]*\\)\\(?::\\([0-9]+\\)\\)?\\(?:/\\(.*\\)\\)?\\'"
         url)
    (let ((driver (match-string 1 url))
          (user (match-string 2 url))
          (password (match-string 3 url))
          (host (match-string 4 url))
          (port (match-string 5 url))
          (database (match-string 6 url)))
      `((driver . ,(pcase driver
                     ("postgres" "postgresql")
                     ("pg" "postgresql")
                     (_ driver)))
        (host . ,(or host "localhost"))
        (port . ,(when port (string-to-number port)))
        (database . ,(or database ""))
        (user . ,(or user ""))
        (password . ,(or password ""))))))

(provide 'dbear-connect)
;;; dbear-connect.el ends here
