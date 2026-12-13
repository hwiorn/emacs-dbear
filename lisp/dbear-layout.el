;;; dbear-layout.el --- Unified IDE Workspace Layout Manager for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, layout

;; This file is part of DBear.

;;; Commentary:
;;
;; Provides a predictable DBeaver-style IDE workspace layout for DBear buffers:
;;
;;   +------------------+--------------------------------------+
;;   |                  |                                      |
;;   |  Sidebar         |  Main Area                           |
;;   |  (Browser/Tree)  |  (Query / ERD / TableDef / Home)     |
;;   |                  |                                      |
;;   |                  +--------------------------------------+
;;   |                  |  Bottom Panel                        |
;;   |                  |  (Results / EXPLAIN / Entity Info)   |
;;   +------------------+--------------------------------------+
;;
;; All DBear views route buffer display through `dbear-layout-display-buffer'
;; with a semantic role (`home', `sidebar', `main', `bottom', `popup') so
;; windows stay connected and never randomly clobber each other.

;;; Code:

(require 'cl-lib)

;;; Customization

(defgroup dbear-layout nil
  "Workspace window layout settings for DBear."
  :group 'dbear
  :prefix "dbear-layout-")

(defcustom dbear-layout-enabled t
  "When non-nil, manage DBear buffers in a structured IDE workspace layout.
When nil, fall back to standard Emacs `pop-to-buffer'."
  :type 'boolean
  :group 'dbear-layout)

(defcustom dbear-layout-sidebar-width 0.25
  "Width of the left sidebar window (browser/tree).
Values between 0.0 and 1.0 are treated as a fraction of frame width;
integers >= 10 are treated as column counts."
  :type 'number
  :group 'dbear-layout)

(defcustom dbear-layout-bottom-height 0.35
  "Height of the bottom panel window (results/explain/details).
Values between 0.0 and 1.0 are treated as a fraction of frame height;
integers >= 5 are treated as line counts."
  :type 'number
  :group 'dbear-layout)

;;; Role Classification & Window Lookup

(defconst dbear-layout--role-modes
  '((sidebar . (dbear-browser-mode dbear-tree-mode dbear-nosql-browser-mode))
    (main    . (dbear-query-mode dbear-nosql-query-mode dbear-erd-mode
                dbear-tabledef-mode dbear-home-mode))
    (bottom  . (dbear-result-mode dbear-nosql-result-mode dbear-explain-mode))
    (popup   . (dbear-connect-form-mode dbear-plugin-mode)))
  "Mapping from workspace layout role to DBear major modes.")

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
     `((display-buffer-reuse-window display-buffer-same-window)
       (window-parameters . ((dbear-role . main)))))
    ('popup
     `((display-buffer-reuse-window display-buffer-pop-up-window)
       (window-parameters . ((dbear-role . popup)))))
    (_
     ;; Default: `main' role — reuse existing main window or use non-side window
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

;;; Public API

(defun dbear-layout-display-buffer (buffer &optional role select)
  "Display BUFFER according to its workspace ROLE.
ROLE is one of `sidebar', `main', `bottom', `home', or `popup'.
If ROLE is nil, it is inferred from BUFFER's major mode.
When SELECT is non-nil (default t when called with 2 args via `dbear-layout-pop-to-buffer'),
select the displayed window.  Returns the window displaying BUFFER."
  (let* ((buf (get-buffer buffer))
         (resolved-role (or role (dbear-layout-role-for-buffer buf))))
    (if (not dbear-layout-enabled)
        (if select
            (progn (pop-to-buffer buf) (get-buffer-window buf))
          (display-buffer buf))
      (let* ((existing (and (memq resolved-role '(sidebar bottom main))
                            (dbear-layout-find-window resolved-role)))
             (win (if (and existing (window-live-p existing))
                      (progn
                        (set-window-buffer existing buf)
                        (set-window-parameter existing 'dbear-role resolved-role)
                        existing)
                    (display-buffer buf (dbear-layout--display-action resolved-role)))))
        (when (and win (window-live-p win))
          (set-window-parameter win 'dbear-role
                                (if (eq resolved-role 'home) 'main resolved-role))
          (when select
            (select-window win)))
        win))))

(defun dbear-layout-pop-to-buffer (buffer &optional role)
  "Display BUFFER in its workspace ROLE and select its window."
  (dbear-layout-display-buffer buffer role t))

;;; Interactive Workspace Commands

;;;###autoload
(defun dbear-layout-toggle-sidebar ()
  "Toggle visibility of the DBear sidebar (browser/tree) window."
  (interactive)
  (let ((win (dbear-layout-find-window 'sidebar)))
    (if (and win (window-live-p win))
        (delete-window win)
      (let ((buf (cl-find-if (lambda (b)
                               (memq (buffer-local-value 'major-mode b)
                                     (alist-get 'sidebar dbear-layout--role-modes)))
                             (buffer-list))))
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
      (let ((buf (cl-find-if (lambda (b)
                               (memq (buffer-local-value 'major-mode b)
                                     (alist-get 'bottom dbear-layout--role-modes)))
                             (buffer-list))))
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
  "Reset DBear windows to the clean 3-pane IDE layout (sidebar + main + bottom)."
  (interactive)
  (let ((sidebar-buf (cl-find-if (lambda (b)
                                   (memq (buffer-local-value 'major-mode b)
                                         (alist-get 'sidebar dbear-layout--role-modes)))
                                 (buffer-list)))
        (main-buf (cl-find-if (lambda (b)
                                (memq (buffer-local-value 'major-mode b)
                                      (alist-get 'main dbear-layout--role-modes)))
                              (buffer-list)))
        (bottom-buf (cl-find-if (lambda (b)
                                  (memq (buffer-local-value 'major-mode b)
                                        (alist-get 'bottom dbear-layout--role-modes)))
                                (buffer-list))))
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
    (message "DBear workspace layout reset")))

(provide 'dbear-layout)
;;; dbear-layout.el ends here
