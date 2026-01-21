;;; dbear-home.el --- DBear Home Screen -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, tools

;;; Commentary:
;;
;; This file implements the main home screen for DBear.
;; It displays the logo, version, available connections, and quick commands.

;;; Code:

(require 'cl-lib)
(require 'magit-section)
(require 'dbear-faces)

(declare-function dbear-connect "dbear-connect")
(declare-function dbear-connect-list-active "dbear-connect")
(declare-function dbear-connect-get-active "dbear-connect")
(declare-function dbear-connect-disconnect "dbear-connect")
(declare-function dbear-browser-open "dbear-browser")
(declare-function dbear-core-running-p "dbear-core")

;;; Customization

(defgroup dbear-home nil
  "DBear home screen settings."
  :group 'dbear
  :prefix "dbear-home-")

(defcustom dbear-home-show-logo t
  "Whether to show the logo on the home screen."
  :type 'boolean
  :group 'dbear-home)

(defcustom dbear-home-logo-path nil
  "Path to the DBear logo image.
If nil, uses the default logo in the assets directory."
  :type '(choice (const :tag "Default" nil)
                 (file :tag "Custom path"))
  :group 'dbear-home)

;;; ASCII Logo

(defconst dbear-home--ascii-logo
  '("    ____  ____                      "
    "   / __ \\/ __ )___  ____ ______     "
    "  / / / / __  / _ \\/ __ `/ ___/     "
    " / /_/ / /_/ /  __/ /_/ / /         "
    "/_____/_____/\\___/\\__,_/_/          "
    "                                    "
    "   Modern Database Manager for Emacs")
  "ASCII art logo for DBear.")

(defconst dbear-home--ascii-logo-small
  '(" ___  ___                 "
    "|   \\| _ ) ___ __ _ _ _   "
    "| |) | _ \\/ -_) _` | '_|  "
    "|___/|___/\\___\\__,_|_|    ")
  "Small ASCII art logo for DBear.")

;;; Section Classes

(defclass dbear-home-connections-section (magit-section)
  ()
  "Section containing active connections.")

(defclass dbear-home-connection-section (magit-section)
  ((connection-id :initarg :connection-id)
   (driver :initarg :driver)
   (database :initarg :database)
   (host :initarg :host)
   (port :initarg :port))
  "Section representing a single connection.")

(defclass dbear-home-saved-section (magit-section)
  ()
  "Section containing saved connections.")

(defclass dbear-home-saved-connection-section (magit-section)
  ((saved-id :initarg :saved-id)
   (name :initarg :name)
   (driver :initarg :driver))
  "Section representing a saved connection.")

;;; Buffer Variables

(defvar-local dbear-home--refresh-timer nil
  "Timer for auto-refresh.")

;;; Mode Definition

(defvar dbear-home-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map magit-section-mode-map)
    ;; Navigation
    (define-key map "n" #'magit-section-forward)
    (define-key map "p" #'magit-section-backward)
    (define-key map "j" #'magit-section-forward)
    (define-key map "k" #'magit-section-backward)
    ;; Actions
    (define-key map "c" #'dbear-home-connections)
    (define-key map "N" #'dbear-home-new-connection)
    (define-key map "+" #'dbear-home-new-connection)
    (define-key map (kbd "RET") #'dbear-home-open-connection)
    (define-key map "o" #'dbear-home-open-connection)
    (define-key map "d" #'dbear-home-disconnect)
    (define-key map "D" #'dbear-home-delete-saved)
    (define-key map "e" #'dbear-home-edit-connection)
    (define-key map "s" #'dbear-home-open-sql)
    ;; Refresh
    (define-key map "g" #'dbear-home-refresh)
    (define-key map "G" #'dbear-home-hard-refresh)
    ;; Help and quit
    (define-key map "?" #'dbear-home-help)
    (define-key map "h" #'dbear-home-help)
    (define-key map "q" #'dbear-home-quit)
    map)
  "Keymap for DBear home mode.")

(define-derived-mode dbear-home-mode magit-section-mode "DBear"
  "Major mode for DBear home screen.

\\{dbear-home-mode-map}"
  :group 'dbear-home
  (setq-local revert-buffer-function #'dbear-home--revert)
  (setq-local buffer-read-only t)
  (setq truncate-lines t))

;;; Logo Display

(defun dbear-home--get-logo-path ()
  "Get the path to the logo image."
  (or dbear-home-logo-path
      (let ((default-path (expand-file-name "assets/logo.webp"
                                            (file-name-directory
                                             (or load-file-name buffer-file-name
                                                 (locate-library "dbear-home"))))))
        (when (file-exists-p default-path)
          default-path))))

(defun dbear-home--insert-logo ()
  "Insert the DBear logo."
  (when dbear-home-show-logo
    (let ((logo-path (dbear-home--get-logo-path)))
      (if (and (display-graphic-p)
               logo-path
               (file-exists-p logo-path)
               (image-type-available-p 'webp))
          ;; GUI: Show image logo
          (let* ((img (create-image logo-path 'webp nil :scale 0.3 :ascent 'center))
                 (width (car (image-size img t)))
                 (window-width (window-body-width nil t))
                 (padding (max 0 (/ (- window-width width) 2))))
            (insert (propertize " " 'display `(space :width (,padding))))
            (insert-image img)
            (insert "\n\n"))
        ;; Terminal: Show ASCII logo
        (dbear-home--insert-ascii-logo)))))

(defun dbear-home--insert-ascii-logo ()
  "Insert the ASCII art logo centered."
  (let* ((logo (if (< (window-body-width) 50)
                   dbear-home--ascii-logo-small
                 dbear-home--ascii-logo))
         (max-width (apply #'max (mapcar #'length logo)))
         (window-width (window-body-width))
         (padding (max 0 (/ (- window-width max-width) 2))))
    (dolist (line logo)
      (insert (make-string padding ?\s))
      (insert (propertize line 'face 'dbear-title))
      (insert "\n"))
    (insert "\n")))

;;; Header Display

(defun dbear-home--insert-header ()
  "Insert the header with version info."
  (let* ((version-str (format "DBear v%s" (or (bound-and-true-p dbear-version) "0.1.0")))
         (window-width (window-body-width))
         (padding (max 0 (/ (- window-width (length version-str)) 2))))
    (insert (make-string padding ?\s))
    (insert (propertize version-str 'face 'dbear-subheader))
    (insert "\n\n")))

;;; Connection Sections

(defun dbear-home--insert-connections ()
  "Insert the active connections section."
  (require 'dbear-connect)
  (let ((connections (dbear-connect-list-active)))
    (magit-insert-section (dbear-home-connections-section)
      (magit-insert-heading
        (propertize "Active Connections" 'face 'dbear-header))
      (if connections
          (dolist (conn-id connections)
            (dbear-home--insert-connection conn-id))
        (insert "  ")
        (insert (propertize "No active connections" 'face 'dbear-info))
        (insert "\n"))
      (insert "\n"))))

(defun dbear-home--insert-connection (conn-id)
  "Insert a connection entry for CONN-ID."
  (let* ((info (dbear-connect-get-active conn-id))
         (driver (or (alist-get 'driver info) "unknown"))
         (database (or (alist-get 'database info) "?"))
         (host (or (alist-get 'host info) "localhost"))
         (port (or (alist-get 'port info) ""))
         (user (or (alist-get 'user info) "")))
    (magit-insert-section (dbear-home-connection-section conn-id
                           :connection-id conn-id
                           :driver driver
                           :database database
                           :host host
                           :port port)
      (magit-insert-heading
        (format "  %s %s %s@%s%s/%s\n"
                (propertize dbear-icon-connected 'face 'dbear-connected)
                (propertize (upcase driver) 'face 'dbear-driver-face)
                (if (string-empty-p user) "" user)
                host
                (if (or (null port) (equal port "") (equal port 0))
                    ""
                  (format ":%s" port))
                (propertize database 'face 'dbear-database-name))))))

(defun dbear-home--insert-saved-connections ()
  "Insert the saved connections section."
  ;; TODO: Implement saved connections from backend
  (magit-insert-section (dbear-home-saved-section)
    (magit-insert-heading
      (propertize "Saved Connections" 'face 'dbear-header))
    (insert "  ")
    (insert (propertize "No saved connections" 'face 'dbear-info))
    (insert "\n\n")))

;;; Footer / Commands

(defun dbear-home--insert-commands ()
  "Insert the command hints at the bottom."
  (insert (make-string (window-body-width) ?─))
  (insert "\n")
  (let ((commands '(("c" . "connections")
                    ("N" . "new connection")
                    ("RET" . "open")
                    ("s" . "SQL editor")
                    ("d" . "disconnect")
                    ("g" . "refresh")
                    ("?" . "help")
                    ("q" . "quit"))))
    (insert " ")
    (let ((first t))
      (dolist (cmd commands)
        (unless first (insert "  "))
        (setq first nil)
        (insert (propertize (format "[%s]" (car cmd)) 'face 'dbear-info))
        (insert (format " %s" (cdr cmd)))))
    (insert "\n")))

;;; Status Line

(defun dbear-home--insert-status ()
  "Insert the status line."
  (require 'dbear-core)
  (let* ((core-running (ignore-errors (dbear-core-running-p)))
         (status-icon (if core-running
                          (propertize "●" 'face 'dbear-connected)
                        (propertize "○" 'face 'dbear-disconnected)))
         (status-text (if core-running "Core running" "Core stopped")))
    (insert "\n")
    (insert (format " %s %s" status-icon
                    (propertize status-text 'face 'dbear-info)))
    (insert "\n")))

;;; Buffer Management

(defun dbear-home--buffer-name ()
  "Return the name of the home buffer."
  "*DBear*")

(defun dbear-home--render ()
  "Render the home screen content."
  (let ((inhibit-read-only t))
    (erase-buffer)
    (dbear-home--insert-logo)
    (dbear-home--insert-header)
    (dbear-home--insert-connections)
    ;; (dbear-home--insert-saved-connections)
    (dbear-home--insert-status)
    (dbear-home--insert-commands)
    (goto-char (point-min))
    ;; Move to first connection if available
    (when (re-search-forward "^  ●" nil t)
      (beginning-of-line))))

(defun dbear-home--revert (_ignore-auto _noconfirm)
  "Revert function for the home buffer."
  (dbear-home-refresh))

;;; Public Functions

;;;###autoload
(defun dbear-home ()
  "Open the DBear home screen."
  (interactive)
  (let ((buf (get-buffer-create (dbear-home--buffer-name))))
    (with-current-buffer buf
      (unless (eq major-mode 'dbear-home-mode)
        (dbear-home-mode))
      (dbear-home--render))
    (pop-to-buffer-same-window buf)))

(defun dbear-home-refresh ()
  "Refresh the home screen."
  (interactive)
  (when (eq major-mode 'dbear-home-mode)
    (dbear-home--render)))

(defun dbear-home-hard-refresh ()
  "Hard refresh - reload connections from backend."
  (interactive)
  ;; TODO: Reload saved connections from backend
  (dbear-home-refresh)
  (message "Refreshed"))

;;; Commands

(defun dbear-home-connections ()
  "Show connection management transient."
  (interactive)
  (require 'dbear-connect)
  (dbear-connect))

(defun dbear-home-new-connection ()
  "Create a new database connection."
  (interactive)
  (require 'dbear-connect)
  (dbear-connect))

(defun dbear-home-open-connection ()
  "Open the selected connection in the browser."
  (interactive)
  (when-let* ((section (magit-current-section))
              (conn-id (and (cl-typep section 'dbear-home-connection-section)
                            (oref section connection-id))))
    (require 'dbear-browser)
    (dbear-browser-open conn-id)))

(defun dbear-home-disconnect ()
  "Disconnect the selected connection."
  (interactive)
  (when-let* ((section (magit-current-section))
              (conn-id (and (cl-typep section 'dbear-home-connection-section)
                            (oref section connection-id))))
    (when (yes-or-no-p (format "Disconnect from %s? " conn-id))
      (require 'dbear-connect)
      (dbear-connect-disconnect conn-id)
      (dbear-home-refresh))))

(defun dbear-home-delete-saved ()
  "Delete the selected saved connection."
  (interactive)
  (when-let* ((section (magit-current-section))
              (saved-id (and (cl-typep section 'dbear-home-saved-connection-section)
                             (oref section saved-id))))
    (when (yes-or-no-p (format "Delete saved connection %s? " saved-id))
      ;; TODO: Delete from backend
      (message "Deleted saved connection: %s" saved-id)
      (dbear-home-refresh))))

(defun dbear-home-edit-connection ()
  "Edit the selected connection."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (cond
     ((cl-typep section 'dbear-home-connection-section)
      (message "Editing active connections not yet supported"))
     ((cl-typep section 'dbear-home-saved-connection-section)
      (message "Editing saved connections not yet supported"))
     (t
      (message "No connection selected")))))

(defun dbear-home-open-sql ()
  "Open SQL editor for the selected connection."
  (interactive)
  (when-let* ((section (magit-current-section))
              (conn-id (and (cl-typep section 'dbear-home-connection-section)
                            (oref section connection-id))))
    (require 'dbear-query)
    (dbear-query-open conn-id)))

(defun dbear-home-help ()
  "Show help for DBear home screen."
  (interactive)
  (let ((help-text
         "DBear - Modern Database Manager for Emacs

NAVIGATION
  n, j      Move to next item
  p, k      Move to previous item
  TAB       Toggle section

CONNECTIONS
  c         Open connection wizard
  N, +      New connection
  RET, o    Open selected connection in browser
  s         Open SQL editor for selected connection
  d         Disconnect selected connection
  D         Delete saved connection
  e         Edit connection

OTHER
  g         Refresh
  G         Hard refresh (reload from backend)
  ?         Show this help
  q         Quit DBear

For more information, visit: https://github.com/dbear/emacs-dbear"))
    (with-help-window "*DBear Help*"
      (princ help-text))))

(defun dbear-home-quit ()
  "Quit DBear home screen."
  (interactive)
  (quit-window))

(provide 'dbear-home)
;;; dbear-home.el ends here
