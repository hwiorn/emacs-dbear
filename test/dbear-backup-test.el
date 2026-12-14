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
  "Expands leading ~ in SQLite database paths for dump and restore while preserving :memory:."
  (let ((dump-cmd (dbear-backup--build-dump-command
                   "sqlite" '((database . "~/dbear-test.db")) "~/dbear-test.sql"))
        (restore-cmd (dbear-backup--build-restore-command
                      "org.sqlite.JDBC" '((database . "~/dbear-test.db")) "~/dbear-test.sql"))
        (mem-cmd (dbear-backup--build-dump-command
                  "sqlite" '((database . ":memory:")) "/tmp/mem.sql")))
    (should (equal (nth 1 dump-cmd) (expand-file-name "~/dbear-test.db")))
    (should (equal (nth 1 restore-cmd) (expand-file-name "~/dbear-test.db")))
    (should (string-match-p (regexp-quote (expand-file-name "~/dbear-test.sql"))
                            (nth 2 dump-cmd)))
    (should (equal (nth 1 mem-cmd) ":memory:"))))

(provide 'dbear-backup-test)
;;; dbear-backup-test.el ends here
