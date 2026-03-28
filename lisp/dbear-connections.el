;;; dbear-connections.el --- DBear Connection List Buffer -*- lexical-binding: t; -*-

;;; Commentary:
;;
;; Buffer showing all active database connections.
;; Allows managing multiple connections simultaneously.

;;; Code:

(require 'cl-lib)
(require 'dbear-session)
(require 'dbear-async)
(require 'dbear-faces)

(declare-function dbear-connect "dbear-connect")
(declare-function dbear-browser-open "dbear-browser")

(defvar-local dbear-connections--refresh-timer nil)

(defvar dbear-connections-mode-map
  (let ((map (make-sparse-keymap)))
    (define-key map (kbd "g") #'dbear-connections-refresh)
    (define-key map (kbd "n") #'forward-line)
    (define-key map (kbd "p") #'previous-line)
    (define-key map (kbd "j") #'forward-line)
    (define-key map (kbd "k") #'previous-line)
    (define-key map (kbd "RET") #'dbear-connections-open)
    (define-key map (kbd "c") #'dbear-connect)
    (define-key map (kbd "d") #'dbear-connections-disconnect)
    (define-key map (kbd "D") #'dbear-connections-disconnect-all)
    (define-key map (kbd "q") #'quit-window)
    (define-key map (kbd "?") #'dbear-connections-help)
    map))

(define-derived-mode dbear-connections-mode special-mode "DBear-Connections"
  "Major mode for DBear connection list."
  :group 'dbear
  (setq buffer-read-only t)
  (setq truncate-lines t)
  (setq-local mode-line-format
              '(:eval (dbear-connections--mode-line)))
  (hl-line-mode 1))

(defun dbear-connections--mode-line ()
  "Generate mode-line for connections buffer."
  (let ((count (length (dbear-session-list-connections))))
    (format " DBear-Connections  %d active" count)))

(defun dbear-connections ()
  "Open the DBear connections buffer."
  (interactive)
  (let ((buf (get-buffer-create "*DBear Connections*")))
    (with-current-buffer buf
      (dbear-connections-mode)
      (dbear-connections-refresh))
    (pop-to-buffer buf)))

(defun dbear-connections-refresh ()
  "Refresh the connections list."
  (interactive)
  (let ((inhibit-read-only t)
        (pos (point)))
    (erase-buffer)
    (insert (propertize "DBear Connections\n" 'face 'dbear-header-face))
    (insert (make-string 50 ?─) "\n\n")
    (let ((connections (dbear-session-list-connections)))
      (if (null connections)
          (insert (propertize "  No active connections.\n\n" 'face 'font-lock-comment-face))
        (insert (format "  %-20s %-15s %-20s %s\n"
                        (propertize "ID" 'face 'bold)
                        (propertize "Driver" 'face 'bold)
                        (propertize "Database" 'face 'bold)
                        (propertize "Status" 'face 'bold)))
        (insert "  " (make-string 70 ?─) "\n")
        (dolist (conn connections)
          (let* ((id (dbear-session-conn-info-id conn))
                 (driver (dbear-session-conn-info-driver conn))
                 (database (dbear-session-conn-info-database conn))
                 (state (dbear-session-conn-info-state conn))
                 (icon (pcase state
                         ('connected dbear-icon-connected)
                         ('connecting dbear-icon-connecting)
                         (_ dbear-icon-disconnected)))
                 (state-face (pcase state
                               ('connected 'dbear-connected)
                               ('connecting 'dbear-connecting)
                               (_ 'dbear-disconnected)))
                 (status-text (propertize (symbol-name state)
                                          'face (if (eq state 'connected)
                                                    'dbear-success-face
                                                  'dbear-error-face))))
            (insert (format "  %-20s %-15s %-20s %s %s\n"
                            (propertize (truncate-string-to-width id 20)
                                        'face 'dbear-connection-id-face
                                        'dbear-connection-id id)
                            (propertize (or driver "?") 'face 'dbear-driver-face)
                            (truncate-string-to-width (or database "?") 20)
                            (propertize icon 'face state-face)
                            status-text))))))
    (insert "\n")
    (insert (propertize "Keys: " 'face 'font-lock-comment-face))
    (insert "c:connect  RET:open  d:disconnect  g:refresh  q:quit\n")
    (goto-char (min pos (point-max)))))

(defun dbear-connections--get-connection-at-point ()
  "Get connection ID at point."
  (get-text-property (point) 'dbear-connection-id))

(defun dbear-connections-open ()
  "Open the connection at point."
  (interactive)
  (if-let ((conn-id (dbear-connections--get-connection-at-point)))
      (progn
        (require 'dbear-browser)
        (dbear-browser-open conn-id))
    (user-error "No connection at point")))

(defun dbear-connections-disconnect ()
  "Disconnect the connection at point."
  (interactive)
  (if-let ((conn-id (dbear-connections--get-connection-at-point)))
      (when (yes-or-no-p (format "Disconnect %s? " conn-id))
        (dbear-session-disconnect
         conn-id
         :buffer (current-buffer)
         :callback (lambda (_)
                    (message "Disconnected: %s" conn-id)
                    (dbear-connections-refresh))
         :error-callback (lambda (err)
                          (message "Disconnect failed: %s" err))))
    (user-error "No connection at point")))

(defun dbear-connections-disconnect-all ()
  "Disconnect all connections."
  (interactive)
  (let ((connections (dbear-session-list-connections)))
    (when (and connections
               (yes-or-no-p (format "Disconnect all %d connections? "
                                    (length connections))))
      (let ((barrier (dbear-async-barrier-create
                      :count (length connections)
                      :buffer (current-buffer)
                      :timeout 30
                      :callback (lambda (_results errors)
                                  (dbear-async-barrier-report-errors
                                   errors "disconnect-all")
                                  (dbear-connections-refresh)
                                  (message "Disconnected %d connection(s)"
                                           (length connections))))))
        (dolist (conn connections)
          (dbear-session-disconnect
           (dbear-session-conn-info-id conn)
           :buffer (current-buffer)
           :callback (dbear-async-barrier-cb
                      barrier (dbear-session-conn-info-id conn))
           :error-callback (dbear-async-barrier-err
                            barrier (dbear-session-conn-info-id conn))))))))

(defun dbear-connections-help ()
  "Show help for connections buffer."
  (interactive)
  (message "c:new connection  RET:open  d:disconnect  D:disconnect-all  g:refresh  q:quit"))

(provide 'dbear-connections)
;;; dbear-connections.el ends here
