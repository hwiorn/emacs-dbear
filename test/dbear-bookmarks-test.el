;;; dbear-bookmarks-test.el --- Tests for DBear SQL bookmarks library -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-bookmarks)

(ert-deftest dbear-bookmarks-test-crud-and-tag-filter ()
  "Persists, updates, filters by tag, and deletes SQL bookmarks."
  (let* ((tmp (make-temp-file "dbear-bookmarks-" nil ".eld"))
         (dbear-bookmarks-file tmp))
    (unwind-protect
        (progn
          (delete-file tmp)
          (dbear-bookmarks-add "active-users" "SELECT * FROM users WHERE active = 1;"
                               '("ops" "users") "List active users")
          (dbear-bookmarks-add "slow-queries" "SELECT * FROM pg_stat_activity;"
                               '("ops" "perf") "Monitor PG")
          (should (= (length (dbear-bookmarks-search)) 2))
          (should (= (length (dbear-bookmarks-search "perf")) 1))
          (let ((bm (dbear-bookmarks-get "active-users")))
            (should (equal (plist-get bm :sql) "SELECT * FROM users WHERE active = 1;"))
            (should (member "users" (plist-get bm :tags))))
          (dbear-bookmarks-remove "active-users")
          (should-not (dbear-bookmarks-get "active-users"))
          (should (= (length (dbear-bookmarks-search)) 1)))
      (when (file-exists-p tmp) (delete-file tmp)))))

(provide 'dbear-bookmarks-test)
;;; dbear-bookmarks-test.el ends here
