;;; dbear-m14-m16-test.el --- Tests for M14-M16 DBeaver/DataGrip Parity Features -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-layout)
(require 'dbear-refactor)
(require 'dbear-result)
(require 'dbear-tools)
(require 'dbear-monitor)
(require 'dbear-project)
(require 'dbear-erd)

(ert-deftest dbear-m14-test-sql-refactor ()
  "Tests CTE extraction, keyword uppercasing (preserving strings), and alias rename."
  (let ((cte (dbear-refactor--extract-cte "SELECT id FROM users;" "active_users"))
        (up (dbear-refactor--uppercase-keywords "select 'select from' as txt from users where id = 1"))
        (ren (dbear-refactor--rename-alias "SELECT u.id FROM users u JOIN orders o ON u.id = o.user_id" "u" "usr")))
    (should (string-match-p "WITH active_users AS" cte))
    (should (equal up "SELECT 'select from' AS txt FROM users WHERE id = 1"))
    (should (string-match-p "usr\\.id" ren))
    (should (string-match-p "FROM users usr" ren))))

(ert-deftest dbear-m14-test-vertical-record-and-tsv ()
  "Formats single row vertically (\\G) and exports TSV."
  (let* ((cols '(((name . "id")) ((name . "email"))))
         (vert (dbear-result--format-vertical-record cols '(42 "a@b.com") 3))
         (tsv (dbear-result--format-tsv cols '((1 "x") (2 nil)))))
    (should (string-match-p "3\\. row" vert))
    (should (string-match-p "email: a@b\\.com" vert))
    (should (string-match-p "id\temail\n1\tx\n2\t\n" tsv))))

(ert-deftest dbear-m14-test-migration-generator ()
  "Generates Flyway and Goose migration filenames and SQL templates."
  (should (equal (dbear-tools--migration-filename 'flyway "Add Users Bio" "20261213230000")
                 "V20261213230000__add_users_bio.sql"))
  (should (equal (dbear-tools--migration-filename 'goose "Add Users Bio" "20261213230000")
                 "20261213230000_add_users_bio.sql"))
  (let ((goose-sql (dbear-tools--format-migration-file 'goose "ALTER TABLE u ADD b TEXT;" "ALTER TABLE u DROP b;")))
    (should (string-match-p "-- \\+goose Up" goose-sql))
    (should (string-match-p "-- \\+goose Down" goose-sql))))

(ert-deftest dbear-m15-test-locks-roles-usages-favorites-ssh ()
  "Tests DBA lock/role SQL, Find Usages SQL, favorites persistence, and ~/.ssh/config parser."
  (should (string-match-p "pg_blocking_pids" (dbear-monitor-locks-sql "postgresql")))
  (should (string-match-p "innodb_lock_waits" (dbear-monitor-locks-sql "mysql")))
  (should (string-match-p "pg_roles" (dbear-monitor-roles-sql "postgresql")))
  (should (string-match-p "table_constraints" (dbear-tools-find-usages-sql "postgresql" "users")))
  ;; Favorites
  (let* ((tmp (make-temp-file "dbear-fav-" nil ".eld"))
         (dbear-favorites-file tmp))
    (unwind-protect
        (progn
          (delete-file tmp)
          (should (dbear-favorites-toggle "prod" "users"))
          (should (equal (dbear-favorites-list "prod") '("users")))
          (should-not (dbear-favorites-toggle "prod" "users"))
          (should (null (dbear-favorites-list "prod"))))
      (when (file-exists-p tmp) (delete-file tmp))))
  ;; SSH config parser
  (let ((hosts (dbear-tools--parse-ssh-config
                "Host prod-bastion\n  HostName 10.0.1.5\n  Port 2222\n  User ops\n  IdentityFile ~/.ssh/id_ed25519\nHost *\n  ServerAliveInterval 60\n")))
    (should (= (length hosts) 1))
    (should (equal (alist-get 'alias (car hosts)) "prod-bastion"))
    (should (equal (alist-get 'host (car hosts)) "10.0.1.5"))
    (should (= (alist-get 'port (car hosts)) 2222))
    (should (equal (alist-get 'user (car hosts)) "ops"))))

(ert-deftest dbear-m16-test-project-config-and-erd-layout-persistence ()
  "Tests project-local .dbear.el discovery/init and ERD node coordinate save/load."
  (let ((tmp-dir (make-temp-file "dbear-proj-" t))
        (erd-dir (make-temp-file "dbear-erd-lay-" t)))
    (unwind-protect
        (progn
          (dbear-project-init tmp-dir "prod-pg" 'prod "db/migrations")
          (let ((sub (expand-file-name "src/sql" tmp-dir)))
            (make-directory sub t)
            (let ((cfg (dbear-project-load-config sub)))
              (should (equal (plist-get cfg :connection-id) "prod-pg"))
              (should (eq (plist-get cfg :environment) 'prod))
              (should (plist-get cfg :read-only))
              (should (equal (plist-get cfg :migrations-dir) "db/migrations"))))
          ;; ERD layout save/load
          (let ((dbear-erd-layouts-dir erd-dir)
                (dbear-erd-prefer-ascii t)
                (dbear-layout-enabled nil))
            (unwind-protect
                (progn
                  (dbear-erd-show '((:name "users" :attributes nil)) nil nil "persist-test")
                  (with-current-buffer "*DBear ERD*"
                    (let ((node (car (dbear-erd-graph-nodes dbear-erd--graph))))
                      (setf (dbear-erd-node-x node) 123
                            (dbear-erd-node-y node) 456)
                      (dbear-erd-save-layout "persist-test")
                      (setf (dbear-erd-node-x node) 0
                            (dbear-erd-node-y node) 0)
                      (dbear-erd-load-layout "persist-test")
                      (should (= (dbear-erd-node-x node) 123))
                      (should (= (dbear-erd-node-y node) 456)))))
              (when-let* ((b (get-buffer "*DBear ERD*"))) (kill-buffer b)))))
      (delete-directory tmp-dir t)
      (delete-directory erd-dir t))))

(provide 'dbear-m14-m16-test)
;;; dbear-m14-m16-test.el ends here
