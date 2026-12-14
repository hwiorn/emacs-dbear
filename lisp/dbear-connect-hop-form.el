;;; dbear-connect-hop-form.el --- DBear SSH/Proxy Hop Form (widget.el) -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Widget.el-based forms for adding SSH and Proxy hops to the
;; network path configuration.  Replaces sequential minibuffer
;; prompts with a proper form buffer.
;;
;; Two form types:
;; - SSH hop: host, port, user, auth-type, password/key/passphrase
;; - Proxy hop: type, host, port, user, password

;;; Code:

(require 'dbear-widget)
(require 'dbear-faces)

(defvar dbear-connect--network-hops)
(defvar dbear-connect--ssh-jump-hosts)

;;; Buffer-local State

(defvar-local dbear-connect-hop-form--type nil
  "Hop type for this form: ssh, ssh-jump, or proxy.")

(defvar-local dbear-connect-hop-form--callback nil
  "Callback called with hop alist on submit.")

;;; SSH Hop Form

(defun dbear-connect-hop-form-open-ssh (&optional callback)
  "Open a widget form for adding an SSH hop.
CALLBACK is called with the hop alist on submit."
  (let ((buf-name "*DBear: Add SSH Hop*"))
    (dbear-widget-form-create
     buf-name "Add SSH Hop"
     #'dbear-connect-hop-form--insert-ssh-fields
     #'dbear-connect-hop-form--ssh-submit
     #'dbear-connect-hop-form--on-cancel
     16)
    (setq dbear-connect-hop-form--type 'ssh)
    (setq dbear-connect-hop-form--callback callback)))

(defun dbear-connect-hop-form-open-ssh-jump (&optional callback)
  "Open a widget form for adding an SSH jump host (legacy).
CALLBACK is called with the jump host alist on submit."
  (let ((buf-name "*DBear: Add Jump Host*"))
    (dbear-widget-form-create
     buf-name "Add SSH Jump Host"
     #'dbear-connect-hop-form--insert-ssh-fields
     #'dbear-connect-hop-form--ssh-jump-submit
     #'dbear-connect-hop-form--on-cancel
     16)
    (setq dbear-connect-hop-form--type 'ssh-jump)
    (setq dbear-connect-hop-form--callback callback)))

(defun dbear-connect-hop-form--insert-ssh-fields (&optional auth-type-default)
  "Insert SSH hop form fields.
AUTH-TYPE-DEFAULT is the auth type to render fields for (default: \"password\")."
  (dbear-widget-text-field "Host" "" nil nil 'host)
  (dbear-widget-number-field "Port" 22 nil nil 'port)
  (dbear-widget-text-field "User" (user-login-name) nil nil 'user)
  (dbear-widget-dropdown "Auth Type"
                         '("password" "public-key" "agent")
                         (or auth-type-default "password") nil 'auth-type)
  ;; Show auth fields conditionally based on auth-type
  (pcase (or auth-type-default "password")
    ("password"
     (dbear-widget-password-field "Password" nil nil 'password))
    ("public-key"
     (dbear-widget-file-field "Private Key" "~/.ssh/id_rsa" "~/.ssh/" nil 'private-key-path)
     (dbear-widget-password-field "Passphrase" nil nil 'passphrase))
    ("agent"
     (widget-insert "                (using SSH agent)\n")))
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Add" #'dbear-connect-hop-form--do-submit 'dbear-form-button-primary)
   (list "Update Fields" #'dbear-connect-hop-form--refresh-fields)
   (list "Cancel" #'dbear-connect-hop-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " add  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

;;; Proxy Hop Form

(defun dbear-connect-hop-form-open-proxy (&optional callback)
  "Open a widget form for adding a Proxy hop.
CALLBACK is called with the hop alist on submit."
  (let ((buf-name "*DBear: Add Proxy Hop*"))
    (dbear-widget-form-create
     buf-name "Add Proxy Hop"
     #'dbear-connect-hop-form--insert-proxy-fields
     #'dbear-connect-hop-form--proxy-submit
     #'dbear-connect-hop-form--on-cancel
     16)
    (setq dbear-connect-hop-form--type 'proxy)
    (setq dbear-connect-hop-form--callback callback)))

(defun dbear-connect-hop-form--insert-proxy-fields ()
  "Insert proxy hop form fields."
  (dbear-widget-dropdown "Proxy Type"
                         '("SOCKS5" "SOCKS4" "HTTP")
                         "SOCKS5" nil 'proxy-type)
  (dbear-widget-text-field "Host" "" nil nil 'host)
  (dbear-widget-number-field "Port" 1080 nil nil 'port)
  (dbear-widget-text-field "User" "" nil nil 'user)
  (dbear-widget-password-field "Password" nil nil 'password)
  (dbear-widget-blank-line)
  (dbear-widget-button-row
   (list "Add" #'dbear-connect-hop-form--do-submit 'dbear-form-button-primary)
   (list "Cancel" #'dbear-connect-hop-form--on-cancel))
  (dbear-widget-blank-line)
  (dbear-widget--insert-label-spacer)
  (insert (propertize "C-c C-c" 'face 'dbear-form-status))
  (insert (propertize " add  " 'face 'dbear-form-status))
  (insert (propertize "C-c C-k" 'face 'dbear-form-status))
  (insert (propertize " cancel" 'face 'dbear-form-status))
  (insert "\n"))

;;; Field Refresh

(defun dbear-connect-hop-form--refresh-fields ()
  "Re-render SSH hop form fields based on the current auth-type selection."
  (interactive)
  (let* ((vals (dbear-widget-form-read (current-buffer)))
         (auth-type (or (alist-get 'auth-type vals) "password"))
         (buf (current-buffer))
         (form-type dbear-connect-hop-form--type)
         (callback dbear-connect-hop-form--callback)
         (buf-name (buffer-name buf)))
    ;; Re-create the form with the selected auth-type
    (kill-buffer buf)
    (dbear-widget-form-create
     buf-name
     (pcase form-type
       ('ssh      "Add SSH Hop")
       ('ssh-jump "Add SSH Jump Host")
       (_         "Add SSH Hop"))
     (lambda () (dbear-connect-hop-form--insert-ssh-fields auth-type))
     (pcase form-type
       ('ssh-jump #'dbear-connect-hop-form--ssh-jump-submit)
       (_         #'dbear-connect-hop-form--ssh-submit))
     #'dbear-connect-hop-form--on-cancel
     16)
    (setq dbear-connect-hop-form--type form-type)
    (setq dbear-connect-hop-form--callback callback)))

;;; Submit Handlers

(defun dbear-connect-hop-form--do-submit ()
  "Dispatch submit based on form type."
  (interactive)
  (pcase dbear-connect-hop-form--type
    ('ssh       (dbear-connect-hop-form--ssh-submit nil))
    ('ssh-jump  (dbear-connect-hop-form--ssh-jump-submit nil))
    ('proxy     (dbear-connect-hop-form--proxy-submit nil))
    (_          (message "Unknown hop form type"))))

(defun dbear-connect-hop-form--ssh-submit (_values)
  "Submit SSH hop form.  Adds hop to `dbear-connect--network-hops'."
  (let* ((vals (dbear-widget-form-read (current-buffer)))
         (host (or (alist-get 'host vals) ""))
         (port (let ((p (alist-get 'port vals)))
                 (if (stringp p) (string-to-number p) (or p 22))))
         (user (or (alist-get 'user vals) ""))
         (auth-type (or (alist-get 'auth-type vals) "password"))
         (hop `((type . "ssh")
                (host . ,host)
                (port . ,port)
                (user . ,user)
                (auth-type . ,auth-type))))
    (pcase auth-type
      ("password"
       (let ((pw (alist-get 'password vals)))
         (when (and pw (not (string-empty-p pw)))
           (setf (alist-get 'password hop) pw))))
      ("public-key"
       (let ((key (alist-get 'private-key-path vals))
             (pp (alist-get 'passphrase vals)))
         (when (and key (not (string-empty-p key)))
           (setf (alist-get 'private-key-path hop) key))
         (when (and pp (not (string-empty-p pp)))
           (setf (alist-get 'passphrase hop) pp)))))
    ;; Add to network hops
    (setq dbear-connect--network-hops
          (append dbear-connect--network-hops (list hop)))
    (when (fboundp 'dbear-connect-form--sync-subdialog-state)
      (dbear-connect-form--sync-subdialog-state 'network))
    (message "Added SSH hop: %s@%s:%d (total: %d hops)"
             user host port (length dbear-connect--network-hops))
    ;; Invoke callback if set
    (when dbear-connect-hop-form--callback
      (funcall dbear-connect-hop-form--callback hop))
    (kill-buffer)))

(defun dbear-connect-hop-form--ssh-jump-submit (_values)
  "Submit SSH jump host form.  Adds to `dbear-connect--ssh-jump-hosts'."
  (let* ((vals (dbear-widget-form-read (current-buffer)))
         (host (or (alist-get 'host vals) ""))
         (port (let ((p (alist-get 'port vals)))
                 (if (stringp p) (string-to-number p) (or p 22))))
         (user (or (alist-get 'user vals) ""))
         (auth-type (or (alist-get 'auth-type vals) "password"))
         (jump `((host . ,host)
                 (port . ,port)
                 (user . ,user)
                 (auth-type . ,auth-type))))
    (pcase auth-type
      ("password"
       (let ((pw (alist-get 'password vals)))
         (when (and pw (not (string-empty-p pw)))
           (setf (alist-get 'password jump) pw))))
      ("public-key"
       (let ((key (alist-get 'private-key-path vals))
             (pp (alist-get 'passphrase vals)))
         (when (and key (not (string-empty-p key)))
           (setf (alist-get 'private-key-path jump) key))
         (when (and pp (not (string-empty-p pp)))
           (setf (alist-get 'passphrase jump) pp)))))
    ;; Add to jump hosts
    (push jump dbear-connect--ssh-jump-hosts)
    (setq dbear-connect--ssh-jump-hosts (nreverse dbear-connect--ssh-jump-hosts))
    (message "Added jump host: %s@%s:%d (total: %d)"
             user host port (length dbear-connect--ssh-jump-hosts))
    ;; Invoke callback if set
    (when dbear-connect-hop-form--callback
      (funcall dbear-connect-hop-form--callback jump))
    (kill-buffer)))

(defun dbear-connect-hop-form--proxy-submit (_values)
  "Submit proxy hop form.  Adds hop to `dbear-connect--network-hops'."
  (let* ((vals (dbear-widget-form-read (current-buffer)))
         (type-label (or (alist-get 'proxy-type vals) "SOCKS5"))
         (type (downcase type-label))
         (host (or (alist-get 'host vals) ""))
         (port (let ((p (alist-get 'port vals)))
                 (if (stringp p) (string-to-number p)
                   (or p (if (equal type "http") 8080 1080)))))
         (hop `((type . ,type)
                (host . ,host)
                (port . ,port))))
    ;; Optional auth
    (let ((user (alist-get 'user vals))
          (pw (alist-get 'password vals)))
      (when (and user (not (string-empty-p user)))
        (setf (alist-get 'user hop) user))
      (when (and pw (not (string-empty-p pw)))
        (setf (alist-get 'password hop) pw)))
    ;; Add to network hops
    (setq dbear-connect--network-hops
          (append dbear-connect--network-hops (list hop)))
    (when (fboundp 'dbear-connect-form--sync-subdialog-state)
      (dbear-connect-form--sync-subdialog-state 'network))
    (message "Added %s proxy hop: %s:%d (total: %d hops)"
             (upcase type) host port (length dbear-connect--network-hops))
    ;; Invoke callback if set
    (when dbear-connect-hop-form--callback
      (funcall dbear-connect-hop-form--callback hop))
    (kill-buffer)))

(defun dbear-connect-hop-form--on-cancel ()
  "Handle form cancellation."
  (interactive)
  (kill-buffer))

(defun dbear-connect-hop-form--hop-from-ssh-config (entry)
  "Convert a parsed `~/.ssh/config' host ENTRY alist into a DBear SSH hop alist."
  `((type . "ssh")
    (host . ,(or (alist-get 'host entry) ""))
    (port . ,(or (alist-get 'port entry) 22))
    (user . ,(or (alist-get 'user entry) ""))
    (key-path . ,(or (alist-get 'identity-file entry) ""))))

;;;###autoload
(defun dbear-connect-hop-form-add-from-ssh-config (&optional file)
  "Pick a host from `~/.ssh/config' (or FILE) and append it as an SSH network hop."
  (interactive)
  (require 'dbear-tools)
  (let ((entry (dbear-ssh-config-hosts file)))
    (when entry
      (let ((hop (dbear-connect-hop-form--hop-from-ssh-config entry)))
        (setq dbear-connect--network-hops
              (append dbear-connect--network-hops (list hop)))
        (when (fboundp 'dbear-connect-form--sync-subdialog-state)
          (dbear-connect-form--sync-subdialog-state 'network))
        (message "Added SSH hop from ~/.ssh/config: %s:%s"
                 (alist-get 'host hop) (alist-get 'port hop))
        hop))))

(provide 'dbear-connect-hop-form)
;;; dbear-connect-hop-form.el ends here
