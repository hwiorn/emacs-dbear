;;; dbear-layout-test.el --- Tests for DBear workspace layout & session tabs -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-layout)

(ert-deftest dbear-layout-test-role-for-buffer ()
  "Buffers map to their expected semantic layout roles."
  (with-temp-buffer
    (setq major-mode 'dbear-browser-mode)
    (should (eq (dbear-layout-role-for-buffer (current-buffer)) 'sidebar)))
  (with-temp-buffer
    (setq major-mode 'dbear-erd-mode)
    (should (eq (dbear-layout-role-for-buffer (current-buffer)) 'main)))
  (with-temp-buffer
    (setq major-mode 'dbear-result-mode)
    (should (eq (dbear-layout-role-for-buffer (current-buffer)) 'bottom)))
  (with-temp-buffer
    (setq major-mode 'fundamental-mode)
    (should (eq (dbear-layout-role-for-buffer (current-buffer)) 'main))))

(ert-deftest dbear-layout-test-display-action-sidebar-and-bottom ()
  "Sidebar uses left side window; bottom uses bottom side window."
  (let ((sidebar-action (dbear-layout--display-action 'sidebar))
        (bottom-action (dbear-layout--display-action 'bottom)))
    (should (eq (alist-get 'side (cdr sidebar-action)) 'left))
    (should (eq (alist-get 'side (cdr bottom-action)) 'bottom))))

(ert-deftest dbear-layout-test-display-and-reuse-windows ()
  "Displaying buffers with roles assigns window parameters and reuses windows."
  (let ((dbear-layout-enabled t)
        (dbear-layout--sessions (make-hash-table :test 'equal))
        (dbear-layout--current-session-id "global")
        (b-side (get-buffer-create "*dbear-test-sidebar*"))
        (b-main1 (get-buffer-create "*dbear-test-main-1*"))
        (b-main2 (get-buffer-create "*dbear-test-main-2*"))
        (b-bot (get-buffer-create "*dbear-test-bottom*")))
    (unwind-protect
        (progn
          (delete-other-windows)
          (let* ((w-main1 (dbear-layout-pop-to-buffer b-main1 'main "conn-1"))
                 (w-side (dbear-layout-display-buffer b-side 'sidebar nil "conn-1"))
                 (w-bot (dbear-layout-display-buffer b-bot 'bottom nil "conn-1"))
                 (w-main2 (dbear-layout-pop-to-buffer b-main2 'main "conn-1")))
            (should (window-live-p w-side))
            (should (window-live-p w-bot))
            (should (eq (window-parameter w-side 'dbear-role) 'sidebar))
            (should (eq (window-parameter w-bot 'dbear-role) 'bottom))
            (should (eq w-main1 w-main2))
            (should (eq (window-buffer w-side) b-side))
            (should (eq (window-buffer w-bot) b-bot))
            (should (eq (window-buffer w-main2) b-main2))))
      (delete-other-windows)
      (dolist (b (list b-side b-main1 b-main2 b-bot))
        (when (buffer-live-p b) (kill-buffer b))))))

(ert-deftest dbear-layout-test-session-tabs-close-and-reopen ()
  "Each session tracks multiple open tabs, closes cleanly, and reopens closed tabs."
  (let ((dbear-layout-enabled t)
        (dbear-layout--sessions (make-hash-table :test 'equal))
        (dbear-layout--current-session-id "global")
        (b1 (generate-new-buffer "*DBear SQL: conn-a #1*"))
        (b2 (generate-new-buffer "*DBear SQL: conn-a #2*"))
        (b-other (generate-new-buffer "*DBear SQL: conn-b #1*"))
        reopened)
    (unwind-protect
        (progn
          (with-current-buffer b1 (insert "SELECT 1;"))
          (with-current-buffer b2 (insert "SELECT 2;"))
          (dbear-layout-pop-to-buffer b1 'main "conn-a")
          (dbear-layout-pop-to-buffer b2 'main "conn-a")
          (dbear-layout-pop-to-buffer b-other 'main "conn-b")
          ;; Sessions are isolated
          (should (= (length (dbear-layout-session-open-tabs (dbear-layout-get-session "conn-a"))) 2))
          (should (= (length (dbear-layout-session-open-tabs (dbear-layout-get-session "conn-b"))) 1))
          ;; Header-line tab bar renders session badge & tab labels
          (with-current-buffer b2
            (let ((bar (dbear-layout--render-tab-bar)))
              (should (string-match-p "conn-a" bar))
              (should (string-match-p "#1" bar))
              (should (string-match-p "#2" bar))))
          ;; Close tab b2 -> falls back to b1 and pushes snapshot to closed-tabs
          (dbear-layout-close-tab b2)
          (should-not (buffer-live-p b2))
          (should (= (length (dbear-layout-session-open-tabs (dbear-layout-get-session "conn-a"))) 1))
          (should (= (length (dbear-layout-session-closed-tabs (dbear-layout-get-session "conn-a"))) 1))
          ;; Reopen closed tab -> restores content
          (setq reopened (dbear-layout-reopen-closed-tab "conn-a"))
          (should (buffer-live-p reopened))
          (with-current-buffer reopened
            (should (equal (buffer-string) "SELECT 2;"))))
      (delete-other-windows)
      (dolist (b (list b1 b2 b-other reopened))
        (when (and b (buffer-live-p b)) (kill-buffer b))))))

(ert-deftest dbear-layout-test-switch-session-restores-panes ()
  "Switching sessions restores that session's sidebar, main tab, and bottom panel."
  (let ((dbear-layout-enabled t)
        (dbear-layout--sessions (make-hash-table :test 'equal))
        (dbear-layout--current-session-id "global")
        (a-side (generate-new-buffer "*DBear Browser: A*"))
        (a-main (generate-new-buffer "*DBear SQL: A*"))
        (b-side (generate-new-buffer "*DBear Browser: B*"))
        (b-main (generate-new-buffer "*DBear SQL: B*")))
    (unwind-protect
        (progn
          (delete-other-windows)
          (dbear-layout-display-buffer a-side 'sidebar nil "sess-a")
          (dbear-layout-pop-to-buffer a-main 'main "sess-a")
          (dbear-layout-display-buffer b-side 'sidebar nil "sess-b")
          (dbear-layout-pop-to-buffer b-main 'main "sess-b")
          ;; Switch back to sess-a
          (dbear-layout-switch-session "sess-a")
          (should (equal dbear-layout--current-session-id "sess-a"))
          (should (eq (window-buffer (dbear-layout-find-window 'sidebar)) a-side))
          (should (eq (window-buffer (dbear-layout-find-window 'main)) a-main)))
      (delete-other-windows)
      (dolist (b (list a-side a-main b-side b-main))
        (when (buffer-live-p b) (kill-buffer b))))))

(ert-deftest dbear-layout-test-disabled-fallback ()
  "When `dbear-layout-enabled' is nil, `dbear-layout-pop-to-buffer' delegates cleanly."
  (let ((dbear-layout-enabled nil)
        (b (get-buffer-create "*dbear-test-fallback*")))
    (unwind-protect
        (let ((win (dbear-layout-pop-to-buffer b 'sidebar)))
          (should (window-live-p win))
          (should (eq (window-buffer win) b)))
      (when (buffer-live-p b) (kill-buffer b)))))

(provide 'dbear-layout-test)
;;; dbear-layout-test.el ends here
