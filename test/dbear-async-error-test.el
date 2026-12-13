;;; dbear-async-error-test.el --- Tests for dbear-async and dbear-error -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-async)
(require 'dbear-error)

;;; dbear-async tests

(ert-deftest dbear-async-barrier-zero-count-fires-immediately ()
  "A barrier with count 0 invokes callback immediately with nil results/errors."
  (let ((called nil)
        (got-res :unset)
        (got-err :unset))
    (dbear-async-barrier-create
     :count 0
     :callback (lambda (res err)
                 (setq called t got-res res got-err err)))
    (should called)
    (should (null got-res))
    (should (null got-err))))

(ert-deftest dbear-async-barrier-collects-results-and-errors ()
  "Barrier fires once when all N callbacks/error-callbacks complete."
  (let ((fire-count 0)
        (final-res nil)
        (final-err nil))
    (let ((b (dbear-async-barrier-create
              :count 3
              :callback (lambda (res err)
                          (cl-incf fire-count)
                          (setq final-res res final-err err)))))
      (funcall (dbear-async-barrier-cb b 'a) 10)
      (should (= fire-count 0))
      (funcall (dbear-async-barrier-err b 'b) "boom")
      (should (= fire-count 0))
      (funcall (dbear-async-barrier-cb b 'c) 30)
      (should (= fire-count 1))
      (should (equal (alist-get 'a final-res) 10))
      (should (equal (alist-get 'c final-res) 30))
      (should (equal (alist-get 'b final-err) "boom"))
      ;; Extra calls after completion are ignored
      (funcall (dbear-async-barrier-cb b 'd) 40)
      (should (= fire-count 1)))))

(ert-deftest dbear-async-barrier-cancel-prevents-firing ()
  "Cancelling a barrier prevents its callback from ever running."
  (let ((called nil))
    (let ((b (dbear-async-barrier-create
              :count 1
              :callback (lambda (_res _err) (setq called t)))))
      (dbear-async-barrier-cancel b)
      (funcall (dbear-async-barrier-cb b 'k) 1)
      (should-not called))))

(ert-deftest dbear-async-barrier-skips-dead-buffer ()
  "Barrier bound to a killed buffer does not invoke callback."
  (let ((called nil)
        (buf (generate-new-buffer "*dbear-barrier-temp*")))
    (let ((b (dbear-async-barrier-create
              :count 1
              :buffer buf
              :callback (lambda (_res _err) (setq called t)))))
      (kill-buffer buf)
      (funcall (dbear-async-barrier-cb b 'k) 1)
      (should-not called))))

;;; dbear-error tests

(ert-deftest dbear-error-categorize-patterns ()
  "Categorizer classifies representative DB error strings accurately."
  (should (eq (dbear-error-categorize "Connection refused to localhost:5432") 'connection))
  (should (eq (dbear-error-categorize "FATAL: password authentication failed") 'authentication))
  (should (eq (dbear-error-categorize "ERROR: permission denied for table users") 'permission))
  (should (eq (dbear-error-categorize "ERROR: syntax error at or near \"FORM\"") 'syntax))
  (should (eq (dbear-error-categorize "Query timeout exceeded after 30s") 'timeout))
  (should (eq (dbear-error-categorize "JDBC driver not found for oracle") 'driver))
  (should (eq (dbear-error-categorize "completely unrecognizable xyz123") 'unknown)))

(ert-deftest dbear-error-suggestions-and-formatting ()
  "Suggestions and formatted messages are non-empty strings."
  (let ((sugs (dbear-error-get-suggestions 'connection))
        (formatted (dbear-error-format-message "Connection refused" "PostgreSQL")))
    (should (listp sugs))
    (should (> (length sugs) 0))
    (should (string-match-p "Connection Error" formatted))
    (should (string-match-p "Connection refused" formatted))))

(ert-deftest dbear-error-handle-logs-and-clears ()
  "Handling an error records it in history and `dbear-error-clear-log' resets it."
  (let ((dbear-error--history nil)
        (dbear-error-log-to-buffer nil))
    (let ((err (dbear-error-handle "syntax error near SELECT" "Query" t)))
      (should (eq (dbear-error-category err) 'syntax))
      (should (= (length dbear-error--history) 1)))
    (dbear-error-clear-log)
    (should (null dbear-error--history))))

(provide 'dbear-async-error-test)
;;; dbear-async-error-test.el ends here
