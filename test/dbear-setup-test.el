;;; dbear-setup-test.el --- Tests for DBear automatic release setup -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-setup)

(ert-deftest dbear-setup-test-detect-target ()
  "Maps OS and architecture to the expected Rust release target triple."
  (should (equal (dbear-setup--detect-target 'gnu/linux "x86_64-pc-linux-gnu")
                 "x86_64-unknown-linux-gnu"))
  (should (equal (dbear-setup--detect-target 'darwin "aarch64-apple-darwin23")
                 "aarch64-apple-darwin"))
  (should (equal (dbear-setup--detect-target 'darwin "x86_64-apple-darwin22")
                 "x86_64-apple-darwin"))
  (should (equal (dbear-setup--detect-target 'windows-nt "x86_64-w64-mingw32")
                 "x86_64-pc-windows-msvc")))

(ert-deftest dbear-setup-test-archive-and-urls ()
  "Constructs expected archive filenames and GitHub Releases URLs."
  (let ((dbear-setup-github-repo "hwiorn/emacs-dbear"))
    (should (equal (dbear-setup--archive-name "x86_64-unknown-linux-gnu")
                   "dbear-x86_64-unknown-linux-gnu.tar.gz"))
    (should (equal (dbear-setup--archive-name "x86_64-pc-windows-msvc")
                   "dbear-x86_64-pc-windows-msvc.zip"))
    (should (equal (dbear-setup--asset-url "dbear-jdbc.jar" "latest")
                   "https://github.com/hwiorn/emacs-dbear/releases/latest/download/dbear-jdbc.jar"))
    (should (equal (dbear-setup--asset-url "dbear-jdbc.jar" "v0.2.0")
                   "https://github.com/hwiorn/emacs-dbear/releases/download/v0.2.0/dbear-jdbc.jar"))))

(ert-deftest dbear-setup-test-install-flow-mocked ()
  "Calling `dbear-setup' downloads binary archive and JDBC bridge JAR into install dir."
  (let* ((tmp-dir (make-temp-file "dbear-setup-test-" t))
         (dbear-setup-install-dir tmp-dir)
         (downloads nil)
         (extracted nil))
    (unwind-protect
        (cl-letf (((symbol-function 'dbear-setup--download-file)
                   (lambda (url dest)
                     (push (cons url dest) downloads)
                     (make-directory (file-name-directory dest) t)
                     (with-temp-file dest (insert "mock-content"))))
                  ((symbol-function 'dbear-setup--extract-binary)
                   (lambda (archive dest-dir)
                     (setq extracted (cons archive dest-dir))
                     (let ((bin (dbear-setup-binary-path)))
                       (with-temp-file bin (insert "#!/bin/sh\n"))
                       (set-file-modes bin #o755)
                       bin))))
          (let ((res (dbear-setup "v0.1.0" t)))
            (should (equal (plist-get res :version) "v0.1.0"))
            (should (file-executable-p (dbear-setup-binary-path)))
            (should (file-exists-p (dbear-setup-jdbc-jar-path)))
            (should (file-directory-p (dbear-setup-plugins-dir)))
            (should (file-directory-p (dbear-setup-drivers-dir)))
            (should (= (length downloads) 2))
            (should extracted)))
      (delete-directory tmp-dir t))))

(provide 'dbear-setup-test)
;;; dbear-setup-test.el ends here
