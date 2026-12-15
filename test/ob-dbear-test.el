;;; ob-dbear-test.el --- Tests for DBear Org-Babel integration -*- lexical-binding: t; -*-

(require 'ert)
(require 'ob-dbear)

(ert-deftest ob-dbear-test-format-org-table ()
  "Formats columns and rows into an Org-Babel table with hline and NULL handling."
  (let* ((cols '(((name . "id")) ((name . "name"))))
         (rows '((1 "Alice") (2 nil)))
         (tbl (ob-dbear--format-org-table cols rows)))
    (should (equal (nth 0 tbl) '("id" "name")))
    (should (eq (nth 1 tbl) 'hline))
    (should (equal (nth 2 tbl) '(1 "Alice")))
    (should (equal (nth 3 tbl) '(2 "NULL")))))

(ert-deftest ob-dbear-test-execute-with-vars-mocked ()
  "Executes Org-Babel dbear block with :var substitution and returns Org table."
  (require 'dbear-core)
  (let ((executed-sql nil))
    (cl-letf (((symbol-function 'dbear-core-query)
               (lambda (_conn-id sql &rest args)
                 (setq executed-sql sql)
                 (funcall (plist-get args :callback)
                          '((data . ((columns . (((name . "id")) ((name . "total"))))
                                     (rows . ((10 99.5))))))))))
      (let ((res (org-babel-execute:dbear
                  "SELECT id, total FROM orders WHERE tenant_id = :tid"
                  '((:conn . "dev-pg") (:format . "table") (:var . (tid . 7))))))
        (should (equal executed-sql "SELECT id, total FROM orders WHERE tenant_id = 7"))
        (should (equal res '(("id" "total") hline (10 99.5))))))))

(ert-deftest ob-dbear-test-mysql-backslash-var-escaping ()
  "Binds `:conn' as active connection so MySQL backslash escaping applies to `:var'."
  (require 'dbear-core)
  (require 'dbear-connect)
  (let ((executed-sql nil))
    (cl-letf (((symbol-function 'dbear-connect-get-active)
               (lambda (cid)
                 (cond
                  ((equal cid "dev-mysql") '((driver . "mysql")))
                  ((equal cid "dev-hive") '((driver . "hive")))
                  ((equal cid "dev-spark") '((driver . "spark_hive"))))))
              ((symbol-function 'dbear-core-query)
               (lambda (_conn-id sql &rest args)
                 (setq executed-sql sql)
                 (funcall (plist-get args :callback)
                          '((data . ((columns . (((name . "ok"))))
                                     (rows . ((1))))))))))
      (dolist (cid '("dev-mysql" "dev-hive" "dev-spark"))
        (setq executed-sql nil)
        (org-babel-execute:dbear
         "INSERT INTO files (path) VALUES (:path)"
         `((:conn . ,cid) (:format . "table") (:var . (path . "C:\\new\\test"))))
        (should (equal executed-sql
                       "INSERT INTO files (path) VALUES ('C:\\\\new\\\\test')"))))))

(provide 'ob-dbear-test)
;;; ob-dbear-test.el ends here
