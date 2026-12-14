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

(defun dbear-backup--normalize-sqlite-path (db)
  "Expand SQLite DB path (including leading `~') unless it is special (`:memory:' or `file:' URI)."
  (if (or (null db)
          (string-empty-p db)
          (string= db ":memory:")
          (string-prefix-p "file:" db))
      (or db "")
    (expand-file-name db)))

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
    ;; Guard against truncating the source SQLite database by dumping into the same file/link
    (when (and (string-match-p "sqlite" (downcase (or driver "")))
               (stringp database)
               (not (string-empty-p database)))
      (let ((src-path (expand-file-name database)))
        (when (or (and (file-exists-p src-path)
                       (file-exists-p expanded-output)
                       (file-equal-p src-path expanded-output))
                  (equal (file-truename src-path) (file-truename expanded-output)))
          (user-error "Backup output file cannot be the same as the source SQLite database: %s"
                      expanded-output))))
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
