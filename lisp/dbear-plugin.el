;;; dbear-plugin.el --- DBear Plugin Manager -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Plugin manager for DBear with transient UI.
;; Features: Install, Uninstall, Reinstall, Update All, Rollback

;;; Code:

(require 'cl-lib)
(require 'transient)
(require 'vtable)
(require 'dbear-core)

(defgroup dbear-plugin nil
  "DBear plugin manager settings."
  :group 'dbear
  :prefix "dbear-plugin-")

(defface dbear-plugin-installed
  '((t :foreground "green"))
  "Face for installed plugins."
  :group 'dbear-plugin)

(defface dbear-plugin-available
  '((t :foreground "gray"))
  "Face for available (not installed) plugins."
  :group 'dbear-plugin)

(defface dbear-plugin-update
  '((t :foreground "orange" :weight bold))
  "Face for plugins with available updates."
  :group 'dbear-plugin)

(defvar dbear-plugin--plugins nil
  "Cached list of plugins.")

(defvar dbear-plugin--selected-plugin nil
  "Currently selected plugin ID.")

(defvar dbear-plugin-mode-map
  (let ((map (make-sparse-keymap)))
    (define-key map (kbd "g") #'dbear-plugin-refresh)
    (define-key map (kbd "i") #'dbear-plugin-install)
    (define-key map (kbd "d") #'dbear-plugin-uninstall)
    (define-key map (kbd "r") #'dbear-plugin-reinstall)
    (define-key map (kbd "U") #'dbear-plugin-update-all)
    (define-key map (kbd "R") #'dbear-plugin-rollback)
    (define-key map (kbd "b") #'dbear-plugin-list-backups)
    (define-key map (kbd "?") #'dbear-plugin-transient)
    (define-key map (kbd "q") #'quit-window)
    map)
  "Keymap for `dbear-plugin-mode'.")

(define-derived-mode dbear-plugin-mode special-mode "DBear-Plugins"
  "Major mode for DBear plugin management."
  :group 'dbear-plugin
  (setq buffer-read-only t)
  (setq truncate-lines t))

;;; Core API Functions

(cl-defun dbear-core-uninstall-plugin (plugin-id &key callback error-callback)
  "Uninstall PLUGIN-ID."
  (dbear-core-request
   "uninstall_plugin"
   `((plugin_id . ,plugin-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-reinstall-plugin (plugin-id &key version callback error-callback)
  "Reinstall PLUGIN-ID with optional VERSION."
  (dbear-core-request
   "reinstall_plugin"
   (delq nil `((plugin_id . ,plugin-id)
               ,(when version `(version . ,version))))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-update-all-plugins (&key dry-run callback error-callback)
  "Update all plugins. If DRY-RUN, just check what would be updated."
  (dbear-core-request
   "update_all_plugins"
   `((dry_run . ,(if dry-run t :false)))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-rollback-plugin (plugin-id &key callback error-callback)
  "Rollback PLUGIN-ID to previous version."
  (dbear-core-request
   "rollback_plugin"
   `((plugin_id . ,plugin-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-list-plugin-backups (&key plugin-id callback error-callback)
  "List plugin backups, optionally filtered by PLUGIN-ID."
  (dbear-core-request
   "list_plugin_backups"
   (delq nil `(,(when plugin-id `(plugin_id . ,plugin-id))))
   :callback callback
   :error-callback error-callback))

;;; Plugin List Buffer

(defun dbear-plugin--format-size (bytes)
  "Format BYTES as human-readable size."
  (cond
   ((null bytes) "")
   ((< bytes 1024) (format "%d B" bytes))
   ((< bytes (* 1024 1024)) (format "%.1f KB" (/ bytes 1024.0)))
   (t (format "%.1f MB" (/ bytes (* 1024.0 1024.0))))))

(defun dbear-plugin--format-status (plugin)
  "Format status string for PLUGIN."
  (let ((installed (alist-get 'installed plugin))
        (has-update (alist-get 'has_update plugin)))
    (cond
     ((and installed has-update)
      (propertize "Update" 'face 'dbear-plugin-update))
     (installed
      (propertize "Installed" 'face 'dbear-plugin-installed))
     (t
      (propertize "Available" 'face 'dbear-plugin-available)))))

(defun dbear-plugin--render-list ()
  "Render the plugin list in the current buffer."
  (let ((inhibit-read-only t))
    (erase-buffer)
    (insert (propertize "DBear Plugin Manager\n" 'face 'bold))
    (insert "Press ? for help, g to refresh\n\n")
    
    (if (null dbear-plugin--plugins)
        (insert "No plugins found. Press g to refresh.\n")
      (let* ((installed (cl-remove-if-not (lambda (p) (alist-get 'installed p)) dbear-plugin--plugins))
             (updates (cl-remove-if-not (lambda (p) (alist-get 'has_update p)) installed))
             (available (cl-remove-if (lambda (p) (alist-get 'installed p)) dbear-plugin--plugins)))
        
        (insert (format "Installed: %d  |  Updates: %d  |  Available: %d\n\n"
                        (length installed) (length updates) (length available)))
        
        (make-vtable
         :columns '((:name "Plugin" :width 25)
                    (:name "Status" :width 12)
                    (:name "Version" :width 15)
                    (:name "Latest" :width 15)
                    (:name "Size" :width 10))
         :objects dbear-plugin--plugins
         :getter (lambda (plugin column vtable)
                   (pcase (vtable-column vtable column)
                     ("Plugin" (alist-get 'name plugin))
                     ("Status" (dbear-plugin--format-status plugin))
                     ("Version" (or (alist-get 'installed_version plugin)
                                    (alist-get 'version plugin) "-"))
                     ("Latest" (or (alist-get 'latest_version plugin) "-"))
                     ("Size" (dbear-plugin--format-size (alist-get 'file_size plugin)))))
         :actions '("i" dbear-plugin-install-at-point
                    "d" dbear-plugin-uninstall-at-point
                    "r" dbear-plugin-reinstall-at-point
                    "R" dbear-plugin-rollback-at-point
                    "RET" dbear-plugin-show-details))
        
        (goto-char (point-min))
        (forward-line 4)))))

(defun dbear-plugin--get-plugin-at-point ()
  "Get the plugin at point."
  (when-let ((vtable (vtable-current-table)))
    (vtable-current-object)))

(defun dbear-plugin-install-at-point ()
  "Install the plugin at point."
  (interactive)
  (when-let ((plugin (dbear-plugin--get-plugin-at-point)))
    (dbear-plugin-install (alist-get 'plugin_id plugin))))

(defun dbear-plugin-uninstall-at-point ()
  "Uninstall the plugin at point."
  (interactive)
  (when-let ((plugin (dbear-plugin--get-plugin-at-point)))
    (dbear-plugin-uninstall (alist-get 'plugin_id plugin))))

(defun dbear-plugin-reinstall-at-point ()
  "Reinstall the plugin at point."
  (interactive)
  (when-let ((plugin (dbear-plugin--get-plugin-at-point)))
    (dbear-plugin-reinstall (alist-get 'plugin_id plugin))))

(defun dbear-plugin-rollback-at-point ()
  "Rollback the plugin at point."
  (interactive)
  (when-let ((plugin (dbear-plugin--get-plugin-at-point)))
    (dbear-plugin-rollback (alist-get 'plugin_id plugin))))

(defun dbear-plugin-show-details ()
  "Show details for the plugin at point."
  (interactive)
  (when-let ((plugin (dbear-plugin--get-plugin-at-point)))
    (message "Plugin: %s\nID: %s\nVersion: %s\nInstalled: %s\nPath: %s"
             (alist-get 'name plugin)
             (alist-get 'plugin_id plugin)
             (or (alist-get 'installed_version plugin) (alist-get 'version plugin))
             (if (alist-get 'installed plugin) "Yes" "No")
             (or (alist-get 'installed_path plugin) "N/A"))))

;;; Interactive Commands

;;;###autoload
(defun dbear-plugin-manager ()
  "Open the DBear plugin manager."
  (interactive)
  (let ((buf (get-buffer-create "*DBear Plugins*")))
    (with-current-buffer buf
      (dbear-plugin-mode)
      (dbear-plugin-refresh))
    (pop-to-buffer buf)))

(defun dbear-plugin-refresh ()
  "Refresh the plugin list."
  (interactive)
  (message "Fetching plugins...")
  (dbear-core-list-plugins
   :include-installed t
   :include-available t
   :callback (lambda (response)
               (when (equal (alist-get 'type response) "success")
                 (let ((data (alist-get 'data response)))
                   (setq dbear-plugin--plugins (alist-get 'plugins data))
                   (when (get-buffer "*DBear Plugins*")
                     (with-current-buffer "*DBear Plugins*"
                       (dbear-plugin--render-list)))
                   (message "Found %d plugins" (length dbear-plugin--plugins)))))
   :error-callback (lambda (err)
                     (message "Failed to fetch plugins: %s" err))))

(defun dbear-plugin--reload-after-change (plugin-path)
  "Hot reload plugin from PLUGIN-PATH after install/update."
  (when plugin-path
    (dbear-core-reload-plugin
     :plugin-path plugin-path
     :callback (lambda (response)
                 (when (equal (alist-get 'type response) "success")
                   (let* ((data (alist-get 'data response))
                          (success (alist-get 'success data))
                          (loaded-id (alist-get 'plugin_id data)))
                     (if success
                         (message "Plugin %s hot-reloaded" (or loaded-id ""))
                       (message "Hot reload failed: %s" (alist-get 'error_message data))))))
     :error-callback (lambda (err)
                       (message "Hot reload failed: %s" err)))))

(defun dbear-plugin-install (plugin-id)
  "Install PLUGIN-ID."
  (interactive
   (list (completing-read "Install plugin: "
                          (mapcar (lambda (p) (alist-get 'plugin_id p))
                                  (cl-remove-if (lambda (p) (alist-get 'installed p))
                                                dbear-plugin--plugins)))))
  (message "Installing %s..." plugin-id)
  (dbear-core-download-plugin
   plugin-id
   :callback (lambda (response)
               (if (equal (alist-get 'type response) "success")
                   (let* ((data (alist-get 'data response))
                          (success (alist-get 'success data))
                          (installed-path (alist-get 'installed_path data)))
                     (if success
                         (progn
                           (message "Plugin %s installed successfully" plugin-id)
                           (dbear-plugin--reload-after-change installed-path)
                           (dbear-plugin-refresh))
                       (message "Failed to install %s: %s" plugin-id
                                (alist-get 'error_message data))))
                 (message "Failed to install %s" plugin-id)))
   :error-callback (lambda (err)
                     (message "Failed to install %s: %s" plugin-id err))))

(defun dbear-plugin-uninstall (plugin-id)
  "Uninstall PLUGIN-ID."
  (interactive
   (list (completing-read "Uninstall plugin: "
                          (mapcar (lambda (p) (alist-get 'plugin_id p))
                                  (cl-remove-if-not (lambda (p) (alist-get 'installed p))
                                                    dbear-plugin--plugins)))))
  (when (yes-or-no-p (format "Uninstall plugin %s? " plugin-id))
    (message "Uninstalling %s..." plugin-id)
    (dbear-core-uninstall-plugin
     plugin-id
     :callback (lambda (response)
                 (if (equal (alist-get 'type response) "success")
                     (let* ((data (alist-get 'data response))
                            (success (alist-get 'success data)))
                       (if success
                           (progn
                             (message "Plugin %s uninstalled (backup created)" plugin-id)
                             (dbear-core-reload-all-plugins
                              :callback (lambda (_) (message "Plugins reloaded")))
                             (dbear-plugin-refresh))
                         (message "Failed to uninstall %s: %s" plugin-id
                                  (alist-get 'error_message data))))
                   (message "Failed to uninstall %s" plugin-id)))
     :error-callback (lambda (err)
                       (message "Failed to uninstall %s: %s" plugin-id err)))))

(defun dbear-plugin-reinstall (plugin-id)
  "Reinstall PLUGIN-ID."
  (interactive
   (list (completing-read "Reinstall plugin: "
                          (mapcar (lambda (p) (alist-get 'plugin_id p))
                                  (cl-remove-if-not (lambda (p) (alist-get 'installed p))
                                                    dbear-plugin--plugins)))))
  (when (yes-or-no-p (format "Reinstall plugin %s? " plugin-id))
    (message "Reinstalling %s..." plugin-id)
    (dbear-core-reinstall-plugin
     plugin-id
     :callback (lambda (response)
                 (if (equal (alist-get 'type response) "success")
                     (let* ((data (alist-get 'data response))
                            (success (alist-get 'success data))
                            (installed-path (alist-get 'installed_path data)))
                       (if success
                           (progn
                             (message "Plugin %s reinstalled to version %s"
                                      plugin-id (alist-get 'version data))
                             (dbear-plugin--reload-after-change installed-path)
                             (dbear-plugin-refresh))
                         (message "Failed to reinstall %s: %s" plugin-id
                                  (alist-get 'error_message data))))
                   (message "Failed to reinstall %s" plugin-id)))
     :error-callback (lambda (err)
                       (message "Failed to reinstall %s: %s" plugin-id err)))))

(defun dbear-plugin-update-all ()
  "Update all plugins with available updates."
  (interactive)
  (message "Checking for updates...")
  (dbear-core-update-all-plugins
   :dry-run t
   :callback (lambda (response)
               (if (equal (alist-get 'type response) "success")
                   (let* ((data (alist-get 'data response))
                          (updates (alist-get 'updates data)))
                     (if (null updates)
                         (message "All plugins are up to date")
                       (when (yes-or-no-p
                              (format "Update %d plugin(s)? %s"
                                      (length updates)
                                      (mapconcat (lambda (u)
                                                   (format "%s: %s -> %s"
                                                           (alist-get 'plugin_id u)
                                                           (alist-get 'current_version u)
                                                           (alist-get 'new_version u)))
                                                 updates ", ")))
                          (message "Updating plugins...")
                          (dbear-core-update-all-plugins
                           :callback (lambda (resp)
                                       (if (equal (alist-get 'type resp) "success")
                                           (let* ((d (alist-get 'data resp))
                                                  (success (alist-get 'success_count d))
                                                  (failure (alist-get 'failure_count d)))
                                             (message "Updated %d plugin(s), %d failed" success failure)
                                             (dbear-core-reload-all-plugins
                                              :callback (lambda (_) (message "Plugins reloaded")))
                                             (dbear-plugin-refresh))
                                         (message "Update failed")))
                           :error-callback (lambda (err)
                                             (message "Update failed: %s" err))))))
                 (message "Failed to check for updates")))
   :error-callback (lambda (err)
                     (message "Failed to check for updates: %s" err))))

(defun dbear-plugin-rollback (plugin-id)
  "Rollback PLUGIN-ID to previous version."
  (interactive
   (list (completing-read "Rollback plugin: "
                          (mapcar (lambda (p) (alist-get 'plugin_id p))
                                  (cl-remove-if-not (lambda (p) (alist-get 'installed p))
                                                    dbear-plugin--plugins)))))
  (when (yes-or-no-p (format "Rollback plugin %s to previous version? " plugin-id))
    (message "Rolling back %s..." plugin-id)
    (dbear-core-rollback-plugin
     plugin-id
     :callback (lambda (response)
                 (if (equal (alist-get 'type response) "success")
                     (let* ((data (alist-get 'data response))
                            (success (alist-get 'success data)))
                       (if success
                           (progn
                             (message "Plugin %s rolled back to version %s"
                                      plugin-id (alist-get 'restored_version data))
                             (dbear-core-reload-all-plugins
                              :callback (lambda (_) (message "Plugins reloaded")))
                             (dbear-plugin-refresh))
                         (message "Failed to rollback %s: %s" plugin-id
                                  (alist-get 'error_message data))))
                   (message "Failed to rollback %s" plugin-id)))
     :error-callback (lambda (err)
                       (message "Failed to rollback %s: %s" plugin-id err)))))

(defun dbear-plugin-list-backups ()
  "List all plugin backups."
  (interactive)
  (message "Fetching backups...")
  (dbear-core-list-plugin-backups
   :callback (lambda (response)
               (if (equal (alist-get 'type response) "success")
                   (let* ((data (alist-get 'data response))
                          (backups (alist-get 'backups data)))
                     (if (null backups)
                         (message "No backups found")
                       (with-current-buffer (get-buffer-create "*DBear Backups*")
                         (let ((inhibit-read-only t))
                           (erase-buffer)
                           (insert (propertize "DBear Plugin Backups\n\n" 'face 'bold))
                           (dolist (b backups)
                             (insert (format "%-20s v%-10s %s  (%s)\n"
                                             (alist-get 'plugin_id b)
                                             (alist-get 'version b)
                                             (format-time-string "%Y-%m-%d %H:%M"
                                                                 (seconds-to-time
                                                                  (/ (alist-get 'backup_time b) 1000)))
                                             (dbear-plugin--format-size (alist-get 'file_size b))))))
                         (special-mode)
                         (goto-char (point-min)))
                       (pop-to-buffer "*DBear Backups*")))
                 (message "Failed to fetch backups")))
   :error-callback (lambda (err)
                     (message "Failed to fetch backups: %s" err))))

;;; Transient Menu

(transient-define-prefix dbear-plugin-transient ()
  "DBear Plugin Manager commands."
  ["Plugin Actions"
   ("i" "Install" dbear-plugin-install)
   ("d" "Uninstall" dbear-plugin-uninstall)
   ("r" "Reinstall" dbear-plugin-reinstall)]
  ["Bulk Actions"
   ("U" "Update All" dbear-plugin-update-all)]
  ["Recovery"
   ("R" "Rollback" dbear-plugin-rollback)
   ("b" "List Backups" dbear-plugin-list-backups)]
  ["View"
   ("g" "Refresh" dbear-plugin-refresh)
   ("q" "Quit" quit-window)])

(provide 'dbear-plugin)
;;; dbear-plugin.el ends here
