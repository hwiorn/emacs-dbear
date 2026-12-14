;;; dbear-connect-form.el --- DBear Connection Form (widget.el) -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Widget.el-based connection form for SQL databases.
;; Replaces transient infix fields with a proper form buffer
;; (emacs-edbi style), while keeping transient for menus/actions.
;;
;; Supported drivers: PostgreSQL, MySQL, SQLite, Generic.
;; Each driver has specific default values and field layout.

;;; Code:

(require 'dbear-widget)
(require 'dbear-faces)

(declare-function dbear-connect--do-connect "dbear-connect")
(declare-function dbear-connect--test-connection "dbear-connect")
(declare-function dbear-connect--network-path-status "dbear-connect")
(declare-function dbear-connect--pool-status "dbear-connect")
(declare-function dbear-connect--ssl-status "dbear-connect")
(declare-function dbear-connect-network-path "dbear-connect")
(declare-function dbear-connect-pool "dbear-connect")
(declare-function dbear-connect-ssl "dbear-connect")
(declare-function dbear-connect--load-saved-connections "dbear-connect")
(declare-function dbear-connect--build-all-properties "dbear-connect")
(declare-function dbear-core-save-connection "dbear-core")
(declare-function dbear-core-update-saved-connection "dbear-core")

(defvar dbear-connect--current-params)
(defvar dbear-connect--network-hops)
(defvar dbear-connect--pool-params)
(defvar dbear-connect--ssl-params)

;;; Driver Definitions

(defconst dbear-connect-form--driver-defaults
  '(("postgresql" . ((name . "")
                     (host . "localhost")
                     (port . 5432)
                     (database . "postgres")
                     (user . "postgres")))
    ("mysql"      . ((name . "")
                     (host . "localhost")
                     (port . 3306)
                     (database . "mysql")
                     (user . "root")))
    ("sqlite"     . ((name . "")
                     (database . ":memory:")))
    ("generic"    . ((name . "")
                     (host . "localhost")
                     (port . 0)
                     (database . "")
                     (user . ""))))
  "Default connection parameters per driver.")

(defconst dbear-connect-form--driver-titles
  '(("postgresql" . "PostgreSQL Connection")
    ("mysql"      . "MySQL/MariaDB Connection")
    ("sqlite"     . "SQLite Connection")
    ("generic"    . "Database Connection"))
  "Form title per driver.")

;;; Form Buffer

(defvar-local dbear-connect-form--driver nil
  "Driver type for this form buffer.")

(defvar-local dbear-connect-form--params nil
  "Buffer-local connection parameter alist isolated to this form buffer.")

(defvar-local dbear-connect-form--network-hops nil
  "Buffer-local network hops snapshot isolated to this form buffer.")

(defvar-local dbear-connect-form--ssh-params nil
  "Buffer-local SSH parameters snapshot isolated to this form buffer.")

(defvar-local dbear-connect-form--pool-params nil
  "Buffer-local pool parameters snapshot isolated to this form buffer.")

(defvar-local dbear-connect-form--ssl-params nil
  "Buffer-local SSL parameters snapshot isolated to this form buffer.")

(defvar-local dbear-connect-form--password-entered nil
  "Non-nil once a password has been entered in this form session.")

