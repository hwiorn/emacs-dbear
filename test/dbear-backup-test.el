;;; dbear-backup-test.el --- Tests for DBear native backup/restore wrapper -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-backup)

(ert-deftest dbear-backup-test-dump-commands ()
  "Builds valid native dump command lists for PostgreSQL, MySQL, SQLite, MongoDB."
  (let ((pg (dbear-backup--build-dump-command
             "postgresql" '((host . "db.local") (port . 5432) (user . "ops") (database . "app")) "/tmp/app.dump"))
        (my (dbear-backup--build-dump-command
             "mysql" '((host . "my.local") (port . 3306) (user . "root") (database . "shop")) "/tmp/shop.sql"))
        (sq (dbear-backup--build-dump-command
             "sqlite" '((database . "/tmp/a.db")) "/tmp/a.sql"))
        (mg (dbear-backup--build-dump-command
             "mongodb" '((host . "mg.local") (port . 27017) (database . "logs")) "/tmp/logs.archive")))
    (should (equal (car pg) "pg_dump"))
    (should (member "/tmp/app.dump" pg))
    (should (equal (car my) "mysqldump"))
    (should (member "--single-transaction" my))
    (should (equal (car sq) "sqlite3"))
    (should (equal (car mg) "mongodump"))))

(ert-deftest dbear-backup-test-restore-commands ()
  "Builds valid native restore command lists."
  (let ((pg (dbear-backup--build-restore-command
             "postgresql" '((host . "db.local") (port . 5432) (database . "app")) "/tmp/app.dump"))
        (mg (dbear-backup--build-restore-command
             "mongodb" '((host . "mg.local") (port . 27017)) "/tmp/logs.archive")))
    (should (equal (car pg) "pg_restore"))
    (should (member "app" pg))
    (should (equal (car mg) "mongorestore"))))

(ert-deftest dbear-backup-test-sqlite-tilde-expansion ()
  "Expands leading ~ in SQLite paths, resolves file: URIs, and rejects :memory:."
  (let ((dump-cmd (dbear-backup--build-dump-command
                   "sqlite" '((database . "~/dbear-test.db")) "~/dbear-test.sql"))
        (restore-cmd (dbear-backup--build-restore-command
                      "org.sqlite.JDBC" '((database . "~/dbear-test.db")) "~/dbear-test.sql")))
    (should (equal (nth 1 dump-cmd) "-readonly"))
    (should (equal (nth 2 dump-cmd) (expand-file-name "~/dbear-test.db")))
    (should (equal (nth 1 restore-cmd) (expand-file-name "~/dbear-test.db")))
    (should (string-match-p (regexp-quote (expand-file-name "~/dbear-test.sql"))
                            (nth 3 dump-cmd)))
    (should (equal (dbear-backup--sqlite-uri-to-path "file:/data/app.db?mode=rw")
                   "/data/app.db"))
    (should (equal (dbear-backup--sqlite-uri-to-path "file:///data/my%20app.db?cache=shared")
                   "/data/my app.db"))
    (let ((default-directory "/data/"))
      (should (equal (dbear-backup--sqlite-uri-to-path "file:~/app.db")
                     "/data/~/app.db")))
    (should-error
     (dbear-backup--build-dump-command "sqlite" '((database . ":memory:")) "/tmp/mem.sql")
     :type 'user-error)
    (should-error
     (dbear-backup--build-restore-command "sqlite" '((database . "file::memory:?cache=shared")) "/tmp/mem.sql")
     :type 'user-error)
    (should-error
     (dbear-backup--build-dump-command "sqlite" '((database . "file:memdb?mode=mem%6fry")) "/tmp/mem.sql")
     :type 'user-error)
    (should (member "/data/app.db-wal" (dbear-backup--sqlite-protected-paths "/data/app.db")))
    (should (member "/data/app.db-shm" (dbear-backup--sqlite-protected-paths "/data/app.db")))
    (should (member "/data/app.db-journal" (dbear-backup--sqlite-protected-paths "/data/app.db")))))

(provide 'dbear-backup-test)
;;; dbear-backup-test.el ends here
