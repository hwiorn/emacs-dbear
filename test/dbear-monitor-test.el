;;; dbear-monitor-test.el --- Tests for DBear database activity monitor -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-monitor)

(ert-deftest dbear-monitor-test-activity-sql-by-driver ()
  "Generates dialect-appropriate session monitoring queries."
  (should (string-match-p "pg_stat_activity" (dbear-monitor-activity-sql "postgresql")))
  (should (string-match-p "PROCESSLIST" (dbear-monitor-activity-sql "mysql")))
  (should (string-match-p "dm_exec_requests" (dbear-monitor-activity-sql "mssql")))
  (should (string-match-p "v\\$session" (dbear-monitor-activity-sql "oracle")))
  (should (string-match-p "system\\.processes" (dbear-monitor-activity-sql "clickhouse"))))

(ert-deftest dbear-monitor-test-kill-sql-by-driver ()
  "Generates dialect-appropriate session termination statements."
  (should (equal (dbear-monitor-kill-sql "postgresql" 12345)
                 "SELECT pg_terminate_backend(12345);"))
  (should (equal (dbear-monitor-kill-sql "mysql" 99) "KILL 99;"))
  (should (equal (dbear-monitor-kill-sql "mssql" 55) "KILL 55;"))
  (should (string-match-p "KILL QUERY WHERE query_id"
                          (dbear-monitor-kill-sql "clickhouse" "q-1"))))

(provide 'dbear-monitor-test)
;;; dbear-monitor-test.el ends here
