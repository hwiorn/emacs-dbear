;;; dbear-layout-test.el --- Tests for DBear workspace layout manager -*- lexical-binding: t; -*-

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
        (b-side (get-buffer-create "*dbear-test-sidebar*"))
        (b-main1 (get-buffer-create "*dbear-test-main-1*"))
        (b-main2 (get-buffer-create "*dbear-test-main-2*"))
        (b-bot (get-buffer-create "*dbear-test-bottom*")))
    (unwind-protect
        (progn
          (delete-other-windows)
          (let* ((w-main1 (dbear-layout-pop-to-buffer b-main1 'main))
                 (w-side (dbear-layout-display-buffer b-side 'sidebar nil))
                 (w-bot (dbear-layout-display-buffer b-bot 'bottom nil))
                 (w-main2 (dbear-layout-pop-to-buffer b-main2 'main)))
            (should (window-live-p w-side))
            (should (window-live-p w-bot))
            (should (eq (window-parameter w-side 'dbear-role) 'sidebar))
            (should (eq (window-parameter w-bot 'dbear-role) 'bottom))
            ;; Second main buffer reuses the main window without clobbering sidebar/bottom
            (should (eq w-main1 w-main2))
            (should (eq (window-buffer w-side) b-side))
            (should (eq (window-buffer w-bot) b-bot))
            (should (eq (window-buffer w-main2) b-main2))))
      (delete-other-windows)
      (dolist (b (list b-side b-main1 b-main2 b-bot))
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
