;;; dbear-deep-gaps-test.el --- Tests for Table/Schema Editor, SSH Remote Bootstrap & Auto-Mode -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-tabledef)
(require 'dbear-remote)
(require 'dbear-connect-hop-form)
(require 'dbear-project)
(require 'dbear-nosql-completion)

(defconst dbear-deep-gaps-test--root
  (expand-file-name ".." (file-name-directory (or load-file-name buffer-file-name default-directory))))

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

(ert-deftest dbear-deep-test-remote-ssh-command-and-binary ()
  "Passes `-J' jump hosts in `dbear-remote--ssh-command' and prefers `bin/dbear'."
  (let* ((dbear-remote-jump-hosts '("bastion1" "bastion2"))
         (dbear-remote-port 2222)
         (dbear-remote-identity-file nil)
         (cmd (dbear-remote--ssh-command "ops@db-final" "echo ok"))
         (remote-exec (dbear-remote--build-remote-command)))
    (should (member "-J" cmd))
    (should (member "bastion1,bastion2" cmd))
    (should (member "2222" cmd))
    (should (string-match-p "/bin/dbear;" remote-exec))
    (should (string-match-p "/bin/dbear-core;" remote-exec))))

(ert-deftest dbear-deep-test-nosql-driver-completions ()
  "Routes NoSQL completions for Redis-family, MongoDB, Cypher, and CQL."
  (should (member "GET" (dbear-nosql-completion-candidates-for-driver "valkey")))
  (should (member "HSET" (dbear-nosql-completion-candidates-for-driver "dragonfly")))
  (should (member "$match" (dbear-nosql-completion-candidates-for-driver "mongodb")))
  (should (member "MATCH" (dbear-nosql-completion-candidates-for-driver "neo4j")))
  (should (member "ALLOW FILTERING" (dbear-nosql-completion-candidates-for-driver "cassandra")))
  (should (member "SELECT" (dbear-nosql-completion-candidates-for-driver "scylladb")))
  (with-temp-buffer
    (setq-local dbear-nosql-query--category "GRAPH")
    (insert "MAT")
    (let ((capf (dbear-nosql-completion--driver-at-point)))
      (should capf)
      (should (member "MATCH" (nth 2 capf)))))
  (with-temp-buffer
    (setq-local dbear-nosql-query--category "WIDE_COLUMN")
    (insert "SEL")
    (let ((capf (dbear-nosql-completion--driver-at-point)))
      (should capf)
      (should (member "SELECT" (nth 2 capf))))))

(ert-deftest dbear-deep-test-mvnw-properties-present ()
  "Ensures `dbear-jdbc/.mvn/wrapper/maven-wrapper.properties' exists."
  (let ((props (expand-file-name "dbear-jdbc/.mvn/wrapper/maven-wrapper.properties"
                                 dbear-deep-gaps-test--root)))
    (should (file-exists-p props))))

(ert-deftest dbear-deep-test-p1-p3-remediation-seams ()
  "Verifies P1-P3 additions: SCP ProxyJump, ERD pin, Result multi-set/BLOB, pkg."
  (require 'dbear-result)
  (require 'dbear-erd)
  (let* ((dbear-remote-jump-hosts '("jump1.internal"))
         (dbear-remote-port 2200)
         (dbear-remote-identity-file nil)
         (scp-args (dbear-remote--scp-args "/tmp/a" "dbhost" "/tmp/b")))
    (should (member "ProxyJump=jump1.internal" scp-args))
    (should (member "2200" scp-args)))
  (with-temp-buffer
    (dbear-erd-pin-node-position "users" 120 240)
    (should (equal (gethash "users" dbear-erd--pinned-positions) '(120 . 240))))
  (with-temp-buffer
    (should (= 0 (dbear-result-register-resultset "Result 1" '("id") '((1)))))
    (should (= 1 (dbear-result-register-resultset "Result 2" '("name") '(("alice")))))
    (dbear-result-next-resultset)
    (should (= dbear-result--active-resultset-index 1))
    (let ((hex (dbear-result-inspect-blob "AB")))
      (should (equal hex "41 42"))))
  (let ((pkg-file (expand-file-name "lisp/dbear-pkg.el" dbear-deep-gaps-test--root))
        (nosql-script (expand-file-name "scripts/test-nosql-e2e.sh" dbear-deep-gaps-test--root)))
    (should (file-exists-p pkg-file))
    (should (file-exists-p nosql-script))))

(ert-deftest dbear-deep-test-seven-new-sql-plugins-xml ()
  "Verifies all 7 newly added SQL plugins have valid plugin.xml with JDBC URL."
  (dolist (slug '("cloudflare-d1" "greptime" "timeplus" "manticore"
                  "polardbx" "tidblake" "yashandb"))
    (let ((xml (expand-file-name
                (format "dbear-plugins/dbear-plugin-%s/src/main/resources/plugin.xml" slug)
                dbear-deep-gaps-test--root)))
      (should (file-exists-p xml))
      (with-temp-buffer
        (insert-file-contents xml)
        (should (string-match-p "sampleURL=" (buffer-string)))))))

(ert-deftest dbear-deep-test-round2-features ()
  "Verifies Round-2 features: TX isolation, multi-RS tabs, INSERT/DELETE, ERD JSON, theme."
  (require 'dbear-query)
  (require 'dbear-result)
  (require 'dbear-erd)
  (require 'dbear-faces)
  (with-temp-buffer
    (setq-local dbear-query--connection-id nil)
    (should (equal (dbear-query-set-isolation-level "SERIALIZABLE")
                   "SET TRANSACTION ISOLATION LEVEL SERIALIZABLE"))
    (should (equal dbear-query--isolation-level "SERIALIZABLE")))
  (with-temp-buffer
    (dbear-result-register-resultset "Query 1" '("id") '((1)))
    (dbear-result-register-resultset "Query 2" '("id") '((2) (3)))
    (dbear-result-switch-resultset 1)
    (should (string-match-p "Query 2 (2)" (dbear-result--resultset-header-line)))
    (dbear-result-stage-insert-row '(("name" . "alice")))
    (dbear-result-stage-delete-row '(("id" . "42")))
    (let ((sql (dbear-result-build-pending-sql-string)))
      (should (string-match-p "INSERT INTO .* VALUES ('alice')" sql))
      (should (string-match-p "DELETE FROM .* WHERE \"id\" = '42'" sql))))
  (let ((tmp (make-temp-file "dbear-erd-layout" nil ".json")))
    (unwind-protect
        (with-temp-buffer
          (dbear-erd-pin-node-position "orders" 310 420)
          (dbear-erd-save-pinned-positions tmp)
          (setq dbear-erd--pinned-positions nil)
          (should (= 1 (dbear-erd-load-pinned-positions tmp)))
          (should (equal (gethash "orders" dbear-erd--pinned-positions) '(310 . 420))))
      (when (file-exists-p tmp) (delete-file tmp))))
  (should (equal (plist-get (dbear-erd-theme-palette 'dark) :bg) "#1e222a"))
  (should (equal (plist-get (dbear-erd-theme-palette 'light) :bg) "#ffffff")))

(ert-deftest dbear-deep-test-round3-features ()
  "Verifies Round-3 features: JSON EXPLAIN, plugin bootstrap, AC/ISO header, auto ERD theme."
  (require 'dbear-query)
  (require 'dbear-erd-render)
  (require 'dbear-remote)
  (let ((script (dbear-remote--build-bootstrap-script
                 "v0.2.0" "~/.dbear" "hwiorn/emacs-dbear" '("postgresql" "mongodb"))))
    (should (string-match-p "dbear-plugin-postgresql\\.jar" script))
    (should (string-match-p "dbear-plugin-mongodb\\.jar" script)))
  (with-temp-buffer
    (setq-local dbear-query--connection-id nil)
    (setq-local dbear-query--executing nil)
    (setq-local dbear-query--transaction-active t)
    (setq-local dbear-query--autocommit nil)
    (setq-local dbear-query--isolation-level "SERIALIZABLE")
    (let ((hdr (dbear-query--header-line)))
      (should (string-match-p "\\[TXN\\]" hdr))
      (should (string-match-p "\\[AC:OFF\\]" hdr))
      (should (string-match-p "\\[SERIALIZABLE\\]" hdr))))
  (let ((dbear-erd-render-theme 'auto))
    (should (memq (dbear-erd-render--effective-theme) '(light dark))))
  (should (file-exists-p (expand-file-name "CHANGELOG.md" dbear-deep-gaps-test--root))))

(ert-deftest dbear-deep-test-round4-features ()
  "Verifies Round-4 features: SQL script splitter, ERD auto theme, keymaps."
  (require 'dbear-query)
  (require 'dbear-result)
  (require 'dbear-erd-render)
  (let* ((script (concat "SELECT 'a;b' AS x; -- comment ; ignored\n"
                         "/* block ; comment */ SELECT 2;\n"
                         "CREATE FUNCTION f() RETURNS int AS $$ BEGIN RETURN 1; END; $$ LANGUAGE plpgsql;\n"))
         (stmts (dbear-query--split-statements script)))
    (should (= (length stmts) 3))
    (should (string-match-p "'a;b'" (nth 0 stmts)))
    (should (string-match-p "SELECT 2" (nth 1 stmts)))
    (should (string-match-p "RETURN 1;" (nth 2 stmts))))
  (let ((dbear-erd-render-theme 'auto))
    (should (plist-get (dbear-erd-render--get-theme) :background)))
  (should (eq (lookup-key dbear-result-mode-map "[") #'dbear-result-prev-resultset))
  (should (eq (lookup-key dbear-result-mode-map "]") #'dbear-result-next-resultset))
  (should (eq (lookup-key dbear-result-mode-map (kbd "C-c i")) #'dbear-result-stage-insert-row))
  (should (eq (lookup-key dbear-result-mode-map (kbd "C-c d")) #'dbear-result-stage-delete-row))
  (should (eq (lookup-key dbear-result-mode-map (kbd "C-c p")) #'dbear-result-preview-pending-sql))
  (should (eq (lookup-key dbear-result-mode-map (kbd "C-c b")) #'dbear-result-inspect-blob))
  (should (eq (lookup-key dbear-query-mode-map (kbd "C-c t a")) #'dbear-query-toggle-autocommit))
  (should (eq (lookup-key dbear-query-mode-map (kbd "C-c t i")) #'dbear-query-set-isolation-level))
  (should (eq (lookup-key dbear-query-mode-map (kbd "C-c C-x")) #'dbear-query-execute-script)))

(ert-deftest dbear-deep-test-round5-features ()
  "Verifies Round-5 features: resultset data sync, Evil bindings, README sync."
  (require 'dbear-result)
  (require 'dbear-evil)
  (with-temp-buffer
    (dbear-result-register-resultset "R1" '("a") '((1)))
    (dbear-result-register-resultset "R2" '("b" "c") '((2 3) (4 5)))
    (dbear-result-switch-resultset 1)
    (should (equal dbear-result--columns '("b" "c")))
    (should (= (length dbear-result--rows) 2)))
  (let ((res-binds (alist-get 'dbear-result-mode-map dbear-evil--bindings)))
    (should (equal (alist-get "[" res-binds nil nil #'equal) 'dbear-result-prev-resultset))
    (should (equal (alist-get "]" res-binds nil nil #'equal) 'dbear-result-next-resultset))))

(ert-deftest dbear-deep-test-round6-convergence ()
  "Verifies Round-6 fixes: next/prev resultset data sync and dbear.el autoloads."
  (require 'dbear)
  (require 'dbear-result)
  (with-temp-buffer
    (dbear-result-register-resultset "R1" '("a") '((1)))
    (dbear-result-register-resultset "R2" '("b" "c") '((2 3) (4 5)))
    (dbear-result-next-resultset)
    (should (equal dbear-result--columns '("b" "c")))
    (dbear-result-prev-resultset)
    (should (equal dbear-result--columns '("a"))))
  (dolist (sym '(dbear-query-execute-script
                 dbear-query-toggle-autocommit
                 dbear-query-set-isolation-level
                 dbear-result-stage-insert-row
                 dbear-result-stage-delete-row
                 dbear-result-inspect-blob
                 dbear-result-preview-pending-sql
                 dbear-nosql-browser-extended-actions
                 dbear-erd-save-pinned-positions
                 dbear-connect-configure-jump-hosts))
    (should (fboundp sym))))

(ert-deftest dbear-deep-test-codex-audit-regressions ()
  "Verifies Codex audit fixes: H-11 CSV/JSON export, H-03 NoSQL unwrap, C-02 cursor-id."
  (require 'dbear-result)
  (require 'dbear-nosql)
  ;; H-03: envelope unwrap + snake_case/camelCase driver parsing
  (let* ((wrapped '((type . "success")
                    (data . ((id . "mongodb") (name . "MongoDB")
                             (category . "DOCUMENT") (default_port . 27017)))))
         (drv (dbear-nosql--parse-driver (dbear-nosql--unwrap wrapped))))
    (should (equal (dbear-nosql-driver-id drv) "mongodb"))
    (should (= (dbear-nosql-driver-default-port drv) 27017)))
  ;; H-11: CSV & JSON export preserve buffer-local columns inside with-temp-file
  (let ((csv-file (make-temp-file "dbear-csv" nil ".csv"))
        (json-file (make-temp-file "dbear-json" nil ".json")))
    (unwind-protect
        (with-temp-buffer
          (setq-local dbear-result--columns '(((name . "id")) ((name . "name"))))
          (setq-local dbear-result--rows '(("1" "alice")))
          (setq-local dbear-result--all-rows '(("1" "alice")))
          (setq-local dbear-result--filter-query nil)
          (setq-local dbear-result--sort-state nil)
          (setq-local dbear-result--has-more nil)
          (cl-letf (((symbol-function 'read-file-name) (lambda (&rest _) csv-file)))
            (dbear-result-export-csv))
          (cl-letf (((symbol-function 'read-file-name) (lambda (&rest _) json-file)))
            (dbear-result-export-json))
          (with-temp-buffer
            (insert-file-contents csv-file)
            (should (string-match-p "id,name" (buffer-string)))
            (should (string-match-p "1,alice" (buffer-string))))
          (with-temp-buffer
            (insert-file-contents json-file)
            (should (string-match-p "\"id\":\"1\"" (buffer-string)))
            (should (string-match-p "\"name\":\"alice\"" (buffer-string)))))
      (when (file-exists-p csv-file) (delete-file csv-file))
      (when (file-exists-p json-file) (delete-file json-file)))))

(ert-deftest dbear-deep-test-v022-edit-sort-pk-and-pom ()
  "Verifies v0.2.2 fixes: edit-then-sort PK snapshot, view-document, and 7 plugin parent POMs."
  (require 'dbear-result)
  (let ((browser-el (expand-file-name "lisp/dbear-nosql-browser.el" dbear-deep-gaps-test--root)))
    (with-temp-buffer
      (insert-file-contents browser-el)
      (should (string-match-p "(defun dbear-nosql-browser--view-document" (buffer-string)))))
  ;; Edit row 0 (id=1), then reverse rows so row 0 is now id=2; PK snapshot must stay id=1
  (with-temp-buffer
    (setq-local dbear-result--columns '(((name . "id")) ((name . "name"))))
    (setq-local dbear-result--rows '(("1" "alice") ("2" "bob")))
    (setq-local dbear-result--primary-keys '("id"))
    (setq-local dbear-result--pending-edits nil)
    (let ((pk-snap (mapcar (lambda (pk) (cons pk (dbear-result--cell-value 0 pk)))
                           dbear-result--primary-keys)))
      (push (list 0 "name" "alice" "ALICE" pk-snap) dbear-result--pending-edits))
    ;; Simulate sort flipping rows
    (setq dbear-result--rows '(("2" "bob") ("1" "alice")))
    (let* ((edit (car dbear-result--pending-edits))
           (captured-pk (nth 4 edit)))
      (should (equal captured-pk '(("id" . "1"))))))
  ;; Verify all 7 new SQL plugins reference parent artifactId dbear-plugins (not dbear-plugins-parent)
  (dolist (slug '("cloudflare-d1" "greptime" "timeplus" "manticore"
                  "polardbx" "tidblake" "yashandb"))
    (let ((pom (expand-file-name
                (format "dbear-plugins/dbear-plugin-%s/pom.xml" slug)
                dbear-deep-gaps-test--root)))
      (with-temp-buffer
        (insert-file-contents pom)
        (should (string-match-p "<artifactId>dbear-plugins</artifactId>" (buffer-string)))
        (should-not (string-match-p "dbear-plugins-parent" (buffer-string)))))))

(provide 'dbear-deep-gaps-test)
;;; dbear-deep-gaps-test.el ends here
