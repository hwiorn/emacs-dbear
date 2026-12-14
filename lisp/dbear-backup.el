;;; dbear-backup.el --- Native Database Backup & Restore Wrapper for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, backup

;; This file is part of DBear.

;;; Commentary:
;;
;; Wraps native database dump/restore CLI tools (`pg_dump', `pg_restore',
;; `mysqldump', `mysql', `sqlite3', `mongodump', `mongorestore') with
;; argument builders and asynchronous Emacs process output buffers.

;;; Code:

(require 'cl-lib)

(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))

(require 'url-util)

(defun dbear-backup--sqlite-memory-p (db)
  "Return non-nil if SQLite DB refers to an in-memory database.
Percent-decodes `file:' URI path and query parameters before checking so
encoded forms like `file:memdb?mode=mem%6fry' are detected."
  (let* ((raw (string-trim (or db "")))
         (s (downcase raw)))
    (or (string-empty-p s)
        (string= s ":memory:")
        (and (string-prefix-p "file:" s)
             (let* ((rest (substring raw 5))
                    (no-frag (car (split-string rest "#")))
                    (qpos (string-match-p "\\?" no-frag))
                    (raw-path (if qpos (substring no-frag 0 qpos) no-frag))
                    (raw-query (if qpos (substring no-frag (1+ qpos)) ""))
                    (decoded-path (downcase (url-unhex-string raw-path)))
                    (mode-memory nil))
               (dolist (pair (split-string raw-query "&" t))
                 (let* ((eqpos (string-match-p "=" pair))
                        (k (downcase (url-unhex-string (if eqpos (substring pair 0 eqpos) pair))))
                        (v (downcase (url-unhex-string (if eqpos (substring pair (1+ eqpos)) "")))))
                   (when (and (string= k "mode") (string= v "memory"))
                     (setq mode-memory t))))
               (or (string= decoded-path ":memory:")
                   (string-empty-p decoded-path)
                   mode-memory))))))

(defun dbear-backup--sqlite-uri-to-path (db)
  "Extract the underlying local filesystem path from SQLite DB or `file:' URI.
Returns nil for in-memory or empty SQLite targets.
Does not perform shell tilde expansion on `file:' URI paths because SQLite
treats `file:~/app.db' as relative to the current directory, not `$HOME'."
  (when (and (stringp db) (not (dbear-backup--sqlite-memory-p db)))
    (let ((case-fold-search t))
      (if (string-match "\\`file:" db)
          (let* ((rest (substring db (match-end 0)))
                 (no-frag (car (split-string rest "#")))
                 (raw-path (car (split-string (or no-frag "") "\\?")))
                 (path (cond
                        ((string-match "\\`//localhost\\(/.*\\)\\'" raw-path)
                         (match-string 1 raw-path))
                        ((string-match "\\`//\\(/.*\\)\\'" raw-path)
                         (match-string 1 raw-path))
                        (t raw-path)))
                 (decoded (url-unhex-string (or path ""))))
            (unless (string-empty-p decoded)
              (cond
               ((string-prefix-p "~" decoded)
                (expand-file-name (concat "./" decoded) default-directory))
               ((file-name-absolute-p decoded)
                (expand-file-name decoded))
               (t
                (expand-file-name decoded default-directory)))))
        (expand-file-name db)))))

(defun dbear-backup--sqlite-protected-paths (src-path)
  "Return SQLite DB + WAL/SHM/journal sidecars for SRC-PATH and its truename."
  (let* ((real-src (file-truename src-path))
         (bases (delete-dups (list src-path real-src)))
         (paths nil))
    (dolist (base bases)
      (dolist (suffix '("" "-wal" "-shm" "-journal"))
        (push (concat base suffix) paths)))
    (delete-dups (nreverse paths))))

(defun dbear-backup--sqlite-same-file-p (path-a path-b)
  "Return non-nil if PATH-A and PATH-B refer to the same file or symlink target."
  (or (and (file-exists-p path-a)
           (file-exists-p path-b)
           (file-equal-p path-a path-b))
      (equal (file-truename path-a) (file-truename path-b))))

(defun dbear-backup--normalize-sqlite-path (db)
  "Validate and normalize SQLite DB path for external `sqlite3' CLI.
Rejects in-memory databases and expands leading `~' for local file paths."
  (when (dbear-backup--sqlite-memory-p db)
    (user-error "Native sqlite3 backup/restore is not supported for in-memory SQLite databases (%s)"
                (or db "")))
  (let ((case-fold-search t))
    (if (string-match-p "\\`file:" db)
        db
      (expand-file-name db))))

(defun dbear-backup--sqlite-quote-path (path)
  "Quote PATH for SQLite dot-commands like .output and .read."
  (let* ((s (replace-regexp-in-string "\\\\" "\\\\" path t t))
         (s (replace-regexp-in-string "\"" "\\\"" s t t)))
    (format "\"%s\"" s)))

(defun dbear-backup--build-dump-command (driver params output-file)
  "Build native dump command `(PROGRAM . ARGS)' for DRIVER, PARAMS, OUTPUT-FILE."
  (let ((d (downcase (or driver "")))
        (host (or (alist-get 'host params) "localhost"))
        (port (alist-get 'port params))
        (db (or (alist-get 'database params) ""))
        (user (alist-get 'user params)))
    (cond
     ((string-match-p "postgres\\|timescale\\|cockroach\\|greenplum" d)
      (delq nil
            (list "pg_dump"
                  "-h" host
                  (when port "-p") (when port (format "%s" port))
                  (when (and user (not (string-empty-p user))) "-U")
                  (when (and user (not (string-empty-p user))) user)
                  "-F" "c"
                  "-f" output-file
                  db)))
     ((string-match-p "mysql\\|mariadb\\|tidb" d)
      (delq nil
            (list "mysqldump"
                  "-h" host
                  (when port "-P") (when port (format "%s" port))
                  (when (and user (not (string-empty-p user))) "-u")
                  (when (and user (not (string-empty-p user))) user)
                  "--single-transaction"
                  "-r" output-file
                  db)))
     ((string-match-p "sqlite" d)
      (list "sqlite3"
            "-readonly"
            (dbear-backup--normalize-sqlite-path db)
            (format ".output %s" (dbear-backup--sqlite-quote-path (expand-file-name output-file)))
            ".dump"))
     ((string-match-p "mongo" d)
      (delq nil
            (list "mongodump"
                  "--host" host
                  (when port "--port") (when port (format "%s" port))
                  (when (and db (not (string-empty-p db))) "--db")
                  (when (and db (not (string-empty-p db))) db)
                  (format "--archive=%s" output-file))))
     (t
      (user-error "Native backup is not supported for driver: %s" driver)))))

(defun dbear-backup--build-restore-command (driver params input-file)
  "Build native restore command `(PROGRAM . ARGS)' for DRIVER, PARAMS, INPUT-FILE."
  (let ((d (downcase (or driver "")))
        (host (or (alist-get 'host params) "localhost"))
        (port (alist-get 'port params))
        (db (or (alist-get 'database params) ""))
        (user (alist-get 'user params)))
    (cond
     ((string-match-p "postgres\\|timescale\\|cockroach\\|greenplum" d)
      (delq nil
            (list "pg_restore"
                  "-h" host
                  (when port "-p") (when port (format "%s" port))
                  (when (and user (not (string-empty-p user))) "-U")
                  (when (and user (not (string-empty-p user))) user)
                  "-d" db
                  input-file)))
     ((string-match-p "mysql\\|mariadb\\|tidb" d)
      (delq nil
            (list "mysql"
                  "-h" host
                  (when port "-P") (when port (format "%s" port))
                  (when (and user (not (string-empty-p user))) "-u")
                  (when (and user (not (string-empty-p user))) user)
                  "-e" (format "source %s" input-file)
                  db)))
     ((string-match-p "sqlite" d)
      (list "sqlite3"
            (dbear-backup--normalize-sqlite-path db)
            (format ".read %s" (dbear-backup--sqlite-quote-path (expand-file-name input-file)))))
     ((string-match-p "mongo" d)
      (delq nil
            (list "mongorestore"
                  "--host" host
                  (when port "--port") (when port (format "%s" port))
                  (when (and db (not (string-empty-p db))) "--nsFrom=$db$.$coll$")
                  (when (and db (not (string-empty-p db))) (format "--nsTo=%s.$coll$" db))
                  (format "--archive=%s" input-file))))
     (t
      (user-error "Native restore is not supported for driver: %s" driver)))))

;;;###autoload
(defun dbear-backup-dump (driver host port database user output-file)
  "Run native database backup dump asynchronously into OUTPUT-FILE."
  (interactive
   (list (completing-read "Driver: " '("postgresql" "mysql" "mariadb" "sqlite" "mongodb") nil t)
         (read-string "Host: " "localhost")
         (read-string "Port (empty for default): ")
         (read-string "Database / SQLite path: ")
         (read-string "User (optional): ")
         (read-file-name "Output dump file: ")))
  (let* ((expanded-output (expand-file-name output-file))
         (params `((host . ,host)
                   (port . ,(unless (string-empty-p port) port))
                   (database . ,database)
                   (user . ,user))))
    ;; Guard against missing SQLite source files (which would otherwise create an
    ;; empty DB/dump) and against truncating the source DB or its WAL/SHM/journal
    ;; sidecar files by dumping into the same file/link.
    (when (and (string-match-p "sqlite" (downcase (or driver "")))
               (stringp database)
               (not (string-empty-p database)))
      (let ((src-path (dbear-backup--sqlite-uri-to-path database)))
        (when src-path
          (unless (and (file-exists-p src-path) (not (file-directory-p src-path)))
            (user-error "Source SQLite database file does not exist: %s" src-path))
          (dolist (protected (dbear-backup--sqlite-protected-paths src-path))
            (when (dbear-backup--sqlite-same-file-p protected expanded-output)
              (user-error "Backup output file cannot be the same as the source SQLite database or its sidecar file: %s"
                          expanded-output))))))
    (let* ((cmd (dbear-backup--build-dump-command driver params expanded-output))
           (prog (car cmd)))
    (unless (executable-find prog)
      (user-error "Required native backup tool not found on PATH: %s" prog))
    (let ((buf (get-buffer-create "*DBear Backup*")))
      (with-current-buffer buf
        (erase-buffer)
        (insert (format "Running: %s\n\n" (mapconcat #'shell-quote-argument cmd " "))))
      (apply #'start-process "dbear-backup" buf prog (cdr cmd))
      (require 'dbear-layout)
      (dbear-layout-pop-to-buffer buf 'bottom)))))

;;;###autoload
(defun dbear-backup-restore (driver host port database user input-file)
  "Run native database restore from INPUT-FILE after explicit confirmation."
  (interactive
   (list (completing-read "Driver: " '("postgresql" "mysql" "mariadb" "sqlite" "mongodb") nil t)
         (read-string "Host: " "localhost")
         (read-string "Port (empty for default): ")
         (read-string "Target database / SQLite path: ")
         (read-string "User (optional): ")
         (read-file-name "Dump file to restore: " nil nil t)))
  (let* ((params `((host . ,host)
                   (port . ,(unless (string-empty-p port) port))
                   (database . ,database)
                   (user . ,user)))
         (cmd (dbear-backup--build-restore-command driver params (expand-file-name input-file)))
         (prog (car cmd)))
    (unless (executable-find prog)
      (user-error "Required native restore tool not found on PATH: %s" prog))
    (unless (yes-or-no-p (format "Restore %s into %s (%s)? " input-file database host))
      (user-error "Restore cancelled"))
    (let ((buf (get-buffer-create "*DBear Restore*")))
      (with-current-buffer buf
        (erase-buffer)
        (insert (format "Running: %s\n\n" (mapconcat #'shell-quote-argument cmd " "))))
      (apply #'start-process "dbear-restore" buf prog (cdr cmd))
      (require 'dbear-layout)
      (dbear-layout-pop-to-buffer buf 'bottom))))

(provide 'dbear-backup)
;;; dbear-backup.el ends here
