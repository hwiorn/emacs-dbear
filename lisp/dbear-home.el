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
(require 'dbear-error)

(declare-function dbear-connect "dbear-connect")
(declare-function dbear-connect-list-active "dbear-connect")
(declare-function dbear-connect-get-active "dbear-connect")
(declare-function dbear-connect-disconnect "dbear-connect")
(defvar dbear-connect--active-connections)
(declare-function dbear-browser-open "dbear-browser")
(declare-function dbear-core-running-p "dbear-core")
(declare-function dbear-core-list-saved-connections "dbear-core")
(declare-function dbear-core-delete-saved-connection "dbear-core")
(declare-function dbear-core-get-history "dbear-core")
(declare-function dbear-query-open "dbear-query")
(declare-function dbear-query-execute-sql "dbear-query")
(declare-function dbear-async-barrier-create "dbear-async")
(declare-function dbear-async-barrier-cb "dbear-async")
(declare-function dbear-async-barrier-err "dbear-async")
(declare-function dbear-async-barrier-report-errors "dbear-async")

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

(defcustom dbear-home-history-limit 10
  "Maximum number of recent queries to show on home screen."
  :type 'integer
  :group 'dbear-home)

(defcustom dbear-home-show-saved-connections t
  "Whether to show saved connections section."
  :type 'boolean
  :group 'dbear-home)

(defcustom dbear-home-show-query-history t
  "Whether to show query history section."
  :type 'boolean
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

(defconst dbear-home--logo-colors
  '("#FF6B6B" "#FF8E53" "#FFC93C" "#6BCB77" "#4D96FF" "#9B59B6")
  "Gradient colors for the ASCII logo.")

(defconst dbear-home--logo-colors-dark
  '("#E74C3C" "#E67E22" "#F1C40F" "#2ECC71" "#3498DB" "#9B59B6")
  "Gradient colors for dark theme.")

(defconst dbear-home--logo-colors-light
  '("#C0392B" "#D35400" "#D4AC0D" "#27AE60" "#2980B9" "#8E44AD")
  "Gradient colors for light theme.")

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

(defclass dbear-home-history-section (magit-section)
  ()
  "Section containing query history.")

(defclass dbear-home-history-item-section (magit-section)
  ((query-id :initarg :query-id)
   (sql :initarg :sql)
   (connection-id :initarg :connection-id)
   (executed-at :initarg :executed-at)
   (duration-ms :initarg :duration-ms))
  "Section representing a query history item.")

;;; Buffer Variables

(defvar-local dbear-home--saved-connections-cache nil
  "Cache of saved connections from backend.")

(defvar-local dbear-home--history-cache nil
  "Cache of query history from backend.")

;;; Mode Definition

(defvar dbear-home-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map magit-section-mode-map)
    ;; Navigation
    (define-key map "n" #'dbear-home-section-forward)
    (define-key map "p" #'dbear-home-section-backward)
    (define-key map "j" #'dbear-home-section-forward)
    (define-key map "k" #'dbear-home-section-backward)
    ;; Actions
    (define-key map "c" #'dbear-home-connections)
    (define-key map "N" #'dbear-home-new-connection)
    (define-key map "+" #'dbear-home-new-connection)
    (define-key map (kbd "RET") #'dbear-home-open-connection)
    (define-key map "o" #'dbear-home-open-connection)
    (define-key map "d" #'dbear-home-disconnect)
    (define-key map "D" #'dbear-home-delete-saved)
    (define-key map "e" #'dbear-home-edit-connection)
    (define-key map "E" #'dbear-home-open-erd)
    (define-key map "s" #'dbear-home-open-sql)
    ;; Refresh
    (define-key map "g" #'dbear-home-refresh)
    (define-key map "G" #'dbear-home-hard-refresh)
    ;; Help and quit
    (define-key map "?" #'dbear-home-help)
    (define-key map "m" #'dbear-menu)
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
  (setq-local mode-line-format
              '(:eval (dbear-home--mode-line)))
  (setq truncate-lines t))

(defun dbear-home--mode-line ()
  "Generate mode-line for home screen."
  (require 'dbear-connect)
  (let* ((active (condition-case nil
                     (length (dbear-connect-list-active))
                   (error 0)))
         (core-status (condition-case nil
                          (if (dbear-core-running-p)
                              (propertize "● Core" 'face 'dbear-connected)
                            (propertize "○ Core" 'face 'dbear-disconnected))
                        (error (propertize "○ Core" 'face 'dbear-disconnected)))))
    (format " DBear  %s  %d connection%s"
            core-status active (if (= active 1) "" "s"))))

(defun dbear-home-section-forward ()
  "Move to next section when available."
  (interactive)
  (if (magit-current-section)
      (magit-section-forward)
    (message "No section to move to")))

(defun dbear-home-section-backward ()
  "Move to previous section when available."
  (interactive)
  (if (magit-current-section)
      (magit-section-backward)
    (message "No section to move to")))

;;; Logo Display

(defun dbear-home--get-logo-path ()
  "Get the path to the logo image.
Tries PNG first, then WebP. Searches in project root's assets/ directory."
  (or dbear-home-logo-path
      (let* ((lisp-dir (file-name-directory
                        (or load-file-name buffer-file-name
                            (locate-library "dbear-home"))))
             (project-root (file-name-directory (directory-file-name lisp-dir)))
             (png-path (expand-file-name "assets/logo.png" project-root))
             (webp-path (expand-file-name "assets/logo.webp" project-root)))
        (cond
         ((and (file-exists-p png-path) (image-type-available-p 'png)) png-path)
         ((and (file-exists-p webp-path) (image-type-available-p 'webp)) webp-path)
         (t nil)))))

(defun dbear-home--get-logo-type (path)
  "Get the image type for logo PATH."
  (cond
   ((string-suffix-p ".png" path t) 'png)
   ((string-suffix-p ".webp" path t) 'webp)
   ((string-suffix-p ".jpg" path t) 'jpeg)
   ((string-suffix-p ".jpeg" path t) 'jpeg)
   ((string-suffix-p ".gif" path t) 'gif)
   ((string-suffix-p ".svg" path t) 'svg)
   (t nil)))

(defun dbear-home--insert-logo ()
  "Insert the DBear logo."
  (when dbear-home-show-logo
    (let ((logo-path (dbear-home--get-logo-path)))
      (if (and (display-graphic-p)
               logo-path
               (file-exists-p logo-path))
          (let ((img-type (dbear-home--get-logo-type logo-path)))
            (if (and img-type (image-type-available-p img-type))
                (let* ((img (create-image logo-path img-type nil :scale 0.3 :ascent 'center))
                       (width (car (image-size img t)))
                       (window-width (window-body-width nil t))
                       (padding (max 0 (/ (- window-width width) 2))))
                  (insert (propertize " " 'display `(space :width (,padding))))
                  (insert-image img)
                  (insert "\n\n"))
              (dbear-home--insert-ascii-logo-colored)))
        (dbear-home--insert-ascii-logo-colored)))))

(defun dbear-home--insert-ascii-logo ()
  "Insert the ASCII art logo centered (no colors)."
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

(defun dbear-home--get-gradient-colors ()
  "Get gradient colors based on current theme."
  (if (eq (frame-parameter nil 'background-mode) 'dark)
      dbear-home--logo-colors-dark
    dbear-home--logo-colors-light))

(defun dbear-home--colorize-char (char color)
  "Colorize CHAR with COLOR."
  (if (and color (not (eq char ?\s)))
      (propertize (char-to-string char) 'face `(:foreground ,color :weight bold))
    (char-to-string char)))

(defun dbear-home--colorize-line (line line-idx total-lines)
  "Colorize LINE based on LINE-IDX out of TOTAL-LINES."
  (let* ((colors (dbear-home--get-gradient-colors))
         (num-colors (length colors))
         (color-idx (min (floor (* (/ (float line-idx) total-lines) num-colors))
                         (1- num-colors)))
         (color (nth color-idx colors))
         (result ""))
    (dotimes (i (length line))
      (let ((char (aref line i)))
        (setq result (concat result (dbear-home--colorize-char char color)))))
    result))

(defun dbear-home--insert-ascii-logo-colored ()
  "Insert the ASCII art logo with gradient colors."
  (let* ((logo (if (< (window-body-width) 50)
                   dbear-home--ascii-logo-small
                 dbear-home--ascii-logo))
         (total-lines (length logo))
         (max-width (apply #'max (mapcar #'length logo)))
         (window-width (window-body-width))
         (padding (max 0 (/ (- window-width max-width) 2)))
         (line-idx 0))
    (dolist (line logo)
      (insert (make-string padding ?\s))
      (if (< line-idx (- total-lines 1))
          (insert (dbear-home--colorize-line line line-idx (- total-lines 1)))
        (insert (propertize line 'face 'dbear-subheader)))
      (insert "\n")
      (setq line-idx (1+ line-idx)))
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

(defun dbear-home--build-display-url (driver host port database)
  "Build display URL from DRIVER, HOST, PORT, DATABASE."
  (pcase driver
    ("sqlite" database)
    (_ (format "%s%s/%s"
               host
               (if (and port (not (equal port 0)) (not (equal port "")))
                   (format ":%s" port)
                 "")
               database))))

(defun dbear-home--insert-connection (conn-id)
  "Insert a connection entry for CONN-ID."
  (let* ((info (dbear-connect-get-active conn-id))
         (name (or (alist-get 'name info) conn-id))
         (driver (or (alist-get 'driver info) "unknown"))
         (database (or (alist-get 'database info) "?"))
         (host (or (alist-get 'host info) "localhost"))
         (port (alist-get 'port info))
         (url (or (alist-get 'url info)
                  (dbear-home--build-display-url driver host port database))))
    (magit-insert-section (dbear-home-connection-section conn-id nil
                           :connection-id conn-id
                           :driver driver
                           :database database
                           :host host
                           :port port)
      (magit-insert-heading
        (format "  %s %s  %s  %s\n"
                (propertize dbear-icon-connected 'face 'dbear-connected)
                (propertize name 'face 'dbear-database-name)
                (propertize (format "[%s]" (upcase driver)) 'face 'dbear-driver-face)
                (propertize url 'face 'dbear-info))))))

(defun dbear-home--insert-saved-connections ()
  "Insert the saved connections section."
  (when dbear-home-show-saved-connections
    (magit-insert-section (dbear-home-saved-section)
      (magit-insert-heading
        (propertize "Saved Connections" 'face 'dbear-header))
      (if dbear-home--saved-connections-cache
          (dolist (conn dbear-home--saved-connections-cache)
            (dbear-home--insert-saved-connection conn))
        (insert "  ")
        (insert (propertize "No saved connections" 'face 'dbear-info))
        (insert "\n"))
      (insert "\n"))))

(defun dbear-home--insert-saved-connection (conn)
  "Insert a saved connection entry for CONN."
  (let* ((id (alist-get 'id conn))
         (name (or (alist-get 'name conn) id))
         (driver (or (alist-get 'driver conn) "unknown"))
         (host (or (alist-get 'host conn) "localhost"))
         (port (alist-get 'port conn))
         (database (or (alist-get 'database conn) ""))
         (url (dbear-home--build-display-url driver host port database))
         (is-active (and (boundp 'dbear-connect--active-connections)
                         (gethash id dbear-connect--active-connections)))
         (icon (if is-active dbear-icon-connected dbear-icon-disconnected))
         (icon-face (if is-active 'dbear-connected 'dbear-disconnected)))
    (magit-insert-section (dbear-home-saved-connection-section id nil
                            :saved-id id
                            :name name
                            :driver driver)
      (magit-insert-heading
        (format "  %s %s  %s  %s\n"
                (propertize icon 'face icon-face)
                (propertize name 'face 'dbear-database-name)
                (propertize (format "[%s]" (upcase driver)) 'face 'dbear-driver-face)
                (propertize url 'face 'dbear-info))))))

(defun dbear-home--insert-query-history ()
  "Insert the query history section."
  (when dbear-home-show-query-history
    (magit-insert-section (dbear-home-history-section)
      (magit-insert-heading
        (propertize "Recent Queries" 'face 'dbear-header))
      (if dbear-home--history-cache
          (let ((count 0))
            (dolist (item dbear-home--history-cache)
              (when (< count dbear-home-history-limit)
                (dbear-home--insert-history-item item)
                (cl-incf count))))
        (insert "  ")
        (insert (propertize "No query history" 'face 'dbear-info))
        (insert "\n"))
      (insert "\n"))))

(defun dbear-home--insert-history-item (item)
  "Insert a query history ITEM."
  (let* ((id (alist-get 'id item))
         (sql (alist-get 'sql item))
         (conn-id (alist-get 'connection_id item))
         (executed-at (alist-get 'executed_at item))
         (duration-ms (alist-get 'duration_ms item))
         (truncated-sql (if (> (length sql) 60)
                            (concat (substring sql 0 57) "...")
                          sql))
         (single-line-sql (replace-regexp-in-string "[\n\r\t]+" " " truncated-sql)))
    (magit-insert-section (dbear-home-history-item-section id nil
                            :query-id id
                            :sql sql
                            :connection-id conn-id
                           :executed-at executed-at
                           :duration-ms duration-ms)
      (magit-insert-heading
        (format "  %s %s %s\n"
                (propertize (or conn-id "?") 'face 'dbear-info)
                (propertize single-line-sql 'face 'font-lock-string-face)
                (if duration-ms
                    (propertize (format "(%dms)" duration-ms) 'face 'dbear-info)
                  ""))))))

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
  (let* ((core-running (condition-case nil
                           (dbear-core-running-p)
                         (error nil)))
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
    (dbear-home--insert-saved-connections)
    (dbear-home--insert-query-history)
    (dbear-home--insert-status)
    (dbear-home--insert-commands)
    (goto-char (point-min))
    (when (re-search-forward "^  [●○]" nil t)
      (beginning-of-line))))

(defun dbear-home--revert (_ignore-auto _noconfirm)
  "Revert function for the home buffer."
  (dbear-home-refresh))

;;; Public Functions

(defun dbear-home--on-core-started ()
  "Called when dbear-core starts."
  (when-let* ((buf (get-buffer (dbear-home--buffer-name))))
    (with-current-buffer buf
      (when (eq major-mode 'dbear-home-mode)
        (dbear-home--render)
        (dbear-home--load-saved-connections)
        (dbear-home--load-query-history)))))

(defun dbear-home--on-core-stopped ()
  "Called when dbear-core stops."
  (when-let* ((buf (get-buffer (dbear-home--buffer-name))))
    (with-current-buffer buf
      (when (eq major-mode 'dbear-home-mode)
        (dbear-home--render)))))

(defun dbear-home--on-connection-changed (_conn-id)
  "Called when a connection is added or removed."
  (when-let* ((buf (get-buffer (dbear-home--buffer-name))))
    (with-current-buffer buf
      (when (eq major-mode 'dbear-home-mode)
        (dbear-home--render)))))

;;;###autoload
(defun dbear-home ()
  "Open the DBear home screen."
  (interactive)
  ;; Register hooks for core state changes
  (require 'dbear-core)
  (require 'dbear-connect)
  (add-hook 'dbear-core--started-hook #'dbear-home--on-core-started)
  (add-hook 'dbear-core--stopped-hook #'dbear-home--on-core-stopped)
  (add-hook 'dbear-connect--connection-added-hook #'dbear-home--on-connection-changed)
  (add-hook 'dbear-connect--connection-removed-hook #'dbear-home--on-connection-changed)
  (let ((buf (get-buffer-create (dbear-home--buffer-name))))
    (with-current-buffer buf
      (unless (eq major-mode 'dbear-home-mode)
        (dbear-home-mode))
      (dbear-home--render)
      (dbear-home--load-data))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'home)))

(defun dbear-home-refresh ()
  "Refresh the home screen."
  (interactive)
  (when (eq major-mode 'dbear-home-mode)
    (dbear-home--render)))

(defun dbear-home-hard-refresh ()
  "Hard refresh - reload connections and history from backend."
  (interactive)
  (message "Loading data from backend...")
  (dbear-home--load-data))

(defun dbear-home--load-data ()
  "Load saved connections and query history in parallel, render once when done."
  (require 'dbear-core)
  (require 'dbear-async)
  (when (ignore-errors (dbear-core-running-p))
    (let* ((buf (current-buffer))
           (barrier (dbear-async-barrier-create
                     :count 2
                     :callback (lambda (_results errors)
                                 (when errors
                                   (dbear-async-barrier-report-errors errors "home-load"))
                                 (dbear-home-refresh))
                     :buffer buf
                     :timeout 15)))
      ;; Load saved connections
      (dbear-core-list-saved-connections
       :callback (lambda (response)
                   (when (buffer-live-p buf)
                     (with-current-buffer buf
                       (let ((data (alist-get 'data response)))
                         (setq dbear-home--saved-connections-cache
                               (alist-get 'connections data)))))
                   (funcall (dbear-async-barrier-cb barrier 'connections) response))
       :error-callback (dbear-async-barrier-err barrier 'connections))
      ;; Load query history
      (dbear-core-get-history
       :limit dbear-home-history-limit
       :callback (lambda (response)
                   (when (buffer-live-p buf)
                     (with-current-buffer buf
                       (let ((data (alist-get 'data response)))
                         (setq dbear-home--history-cache
                               (alist-get 'history data)))))
                   (funcall (dbear-async-barrier-cb barrier 'history) response))
       :error-callback (dbear-async-barrier-err barrier 'history)))))

;;; Commands

(defun dbear-home-connections ()
  "Show connection management transient."
  (interactive)
  (require 'dbear-connect)
  (call-interactively #'dbear-connect))

(defun dbear-home-new-connection ()
  "Create a new database connection (go directly to driver selection)."
  (interactive)
  (require 'dbear-connect)
  ;; Reset params for a fresh connection
  (setq dbear-connect--current-params nil)
  (setq dbear-connect--network-hops nil)
  (setq dbear-connect--ssh-params nil)
  (setq dbear-connect--ssl-params nil)
  (call-interactively #'dbear-connect))

(defun dbear-home-open-connection ()
  "Open the selected connection in the browser or connect saved connection."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (cond
     ((cl-typep section 'dbear-home-connection-section)
      (require 'dbear-browser)
      (dbear-browser-open (oref section connection-id)))
     ((cl-typep section 'dbear-home-saved-connection-section)
      (dbear-home--connect-saved (oref section saved-id)))
     ((cl-typep section 'dbear-home-history-item-section)
      (dbear-home--execute-history-item section))
     (t
      (message "Select a connection or saved connection first")))))

(defun dbear-home--connect-saved (saved-id)
  "Connect to saved connection SAVED-ID."
  (require 'dbear-connect)
  (message "Connecting to %s..." saved-id)
  (dbear-connect-from-saved saved-id))

(defun dbear-home-disconnect ()
  "Disconnect the selected connection."
  (interactive)
  (let ((section (magit-current-section)))
    (cond
     ((and section (cl-typep section 'dbear-home-connection-section))
      (let ((conn-id (oref section connection-id)))
        (when (yes-or-no-p (format "Disconnect from %s? " conn-id))
          (require 'dbear-connect)
          (dbear-connect-disconnect conn-id)
          (dbear-home-refresh))))
     ((and section (cl-typep section 'dbear-home-saved-connection-section))
      (message "This is a saved connection (not active). Use 'D' to delete it."))
     (t
      (message "No connection selected. Move cursor to a connection first.")))))

(defun dbear-home-delete-saved ()
  "Delete the selected saved connection."
  (interactive)
  (when-let* ((section (magit-current-section))
              (saved-id (and (cl-typep section 'dbear-home-saved-connection-section)
                             (oref section saved-id))))
    (when (yes-or-no-p (format "Delete saved connection %s? " saved-id))
      (dbear-core-delete-saved-connection
       saved-id
       :callback (lambda (_response)
                   (message "Deleted saved connection: %s" saved-id)
                   (dbear-home-refresh))
       :error-callback (lambda (err)
                         (dbear-error-handle err "Deleting connection"))))))

(defun dbear-home-edit-connection ()
  "Edit the selected connection."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (cond
     ((cl-typep section 'dbear-home-connection-section)
      (require 'dbear-connect)
      (dbear-connect--edit-active-connection (oref section connection-id)))
     ((cl-typep section 'dbear-home-saved-connection-section)
      (require 'dbear-connect)
      (dbear-connect--edit-saved-connection (oref section saved-id)))
     (t
      (message "No connection selected")))))

(defun dbear-home-open-sql ()
  "Open SQL editor for the selected connection or re-execute history item."
  (interactive)
  (when-let* ((section (magit-current-section)))
    (cond
     ((cl-typep section 'dbear-home-connection-section)
      (require 'dbear-query)
      (dbear-query-open (oref section connection-id)))
     ((cl-typep section 'dbear-home-history-item-section)
      (dbear-home--execute-history-item section))
     (t
      (message "Select a connection or history item first")))))

(defun dbear-home-open-erd ()
  "Open ERD diagram for the selected active connection."
  (interactive)
  (require 'dbear-erd)
  (let ((section (magit-current-section)))
    (if (and section (cl-typep section 'dbear-home-connection-section))
        (dbear-erd-open (oref section connection-id))
      (call-interactively #'dbear-erd-open))))

(defun dbear-home--execute-history-item (section)
  "Execute the SQL from history SECTION."
  (let ((sql (oref section sql))
        (conn-id (oref section connection-id)))
    (if conn-id
        (progn
          (require 'dbear-query)
          (let ((query-buf (dbear-query-open conn-id)))
            (when (buffer-live-p query-buf)
              (with-current-buffer query-buf
                (goto-char (point-max))
                (insert sql)))))
      (message "No connection associated with this query"))))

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

For more information, visit: https://github.com/hwiorn/emacs-dbear"))
    (with-help-window "*DBear Help*"
      (princ help-text))))

(defun dbear-home-quit ()
  "Quit DBear home screen."
  (interactive)
  (quit-window))

(provide 'dbear-home)
;;; dbear-home.el ends here
