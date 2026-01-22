;;; dbear-lsp.el --- DBear LSP Integration -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, sql, lsp

;;; Commentary:
;;
;; This file provides LSP integration for DBear SQL editing.
;; The LSP server runs automatically when the dbear backend starts,
;; listening on TCP port 9257 by default.

;;; Code:

(require 'dbear-core)

(defgroup dbear-lsp nil
  "DBear LSP settings."
  :group 'dbear
  :prefix "dbear-lsp-")

(defcustom dbear-lsp-port 9257
  "TCP port for the dbear LSP server."
  :type 'integer
  :group 'dbear-lsp)

(defcustom dbear-lsp-host "127.0.0.1"
  "Host for the dbear LSP server."
  :type 'string
  :group 'dbear-lsp)

(defcustom dbear-lsp-enabled t
  "Whether to enable LSP support in dbear-query-mode."
  :type 'boolean
  :group 'dbear-lsp)

(defcustom dbear-lsp-client 'eglot
  "Which LSP client to use.
Options are `eglot' or `lsp-mode'."
  :type '(choice (const eglot) (const lsp-mode))
  :group 'dbear-lsp)

;;; Eglot Integration

(defun dbear-lsp--eglot-contact (_interactive)
  "Return eglot contact for TCP connection."
  (list dbear-lsp-host dbear-lsp-port))

(defun dbear-lsp-setup-eglot ()
  "Configure eglot for dbear-query-mode."
  (when (featurep 'eglot)
    (add-to-list 'eglot-server-programs
                 '(dbear-query-mode . dbear-lsp--eglot-contact))))

(with-eval-after-load 'eglot
  (dbear-lsp-setup-eglot))

;;; lsp-mode Integration

(defun dbear-lsp-setup-lsp-mode ()
  "Configure lsp-mode for dbear-query-mode."
  (when (featurep 'lsp-mode)
    (lsp-register-client
     (make-lsp-client
      :new-connection (lsp-tcp-connection
                       (lambda () (cons dbear-lsp-host dbear-lsp-port)))
      :activation-fn (lsp-activate-on "dbear-query-mode")
      :server-id 'dbear-lsp
      :priority -1
      :add-on? t))))

(with-eval-after-load 'lsp-mode
  (dbear-lsp-setup-lsp-mode))

;;; Mode Hook

(defun dbear-lsp--server-available-p ()
  "Check if the LSP server is available on the configured port."
  (condition-case nil
      (let ((proc (make-network-process
                   :name "dbear-lsp-check"
                   :host dbear-lsp-host
                   :service dbear-lsp-port
                   :nowait nil)))
        (delete-process proc)
        t)
    (error nil)))

(defun dbear-lsp-maybe-enable ()
  "Enable LSP if configured and server is available."
  (when (and dbear-lsp-enabled
             (dbear-lsp--server-available-p))
    (pcase dbear-lsp-client
      ('eglot
       (when (featurep 'eglot)
         (eglot-ensure)))
      ('lsp-mode
       (when (featurep 'lsp-mode)
         (lsp-deferred))))))

(defun dbear-lsp-enable ()
  "Enable LSP for the current buffer."
  (interactive)
  (unless (dbear-lsp--server-available-p)
    (user-error "DBear LSP server not available on %s:%d. Is dbear backend running?"
                dbear-lsp-host dbear-lsp-port))
  (pcase dbear-lsp-client
    ('eglot
     (if (featurep 'eglot)
         (eglot-ensure)
       (user-error "eglot is not available")))
    ('lsp-mode
     (if (featurep 'lsp-mode)
         (lsp)
       (user-error "lsp-mode is not available")))))

(defun dbear-lsp-disable ()
  "Disable LSP for the current buffer."
  (interactive)
  (pcase dbear-lsp-client
    ('eglot
     (when (and (featurep 'eglot) (eglot-managed-p))
       (eglot-shutdown (eglot-current-server))))
    ('lsp-mode
     (when (and (featurep 'lsp-mode) (lsp-workspaces))
       (lsp-disconnect)))))

(provide 'dbear-lsp)
;;; dbear-lsp.el ends here
