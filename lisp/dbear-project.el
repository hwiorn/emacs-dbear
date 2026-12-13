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

(provide 'dbear-project)
;;; dbear-project.el ends here
