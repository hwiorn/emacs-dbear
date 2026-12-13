;;; dbear-tools-test.el --- Tests for Schema Diff, Import, DBeaver Migration & Mock -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-tools)

(ert-deftest dbear-tools-test-schema-diff-and-migration ()
  "Detects added/removed/modified tables & columns and generates ALTER/CREATE DDL."
  (let* ((desired '(("users" . ((:name "id" :type "BIGINT" :nullable nil)
                                (:name "email" :type "VARCHAR(255)" :nullable nil)
                                (:name "bio" :type "TEXT" :nullable t)))
                    ("audit_logs" . ((:name "id" :type "BIGINT" :nullable nil)))))
         (current '(("users" . ((:name "id" :type "INT" :nullable nil)
                                (:name "email" :type "VARCHAR(255)" :nullable nil)
                                (:name "legacy_col" :type "TEXT" :nullable t)))
                    ("old_table" . ((:name "id" :type "INT" :nullable nil)))))
         (diff (dbear-tools--diff-schemas desired current))
         (sql (dbear-tools--generate-migration-sql diff)))
    (should (= (length (plist-get diff :added-tables)) 1))
    (should (equal (plist-get diff :removed-tables) '("old_table")))
    (should (= (length (plist-get diff :modified-tables)) 1))
    (should (string-match-p "CREATE TABLE \"audit_logs\"" sql))
    (should (string-match-p "ALTER TABLE \"users\" ADD COLUMN \"bio\" TEXT" sql))
    (should (string-match-p "ALTER TABLE \"users\" ALTER COLUMN \"id\" TYPE BIGINT" sql))
    (should (string-match-p "DROP COLUMN \"legacy_col\"" sql))
    (should (string-match-p "DROP TABLE \"old_table\"" sql))))

(ert-deftest dbear-tools-test-csv-parse-and-insert-generation ()
  "Parses RFC-4180 CSV with quoted commas/quotes and builds safe INSERT SQL."
  (let* ((csv "id,name,note\n1,\"Alice, Jr.\",\"says \"\"hi\"\"\"\n2,Bob,\n")
         (parsed (dbear-tools--parse-csv csv))
         (stmts (dbear-tools--build-insert-statements
                 "users" (plist-get parsed :headers) (plist-get parsed :rows))))
    (should (equal (plist-get parsed :headers) '("id" "name" "note")))
    (should (= (length stmts) 2))
    (should (string-match-p "'Alice, Jr.'" (nth 0 stmts)))
    (should (string-match-p "NULL" (nth 1 stmts)))))

(ert-deftest dbear-tools-test-parse-dbeaver-datasources ()
  "Parses DBeaver data-sources.json into DBear connection alists with env detection."
  (let* ((json-str "{\"connections\":{\"pg-1\":{\"provider\":\"postgresql\",\"driver\":\"postgres-jdbc\",\"name\":\"Prod PG\",\"folder\":\"Production\",\"configuration\":{\"host\":\"db.prod\",\"port\":\"5432\",\"database\":\"app\",\"user\":\"readonly\"}}}}")
         (conns (dbear-tools--parse-dbeaver-datasources json-str))
         (c (car conns)))
    (should (= (length conns) 1))
    (should (equal (alist-get 'name c) "Prod PG"))
    (should (equal (alist-get 'driver c) "postgres-jdbc"))
    (should (= (alist-get 'port c) 5432))
    (should (eq (alist-get 'environment c) 'prod))))

(ert-deftest dbear-tools-test-generate-mock-sql ()
  "Generates realistic multi-row mock INSERT statements."
  (let ((sql (dbear-tools--generate-mock-sql
              "users"
              '((:name "id" :type "BIGINT")
                (:name "email" :type "VARCHAR")
                (:name "active" :type "BOOLEAN"))
              3)))
    (should (string-match-p "user1@example.com" sql))
    (should (string-match-p "user3@example.com" sql))
    (should (= (length (split-string sql "\n" t)) 3))))

(ert-deftest dbear-tools-test-row-diff-and-sync-sql ()
  "Computes row-level INSERT/UPDATE/DELETE diff and emits sync SQL."
  (let* ((headers '("id" "name" "role"))
         (desired '((1 "Alice" "admin")
                    (2 "Bob-Updated" "user")
                    (4 "Dave" "guest")))
         (current '((1 "Alice" "admin")
                    (2 "Bob" "user")
                    (3 "Charlie" "user")))
         (diff (dbear-tools--diff-rows headers "id" desired current))
         (sql (dbear-tools--generate-row-sync-sql "users" headers "id" diff)))
    (should (= (length (plist-get diff :inserted)) 1))
    (should (= (length (plist-get diff :updated)) 1))
    (should (= (length (plist-get diff :deleted)) 1))
    (should (string-match-p "INSERT INTO \"users\"" sql))
    (should (string-match-p "UPDATE \"users\" SET \"name\" = 'Bob-Updated' WHERE \"id\" = 2;" sql))
    (should (string-match-p "DELETE FROM \"users\" WHERE \"id\" = 3;" sql))))

(ert-deftest dbear-tools-test-export-schema-ddl ()
  "Exports complete CREATE TABLE DDL with PRIMARY KEY and FOREIGN KEY constraints."
  (let ((ddl (dbear-tools--export-schema-ddl
              '((:name "orders"
                 :columns ((:name "id" :type "BIGINT" :nullable nil :pk t)
                           (:name "user_id" :type "BIGINT" :nullable nil))
                 :foreign-keys ((:name "fk_orders_user" :column "user_id"
                                 :ref-table "users" :ref-column "id")))))))
    (should (string-match-p "CREATE TABLE \"orders\"" ddl))
    (should (string-match-p "PRIMARY KEY (\"id\")" ddl))
    (should (string-match-p "FOREIGN KEY (\"user_id\") REFERENCES \"users\" (\"id\")" ddl))))

(provide 'dbear-tools-test)
;;; dbear-tools-test.el ends here
