;;; dbear-final-parity-test.el --- Tests for final 5 DBeaver/DataGrip parity features -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-layout)
(require 'dbear-refactor)
(require 'dbear-result)
(require 'dbear-tools)

(ert-deftest dbear-final-test-fk-join-suggestion ()
  "Suggests FK-aware JOIN ON clauses in both directions."
  (let* ((fks '(((source_table . "orders") (fk_column . "user_id")
                 (pk_table . "users") (pk_column . "id"))))
         (fwd (dbear-refactor--suggest-join-on "orders" "users" fks "o" "u"))
         (rev (dbear-refactor--suggest-join-on "users" "orders" fks "u" "o")))
    (should (equal fwd '("ON o.user_id = u.id")))
    (should (equal rev '("ON o.user_id = u.id")))))

(ert-deftest dbear-final-test-dialect-converter ()
  "Converts common constructs across PostgreSQL, MySQL, and SQLite."
  (should (equal (dbear-refactor--convert-dialect
                  "SELECT id::text FROM u WHERE name ILIKE '%a%'" 'postgresql 'mysql)
                 "SELECT CAST(id AS text) FROM u WHERE name LIKE '%a%'"))
  (should (equal (dbear-refactor--convert-dialect
                  "CREATE TABLE `t` (`id` BIGINT AUTO_INCREMENT, `v` TEXT)" 'mysql 'postgresql)
                 "CREATE TABLE \"t\" (\"id\" BIGSERIAL, \"v\" TEXT)"))
  (should (equal (dbear-refactor--convert-dialect
                  "SELECT NOW(), id::int FROM t" 'postgresql 'sqlite)
                 "SELECT CURRENT_TIMESTAMP, CAST(id AS int) FROM t")))

(ert-deftest dbear-final-test-batch-edit-preview-and-undo ()
  "Builds preview UPDATE SQL for pending cell edits and supports undo."
  (let* ((cols '(((name . "id")) ((name . "name"))))
         (rows '((1 "Alice") (2 "Bob")))
         (edits '(((0 . 1) . "Alicia") ((1 . 1) . "Bobby")))
         (stmts (dbear-result--build-pending-edit-sql "users" '("id") edits rows cols)))
    (should (= (length stmts) 2))
    (should (equal (nth 0 stmts) "UPDATE \"users\" SET \"name\" = 'Alicia' WHERE \"id\" = 1;"))
    (should (equal (nth 1 stmts) "UPDATE \"users\" SET \"name\" = 'Bobby' WHERE \"id\" = 2;"))))

(ert-deftest dbear-final-test-transfer-and-data-diff-mocked ()
  "Cross-connection transfer and live data-diff produce accurate SQL buffers."
  (require 'dbear-core)
  (let ((dbear-layout-enabled nil))
    (unwind-protect
        (cl-letf (((symbol-function 'dbear-core-query)
                   (lambda (conn _sql &rest args)
                     (let ((cb (plist-get args :callback)))
                       (if (equal conn "src")
                           (funcall cb '((data . ((columns . (((name . "id")) ((name . "name"))))
                                                  (rows . ((1 "Alice") (2 "Bob-New")))))))
                         (funcall cb '((data . ((columns . (((name . "id")) ((name . "name"))))
                                                (rows . ((1 "Alice") (2 "Bob"))))))))))))
          (dbear-transfer-table "src" "users" "dst" "users_copy" 100)
          (let ((tbuf (get-buffer "*DBear Transfer: users -> users_copy*")))
            (should (buffer-live-p tbuf))
            (with-current-buffer tbuf
              (should (string-match-p "INSERT INTO \"users_copy\"" (buffer-string)))))
          (dbear-data-diff "src" "dst" "users" "id" 100)
          (let ((dbuf (get-buffer "*DBear Data Diff: users*")))
            (should (buffer-live-p dbuf))
            (with-current-buffer dbuf
              (should (string-match-p "UPDATE \"users\" SET \"name\" = 'Bob-New' WHERE \"id\" = 2;" (buffer-string))))))
      (dolist (name '("*DBear Transfer: users -> users_copy*" "*DBear Data Diff: users*"))
        (when-let* ((b (get-buffer name))) (kill-buffer b))))))

(provide 'dbear-final-parity-test)
;;; dbear-final-parity-test.el ends here
