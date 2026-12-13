;;; dbear-deep-gaps-test.el --- Tests for Table/Schema Editor, SSH Remote Bootstrap & Auto-Mode -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-tabledef)
(require 'dbear-remote)
(require 'dbear-connect-hop-form)
(require 'dbear-project)

(ert-deftest dbear-deep-test-table-and-schema-alter-sql ()
  "Builds safe ALTER TABLE, CREATE INDEX, and ALTER SCHEMA SQL statements."
  (should (equal (dbear-tabledef--build-add-column-sql "\"users\"" "bio" "TEXT" t nil)
                 "ALTER TABLE \"users\" ADD COLUMN \"bio\" TEXT;"))
  (should (equal (dbear-tabledef--build-add-column-sql "\"users\"" "age" "INT" nil "0")
                 "ALTER TABLE \"users\" ADD COLUMN \"age\" INT NOT NULL DEFAULT 0;"))
  (should (equal (dbear-tabledef--build-create-index-sql "\"users\"" "idx_email" '("email") t)
                 "CREATE UNIQUE INDEX \"idx_email\" ON \"users\" (\"email\");"))
  (should (string-match-p "pg_namespace" (dbear-schema-properties-sql "postgresql" "public")))
  (should (string-match-p "SCHEMATA" (dbear-schema-properties-sql "mysql" "app")))
  (should (equal (dbear-schema-alter-sql "postgresql" "public" 'owner "admin")
                 "ALTER SCHEMA \"public\" OWNER TO \"admin\";"))
  (should (equal (dbear-schema-alter-sql "postgresql" "public" 'comment "Main schema")
                 "COMMENT ON SCHEMA \"public\" IS 'Main schema';"))
  (should (equal (dbear-schema-alter-sql "mysql" "app" 'charset "utf8mb4")
                 "ALTER SCHEMA \"app\" DEFAULT CHARACTER SET utf8mb4;")))

(ert-deftest dbear-deep-test-ssh-hop-remote-bootstrap ()
  "Builds multi-hop SSH -J args, final-server bootstrap script, and ssh-config hop."
  (let* ((args (dbear-remote--build-hop-ssh-args
                "ops@db-final" '("jump1@bastion1" "jump2@bastion2") 2222 "~/.ssh/id_ed25519"))
         (script (dbear-remote--build-bootstrap-script "v0.1.0" "~/.dbear" "hwiorn/emacs-dbear"))
         (hop (dbear-connect-hop-form--hop-from-ssh-config
               '((alias . "prod-bastion") (host . "10.0.1.5") (port . 2222)
                 (user . "ops") (identity-file . "~/.ssh/id_ed25519")))))
    (should (member "-J" args))
    (should (member "jump1@bastion1,jump2@bastion2" args))
    (should (member "2222" args))
    (should (equal (car (last args)) "ops@db-final"))
    (should (string-match-p "releases/download/v0\\.1\\.0" script))
    (should (string-match-p "dbear-jdbc\\.jar" script))
    (should (equal (alist-get 'host hop) "10.0.1.5"))
    (should (= (alist-get 'port hop) 2222))))

(ert-deftest dbear-deep-test-project-auto-mode ()
  "Toggles `dbear-project-auto-mode' cleanly on `sql-mode-hook'."
  (unwind-protect
      (progn
        (dbear-project-auto-mode 1)
        (should (memq #'dbear-project--maybe-auto-apply sql-mode-hook))
        (dbear-project-auto-mode -1)
        (should-not (memq #'dbear-project--maybe-auto-apply sql-mode-hook)))
    (dbear-project-auto-mode -1)))

(provide 'dbear-deep-gaps-test)
;;; dbear-deep-gaps-test.el ends here
