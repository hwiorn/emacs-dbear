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

(provide 'dbear-backup-test)
;;; dbear-backup-test.el ends here
