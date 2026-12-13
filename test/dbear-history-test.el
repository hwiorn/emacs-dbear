;;; dbear-history-test.el --- Tests for DBear query history & explain diff -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-history)

(ert-deftest dbear-history-test-record-filter-and-clear ()
  "Records SQL history entries, filters by query/connection, and clears."
  (let* ((tmp (make-temp-file "dbear-hist-" nil ".eld"))
         (dbear-history-file tmp))
    (unwind-protect
        (progn
          (delete-file tmp)
          (dbear-history-record "prod" "SELECT * FROM orders LIMIT 10" 12.5 10 'ok)
          (dbear-history-record "dev" "SELECT * FROM users" 4.2 50 'ok)
          (should (= (length (dbear-history-filter)) 2))
          (should (= (length (dbear-history-filter "orders")) 1))
          (should (= (length (dbear-history-filter nil "dev")) 1))
          (dbear-history-clear)
          (should (null (dbear-history-filter))))
      (when (file-exists-p tmp) (delete-file tmp)))))

(ert-deftest dbear-history-test-compare-explain-plans ()
  "Computes cost, latency, and seq-scan deltas between two EXPLAIN plans."
  (let ((cmp (dbear-history--compare-explain
              '(:cost 1000.0 :time-ms 80.0 :seq-scans 2)
              '(:cost 100.0 :time-ms 8.0 :seq-scans 0))))
    (should (plist-get cmp :improved))
    (should (= (plist-get cmp :cost-delta) -900.0))
    (should (= (plist-get cmp :cost-reduction-pct) 90.0))
    (should (= (plist-get cmp :time-reduction-pct) 90.0))
    (should (= (plist-get cmp :seq-scan-delta) -2))))

(provide 'dbear-history-test)
;;; dbear-history-test.el ends here
