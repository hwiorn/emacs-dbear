;;; dbear-project.el --- Project-Local .dbear.el Auto-Binding -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, project, tools

;; This file is part of DBear.

;;; Commentary:
;;
;; Discovers project-local `.dbear.el' files (like DataGrip project data
;; source bindings) to auto-bind a repository's default DB connection ID,
;; environment profile, read-only flag, and migrations directory.

;;; Code:

(require 'cl-lib)

(defconst dbear-project-config-filename ".dbear.el"
  "Filename for project-local DBear workspace configuration.")

(defun dbear-project--find-config (&optional dir)
  "Locate nearest `.dbear.el' walking up from DIR (default `default-directory')."
  (let ((root (locate-dominating-file (or dir default-directory)
                                      dbear-project-config-filename)))
    (when root
      (expand-file-name dbear-project-config-filename root))))

(defun dbear-project-load-config (&optional dir)
  "Read and return the project config plist from nearest `.dbear.el' above DIR."
  (when-let* ((cfg-file (dbear-project--find-config dir)))
    (with-temp-buffer
      (insert-file-contents cfg-file)
      (unless (zerop (buffer-size))
        (read (current-buffer))))))

;;;###autoload
(defun dbear-project-init (dir conn-id env migrations-dir)
  "Create `.dbear.el' in DIR binding CONN-ID, ENV, and MIGRATIONS-DIR."
  (interactive
   (list (read-directory-name "Project root directory: ")
         (read-string "Default DBear connection ID: ")
         (intern (completing-read "Default environment: " '("dev" "staging" "prod") nil t))
         (read-string "Migrations directory (relative): " "migrations")))
  (let ((file (expand-file-name dbear-project-config-filename dir))
        (cfg (list :connection-id conn-id
                   :environment env
                   :read-only (eq env 'prod)
                   :migrations-dir migrations-dir)))
    (with-temp-file file
      (insert ";; DBear project-local workspace configuration\n")
      (prin1 cfg (current-buffer))
      (insert "\n"))
    (message "Created %s" file)
    cfg))

(declare-function dbear-safety-set-profile "dbear-safety" (conn-id &optional env read-only))
(declare-function dbear-query-attach-connection "dbear-query" (conn-id))

;;;###autoload
(defun dbear-project-apply (&optional dir)
  "Load `.dbear.el' above DIR, apply its safety profile, and attach connection."
  (interactive)
  (let ((cfg (dbear-project-load-config dir)))
    (if (null cfg)
        (message "No .dbear.el found for %s" (or dir default-directory))
      (let ((cid (plist-get cfg :connection-id))
            (env (plist-get cfg :environment))
            (ro (plist-get cfg :read-only)))
        (when cid
          (require 'dbear-safety)
          (dbear-safety-set-profile cid env ro)
          (when (and buffer-file-name
                     (string-suffix-p ".sql" (downcase buffer-file-name)))
            (require 'dbear-query)
            (dbear-query-attach-connection cid)))
        (message "Applied .dbear.el: conn=%s env=%s read-only=%s"
                 cid env (if ro "ON" "OFF"))
        cfg))))

;;;###autoload
(define-minor-mode dbear-project-auto-mode
  "Automatically apply project-local `.dbear.el' when opening `.sql' files."
  :global t
  :group 'dbear
  (if dbear-project-auto-mode
      (add-hook 'sql-mode-hook #'dbear-project--maybe-auto-apply)
    (remove-hook 'sql-mode-hook #'dbear-project--maybe-auto-apply)))

(defun dbear-project--maybe-auto-apply ()
  "Auto-apply `.dbear.el' if one exists above the current buffer."
  (when (dbear-project--find-config)
    (dbear-project-apply)))

(provide 'dbear-project)
;;; dbear-project.el ends here
