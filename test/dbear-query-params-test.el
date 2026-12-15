;;; dbear-query-params-test.el --- Tests for DBeaver-style SQL params & snippets -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-query)

(ert-deftest dbear-query-test-extract-parameters ()
  "Extracts `:param' and `${var}' while ignoring string literals and PG `::cast'."
  (let* ((sql "SELECT id::text, ':ignored' FROM users WHERE tenant = :tenant_id AND env = ${env} AND status = :status AND owner = :tenant_id")
         (params (dbear-query--extract-parameters sql)))
    (should (equal params '("tenant_id" "env" "status")))))

(ert-deftest dbear-query-test-substitute-parameters ()
  "Substitutes numeric, NULL, and string literals safely without touching casts/strings."
  (let* ((sql "SELECT id::int, ':keep' FROM orders WHERE id = :id AND tag = ${tag} AND deleted_at IS :del")
         (out (dbear-query--substitute-parameters
               sql
               '(("id" . "42")
                 ("tag" . "o'clock")
                 ("del" . "null")))))
    (should (equal out "SELECT id::int, ':keep' FROM orders WHERE id = 42 AND tag = 'o''clock' AND deleted_at IS NULL")))
  ;; Leading-zero digit codes (e.g. customer_code, zip code) must stay quoted strings
  (should (equal (dbear-query--substitute-parameters
                  "UPDATE customers SET active = 0 WHERE customer_code = :code"
                  '(("code" . "00123")))
                 "UPDATE customers SET active = 0 WHERE customer_code = '00123'"))
  ;; Negative numeric literals must be parenthesized so `x-:a` / `x-${a}` never becomes `x--5`
  (should (equal (dbear-query--substitute-parameters
                  "UPDATE accounts SET balance = balance-:amount WHERE id = 1"
                  '(("amount" . "-5")))
                 "UPDATE accounts SET balance = balance-(-5) WHERE id = 1"))
  (should (equal (dbear-query--substitute-parameters
                  "SELECT balance-${amount} FROM accounts"
                  '(("amount" . "-5.25")))
                 "SELECT balance-(-5.25) FROM accounts"))
  ;; Leading/trailing spaces in string parameters must be preserved verbatim
  (should (equal (dbear-query--substitute-parameters
                  "UPDATE customers SET active = 0 WHERE customer_code = :code"
                  '(("code" . " A123")))
                 "UPDATE customers SET active = 0 WHERE customer_code = ' A123'"))
  (should (equal (dbear-query--substitute-parameters
                  "SELECT :ws FROM dual"
                  '(("ws" . "   ")))
                 "SELECT '   ' FROM dual"))
  ;; Balanced quoted literals: standard SQL '' and MySQL \' / \\ escapes via real dialect detection
  (cl-letf (((symbol-function 'dbear-connect-get-active)
             (lambda (cid)
               (cond
                ((equal cid "c-pg") '((driver . "postgresql")))
                ((equal cid "c-mysql") '((driver . "mysql")))))))
    (let ((dbear-query--connection-id "c-pg"))
      (should (equal (dbear-query--format-param-literal "'O''Brien'") "'O''Brien'"))
      (should (equal (dbear-query--format-param-literal "'a' 'b'") "'''a'' ''b'''")))
    (let ((dbear-query--connection-id "c-mysql"))
      (should (equal (dbear-query--format-param-literal "'O\\'Brien'") "'O\\'Brien'"))
      (should (equal (dbear-query--format-param-literal "'abc\\\\'") "'abc\\\\'"))
      (should (equal (dbear-query--format-param-literal "'abc\\'") "'''abc\\\\'''"))
      (should (equal (dbear-query--format-param-literal "C:\\new\\test") "'C:\\\\new\\\\test'")))))

(ert-deftest dbear-query-polardbx-hash-comment-split ()
  "PolarDB-X `#` line comments containing `;` must not split SQL statements."
  (cl-letf (((symbol-function 'dbear-connect-get-active)
             (lambda (cid)
               (when (equal cid "c-polardbx")
                 '((driver . "polardbx"))))))
    (let* ((dbear-query--connection-id "c-polardbx")
           (sql "INSERT INTO archived_orders\nSELECT * FROM orders # archive; selected rows only\nWHERE status = 'closed';")
           (stmts (dbear-query--split-statements sql)))
      (should (= (length stmts) 1))
      (should (string-match-p "WHERE status = 'closed'" (car stmts))))))

(ert-deftest dbear-query-registered-driver-id-backslash-escaping ()
  "Registered plugin driver IDs (alipay_oceanbase, apacheDoris, yandex_clickhouse, apache_hive2) escape backslashes."
  (dolist (drv '("alipay_oceanbase" "oceanbase" "apacheDoris" "yandex_clickhouse" "apache_hive2"))
    (cl-letf (((symbol-function 'dbear-connect-get-active)
               (lambda (_) `((driver . ,drv)))))
      (let ((dbear-query--connection-id "c-drv"))
        (should (equal (dbear-query--format-param-literal "C:\\new\\test")
                       "'C:\\\\new\\\\test'"))
        (should (equal (dbear-result--sql-escape "C:\\new\\test" drv)
                       "C:\\\\new\\\\test"))
        (should (equal (dbear-core-quote-identifier "users" drv) "`users`")))))
  ;; OceanBase Oracle mode must use ANSI double-quotes, not backticks
  (should (equal (dbear-core-quote-identifier "users" "oceanbase_oracle") "\"users\""))
  ;; Verify executable DML quoting in dbear-result for prefixed drivers (alipay_oceanbase, apacheDoris)
  (dolist (drv '("alipay_oceanbase" "apacheDoris"))
    (with-temp-buffer
      (cl-letf (((symbol-function 'dbear-result--active-driver) (lambda () drv)))
        (should (equal (dbear-result--quote-ident "users") "`users`"))
        (should (equal (dbear-result--quote-table-name "app.users") "`app`.`users`"))))))

(ert-deftest dbear-query-test-snippets-defined ()
  "Built-in DBeaver-style SQL snippets are non-empty."
  (should (> (length dbear-query-snippets) 5))
  (should (assoc "CTE (WITH)" dbear-query-snippets)))

(ert-deftest dbear-query-test-benchmark-stats ()
  "Computes min, median, p95, max, and avg latency accurately."
  (let ((st (dbear-query--compute-benchmark-stats '(50.0 10.0 30.0 20.0 100.0))))
    (should (= (plist-get st :runs) 5))
    (should (= (plist-get st :min) 10.0))
    (should (= (plist-get st :median) 30.0))
    (should (= (plist-get st :p95) 100.0))
    (should (= (plist-get st :max) 100.0))
    (should (= (plist-get st :avg) 42.0))))

(ert-deftest dbear-query-test-dollar-quote-vs-identifier ()
  "Distinguishes identifier-embedded `$tag$' from real PG dollar-quoted strings."
  (let ((stmts-ident (dbear-query--split-statements "SELECT foo$tag$bar FROM t WHERE id = :id; SELECT 2;"))
        (params-ident (dbear-query--extract-parameters "SELECT foo$tag$bar FROM t WHERE id = :id; SELECT 2;"))
        (stmts-dq (dbear-query--split-statements "SELECT $tag$a; :ignored$tag$ FROM t; SELECT 2;"))
        (params-dq (dbear-query--extract-parameters "SELECT $tag$a; :ignored$tag$ FROM t; SELECT 2;")))
    (should (= (length stmts-ident) 2))
    (should (equal params-ident '("id")))
    (should (= (length stmts-dq) 2))
    (should (equal params-dq nil))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT foo$tag$bar FROM t WHERE id = $1"))
                   '("$1")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT foo$1, $1 FROM t"))
                   '("$1")))
    (should (equal (dbear-query--substitute-params "SELECT foo$1, $1 FROM t" '(("$1" . "42")))
                   "SELECT foo$1, '42' FROM t"))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT 가격$1, $1 FROM t"))
                   '("$1")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT xs[1:n], xs[:n], xs[1 :n], :real_param FROM t"))
                   '(":real_param")))
    (should (equal (dbear-query--extract-parameters "SELECT xs[1:n], xs[:n], xs[1 :n], :real_param FROM t")
                   '("real_param")))
    (should (equal (dbear-query--substitute-parameters "SELECT xs[:n], :real_param FROM t" '(("real_param" . "3")))
                   "SELECT xs[:n], 3 FROM t"))
    (should (equal (dbear-query--extract-parameters "SELECT ARRAY[:a, :b] FROM t")
                   '("a" "b")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT ARRAY[:a, :b] FROM t"))
                   '(":a" ":b")))
    (should (equal (dbear-query--extract-parameters "SELECT ARRAY[[:a, :b], [:c, :d]], ARRAY[xs[:n]] FROM t")
                   '("a" "b" "c" "d")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT ARRAY[[:a, :b], [:c, :d]], ARRAY[xs[:n]] FROM t"))
                   '(":a" ":b" ":c" ":d")))
    (should (equal (dbear-query--extract-parameters "SELECT ARRAY /* c */ [:a, :b], ARRAY[/* c2 */ [:c]] FROM t")
                   '("a" "b" "c")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT ARRAY /* c */ [:a, :b], ARRAY[/* c2 */ [:c]] FROM t"))
                   '(":a" ":b" ":c")))
    (should (equal (dbear-query--extract-parameters "SELECT '--', ARRAY[:v] FROM t")
                   '("v")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT '--', ARRAY[:v] FROM t"))
                   '(":v")))
    (should (equal (dbear-query--extract-parameters "SELECT xs[COALESCE(:idx, 1)], xs[:n] FROM t")
                   '("idx")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT xs[COALESCE(:idx, 1)], xs[:n] FROM t"))
                   '(":idx")))
    (should (equal (dbear-query--substitute-parameters "SELECT xs[COALESCE(:idx, 1)], xs[:n] FROM t" '(("idx" . "2")))
                   "SELECT xs[COALESCE(2, 1)], xs[:n] FROM t"))
    (should (equal (dbear-query--extract-parameters "SELECT xs[1 + :offset], xs[:n], xs[1 :n] FROM t")
                   '("offset")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT xs[1 + :offset], xs[:n], xs[1 :n] FROM t"))
                   '(":offset")))
    (should (equal (dbear-query--substitute-parameters "SELECT xs[1 + :offset], xs[:n] FROM t" '(("offset" . "5")))
                   "SELECT xs[1 + 5], xs[:n] FROM t"))
    (should (equal (dbear-query--extract-parameters "SELECT xs[1 /* lower */ :n], xs[1 + /* c */ :offset] FROM t")
                   '("offset")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT xs[1 /* lower */ :n], xs[1 + /* c */ :offset] FROM t"))
                   '(":offset")))
    (should (equal (dbear-query--substitute-parameters "SELECT xs[1 /* lower */ :n], xs[1 + /* c */ :offset] FROM t" '(("offset" . "7")))
                   "SELECT xs[1 /* lower */ :n], xs[1 + /* c */ 7] FROM t"))
    (should (equal (dbear-query--extract-parameters "SELECT xs[1: :hi], xs[: :hi2], xs[1:n] FROM t")
                   '("hi" "hi2")))
    (should (equal (mapcar #'car (dbear-query--detect-params "SELECT xs[1: :hi], xs[: :hi2], xs[1:n] FROM t"))
                   '(":hi" ":hi2")))
    (should (= (length (dbear-query--split-statements "SELECT $본문$a;b$본문$; SELECT 2;")) 2))))

(provide 'dbear-query-params-test)
;;; dbear-query-params-test.el ends here
