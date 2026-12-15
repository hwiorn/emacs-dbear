;;; dbear-plugin.el --- DBear Plugin Manager -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Plugin manager for DBear with transient UI.
;; Features: Install, Uninstall, Reinstall, Update All, Rollback, Search

;;; Code:

(require 'cl-lib)
(require 'transient)
(require 'vtable)
(require 'dbear-core)

(defgroup dbear-plugin nil
  "DBear plugin manager settings."
  :group 'dbear
  :prefix "dbear-plugin-")

(defcustom dbear-plugin-local-build-path nil
  "Path to locally built plugins (e.g., dbear-plugins directory)."
  :type '(choice (const nil) directory)
  :group 'dbear-plugin)

(defface dbear-plugin-installed
  '((t :foreground "#00ff00"))
  "Face for installed plugins."
  :group 'dbear-plugin)

(defface dbear-plugin-available
  '((t :foreground "#888888"))
  "Face for available (not installed) plugins."
  :group 'dbear-plugin)

(defface dbear-plugin-update
  '((t :foreground "#ff8800" :weight bold))
  "Face for plugins with available updates."
  :group 'dbear-plugin)

(defface dbear-plugin-local
  '((t :foreground "#00aaff"))
  "Face for locally built plugins."
  :group 'dbear-plugin)

(defvar dbear-plugin--plugins nil
  "Cached list of plugins from backend.")

(defvar dbear-plugin--local-plugins nil
  "Cached list of locally built plugins.")

(defvar dbear-plugin--filter-string ""
  "Current filter string for plugin search.")

(defvar dbear-plugin--filter-status 'all
  "Current status filter: all, installed, available, update.")

(defvar dbear-plugin--disabled-ids nil
  "List of currently disabled plugin IDs from the Java bridge.")

(defcustom dbear-plugin-auto-unload-idle-minutes 15
  "Idle time in minutes before unused plugins/drivers are auto-unloaded."
  :type 'integer
  :group 'dbear-plugin)

(defcustom dbear-plugin-auto-unload-check-interval 300
  "Interval in seconds between automatic unused resource checks."
  :type 'integer
  :group 'dbear-plugin)

(defcustom dbear-plugin-auto-unload-plugins t
  "When non-nil, auto-unload idle unused PF4J plugins."
  :type 'boolean
  :group 'dbear-plugin)

(defcustom dbear-plugin-auto-unload-drivers t
  "When non-nil, auto-unload idle unused JDBC drivers and close ClassLoaders."
  :type 'boolean
  :group 'dbear-plugin)

(defcustom dbear-plugin-auto-unload-delete-jars nil
  "When non-nil, also delete unused driver JAR files during scheduled auto-unload."
  :type 'boolean
  :group 'dbear-plugin)

(defvar dbear-plugin--auto-unload-timer nil
  "Active timer for scheduled unused plugin/driver auto-unload.")

(defvar dbear-plugin-mode-map
  (let ((map (make-sparse-keymap)))
    (define-key map (kbd "g") #'dbear-plugin-refresh)
    (define-key map (kbd "i") #'dbear-plugin-install)
    (define-key map (kbd "d") #'dbear-plugin-uninstall)
    (define-key map (kbd "x") #'dbear-plugin-disable)
    (define-key map (kbd "e") #'dbear-plugin-enable)
    (define-key map (kbd "u") #'dbear-driver-unload)
    (define-key map (kbd "C") #'dbear-plugin-cleanup-unused)
    (define-key map (kbd "M") #'dbear-plugin-resource-status)
    (define-key map (kbd "A") #'dbear-resource-auto-unload-mode)
    (define-key map (kbd "r") #'dbear-plugin-reinstall)
    (define-key map (kbd "U") #'dbear-plugin-update-all)
    (define-key map (kbd "R") #'dbear-plugin-rollback)
    (define-key map (kbd "b") #'dbear-plugin-list-backups)
    (define-key map (kbd "s") #'dbear-plugin-search)
    (define-key map (kbd "/") #'dbear-plugin-search)
    (define-key map (kbd "f") #'dbear-plugin-filter-status)
    (define-key map (kbd "c") #'dbear-plugin-clear-filter)
    (define-key map (kbd "L") #'dbear-plugin-install-local)
    (define-key map (kbd "?") #'dbear-plugin-transient)
    (define-key map (kbd "q") #'quit-window)
    map)
  "Keymap for `dbear-plugin-mode'.")

(define-derived-mode dbear-plugin-mode special-mode "DBear-Plugins"
  "Major mode for DBear plugin management."
  :group 'dbear-plugin
  (setq buffer-read-only t)
  (setq truncate-lines t))

;;; Local Plugin Discovery

(defconst dbear-plugin--load-dir
  (when-let* ((f (or load-file-name buffer-file-name)))
    (file-name-directory f))
  "Directory from which `dbear-plugin' was loaded.")

(defun dbear-plugin--scan-local-plugins ()
  "Scan for locally built plugins in dbear-plugins directory."
  (let* ((plugins nil)
         (src-dir (or dbear-plugin--load-dir
                      (when-let* ((f (or load-file-name buffer-file-name)))
                        (file-name-directory f))))
         (base-path (or dbear-plugin-local-build-path
                        (and src-dir
                             (expand-file-name
                              "dbear-plugins"
                              (file-name-directory (directory-file-name src-dir)))))))
    (when (and base-path (file-directory-p base-path))
      (dolist (dir (directory-files base-path t "^dbear-"))
        (let ((target-dir (expand-file-name "target" dir)))
          (when (file-directory-p target-dir)
            (dolist (jar (directory-files target-dir t "\\.jar$"))
              (let ((name (file-name-nondirectory jar)))
                (when (dbear-plugin--is-plugin-jar-p name)
                  (let* ((plugin-id (dbear-plugin--extract-id-from-filename name))
                         (version (or (dbear-plugin--extract-version-from-filename name) "local")))
                    (when plugin-id
                      (push `((plugin_id . ,plugin-id)
                              (name . ,(dbear-plugin--format-name plugin-id))
                              (version . ,version)
                              (installed . nil)
                              (local_build . t)
                              (local_path . ,jar)
                              (file_size . ,(file-attribute-size (file-attributes jar))))
                            plugins))))))))))
    (nreverse plugins)))

(defun dbear-plugin--extract-id-from-filename (filename)
  "Extract plugin ID from FILENAME using the unified `dbear-plugin--extract-jar-id'."
  (dbear-plugin--extract-jar-id filename))

(defun dbear-plugin--extract-version-from-filename (filename)
  "Extract version from FILENAME."
  (when (string-match "\\([0-9]+\\.[0-9]+\\.[0-9]+\\(?:-SNAPSHOT\\)?\\)\\.jar$" filename)
    (match-string 1 filename)))

(defun dbear-plugin--format-name (plugin-id)
  "Format PLUGIN-ID as human-readable name."
  (capitalize (replace-regexp-in-string "[_-]" " " plugin-id)))

;;; Plugin List Buffer

(defun dbear-plugin--format-size (bytes)
  "Format BYTES as human-readable size."
  (cond
   ((null bytes) "")
   ((< bytes 1024) (format "%d B" bytes))
   ((< bytes (* 1024 1024)) (format "%.1f KB" (/ bytes 1024.0)))
   (t (format "%.1f MB" (/ bytes (* 1024.0 1024.0))))))

(defun dbear-plugin--bool (alist key)
  "Return non-nil only when KEY in ALIST is explicitly boolean `t' (not `:false')."
  (eq (alist-get key alist) t))

(defun dbear-plugin--format-status (plugin)
  "Format status string for PLUGIN."
  (let ((installed (dbear-plugin--bool plugin 'installed))
        (has-update (dbear-plugin--bool plugin 'has_update))
        (local-build (dbear-plugin--bool plugin 'local_build)))
    (cond
     (local-build
      (propertize "Local" 'face 'dbear-plugin-local))
     ((and installed has-update)
      (propertize "Update" 'face 'dbear-plugin-update))
     (installed
      (propertize "Installed" 'face 'dbear-plugin-installed))
     (t
      (propertize "Available" 'face 'dbear-plugin-available)))))

(defun dbear-plugin--filter-plugins (plugins)
  "Filter PLUGINS based on current filter settings."
  (let ((filtered plugins))
    (unless (string-empty-p dbear-plugin--filter-string)
      (let ((search (downcase dbear-plugin--filter-string)))
        (setq filtered
              (cl-remove-if-not
               (lambda (p)
                 (or (string-match-p search (downcase (or (alist-get 'plugin_id p) "")))
                     (string-match-p search (downcase (or (alist-get 'name p) "")))))
               filtered))))
    (pcase dbear-plugin--filter-status
      ('installed
       (setq filtered (cl-remove-if-not (lambda (p) (eq (alist-get 'installed p) t)) filtered)))
      ('available
       (setq filtered (cl-remove-if (lambda (p) (or (eq (alist-get 'installed p) t)
                                                     (alist-get 'local_build p))) filtered)))
      ('update
       (setq filtered (cl-remove-if-not (lambda (p) (eq (alist-get 'has_update p) t)) filtered)))
      ('local
       (setq filtered (cl-remove-if-not (lambda (p) (alist-get 'local_build p)) filtered))))
    filtered))

(defun dbear-plugin--all-plugins ()
  "Get combined list of backend plugins and local plugins."
  (let ((all (copy-sequence (or dbear-plugin--plugins '())))
        (_local-ids (mapcar (lambda (p) (alist-get 'plugin_id p))
                            dbear-plugin--local-plugins)))
    (dolist (local dbear-plugin--local-plugins)
      (let ((id (alist-get 'plugin_id local)))
        (unless (cl-find-if (lambda (p) (equal (alist-get 'plugin_id p) id)) all)
          (push local all))))
    (sort all (lambda (a b)
                (string< (or (alist-get 'plugin_id a) "")
                         (or (alist-get 'plugin_id b) ""))))))

(defun dbear-plugin--render-list ()
  "Render the plugin list in the current buffer."
  (let* ((inhibit-read-only t)
         (all-plugins (dbear-plugin--all-plugins))
         (filtered (dbear-plugin--filter-plugins all-plugins))
         (installed (cl-remove-if-not (lambda (p) (eq (alist-get 'installed p) t)) all-plugins))
         (updates (cl-remove-if-not (lambda (p) (eq (alist-get 'has_update p) t)) installed))
         (local (cl-remove-if-not (lambda (p) (alist-get 'local_build p)) all-plugins))
         (available (cl-remove-if (lambda (p) (or (eq (alist-get 'installed p) t)
                                                   (alist-get 'local_build p))) all-plugins)))
    (erase-buffer)
    (insert (propertize "DBear Plugin Manager\n" 'face 'bold))
    (insert "Keys: ")
    (insert (propertize "s" 'face 'bold) "earch  ")
    (insert (propertize "f" 'face 'bold) "ilter  ")
    (insert (propertize "c" 'face 'bold) "lear  ")
    (insert (propertize "g" 'face 'bold) " refresh  ")
    (insert (propertize "?" 'face 'bold) " help\n")
    
    (insert (format "\nInstalled: %d  |  Updates: %d  |  Local: %d  |  Available: %d\n"
                    (length installed) (length updates) (length local) (length available)))
    
    (unless (string-empty-p dbear-plugin--filter-string)
      (insert (format "Search: \"%s\"  " dbear-plugin--filter-string)))
    (unless (eq dbear-plugin--filter-status 'all)
      (insert (format "Filter: %s  " dbear-plugin--filter-status)))
    (when (or (not (string-empty-p dbear-plugin--filter-string))
              (not (eq dbear-plugin--filter-status 'all)))
      (insert (format "(%d shown)\n" (length filtered))))
    (insert "\n")
    
    (if (null filtered)
        (insert (propertize "No plugins match the current filter.\n" 'face 'font-lock-comment-face))
      (make-vtable
       :columns '((:name "Plugin" :width 25)
                  (:name "Status" :width 12)
                  (:name "Version" :width 15)
                  (:name "Latest" :width 15)
                  (:name "Size" :width 10))
       :objects filtered
       :getter (lambda (plugin column vtable)
                 (pcase (vtable-column vtable column)
                   ("Plugin" (or (alist-get 'name plugin)
                                 (alist-get 'plugin_id plugin)))
                   ("Status" (dbear-plugin--format-status plugin))
                   ("Version" (or (alist-get 'installed_version plugin)
                                  (alist-get 'version plugin) "-"))
                   ("Latest" (or (alist-get 'latest_version plugin) "-"))
                   ("Size" (dbear-plugin--format-size (alist-get 'file_size plugin)))))
       :actions '("i" dbear-plugin-install-at-point
                  "d" dbear-plugin-uninstall-at-point
                  "r" dbear-plugin-reinstall-at-point
                  "R" dbear-plugin-rollback-at-point
                  "L" dbear-plugin-install-local-at-point
                  "RET" dbear-plugin-show-details)))
    
    (goto-char (point-min))
    (forward-line 5)))

(defun dbear-plugin--get-plugin-at-point ()
  "Get the plugin at point."
  (when-let* ((vtable (vtable-current-table)))
    (vtable-current-object)))

(defun dbear-plugin-install-at-point ()
  "Install the plugin at point."
  (interactive)
  (when-let* ((plugin (dbear-plugin--get-plugin-at-point)))
    (if (alist-get 'local_build plugin)
        (dbear-plugin-install-local-at-point)
      (dbear-plugin-install (alist-get 'plugin_id plugin)))))

(defun dbear-plugin-uninstall-at-point ()
  "Uninstall the plugin at point."
  (interactive)
  (when-let* ((plugin (dbear-plugin--get-plugin-at-point)))
    (dbear-plugin-uninstall (alist-get 'plugin_id plugin))))

(defun dbear-plugin-reinstall-at-point ()
  "Reinstall the plugin at point."
  (interactive)
  (when-let* ((plugin (dbear-plugin--get-plugin-at-point)))
    (dbear-plugin-reinstall (alist-get 'plugin_id plugin))))

(defun dbear-plugin-rollback-at-point ()
  "Rollback the plugin at point."
  (interactive)
  (when-let* ((plugin (dbear-plugin--get-plugin-at-point)))
    (dbear-plugin-rollback (alist-get 'plugin_id plugin))))

(defun dbear-plugin-install-local-at-point ()
  "Install the local plugin at point."
  (interactive)
  (when-let* ((plugin (dbear-plugin--get-plugin-at-point))
              (local-path (alist-get 'local_path plugin)))
    (dbear-plugin--install-local-jar local-path)))

(defun dbear-plugin-show-details ()
  "Show details for the plugin at point."
  (interactive)
  (when-let* ((plugin (dbear-plugin--get-plugin-at-point)))
    (let ((id (alist-get 'plugin_id plugin))
          (name (alist-get 'name plugin))
          (version (or (alist-get 'installed_version plugin) (alist-get 'version plugin)))
          (installed (alist-get 'installed plugin))
          (local (alist-get 'local_build plugin))
          (path (or (alist-get 'installed_path plugin) (alist-get 'local_path plugin))))
      (message "Plugin: %s (%s)\nVersion: %s\nStatus: %s\nPath: %s"
               name id version
               (cond (local "Local Build")
                     (installed "Installed")
                     (t "Available"))
               (or path "N/A")))))

;;; Search and Filter

(defun dbear-plugin-search (query)
  "Search plugins by QUERY string."
  (interactive "sSearch plugins: ")
  (setq dbear-plugin--filter-string query)
  (dbear-plugin--render-list))

(defun dbear-plugin-filter-status (status)
  "Filter plugins by STATUS."
  (interactive
   (list (intern (completing-read "Filter by status: "
                                  '("all" "installed" "available" "update" "local")
                                  nil t))))
  (setq dbear-plugin--filter-status status)
  (dbear-plugin--render-list))

(defun dbear-plugin-clear-filter ()
  "Clear all filters."
  (interactive)
  (setq dbear-plugin--filter-string "")
  (setq dbear-plugin--filter-status 'all)
  (dbear-plugin--render-list))

;;; Interactive Commands

;;;###autoload
(defun dbear-plugin-manager ()
  "Open the DBear plugin manager."
  (interactive)
  (let ((buf (get-buffer-create "*DBear Plugins*")))
    (with-current-buffer buf
      (dbear-plugin-mode)
      (setq dbear-plugin--filter-string "")
      (setq dbear-plugin--filter-status 'all)
      (dbear-plugin-refresh))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'popup)))

(defun dbear-plugin-refresh ()
  "Refresh the plugin list."
  (interactive)
  (message "Fetching plugins...")
  (setq dbear-plugin--local-plugins (dbear-plugin--scan-local-plugins))
  (if (dbear-core-running-p)
      (dbear-core-list-plugins
       :include-installed t
       :include-available t
       :callback (lambda (response)
                   (if (equal (alist-get 'type response) "success")
                       (let ((data (alist-get 'data response)))
                         (setq dbear-plugin--plugins (alist-get 'plugins data))
                         (when (get-buffer "*DBear Plugins*")
                           (with-current-buffer "*DBear Plugins*"
                             (dbear-plugin--render-list)))
                         (message "Found %d plugins (%d local)"
                                  (length (dbear-plugin--all-plugins))
                                  (length dbear-plugin--local-plugins)))
                     (setq dbear-plugin--plugins nil)
                     (when (get-buffer "*DBear Plugins*")
                       (with-current-buffer "*DBear Plugins*"
                         (dbear-plugin--render-list)))
                     (message "Backend not available, showing %d local plugins"
                              (length dbear-plugin--local-plugins))))
       :error-callback (lambda (err)
                         (setq dbear-plugin--plugins nil)
                         (when (get-buffer "*DBear Plugins*")
                           (with-current-buffer "*DBear Plugins*"
                             (dbear-plugin--render-list)))
                         (message "Backend error: %s (showing %d local plugins)"
                                  err (length dbear-plugin--local-plugins))))
    (setq dbear-plugin--plugins nil)
    (when (get-buffer "*DBear Plugins*")
      (with-current-buffer "*DBear Plugins*"
        (dbear-plugin--render-list)))
    (message "DBear core not running. Showing %d local plugins. Start with M-x dbear-core-start"
             (length dbear-plugin--local-plugins))))

(defun dbear-plugin--reload-after-change (plugin-path)
  "Hot reload plugin from PLUGIN-PATH after install/update.
Refreshes the plugin list UI after successful reload."
  (when plugin-path
    (dbear-core-reload-plugin
     :plugin-path plugin-path
     :callback (lambda (response)
                 (when (equal (alist-get 'type response) "success")
                   (let* ((data (alist-get 'data response))
                          (success (eq (alist-get 'success data) t))
                          (loaded-id (alist-get 'plugin_id data)))
                     (if success
                         (progn
                           (message "Plugin %s hot-reloaded" (or loaded-id ""))
                           (dbear-plugin-refresh))
                       (message "Hot reload failed: %s" (alist-get 'error_message data))))))
     :error-callback (lambda (err)
                       (message "Hot reload failed: %s" err)))))

(defun dbear-plugin-install (plugin-id)
  "Install PLUGIN-ID from GitHub releases."
  (interactive
   (list (completing-read "Install plugin: "
                          (mapcar (lambda (p) (alist-get 'plugin_id p))
                                  (cl-remove-if (lambda (p) (eq (alist-get 'installed p) t))
                                                dbear-plugin--plugins)))))
  (unless (dbear-core-running-p)
    (user-error "DBear core not running. Start with M-x dbear-core-start"))
  (message "Installing %s..." plugin-id)
  (dbear-core-download-plugin
   plugin-id
   :callback (lambda (response)
               (if (equal (alist-get 'type response) "success")
                   (let* ((data (alist-get 'data response))
                          (success (eq (alist-get 'success data) t))
                          (installed-path (alist-get 'installed_path data)))
                     (if success
                         (progn
                           (message "Plugin %s installed successfully" plugin-id)
                           (dbear-plugin--reload-after-change installed-path))
                       (message "Failed to install %s: %s" plugin-id
                                (alist-get 'error_message data))))
                 (message "Failed to install %s" plugin-id)))
   :error-callback (lambda (err)
                     (message "Failed to install %s: %s" plugin-id err))))

(defun dbear-plugin-install-local (jar-path)
  "Install a local plugin from JAR-PATH."
  (interactive
   (list (read-file-name "Install local plugin JAR: "
                         (or dbear-plugin-local-build-path default-directory)
                         nil t nil
                         (lambda (f) (string-suffix-p ".jar" f)))))
  (dbear-plugin--install-local-jar jar-path))

(defun dbear-plugin--is-plugin-jar-p (jar-name)
  "Return non-nil if JAR-NAME is an executable DBear plugin JAR (matching Java isPluginJarName)."
  (and (string-suffix-p ".jar" jar-name)
       (or (string-prefix-p "dbear-plugin-" jar-name)
           (string-prefix-p "dbear-" jar-name))
       (not (string-prefix-p "dbear-jdbc-" jar-name))
       (not (string= jar-name "dbear-jdbc.jar"))
       (not (string-prefix-p "dbear-plugin-api-" jar-name))
       (not (string= jar-name "dbear-plugin-api.jar"))
       (not (string-suffix-p "-sources.jar" jar-name))
       (not (string-suffix-p "-javadoc.jar" jar-name))
       (not (string-suffix-p "-tests.jar" jar-name))
       (not (string-suffix-p "-original.jar" jar-name))))

(defun dbear-plugin--extract-jar-id (jar-name)
  "Extract normalized plugin ID from JAR-NAME (matching Java PluginDownloader).
Returns nil if JAR-NAME is not an executable DBear plugin JAR."
  (when (dbear-plugin--is-plugin-jar-p jar-name)
    (let ((base (replace-regexp-in-string "\\.jar\\'" "" jar-name)))
      (setq base (replace-regexp-in-string "-[0-9]+\\(?:\\.[0-9]+\\)*\\(?:-[A-Za-z0-9._-]+\\)?\\'" "" base))
      (cond
       ((string-prefix-p "dbear-plugin-" base) (substring base (length "dbear-plugin-")))
       ((string-prefix-p "dbear-" base) (substring base (length "dbear-")))
       (t nil)))))

(defun dbear-plugin--install-local-jar (jar-path)
  "Copy JAR-PATH to plugin directory and reload."
  (let* ((env-dir (getenv "DBEAR_PLUGIN_PATH"))
         (plugin-dir (file-name-as-directory
                      (cond
                       ((and env-dir (not (string-empty-p env-dir)))
                        (expand-file-name env-dir))
                       ((and (require 'dbear-setup nil t)
                             (fboundp 'dbear-setup-plugins-dir))
                        (dbear-setup-plugins-dir))
                       (t (expand-file-name "~/.dbear/plugins/")))))
         (jar-name (file-name-nondirectory jar-path))
         (target-id (dbear-plugin--extract-jar-id jar-name))
         (dest-path (expand-file-name jar-name plugin-dir)))
    (unless target-id
      (user-error "Not a valid executable DBear plugin JAR: %s" jar-name))
    (unless (file-directory-p plugin-dir)
      (make-directory plugin-dir t))
    ;; Copy new JAR FIRST so a failed copy never deletes existing plugin versions
    (copy-file jar-path dest-path t)
    ;; Only after copy succeeds, remove older DBear plugin JAR versions with the EXACT same plugin ID
    (dolist (existing (directory-files plugin-dir t "\\.jar\\'"))
      (let* ((ename (file-name-nondirectory existing))
             (existing-id (dbear-plugin--extract-jar-id ename)))
        (when (and existing-id
                   (not (string= ename jar-name))
                   (string= existing-id target-id))
          (ignore-errors (delete-file existing)))))
    (message "Copied %s to %s" jar-name plugin-dir)
    (when (dbear-core-running-p)
      (dbear-plugin--reload-after-change dest-path))
    (dbear-plugin-refresh)))

(defun dbear-plugin-uninstall (plugin-id)
  "Uninstall PLUGIN-ID."
  (interactive
   (list (completing-read "Uninstall plugin: "
                          (mapcar (lambda (p) (alist-get 'plugin_id p))
                                  (cl-remove-if-not (lambda (p) (eq (alist-get 'installed p) t))
                                                    dbear-plugin--plugins)))))
  (unless (dbear-core-running-p)
    (user-error "DBear core not running. Start with M-x dbear-core-start"))
  (when (yes-or-no-p (format "Uninstall plugin %s? " plugin-id))
    (message "Uninstalling %s..." plugin-id)
    (dbear-core-uninstall-plugin
     plugin-id
     :callback (lambda (response)
                 (if (equal (alist-get 'type response) "success")
                     (let* ((data (alist-get 'data response))
                            (success (eq (alist-get 'success data) t)))
                       (if success
                           (progn
                             (message "Plugin %s uninstalled (backup created)" plugin-id)
                             (dbear-core-reload-all-plugins
                              :callback (lambda (_)
                                          (message "Plugins reloaded")
                                          (dbear-plugin-refresh))))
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
                                  (cl-remove-if-not (lambda (p) (eq (alist-get 'installed p) t))
                                                    dbear-plugin--plugins)))))
  (unless (dbear-core-running-p)
    (user-error "DBear core not running. Start with M-x dbear-core-start"))
  (when (yes-or-no-p (format "Reinstall plugin %s? " plugin-id))
    (message "Reinstalling %s..." plugin-id)
    (dbear-core-reinstall-plugin
     plugin-id
     :callback (lambda (response)
                 (if (equal (alist-get 'type response) "success")
                     (let* ((data (alist-get 'data response))
                            (success (eq (alist-get 'success data) t))
                            (installed-path (alist-get 'installed_path data)))
                       (if success
                           (progn
                             (message "Plugin %s reinstalled to version %s"
                                      plugin-id (alist-get 'version data))
                             (dbear-plugin--reload-after-change installed-path))
                         (message "Failed to reinstall %s: %s" plugin-id
                                  (alist-get 'error_message data))))
                   (message "Failed to reinstall %s" plugin-id)))
     :error-callback (lambda (err)
                       (message "Failed to reinstall %s: %s" plugin-id err)))))

(defun dbear-plugin-update-all ()
  "Update all plugins with available updates."
  (interactive)
  (unless (dbear-core-running-p)
    (user-error "DBear core not running. Start with M-x dbear-core-start"))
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
                                             :callback (lambda (_)
                                                         (message "Plugins reloaded")
                                                         (dbear-plugin-refresh))))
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
                                  (cl-remove-if-not (lambda (p) (eq (alist-get 'installed p) t))
                                                    dbear-plugin--plugins)))))
  (unless (dbear-core-running-p)
    (user-error "DBear core not running. Start with M-x dbear-core-start"))
  (when (yes-or-no-p (format "Rollback plugin %s to previous version? " plugin-id))
    (message "Rolling back %s..." plugin-id)
    (dbear-core-rollback-plugin
     plugin-id
     :callback (lambda (response)
                 (if (equal (alist-get 'type response) "success")
                     (let* ((data (alist-get 'data response))
                            (success (eq (alist-get 'success data) t)))
                       (if success
                           (progn
                             (message "Plugin %s rolled back to version %s"
                                      plugin-id (alist-get 'restored_version data))
                             (dbear-core-reload-all-plugins
                              :callback (lambda (_)
                                          (message "Plugins reloaded")
                                          (dbear-plugin-refresh))))
                         (message "Failed to rollback %s: %s" plugin-id
                                  (alist-get 'error_message data))))
                   (message "Failed to rollback %s" plugin-id)))
     :error-callback (lambda (err)
                       (message "Failed to rollback %s: %s" plugin-id err)))))

(defun dbear-plugin-list-backups ()
  "List all plugin backups."
  (interactive)
  (unless (dbear-core-running-p)
    (user-error "DBear core not running. Start with M-x dbear-core-start"))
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

(defun dbear-plugin--to-list (val)
  "Normalize vector or list VAL into a proper list."
  (cond
   ((vectorp val) (append val nil))
   ((listp val) val)
   (t nil)))

(defun dbear-plugin--format-bytes (bytes)
  "Format BYTES as a human-readable size string."
  (let ((n (or bytes 0)))
    (cond
     ((>= n (* 1024 1024)) (format "%.1f MB" (/ (float n) (* 1024 1024))))
     ((>= n 1024) (format "%.1f KB" (/ (float n) 1024.0)))
     (t (format "%d B" n)))))

;;;###autoload
(defun dbear-plugin-disable (&optional plugin-id)
  "Disable and unload PLUGIN-ID from JVM memory without deleting its JAR."
  (interactive)
  (let* ((plugin (unless plugin-id (dbear-plugin--get-plugin-at-point)))
         (id (or plugin-id
                 (alist-get 'plugin_id plugin)
                 (read-string "Plugin ID to disable: "))))
    (when (string-empty-p id)
      (user-error "Plugin ID is required"))
    (when (yes-or-no-p (format "Disable and unload plugin '%s' (keep JAR on disk)? " id))
      (message "Disabling plugin %s..." id)
      (dbear-core-disable-plugin
       :plugin-id id
       :callback (lambda (data)
                   (if (eq (alist-get 'success data) t)
                       (progn
                         (cl-pushnew id dbear-plugin--disabled-ids :test #'equal)
                         (message "Plugin '%s' disabled and unloaded from JVM" id)
                         (dbear-plugin-refresh))
                     (message "Failed to disable plugin '%s': %s"
                              id (or (alist-get 'error_message data) "unknown error"))))
       :error-callback (lambda (err)
                         (message "Error disabling plugin '%s': %s" id err))))))

;;;###autoload
(defun dbear-plugin-enable (&optional plugin-id)
  "Re-enable and hot-load a disabled PLUGIN-ID."
  (interactive)
  (let* ((plugin (unless plugin-id (dbear-plugin--get-plugin-at-point)))
         (id (or plugin-id
                 (alist-get 'plugin_id plugin)
                 (if dbear-plugin--disabled-ids
                     (completing-read "Plugin ID to enable: " dbear-plugin--disabled-ids)
                   (read-string "Plugin ID to enable: ")))))
    (when (string-empty-p id)
      (user-error "Plugin ID is required"))
    (message "Enabling plugin %s..." id)
    (dbear-core-enable-plugin
     :plugin-id id
     :callback (lambda (data)
                 (if (eq (alist-get 'success data) t)
                     (progn
                       (setq dbear-plugin--disabled-ids
                             (delete id dbear-plugin--disabled-ids))
                       (message "Plugin '%s' enabled and hot-loaded" id)
                       (dbear-plugin-refresh))
                   (message "Failed to enable plugin '%s': %s"
                            id (or (alist-get 'error_message data) "unknown error"))))
     :error-callback (lambda (err)
                       (message "Error enabling plugin '%s': %s" id err)))))

;;;###autoload
(defun dbear-driver-unload (&optional driver-id)
  "Unload JDBC DRIVER-ID from JVM memory and close its URLClassLoader."
  (interactive)
  (if driver-id
      (dbear-plugin--do-unload-driver driver-id)
    (dbear-core-list-loaded-resources
     :callback (lambda (data)
                 (let* ((loaded (dbear-plugin--to-list (alist-get 'loaded_drivers data)))
                        (active (dbear-plugin--to-list (alist-get 'active_drivers data)))
                        (unloadable (cl-set-difference loaded active :test #'equal)))
                   (if (null unloadable)
                       (message "No unused loaded JDBC drivers to unload (active: %s)"
                                (if active (string-join active ", ") "none"))
                     (let ((chosen (completing-read "Unload JDBC driver: " unloadable nil t)))
                       (dbear-plugin--do-unload-driver chosen)))))
     :error-callback (lambda (err)
                       (message "Failed to query loaded drivers: %s" err)))))

(defun dbear-plugin--do-unload-driver (driver-id)
  "Send unload_driver RPC for DRIVER-ID."
  (dbear-core-unload-driver
   :driver-id driver-id
   :callback (lambda (data)
               (if (eq (alist-get 'success data) t)
                   (message "Unloaded JDBC driver '%s' (ClassLoader closed: %s)"
                            driver-id
                            (if (eq (alist-get 'class_loader_closed data) t) "yes" "no"))
                 (message "Could not unload driver '%s': %s"
                          driver-id (or (alist-get 'message data) "unknown error"))))
   :error-callback (lambda (err)
                     (message "Error unloading driver '%s': %s" driver-id err))))

;;;###autoload
(defun dbear-plugin-cleanup-unused (&optional delete-jars cleanup-backups)
  "Unload unused plugins and JDBC drivers; optionally delete unused JARs and backups."
  (interactive
   (list (y-or-n-p "Also delete unused JDBC driver JARs from ~/.dbear/drivers/? ")
         (y-or-n-p "Also delete old plugin backups? ")))
  (message "Previewing unused resource cleanup...")
  (dbear-core-cleanup-unused-resources
   :unload-plugins t
   :unload-drivers t
   :delete-driver-jars delete-jars
   :cleanup-backups cleanup-backups
   :dry-run t
   :callback
   (lambda (preview)
     (let* ((plugins (dbear-plugin--to-list (alist-get 'unloaded_plugins preview)))
            (drivers (dbear-plugin--to-list (alist-get 'unloaded_drivers preview)))
            (jars (dbear-plugin--to-list (alist-get 'deleted_driver_jars preview)))
            (backups (dbear-plugin--to-list (alist-get 'deleted_backups preview)))
            (freed (or (alist-get 'freed_bytes preview) 0)))
       (if (and (null plugins) (null drivers) (null jars) (null backups))
           (message "No unused plugins, drivers, JARs, or backups found.")
         (when (yes-or-no-p
                (format "Cleanup: unload %d plugin(s), %d driver(s), delete %d JAR(s) & %d backup(s) (free %s)? "
                        (length plugins) (length drivers) (length jars) (length backups)
                        (dbear-plugin--format-bytes freed)))
           (dbear-core-cleanup-unused-resources
            :unload-plugins t
            :unload-drivers t
            :delete-driver-jars delete-jars
            :cleanup-backups cleanup-backups
            :dry-run nil
            :callback
            (lambda (res)
              (let ((up (dbear-plugin--to-list (alist-get 'unloaded_plugins res)))
                    (ud (dbear-plugin--to-list (alist-get 'unloaded_drivers res)))
                    (dj (dbear-plugin--to-list (alist-get 'deleted_driver_jars res)))
                    (db (dbear-plugin--to-list (alist-get 'deleted_backups res)))
                    (fb (or (alist-get 'freed_bytes res) 0)))
                (message "Cleaned up: unloaded %d plugin(s), %d driver(s); deleted %d JAR(s), %d backup(s) (%s freed)"
                         (length up) (length ud) (length dj) (length db)
                         (dbear-plugin--format-bytes fb))
                (when (get-buffer "*DBear Plugins*")
                  (dbear-plugin-refresh))))
            :error-callback (lambda (err)
                              (message "Cleanup failed: %s" err)))))))
   :error-callback (lambda (err)
                     (message "Cleanup preview failed: %s" err))))

;;;###autoload
(defun dbear-plugin-resource-status ()
  "Display loaded/disabled plugins, loaded JDBC drivers, and driver cache usage."
  (interactive)
  (dbear-core-list-loaded-resources
   :callback
   (lambda (data)
     (let* ((active-drv (dbear-plugin--to-list (alist-get 'active_drivers data)))
            (active-plg (dbear-plugin--to-list (alist-get 'active_plugins data)))
            (loaded-drv (dbear-plugin--to-list (alist-get 'loaded_drivers data)))
            (loaded-plg (dbear-plugin--to-list (alist-get 'loaded_plugins data)))
            (disabled-plg (dbear-plugin--to-list (alist-get 'disabled_plugins data)))
            (cache (alist-get 'driver_cache data))
            (backup-count (or (alist-get 'backup_count data) 0))
            (backup-bytes (or (alist-get 'backup_bytes data) 0))
            (buf (get-buffer-create "*DBear Resources*")))
       (setq dbear-plugin--disabled-ids disabled-plg)
       (with-current-buffer buf
         (let ((inhibit-read-only t))
           (erase-buffer)
           (insert (propertize "DBear JVM Resource & Library Status\n"
                               'face 'bold))
           (insert "═══════════════════════════════════════════════════════════\n\n")
           (insert (format "Active Connection Drivers (%d): %s\n"
                           (length active-drv)
                           (if active-drv (string-join active-drv ", ") "none")))
           (insert (format "Loaded JDBC Drivers (%d):       %s\n"
                           (length loaded-drv)
                           (if loaded-drv (string-join loaded-drv ", ") "none")))
           (insert (format "Active Plugins (%d):            %s\n"
                           (length active-plg)
                           (if active-plg (string-join active-plg ", ") "none")))
           (insert (format "Loaded PF4J Plugins (%d):       %s\n"
                           (length loaded-plg)
                           (if loaded-plg (string-join loaded-plg ", ") "none")))
           (insert (format "Disabled Plugins (%d):          %s\n\n"
                           (length disabled-plg)
                           (if disabled-plg (string-join disabled-plg ", ") "none")))
           (insert (propertize "Disk Cache\n" 'face 'bold))
           (insert "───────────────────────────────────────────────────────────\n")
           (insert (format "Driver Cache Path:  %s\n" (or (alist-get 'driver_path cache) "n/a")))
           (insert (format "Driver JARs:        %d total (%s) | %d unused (%s reclaimable)\n"
                           (or (alist-get 'total_jars cache) 0)
                           (dbear-plugin--format-bytes (alist-get 'total_bytes cache))
                           (or (alist-get 'unused_jars cache) 0)
                           (dbear-plugin--format-bytes (alist-get 'unused_bytes cache))))
           (insert (format "Plugin Backups:     %d file(s) (%s)\n\n"
                           backup-count
                           (dbear-plugin--format-bytes backup-bytes)))
           (insert (propertize "Commands: M-x dbear-plugin-cleanup-unused | M-x dbear-driver-unload | M-x dbear-plugin-disable\n"
                               'face 'shadow)))
         (special-mode)
         (goto-char (point-min)))
       (pop-to-buffer buf)))
   :error-callback (lambda (err)
                     (message "Failed to query resource status: %s" err))))

(defun dbear-plugin--auto-unload-tick ()
  "Periodic callback that unloads idle unused plugins and JDBC drivers."
  (when (and (fboundp 'dbear-core-running-p)
             (dbear-core-running-p)
             (or dbear-plugin-auto-unload-plugins
                 dbear-plugin-auto-unload-drivers))
    (let ((min-idle-sec (* (max 1 dbear-plugin-auto-unload-idle-minutes) 60)))
      (dbear-core-cleanup-unused-resources
       :unload-plugins dbear-plugin-auto-unload-plugins
       :unload-drivers dbear-plugin-auto-unload-drivers
       :delete-driver-jars dbear-plugin-auto-unload-delete-jars
       :cleanup-backups nil
       :dry-run nil
       :min-idle-seconds min-idle-sec
       :callback (lambda (res)
                   (let ((up (dbear-plugin--to-list (alist-get 'unloaded_plugins res)))
                         (ud (dbear-plugin--to-list (alist-get 'unloaded_drivers res)))
                         (dj (dbear-plugin--to-list (alist-get 'deleted_driver_jars res))))
                     (when (or up ud dj)
                       (message "DBear auto-unload (idle >= %dm): unloaded %d plugin(s), %d driver(s), deleted %d JAR(s)"
                                dbear-plugin-auto-unload-idle-minutes
                                (length up) (length ud) (length dj)))))
       :error-callback #'ignore))))

;;;###autoload
(define-minor-mode dbear-resource-auto-unload-mode
  "Global minor mode that periodically unloads idle unused DBear plugins and JDBC drivers.
Controlled by `dbear-plugin-auto-unload-idle-minutes' and
`dbear-plugin-auto-unload-check-interval'."
  :global t
  :group 'dbear-plugin
  (when (timerp dbear-plugin--auto-unload-timer)
    (cancel-timer dbear-plugin--auto-unload-timer)
    (setq dbear-plugin--auto-unload-timer nil))
  (if dbear-resource-auto-unload-mode
      (let ((interval (max 10 dbear-plugin-auto-unload-check-interval)))
        (setq dbear-plugin--auto-unload-timer
              (run-with-timer interval interval #'dbear-plugin--auto-unload-tick))
        (when (called-interactively-p 'interactive)
          (message "DBear auto-unload enabled (idle >= %dm, check every %ds)"
                   dbear-plugin-auto-unload-idle-minutes interval)))
    (when (called-interactively-p 'interactive)
      (message "DBear auto-unload disabled"))))

;;; Transient Menu

(transient-define-prefix dbear-plugin-transient ()
  "DBear Plugin Manager commands."
  ["Plugin Actions"
   ("i" "Install from GitHub" dbear-plugin-install)
   ("L" "Install local JAR" dbear-plugin-install-local)
   ("d" "Uninstall" dbear-plugin-uninstall)
   ("x" "Disable/Unload (keep JAR)" dbear-plugin-disable)
   ("e" "Enable/Load disabled" dbear-plugin-enable)
   ("r" "Reinstall" dbear-plugin-reinstall)]
  ["Memory & Cleanup"
   ("u" "Unload unused JDBC driver" dbear-driver-unload)
   ("C" "Cleanup unused plugins/drivers/JARs" dbear-plugin-cleanup-unused)
   ("M" "Resource & cache status" dbear-plugin-resource-status)
   ("A" "Toggle timed auto-unload" dbear-resource-auto-unload-mode)
   ("U" "Update All" dbear-plugin-update-all)]
  ["Recovery"
   ("R" "Rollback" dbear-plugin-rollback)
   ("b" "List Backups" dbear-plugin-list-backups)]
  ["Search & Filter"
   ("s" "Search" dbear-plugin-search)
   ("/" "Search" dbear-plugin-search)
   ("f" "Filter by status" dbear-plugin-filter-status)
   ("c" "Clear filters" dbear-plugin-clear-filter)]
  ["View"
   ("g" "Refresh" dbear-plugin-refresh)
   ("q" "Quit" quit-window)])

(provide 'dbear-plugin)
;;; dbear-plugin.el ends here