(defun dbear-connect-form-open (driver &optional initial-params)
  "Open a widget form for DRIVER connection.
DRIVER is one of \"postgresql\", \"mysql\", \"sqlite\", \"generic\".
INITIAL-PARAMS is an optional alist to pre-fill the form (for editing).
When INITIAL-PARAMS is nil, always starts fresh from DRIVER defaults without
inheriting stale global `dbear-connect--current-params' or `editing-id'."
  (let* ((defaults (cdr (assoc driver dbear-connect-form--driver-defaults)))
         (title (or (cdr (assoc driver dbear-connect-form--driver-titles))
                    "Database Connection"))
         (params (if initial-params
                     (copy-tree initial-params)
                   (cons (cons 'driver driver) (copy-tree defaults))))
         (init-hops (when initial-params
                      (copy-tree (and (boundp 'dbear-connect--network-hops)
                                      dbear-connect--network-hops))))
         (init-ssh (when initial-params
                     (copy-tree (and (boundp 'dbear-connect--ssh-params)
                                     dbear-connect--ssh-params))))
         (init-pool (when initial-params
                      (copy-tree (and (boundp 'dbear-connect--pool-params)
                                      dbear-connect--pool-params))))
         (init-ssl (when initial-params
                     (copy-tree (and (boundp 'dbear-connect--ssl-params)
                                     dbear-connect--ssl-params))))
         (buf-name (format "*DBear: %s*" title)))
    ;; Ensure driver is set in params
    (unless (alist-get 'driver params)
      (setf (alist-get 'driver params) driver))
    (let ((merged (copy-tree (dbear-connect-form--merge-defaults params driver)))
          (dbear-connect--network-hops init-hops)
          (dbear-connect--ssh-params init-ssh)
          (dbear-connect--pool-params init-pool)
          (dbear-connect--ssl-params init-ssl))
      ;; Create form
      (dbear-widget-form-create
       buf-name title
       (lambda () (dbear-connect-form--insert-fields driver))
       #'dbear-connect-form--on-submit
       #'dbear-connect-form--on-cancel
       14)
      ;; Set buffer-local driver and isolated parameter/network snapshots
      (setq dbear-connect-form--driver driver
            dbear-connect-form--params merged
            dbear-connect-form--network-hops init-hops
            dbear-connect-form--ssh-params init-ssh
            dbear-connect-form--pool-params init-pool
            dbear-connect-form--ssl-params init-ssl
            dbear-connect-form--password-entered nil
            dbear-connect--current-params (copy-tree merged))
      ;; Pre-fill values from buffer-local params
      (dbear-connect-form--fill-values (current-buffer) dbear-connect-form--params driver))
    ;; Check driver availability and show warning if missing
    (when (fboundp 'dbear-core-check-driver)
      (dbear-core-check-driver
       driver
       :callback (lambda (response)
                   (let ((available (alist-get 'available (alist-get 'data response))))
                     (unless available
                       (message "Warning: Driver '%s' is not installed. It will be downloaded on connect." driver))))
       :error-callback (lambda (_) nil)))))

(defun dbear-connect-form--merge-defaults (params driver)
  "Merge PARAMS with default values for DRIVER."
  (let* ((defaults (cdr (assoc driver dbear-connect-form--driver-defaults)))
         (result (copy-alist params)))
    (dolist (pair defaults)
      (unless (alist-get (car pair) result)
        (setf (alist-get (car pair) result) (cdr pair))))
    (unless (alist-get 'driver result)
      (setf (alist-get 'driver result) driver))
    result))

;;; Field Insertion

(defun dbear-connect-form--insert-fields (driver)
  "Insert form fields for DRIVER type."
  (pcase driver
    ("sqlite"  (dbear-connect-form--insert-sqlite-fields))
    (_         (dbear-connect-form--insert-server-fields driver))))

(defun dbear-connect-form--insert-server-fields (_driver)
  "Insert form fields for server-based _DRIVER (PostgreSQL, MySQL, Generic)."
  (dbear-widget-text-field "Name" "" nil nil 'name)
  (dbear-widget-text-field "Host" "localhost" nil nil 'host)
  (dbear-widget-number-field "Port" nil nil nil 'port)
  (dbear-widget-text-field "Database" "" nil nil 'database)
  (dbear-widget-text-field "User" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  ;; Save options
  (dbear-widget-checkbox "Save connection" nil nil 'save-connection)
  (dbear-widget-checkbox "Save password" nil nil 'save-password)
  (dbear-widget-blank-line)
  ;; Status lines for network, pool, and SSL
  (dbear-widget-status-line "Network"
                            (if (bound-and-true-p dbear-connect--network-hops)
                                (dbear-connect--network-path-status)
                              "direct"))
  (dbear-widget-status-line "Pool"
                            (if (bound-and-true-p dbear-connect--pool-params)
                                (dbear-connect--pool-status)
                              "disabled"))
  (dbear-widget-status-line "SSL"
                            (if (bound-and-true-p dbear-connect--ssl-params)
                                (dbear-connect--ssl-status)
                              "disabled"))
  (dbear-widget-blank-line)
  ;; Buttons
  (dbear-widget-button-row
   (list "Connect" #'dbear-connect-form--do-connect 'dbear-form-button-primary)
   (list "Save" #'dbear-connect-form--do-save)
   (list "Test" #'dbear-connect-form--do-test)
   (list "Network" #'dbear-connect-form--open-network)
   (list "Pool" #'dbear-connect-form--open-pool)
   (list "SSL" #'dbear-connect-form--open-ssl)
   (list "Cancel" #'dbear-connect-form--on-cancel))
  (dbear-widget-blank-line)
  ;; Key hints
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel  " 'face 'dbear-form-status))
  (insert (propertize "TAB" 'face 'dbear-form-status))
  (insert (propertize " next field" 'face 'dbear-form-status))
  (insert "\n"))

(defun dbear-connect-form--insert-sqlite-fields ()
  "Insert form fields for SQLite connection."
  (dbear-widget-text-field "Name" "" nil nil 'name)
  (dbear-widget-file-field "Database File" ":memory:" nil nil 'database)
  (dbear-widget-blank-line)
  ;; Save options
  (dbear-widget-checkbox "Save connection" nil nil 'save-connection)
  (dbear-widget-blank-line)
  ;; Buttons
  (dbear-widget-button-row
   (list "Connect" #'dbear-connect-form--do-connect 'dbear-form-button-primary)
   (list "Save" #'dbear-connect-form--do-save)
   (list "Test" #'dbear-connect-form--do-test)
   (list "Cancel" #'dbear-connect-form--on-cancel))
  (dbear-widget-blank-line)
  ;; Key hints
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " connect  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel  " 'face 'dbear-form-status))
  (insert (propertize "TAB" 'face 'dbear-form-status))
  (insert (propertize " next field" 'face 'dbear-form-status))
  (insert "\n"))

;;; Pre-fill Values

(defun dbear-connect-form--fill-values (buffer params driver)
  "Pre-fill form BUFFER with PARAMS for DRIVER."
  (when (buffer-live-p buffer)
    (let ((values nil))
      (when-let* ((v (alist-get 'name params)))
        (push (cons 'name (format "%s" v)) values))
      (unless (equal driver "sqlite")
        (when-let* ((v (alist-get 'host params)))
          (push (cons 'host (format "%s" v)) values))
        (when-let* ((v (alist-get 'port params)))
          (push (cons 'port (format "%s" v)) values))
        (when-let* ((v (alist-get 'user params)))
          (push (cons 'user (format "%s" v)) values)))
      (when-let* ((v (alist-get 'database params)))
        (push (cons 'database (format "%s" v)) values))
      ;; Pre-check save boxes if editing an existing connection
      (when (alist-get 'editing-id params)
        (push (cons 'save-connection t) values)
        (push (cons 'save-password t) values))
      (when values
        (dbear-widget-form-set buffer values)))))

;;; Form → Params Sync

(defun dbear-connect-form--sync-params ()
  "Sync form field values to buffer-local `dbear-connect-form--params'."
  (let ((values (dbear-widget-form-read (current-buffer))))
    (unless dbear-connect-form--params
      (setq dbear-connect-form--params (copy-tree dbear-connect--current-params)))
    ;; Update buffer-local params from form values
    (dolist (pair values)
      (let ((key (car pair))
            (val (cdr pair)))
        (pcase key
          ('save-connection nil)  ; handled separately
          ('save-password nil)    ; handled separately
          ('port
           (let ((trimmed (if (stringp val) (string-trim val) val)))
             (cond
              ((or (null trimmed) (and (stringp trimmed) (string-empty-p trimmed)))
               (setf (alist-get 'port dbear-connect-form--params) nil))
              ((and (stringp trimmed) (string-match-p "\\`[0-9]+\\'" trimmed))
               (let ((num (string-to-number trimmed)))
                 (unless (and (integerp num) (<= 1 num) (<= num 65535))
                   (user-error "Invalid port: %s (must be 1-65535)" trimmed))
                 (setf (alist-get 'port dbear-connect-form--params) num)))
              ((and (integerp trimmed) (<= 1 trimmed) (<= trimmed 65535))
               (setf (alist-get 'port dbear-connect-form--params) trimmed))
              (t
               (user-error "Invalid port: %s (must be 1-65535)" trimmed)))))
          ('password
           (if (and (stringp val) (not (string-empty-p val)))
               (progn
                 (setq dbear-connect-form--password-entered t)
                 (setf (alist-get 'password dbear-connect-form--params) val))
             ;; Explicitly clear buffered password on new forms or when user cleared a previously typed value
             (when (or (not (alist-get 'editing-id dbear-connect-form--params))
                       dbear-connect-form--password-entered)
               (setf (alist-get 'password dbear-connect-form--params) nil))))
          (_
           (setf (alist-get key dbear-connect-form--params)
                 (if (and (stringp val) (string-empty-p val)) nil val))))))
    ;; Return explicit boolean save flags
    (let ((save-conn (and (alist-get 'save-connection values) t))
          (save-pass (and (alist-get 'save-password values) t)))
      (cons save-conn save-pass))))

;;; Actions

(defun dbear-connect-form--do-save ()
  "Save connection without connecting."
  (interactive)
  (let ((save-flags (dbear-connect-form--sync-params)))
    (dbear-connect-form--save-only (cdr save-flags))))

(defun dbear-connect-form--save-only (&optional save-password)
  "Save or update the connection based on whether editing-id is set.
When SAVE-PASSWORD is non-nil, persist the password; otherwise omit it."
  (let* ((params (copy-tree (or dbear-connect-form--params dbear-connect--current-params)))
         (dbear-connect--current-params params)
         (dbear-connect--network-hops dbear-connect-form--network-hops)
         (dbear-connect--ssh-params dbear-connect-form--ssh-params)
         (dbear-connect--pool-params dbear-connect-form--pool-params)
         (dbear-connect--ssl-params dbear-connect-form--ssl-params)
         (editing-id (alist-get 'editing-id params))
         (persist-pass (if save-password t :false))
         (network-path (dbear-connect--build-network-path))
         (ssh-config (unless network-path (dbear-connect--build-ssh-config)))
         (all-props (copy-alist (or (dbear-connect--build-all-properties) '())))
         (_ (progn
              (when network-path
                (require 'dbear-eieio)
                (dolist (prop (dbear-network-path-to-properties network-path))
                  (push prop all-props)))
              (when (and ssh-config (not network-path))
                (require 'dbear-eieio)
                (dolist (prop (dbear-ssh-config-to-properties ssh-config))
                  (push prop all-props)))
              (unless save-password
                (setq all-props
                      (cl-remove-if
                       (lambda (kv)
                         (let ((k (downcase (format "%s" (car kv)))))
                           (or (string-match-p "password\\|passphrase\\|secret" k))))
                       all-props)))))
         (conn-params `((driver   . ,(alist-get 'driver params))
                        (name     . ,(alist-get 'name params))
                        (host     . ,(alist-get 'host params))
                        (port     . ,(let* ((p (alist-get 'port params))
                                              (parsed (cond
                                                       ((null p) nil)
                                                       ((integerp p) p)
                                                       ((and (stringp p)
                                                             (string-match-p "\\`[0-9]+\\'" (string-trim p)))
                                                        (string-to-number (string-trim p)))
                                                       (t (user-error "Invalid port: %s (must be 1-65535)" p)))))
                                         (when parsed
                                           (unless (and (<= 1 parsed) (<= parsed 65535))
                                             (user-error "Invalid port: %s (must be 1-65535)" parsed)))
                                         parsed))
                        (database . ,(alist-get 'database params))
                        (user     . ,(alist-get 'user params))
                        (password . ,(when save-password (alist-get 'password params)))
                        (save_password . ,persist-pass)
                        ;; Send an explicit empty hash-table ({}) when all properties were cleared
                        ;; so Rust distinguishes explicit deletion from omitted (None / no-op).
                        (properties . ,(if all-props all-props (make-hash-table :test 'equal))))))
    (if editing-id
        (dbear-core-update-saved-connection
         editing-id conn-params
         :callback (lambda (response)
                     (message "Connection updated: %s"
                              (or (alist-get 'id (alist-get 'data response)) editing-id))
                     (dbear-connect--load-saved-connections))
         :error-callback (lambda (err)
                           (message "Failed to update connection: %s" err)))
      (dbear-core-save-connection
       conn-params
       :callback (lambda (response)
                   (message "Connection saved: %s"
                            (or (alist-get 'id (alist-get 'data response)) "ok"))
                   (dbear-connect--load-saved-connections))
       :error-callback (lambda (err)
                         (message "Failed to save connection: %s" err))))))

(defun dbear-connect-form--do-connect ()
  "Connect from the widget form."
  (interactive)
  (let* ((save-flags (dbear-connect-form--sync-params))
         (local-params (copy-tree (or dbear-connect-form--params
                                      dbear-connect--current-params))))
    ;; Store explicit boolean save flags in isolated params
    (setf (alist-get 'save-connection local-params)
          (if (car save-flags) t nil))
    (setf (alist-get 'save-password local-params)
          (if (cdr save-flags) t nil))
    ;; Kill form buffer, then connect using this form's isolated params & network config
    (let ((buf (current-buffer))
          (dbear-connect--current-params local-params)
          (dbear-connect--network-hops dbear-connect-form--network-hops)
          (dbear-connect--ssh-params dbear-connect-form--ssh-params)
          (dbear-connect--pool-params dbear-connect-form--pool-params)
          (dbear-connect--ssl-params dbear-connect-form--ssl-params))
      (dbear-connect--do-connect)
      (when (buffer-live-p buf)
        (kill-buffer buf)))))

(defun dbear-connect-form--do-test ()
  "Test connection from the widget form."
  (interactive)
  (dbear-connect-form--sync-params)
  (let ((dbear-connect--current-params
         (copy-tree (or dbear-connect-form--params
                        dbear-connect--current-params)))
        (dbear-connect--network-hops dbear-connect-form--network-hops)
        (dbear-connect--ssh-params dbear-connect-form--ssh-params)
        (dbear-connect--pool-params dbear-connect-form--pool-params)
        (dbear-connect--ssl-params dbear-connect-form--ssl-params))
    (dbear-connect--test-connection)))

(defvar dbear-connect-form--active-form-buffer nil
  "Originating connection form buffer while editing a network/pool/SSL sub-dialog.")

(defun dbear-connect-form--sync-subdialog-state (&optional section)
  "Copy only the edited SECTION (`network', `pool', or `ssl') back into the active form buffer."
  (when (buffer-live-p dbear-connect-form--active-form-buffer)
    (with-current-buffer dbear-connect-form--active-form-buffer
      (when (memq section '(nil network))
        (when (boundp 'dbear-connect--network-hops)
          (setq dbear-connect-form--network-hops (copy-tree dbear-connect--network-hops)))
        (when (boundp 'dbear-connect--ssh-params)
          (setq dbear-connect-form--ssh-params (copy-tree dbear-connect--ssh-params))))
      (when (memq section '(nil pool))
        (when (boundp 'dbear-connect--pool-params)
          (setq dbear-connect-form--pool-params (copy-tree dbear-connect--pool-params))))
      (when (memq section '(nil ssl))
        (when (boundp 'dbear-connect--ssl-params)
          (setq dbear-connect-form--ssl-params (copy-tree dbear-connect--ssl-params)))))))

(defun dbear-connect-form--open-network ()
  "Open network path configuration from the widget form."
  (interactive)
  (dbear-connect-form--sync-params)
  (setq dbear-connect-form--active-form-buffer (current-buffer)
        dbear-connect--network-hops (copy-tree dbear-connect-form--network-hops)
        dbear-connect--ssh-params (copy-tree dbear-connect-form--ssh-params))
  (call-interactively #'dbear-connect-network-path))

(defun dbear-connect-form--open-pool ()
  "Open pool configuration from the widget form."
  (interactive)
  (dbear-connect-form--sync-params)
  (setq dbear-connect-form--active-form-buffer (current-buffer)
        dbear-connect--pool-params (copy-tree dbear-connect-form--pool-params))
  (call-interactively #'dbear-connect-pool))

(defun dbear-connect-form--open-ssl ()
  "Open SSL/TLS configuration from the widget form."
  (interactive)
  (dbear-connect-form--sync-params)
  (setq dbear-connect-form--active-form-buffer (current-buffer)
        dbear-connect--ssl-params (copy-tree dbear-connect-form--ssl-params))
  (call-interactively #'dbear-connect-ssl))

(defun dbear-connect-form--on-submit (values)
  "Handle form submission with VALUES."
  (ignore values)
  (dbear-connect-form--do-connect))

(defun dbear-connect-form--on-cancel ()
  "Handle form cancellation."
  (interactive)
  (kill-buffer))

(provide 'dbear-connect-form)
;;; dbear-connect-form.el ends here
