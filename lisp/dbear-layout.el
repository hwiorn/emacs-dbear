;;; dbear-layout.el --- Unified IDE Workspace & Session Tab Manager for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, layout

;; This file is part of DBear.

;;; Commentary:
;;
;; Provides a DBeaver-style IDE workspace layout and per-session multi-tab
;; buffer manager for DBear:
;;
;;   +------------------+--------------------------------------+
;;   |                  | [Session: prod] [SQL #1] [users] ... |
;;   |  Sidebar         |  Main Area                           |
;;   |  (Browser/Tree)  |  (Scripts / TableDef / ERD / Home)   |
;;   |                  |                                      |
;;   |                  +--------------------------------------+
;;   |                  |  Bottom Panel                        |
;;   |                  |  (Results / EXPLAIN / Entity Info)   |
;;   +------------------+--------------------------------------+
;;
;; Key features:
;; - Semantic window roles: `sidebar', `main', `bottom', `home', `popup'.
;; - Per-connection session workspaces (`dbear-layout--sessions') so each DB
;;   connection keeps its own open tabs (multiple SQL scripts, table views,
;;   ERDs), sidebar, bottom panel, and closed-tab history.
;; - Close & Reopen tabs (`dbear-layout-close-tab', `dbear-layout-reopen-closed-tab')
;;   preserving unsaved SQL text and metadata.
;; - Header-line tab bar showing open tabs for the active session.

;;; Code:

(require 'cl-lib)
(require 'subr-x)

(declare-function dbear-query-open "dbear-query" (conn-id &optional new-buffer))
(declare-function dbear-tabledef-open "dbear-tabledef" (conn-id schema table))
(declare-function dbear-erd-open "dbear-erd" (&optional conn-id schema catalog))

;;; Customization

(defgroup dbear-layout nil
  "Workspace window layout and session tab settings for DBear."
  :group 'dbear
  :prefix "dbear-layout-")

(defcustom dbear-layout-enabled t
  "When non-nil, manage DBear buffers in a structured IDE workspace layout.
When nil, fall back to standard Emacs `pop-to-buffer'."
  :type 'boolean
  :group 'dbear-layout)

(defcustom dbear-layout-show-tab-bar t
  "When non-nil, display a DBeaver-style session tab strip in `header-line-format'."
  :type 'boolean
  :group 'dbear-layout)

(defcustom dbear-layout-sidebar-width 0.25
  "Width of the left sidebar window (browser/tree)."
  :type 'number
  :group 'dbear-layout)

(defcustom dbear-layout-bottom-height 0.35
  "Height of the bottom panel window (results/explain/details)."
  :type 'number
  :group 'dbear-layout)

(defcustom dbear-layout-max-closed-tabs 25
  "Maximum number of recently closed tabs remembered per session."
  :type 'integer
  :group 'dbear-layout)

;;; Faces

(defface dbear-layout-session-badge
  '((t :inherit mode-line-emphasis :weight bold))
  "Face for the active session badge in the workspace tab bar."
  :group 'dbear-layout)

(defface dbear-layout-tab-active
  '((t :inherit tab-line-tab-current :weight bold))
  "Face for the active tab in the workspace tab bar."
  :group 'dbear-layout)

(defface dbear-layout-tab-inactive
  '((t :inherit tab-line-tab-inactive))
  "Face for inactive tabs in the workspace tab bar."
  :group 'dbear-layout)

;;; Role Classification & Window Lookup

(defconst dbear-layout--role-modes
  '((sidebar . (dbear-browser-mode dbear-tree-mode dbear-nosql-browser-mode))
    (main    . (dbear-query-mode dbear-nosql-query-mode dbear-erd-mode
                dbear-tabledef-mode dbear-home-mode))
    (bottom  . (dbear-result-mode dbear-nosql-result-mode dbear-explain-mode))
    (popup   . (dbear-connect-form-mode dbear-plugin-mode)))
  "Mapping from workspace layout role to DBear major modes.")

;;; Per-Session Workspace State

(cl-defstruct (dbear-layout-session
               (:constructor dbear-layout-session--create))
  "Per-connection workspace session holding open tabs and closed-tab history."
  id
  sidebar-buffer
  bottom-buffer
  active-tab
  (open-tabs nil)
  (closed-tabs nil))

(defvar dbear-layout--sessions (make-hash-table :test 'equal)
  "Hash table mapping session/connection ID to `dbear-layout-session'.")

(defvar dbear-layout--current-session-id "global"
  "Currently active DBear workspace session ID.")

(defvar-local dbear-layout--buffer-session-id nil
  "Session ID owning this buffer.")

(defun dbear-layout--infer-session-id (buffer)
  "Infer the owning connection/session ID for BUFFER."
  (with-current-buffer buffer
    (or dbear-layout--buffer-session-id
        (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
        (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
        (and (boundp 'dbear-result--connection-id) dbear-result--connection-id)
        (and (boundp 'dbear-tabledef--connection-id) dbear-tabledef--connection-id)
        (and (boundp 'dbear-explain--connection-id) dbear-explain--connection-id)
        (and (boundp 'dbear-erd--connection-id) dbear-erd--connection-id)
        (and (boundp 'dbear-nosql-browser--connection-id) dbear-nosql-browser--connection-id)
        (and (boundp 'dbear-nosql-query--connection-id) dbear-nosql-query--connection-id)
        (and (boundp 'dbear-nosql-result--connection-id) dbear-nosql-result--connection-id)
        dbear-layout--current-session-id
        "global")))

(defun dbear-layout-get-session (&optional session-id)
  "Return (creating if needed) the `dbear-layout-session' for SESSION-ID."
  (let* ((sid (or session-id dbear-layout--current-session-id "global"))
         (sess (gethash sid dbear-layout--sessions)))
    (unless sess
      (setq sess (dbear-layout-session--create :id sid))
      (puthash sid sess dbear-layout--sessions))
    ;; Prune any killed buffers lazily
    (setf (dbear-layout-session-open-tabs sess)
          (cl-remove-if-not #'buffer-live-p (dbear-layout-session-open-tabs sess)))
    (unless (and (dbear-layout-session-sidebar-buffer sess)
                 (buffer-live-p (dbear-layout-session-sidebar-buffer sess)))
      (setf (dbear-layout-session-sidebar-buffer sess) nil))
    (unless (and (dbear-layout-session-bottom-buffer sess)
                 (buffer-live-p (dbear-layout-session-bottom-buffer sess)))
      (setf (dbear-layout-session-bottom-buffer sess) nil))
    (unless (and (dbear-layout-session-active-tab sess)
                 (buffer-live-p (dbear-layout-session-active-tab sess)))
      (setf (dbear-layout-session-active-tab sess)
            (car (dbear-layout-session-open-tabs sess))))
    sess))

(defun dbear-layout-register-buffer (buffer role &optional session-id)
  "Register BUFFER under ROLE in SESSION-ID's workspace."
  (let* ((buf (get-buffer buffer))
         (sid (or session-id (dbear-layout--infer-session-id buf)))
         (sess (dbear-layout-get-session sid)))
    (with-current-buffer buf
      (setq dbear-layout--buffer-session-id sid)
      (add-hook 'kill-buffer-hook #'dbear-layout--on-buffer-kill nil t))
    (pcase role
      ('sidebar
       (setf (dbear-layout-session-sidebar-buffer sess) buf))
      ('bottom
       (setf (dbear-layout-session-bottom-buffer sess) buf))
      ((or 'main 'home)
       (unless (memq buf (dbear-layout-session-open-tabs sess))
         (setf (dbear-layout-session-open-tabs sess)
               (append (dbear-layout-session-open-tabs sess) (list buf))))
       (setf (dbear-layout-session-active-tab sess) buf)
       (when dbear-layout-show-tab-bar
         (with-current-buffer buf
           (setq-local header-line-format '(:eval (dbear-layout--render-tab-bar)))))))
    (setq dbear-layout--current-session-id sid)
    sess))

(defun dbear-layout--capture-tab-snapshot (buffer)
  "Capture a restorable plist snapshot for BUFFER before it is killed."
  (with-current-buffer buffer
    (let ((sid (or dbear-layout--buffer-session-id dbear-layout--current-session-id "global")))
      (cond
       ((derived-mode-p 'dbear-query-mode)
        (list :kind 'query
              :session-id sid
              :conn-id (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
              :name (buffer-name buffer)
              :content (buffer-substring-no-properties (point-min) (point-max))))
       ((derived-mode-p 'dbear-tabledef-mode)
        (list :kind 'tabledef
              :session-id sid
              :conn-id (and (boundp 'dbear-tabledef--connection-id) dbear-tabledef--connection-id)
              :schema (and (boundp 'dbear-tabledef--schema-name) dbear-tabledef--schema-name)
              :table (and (boundp 'dbear-tabledef--table-name) dbear-tabledef--table-name)
              :name (buffer-name buffer)))
       ((derived-mode-p 'dbear-erd-mode)
        (list :kind 'erd
              :session-id sid
              :conn-id (and (boundp 'dbear-erd--connection-id) dbear-erd--connection-id)
              :schema (and (boundp 'dbear-erd--schema-name) dbear-erd--schema-name)
              :name (buffer-name buffer)))
       (t
        (list :kind 'generic
              :session-id sid
              :name (buffer-name buffer)
              :content (buffer-substring-no-properties (point-min) (point-max))))))))

(defun dbear-layout--on-buffer-kill ()
  "Remove killed buffer from its session and record restorable snapshot."
  (when-let* ((sid dbear-layout--buffer-session-id)
              (sess (gethash sid dbear-layout--sessions)))
    (let ((buf (current-buffer)))
      (when (memq buf (dbear-layout-session-open-tabs sess))
        (let ((snap (dbear-layout--capture-tab-snapshot buf))
              (closed (dbear-layout-session-closed-tabs sess)))
          (push snap closed)
          (when (> (length closed) dbear-layout-max-closed-tabs)
            (setq closed (cl-subseq closed 0 dbear-layout-max-closed-tabs)))
          (setf (dbear-layout-session-closed-tabs sess) closed))
        (setf (dbear-layout-session-open-tabs sess)
              (delq buf (dbear-layout-session-open-tabs sess)))
        (when (eq (dbear-layout-session-active-tab sess) buf)
          (setf (dbear-layout-session-active-tab sess)
                (car (dbear-layout-session-open-tabs sess)))))
      (when (eq (dbear-layout-session-sidebar-buffer sess) buf)
        (setf (dbear-layout-session-sidebar-buffer sess) nil))
      (when (eq (dbear-layout-session-bottom-buffer sess) buf)
        (setf (dbear-layout-session-bottom-buffer sess) nil)))))

;;; Header-Line Tab Bar

(defun dbear-layout--short-tab-label (buffer)
  "Return a compact human-readable tab label for BUFFER."
  (let ((name (buffer-name buffer)))
    (replace-regexp-in-string "^\\*DBear[ :]*\\|\\*$" "" name)))

(defun dbear-layout--render-tab-bar ()
  "Render a DBeaver-style session tab strip for the current buffer's header-line."
  (let* ((sid (or dbear-layout--buffer-session-id dbear-layout--current-session-id "global"))
         (sess (dbear-layout-get-session sid))
         (tabs (dbear-layout-session-open-tabs sess))
         (cur (current-buffer))
         (safety (if (and (require 'dbear-safety nil t)
                          (fboundp 'dbear-safety-badge))
                     (dbear-safety-badge sid)
                   ""))
         (badge (concat (propertize (format " [%s] " sid) 'face 'dbear-layout-session-badge)
                        (if (string-empty-p safety) "" (concat " " safety))))
         (items
          (cl-loop for tab in tabs
                   for idx from 1
                   for active = (eq tab cur)
                   for label = (format " %d:%s " idx (dbear-layout--short-tab-label tab))
                   collect (propertize label
                                       'face (if active
                                                 'dbear-layout-tab-active
                                               'dbear-layout-tab-inactive)))))
    (concat badge " " (mapconcat #'identity items " | "))))

;;; Role & Window Management

(defun dbear-layout-role-for-buffer (buffer)
  "Infer the workspace layout role for BUFFER from its `major-mode'."
  (let ((mode (buffer-local-value 'major-mode (get-buffer buffer))))
    (or (cl-loop for (role . modes) in dbear-layout--role-modes
                 when (memq mode modes)
                 return role)
        'main)))

(defun dbear-layout-find-window (role)
  "Find an existing live window on the current frame assigned to ROLE."
  (cl-find-if (lambda (win)
                (and (window-live-p win)
                     (or (eq (window-parameter win 'dbear-role) role)
                         (memq (buffer-local-value 'major-mode (window-buffer win))
                               (alist-get role dbear-layout--role-modes)))))
              (window-list nil 'no-minibuf)))

(defun dbear-layout--display-action (role)
  "Return a `display-buffer' action specification for ROLE."
  (pcase role
    ('sidebar
     `((display-buffer-reuse-window display-buffer-in-side-window)
       (side . left)
       (slot . 0)
       (window-width . ,dbear-layout-sidebar-width)
       (window-parameters . ((dbear-role . sidebar)
                             (no-delete-other-windows . t)))))
    ('bottom
     `((display-buffer-reuse-window display-buffer-in-side-window)
       (side . bottom)
       (slot . 0)
       (window-height . ,dbear-layout-bottom-height)
       (window-parameters . ((dbear-role . bottom)))))
    ('home
     `((display-buffer-reuse-window dbear-layout--display-in-main-window display-buffer-same-window)
       (window-parameters . ((dbear-role . main)))))
    ('popup
     `((display-buffer-reuse-window display-buffer-pop-up-window)
       (window-parameters . ((dbear-role . popup)))))
    (_
     `((display-buffer-reuse-window
        dbear-layout--display-in-main-window
        display-buffer-use-some-window)
       (window-parameters . ((dbear-role . main)))))))

(defun dbear-layout--display-in-main-window (buffer alist)
  "Display BUFFER in the workspace main window (never a side window)."
  (let ((win (or (dbear-layout-find-window 'main)
                 (cl-find-if (lambda (w)
                               (and (window-live-p w)
                                    (not (window-parameter w 'window-side))))
                             (window-list nil 'no-minibuf)))))
    (when win
      (window--display-buffer buffer win 'reuse alist))))

;;; Public Display API

(defun dbear-layout-display-buffer (buffer &optional role select session-id)
  "Display BUFFER according to its workspace ROLE and register it in SESSION-ID.
ROLE is one of `sidebar', `main', `bottom', `home', or `popup'.
When SELECT is non-nil, select the displayed window.  Returns the window."
  (let* ((buf (get-buffer buffer))
         (resolved-role (or role (dbear-layout-role-for-buffer buf))))
    (dbear-layout-register-buffer buf resolved-role session-id)
    (if (not dbear-layout-enabled)
        (if select
            (progn (pop-to-buffer buf) (get-buffer-window buf))
          (display-buffer buf))
      (let* ((existing (and (memq resolved-role '(sidebar bottom main home))
                            (dbear-layout-find-window
                             (if (eq resolved-role 'home) 'main resolved-role))))
             (win (if (and existing (window-live-p existing))
                      (progn
                        (set-window-buffer existing buf)
                        (set-window-parameter existing 'dbear-role
                                              (if (eq resolved-role 'home) 'main resolved-role))
                        existing)
                    (display-buffer buf (dbear-layout--display-action resolved-role)))))
        (when (and win (window-live-p win))
          (set-window-parameter win 'dbear-role
                                (if (eq resolved-role 'home) 'main resolved-role))
          (when select
            (select-window win)))
        win))))

(defun dbear-layout-pop-to-buffer (buffer &optional role session-id)
  "Display BUFFER in its workspace ROLE and select its window."
  (dbear-layout-display-buffer buffer role t session-id))

;;; Interactive Tab & Session Commands

;;;###autoload
(defun dbear-layout-next-tab ()
  "Switch to the next open tab in the current DBear session."
  (interactive)
  (let* ((sess (dbear-layout-get-session))
         (tabs (dbear-layout-session-open-tabs sess)))
    (if (< (length tabs) 2)
        (message "Only %d tab open in session %s" (length tabs) (dbear-layout-session-id sess))
      (let* ((cur (or (dbear-layout-session-active-tab sess) (current-buffer)))
             (pos (or (cl-position cur tabs) 0))
             (next (nth (mod (1+ pos) (length tabs)) tabs)))
        (dbear-layout-pop-to-buffer next 'main (dbear-layout-session-id sess))))))

;;;###autoload
(defun dbear-layout-prev-tab ()
  "Switch to the previous open tab in the current DBear session."
  (interactive)
  (let* ((sess (dbear-layout-get-session))
         (tabs (dbear-layout-session-open-tabs sess)))
    (if (< (length tabs) 2)
        (message "Only %d tab open in session %s" (length tabs) (dbear-layout-session-id sess))
      (let* ((cur (or (dbear-layout-session-active-tab sess) (current-buffer)))
             (pos (or (cl-position cur tabs) 0))
             (prev (nth (mod (1- pos) (length tabs)) tabs)))
        (dbear-layout-pop-to-buffer prev 'main (dbear-layout-session-id sess))))))

;;;###autoload
(defun dbear-layout-list-tabs ()
  "Select an open tab in the current DBear session via `completing-read'."
  (interactive)
  (let* ((sess (dbear-layout-get-session))
         (tabs (dbear-layout-session-open-tabs sess)))
    (if (null tabs)
        (message "No open tabs in session %s" (dbear-layout-session-id sess))
      (let* ((names (mapcar #'buffer-name tabs))
             (choice (completing-read
                      (format "Switch tab [%s]: " (dbear-layout-session-id sess))
                      names nil t)))
        (when-let* ((buf (get-buffer choice)))
          (dbear-layout-pop-to-buffer buf 'main (dbear-layout-session-id sess)))))))

;;;###autoload
(defun dbear-layout-close-tab (&optional buffer)
  "Close BUFFER (default current), save snapshot for reopen, and switch tabs."
  (interactive)
  (let* ((buf (or buffer (current-buffer)))
         (sid (dbear-layout--infer-session-id buf))
         (sess (dbear-layout-get-session sid)))
    (when (buffer-live-p buf)
      (kill-buffer buf))
    (let ((next-tab (car (dbear-layout-session-open-tabs sess))))
      (when (and next-tab (buffer-live-p next-tab))
        (dbear-layout-pop-to-buffer next-tab 'main sid)))))

;;;###autoload
(defun dbear-layout-reopen-closed-tab (&optional session-id)
  "Reopen the most recently closed tab in SESSION-ID."
  (interactive)
  (let* ((sess (dbear-layout-get-session session-id))
         (closed (dbear-layout-session-closed-tabs sess)))
    (if (null closed)
        (message "No recently closed tabs in session %s" (dbear-layout-session-id sess))
      (let ((snap (pop (dbear-layout-session-closed-tabs sess))))
        (pcase (plist-get snap :kind)
          ('query
           (let ((conn-id (plist-get snap :conn-id))
                 (content (plist-get snap :content)))
             (if conn-id
                 (progn
                   (require 'dbear-query)
                   (let ((buf (dbear-query-open conn-id t)))
                     (when (and buf (buffer-live-p buf) content)
                       (with-current-buffer buf
                         (erase-buffer)
                         (insert content)))
                     buf))
               (let ((buf (generate-new-buffer (or (plist-get snap :name) "*DBear SQL*"))))
                 (with-current-buffer buf
                   (when content (insert content)))
                 (dbear-layout-pop-to-buffer buf 'main (dbear-layout-session-id sess))
                 buf))))
          ('tabledef
           (require 'dbear-tabledef)
           (dbear-tabledef-open (plist-get snap :conn-id)
                                (plist-get snap :schema)
                                (plist-get snap :table)))
          ('erd
           (require 'dbear-erd)
           (dbear-erd-open (plist-get snap :conn-id) (plist-get snap :schema)))
          (_
           (let ((buf (generate-new-buffer (or (plist-get snap :name) "*DBear Tab*"))))
             (with-current-buffer buf
               (when-let* ((content (plist-get snap :content)))
                 (insert content)))
             (dbear-layout-pop-to-buffer buf 'main (dbear-layout-session-id sess))
             buf)))))))

;;;###autoload
(defun dbear-layout-new-script (&optional connection-id)
  "Open a new numbered SQL script tab for CONNECTION-ID (or active session)."
  (interactive)
  (let ((conn-id (or connection-id
                     (unless (equal dbear-layout--current-session-id "global")
                       dbear-layout--current-session-id))))
    (unless conn-id
      (user-error "No active DBear connection session; connect to a database first"))
    (require 'dbear-query)
    (dbear-query-open conn-id t)))

;;;###autoload
(defun dbear-layout-switch-session (&optional session-id)
  "Switch the DBear workspace to SESSION-ID and restore its panes."
  (interactive
   (let ((ids (hash-table-keys dbear-layout--sessions)))
     (if (null ids)
         (user-error "No DBear sessions available")
       (list (completing-read "Switch DBear session: " ids nil t)))))
  (let ((sess (dbear-layout-get-session session-id)))
    (setq dbear-layout--current-session-id (dbear-layout-session-id sess))
    (when-let* ((side (dbear-layout-session-sidebar-buffer sess)))
      (dbear-layout-display-buffer side 'sidebar nil session-id))
    (when-let* ((bot (dbear-layout-session-bottom-buffer sess)))
      (dbear-layout-display-buffer bot 'bottom nil session-id))
    (when-let* ((tab (or (dbear-layout-session-active-tab sess)
                         (car (dbear-layout-session-open-tabs sess)))))
      (dbear-layout-pop-to-buffer tab 'main session-id))
    (message "Switched to DBear session: %s (%d open tabs)"
             (dbear-layout-session-id sess)
             (length (dbear-layout-session-open-tabs sess)))))

;;;###autoload
(defun dbear-layout-toggle-sidebar ()
  "Toggle visibility of the DBear sidebar (browser/tree) window."
  (interactive)
  (let ((win (dbear-layout-find-window 'sidebar)))
    (if (and win (window-live-p win))
        (delete-window win)
      (let* ((sess (dbear-layout-get-session))
             (buf (or (dbear-layout-session-sidebar-buffer sess)
                      (cl-find-if (lambda (b)
                                    (memq (buffer-local-value 'major-mode b)
                                          (alist-get 'sidebar dbear-layout--role-modes)))
                                  (buffer-list)))))
        (if buf
            (dbear-layout-display-buffer buf 'sidebar t)
          (message "No DBear browser buffer is open"))))))

;;;###autoload
(defun dbear-layout-toggle-bottom ()
  "Toggle visibility of the DBear bottom panel (results/explain)."
  (interactive)
  (let ((win (dbear-layout-find-window 'bottom)))
    (if (and win (window-live-p win))
        (delete-window win)
      (let* ((sess (dbear-layout-get-session))
             (buf (or (dbear-layout-session-bottom-buffer sess)
                      (cl-find-if (lambda (b)
                                    (memq (buffer-local-value 'major-mode b)
                                          (alist-get 'bottom dbear-layout--role-modes)))
                                  (buffer-list)))))
        (if buf
            (dbear-layout-display-buffer buf 'bottom nil)
          (message "No DBear result/explain buffer is open"))))))

;;;###autoload
(defun dbear-layout-focus-sidebar ()
  "Focus the DBear sidebar window."
  (interactive)
  (if-let* ((win (dbear-layout-find-window 'sidebar)))
      (select-window win)
    (dbear-layout-toggle-sidebar)))

;;;###autoload
(defun dbear-layout-focus-main ()
  "Focus the DBear main workspace window."
  (interactive)
  (if-let* ((win (dbear-layout-find-window 'main)))
      (select-window win)
    (message "No DBear main window is visible")))

;;;###autoload
(defun dbear-layout-focus-bottom ()
  "Focus the DBear bottom panel window."
  (interactive)
  (if-let* ((win (dbear-layout-find-window 'bottom)))
      (select-window win)
    (dbear-layout-toggle-bottom)))

;;;###autoload
(defun dbear-layout-reset ()
  "Reset DBear windows to the clean 3-pane IDE layout for the current session."
  (interactive)
  (let* ((sess (dbear-layout-get-session))
         (sidebar-buf (or (dbear-layout-session-sidebar-buffer sess)
                          (cl-find-if (lambda (b)
                                        (memq (buffer-local-value 'major-mode b)
                                              (alist-get 'sidebar dbear-layout--role-modes)))
                                      (buffer-list))))
         (main-buf (or (dbear-layout-session-active-tab sess)
                       (car (dbear-layout-session-open-tabs sess))
                       (cl-find-if (lambda (b)
                                     (memq (buffer-local-value 'major-mode b)
                                           (alist-get 'main dbear-layout--role-modes)))
                                   (buffer-list))))
         (bottom-buf (or (dbear-layout-session-bottom-buffer sess)
                         (cl-find-if (lambda (b)
                                       (memq (buffer-local-value 'major-mode b)
                                             (alist-get 'bottom dbear-layout--role-modes)))
                                     (buffer-list)))))
    (delete-other-windows)
    (when main-buf
      (switch-to-buffer main-buf)
      (set-window-parameter (selected-window) 'dbear-role 'main))
    (when sidebar-buf
      (dbear-layout-display-buffer sidebar-buf 'sidebar nil))
    (when bottom-buf
      (dbear-layout-display-buffer bottom-buf 'bottom nil))
    (when-let* ((main-win (dbear-layout-find-window 'main)))
      (select-window main-win))
    (message "DBear workspace layout reset [%s]" (dbear-layout-session-id sess))))

(provide 'dbear-layout)
;;; dbear-layout.el ends here
