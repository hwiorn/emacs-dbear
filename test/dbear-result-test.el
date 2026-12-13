;;; dbear-result-test.el --- Tests for DBear SQL result viewer -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-layout)
(require 'dbear-result)

(ert-deftest dbear-result-numeric-column-detection ()
  "Identifies numeric SQL column types accurately."
  (with-temp-buffer
    (dbear-result-mode)
    (setq dbear-result--columns
          '(((name . "id") (type_name . "BIGINT"))
            ((name . "price") (type_name . "DECIMAL(10,2)"))
            ((name . "email") (type_name . "VARCHAR(255)"))))
    (should (dbear-result--column-numeric-p 0))
    (should (dbear-result--column-numeric-p 1))
    (should-not (dbear-result--column-numeric-p 2))))

(ert-deftest dbear-result-filter-and-sort-rows ()
  "Filtering and sorting rows work on mixed numeric and string columns."
  (with-temp-buffer
    (dbear-result-mode)
    (setq dbear-result--columns
          '(((name . "id") (type_name . "INTEGER"))
            ((name . "name") (type_name . "TEXT"))))
    (setq dbear-result--rows
          '((3 "Charlie")
            (1 "Alice")
            (2 "Bob")))
    ;; Filter
    (should (dbear-result--row-matches-filter-p '(1 "Alice") "ali"))
    (should-not (dbear-result--row-matches-filter-p '(2 "Bob") "ali"))
    ;; Sort ascending by numeric column 0
    (setq dbear-result--sort-state '(0 . ascend))
    (let ((sorted (dbear-result--sort-rows (copy-sequence dbear-result--rows))))
      (should (equal (mapcar #'car sorted) '(1 2 3))))
    ;; Sort descending by string column 1
    (setq dbear-result--sort-state '(1 . descend))
    (let ((sorted (dbear-result--sort-rows (copy-sequence dbear-result--rows))))
      (should (equal (mapcar #'cadr sorted) '("Charlie" "Bob" "Alice"))))))

(ert-deftest dbear-result-display-populates-buffer ()
  "Calling `dbear-result-display' renders rows and columns cleanly."
  (let ((dbear-layout-enabled nil)
        (buf nil))
    (unwind-protect
        (progn
          (setq buf (dbear-result-display
                     '(((name . "id") (type_name . "INT"))
                       ((name . "label") (type_name . "TEXT")))
                     '((1 "alpha") (2 "beta"))
                     :title "UnitTestResult"))
          (should (buffer-live-p buf))
          (with-current-buffer buf
            (should (eq major-mode 'dbear-result-mode))
            (should (= (length dbear-result--rows) 2))
            (should (string-match-p "alpha" (buffer-string)))
            (should (string-match-p "beta" (buffer-string)))))
      (when (and buf (buffer-live-p buf))
        (kill-buffer buf)))))

(ert-deftest dbear-result-format-markdown-and-column-stats ()
  "Markdown export escapes pipes and column stats computes Calc summary."
  (let* ((cols '(((name . "id") (type_name . "INT"))
                 ((name . "label") (type_name . "TEXT"))))
         (rows '((10 "a|b") (20 "c") (nil "c")))
         (md (dbear-result--format-markdown cols rows))
         (num-st (dbear-result--column-stats rows 0))
         (txt-st (dbear-result--column-stats rows 1)))
    (should (string-match-p "| id | label |" md))
    (should (string-match-p "a\\\\|b" md))
    (should (= (plist-get num-st :count) 3))
    (should (= (plist-get num-st :non-null) 2))
    (should (= (plist-get num-st :nulls) 1))
    (should (= (plist-get num-st :sum) 30.0))
    (should (= (plist-get num-st :avg) 15.0))
    (should (= (plist-get txt-st :distinct) 2))))

(ert-deftest dbear-result-pii-masking-and-fk-query ()
  "Masks sensitive PII columns and builds safe FK follow SQL."
  (should (dbear-result--sensitive-column-p "user_email"))
  (should (dbear-result--sensitive-column-p "password_hash"))
  (should-not (dbear-result--sensitive-column-p "order_count"))
  (should (equal (dbear-result--mask-value "email" "alice@example.com")
                 "a***@example.com"))
  (should (equal (dbear-result--mask-value "token" "secret123456")
                 "s***56"))
  (should (equal (dbear-result--mask-value "id" 42) 42))
  (should (equal (dbear-result--build-fk-query "users" "id" 42)
                 "SELECT * FROM \"users\" WHERE \"id\" = 42 LIMIT 100;")))

(provide 'dbear-result-test)
;;; dbear-result-test.el ends here
