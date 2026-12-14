;;; dbear-setup.el --- Automatic Release Binary & Bridge Setup for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, tools, install

;; This file is part of DBear.

;;; Commentary:
;;
;; Downloads prebuilt `dbear' core binaries and `dbear-jdbc.jar' from
;; GitHub Releases into `~/.dbear/' so users can install DBear with
;; `M-x dbear-setup' (or automatically on first startup when
;; `dbear-setup-auto-install' is non-nil) without needing Rust/Maven.

;;; Code:

(require 'cl-lib)
(require 'url)

;;; Customization

(defgroup dbear-setup nil
  "Automatic installation settings for DBear release binaries."
  :group 'dbear
  :prefix "dbear-setup-")

(defcustom dbear-setup-github-repo "hwiorn/emacs-dbear"
  "GitHub repository (`owner/repo') hosting DBear Releases."
  :type 'string
  :group 'dbear-setup)

(defcustom dbear-setup-release-version "latest"
  "Release tag to download (e.g. \"latest\" or \"v0.1.0\")."
  :type 'string
  :group 'dbear-setup)

(defcustom dbear-setup-install-dir (expand-file-name "~/.dbear")
  "Base directory where DBear binaries, JDBC bridge, plugins, and drivers live."
  :type 'directory
  :group 'dbear-setup)

(defcustom dbear-setup-auto-install nil
  "When non-nil, automatically run `dbear-setup' if the core binary is missing."
  :type 'boolean
  :group 'dbear-setup)

;;; Path & Target Helpers

(defun dbear-setup-binary-path ()
  "Return the expected path of the installed `dbear' core binary."
  (expand-file-name
   (if (eq system-type 'windows-nt) "bin/dbear.exe" "bin/dbear")
   dbear-setup-install-dir))

(defun dbear-setup-jdbc-jar-path ()
  "Return the expected path of the installed `dbear-jdbc.jar'."
  (expand-file-name "lib/dbear-jdbc.jar" dbear-setup-install-dir))

(defun dbear-setup-plugins-dir ()
  "Return the installed plugins directory."
  (expand-file-name "plugins" dbear-setup-install-dir))

(defun dbear-setup-drivers-dir ()
  "Return the installed JDBC drivers directory."
  (expand-file-name "drivers" dbear-setup-install-dir))

(defun dbear-setup--detect-target (&optional sys-type sys-config)
  "Detect the Rust release target triple for SYS-TYPE and SYS-CONFIG."
  (let ((st (or sys-type system-type))
        (sc (or sys-config system-configuration)))
    (cond
     ((eq st 'gnu/linux)
      (if (string-match-p "\\(x86_64\\|amd64\\)" sc)
          "x86_64-unknown-linux-gnu"
        (user-error "Prebuilt Linux binaries are currently available for x86_64 only (%s); build from source with: cd dbear-core && cargo build --release" sc)))
     ((eq st 'darwin)
      (if (string-match-p "\\(aarch64\\|arm64\\)" sc)
          "aarch64-apple-darwin"
        "x86_64-apple-darwin"))
     ((memq st '(windows-nt cygwin ms-dos))
      "x86_64-pc-windows-msvc")
     (t
      (user-error "Unsupported platform for prebuilt DBear binaries: %s (%s)" st sc)))))

(defun dbear-setup--archive-name (&optional target)
  "Return the release archive filename for TARGET."
  (let ((tgt (or target (dbear-setup--detect-target))))
    (if (string-suffix-p "windows-msvc" tgt)
        (format "dbear-%s.zip" tgt)
      (format "dbear-%s.tar.gz" tgt))))

(defun dbear-setup--asset-url (asset &optional version)
  "Build the GitHub Releases download URL for ASSET and VERSION."
  (let ((ver (or version dbear-setup-release-version "latest")))
    (if (equal ver "latest")
        (format "https://github.com/%s/releases/latest/download/%s"
                dbear-setup-github-repo asset)
      (format "https://github.com/%s/releases/download/%s/%s"
              dbear-setup-github-repo ver asset))))

;;; Download & Extraction

(defun dbear-setup--download-file (url dest)
  "Download URL to DEST, preferring `curl' for reliable redirect handling."
  (make-directory (file-name-directory dest) t)
  (let ((tmp (concat dest ".part")))
    (unwind-protect
        (progn
          (if (executable-find "curl")
              (let ((exit-code (call-process "curl" nil nil nil
                                             "-fSL" "--retry" "2"
                                             "-o" tmp url)))
                (unless (zerop exit-code)
                  (error "curl failed with exit code %d downloading %s" exit-code url)))
            (url-copy-file url tmp t))
          (rename-file tmp dest t))
      (when (file-exists-p tmp)
        (delete-file tmp)))))

(defun dbear-setup--extract-binary (archive dest-dir)
  "Extract the DBear core binary from ARCHIVE into DEST-DIR."
  (make-directory dest-dir t)
  (let ((exit-code
         (if (string-suffix-p ".zip" archive)
             (let ((rc nil))
               (when (and (or (null rc) (not (zerop rc))) (executable-find "unzip"))
                 (setq rc (call-process "unzip" nil nil nil "-o" archive "-d" dest-dir)))
               (when (and (or (null rc) (not (zerop rc))) (executable-find "tar"))
                 (setq rc (call-process "tar" nil nil nil "-xf" archive "-C" dest-dir)))
               (when (and (or (null rc) (not (zerop rc))) (executable-find "powershell"))
                 (setq rc (call-process "powershell" nil nil nil "-NoProfile" "-Command"
                                        (format "Expand-Archive -Force -Path '%s' -DestinationPath '%s'"
                                                (replace-regexp-in-string "'" "''" archive t t)
                                                (replace-regexp-in-string "'" "''" dest-dir t t)))))
               (or rc (error "No zip extractor found (need unzip, tar, or powershell)")))
           (call-process "tar" nil nil nil "-xzf" archive "-C" dest-dir))))
    (unless (zerop exit-code)
      (error "Failed to extract %s (exit code %d)" archive exit-code)))
  (let ((bin (dbear-setup-binary-path)))
    (when (and (file-exists-p bin) (not (eq system-type 'windows-nt)))
      (set-file-modes bin #o755))
    bin))

;;; Public Interactive Commands

;;;###autoload
(defun dbear-setup (&optional version force)
  "Download and install DBear core binary and JDBC bridge from GitHub Releases.
Optional VERSION overrides `dbear-setup-release-version' (default \"latest\").
With prefix argument FORCE, re-download even if files already exist."
  (interactive
   (list (if current-prefix-arg
             (read-string "DBear release version (e.g. latest, v0.1.0): "
                          dbear-setup-release-version)
           dbear-setup-release-version)
         (and current-prefix-arg t)))
  (let* ((ver (or version dbear-setup-release-version "latest"))
         (bin-path (dbear-setup-binary-path))
         (jar-path (dbear-setup-jdbc-jar-path))
         (bin-dir (file-name-directory bin-path))
         (target (dbear-setup--detect-target))
         (archive (dbear-setup--archive-name target))
         (archive-url (dbear-setup--asset-url archive ver))
         (jar-url (dbear-setup--asset-url "dbear-jdbc.jar" ver)))
    (make-directory bin-dir t)
    (make-directory (file-name-directory jar-path) t)
    (make-directory (dbear-setup-plugins-dir) t)
    (make-directory (dbear-setup-drivers-dir) t)
    ;; Download and extract core binary
    (when (or force (not (file-executable-p bin-path)))
      (let ((tmp-archive (expand-file-name archive temporary-file-directory)))
        (unwind-protect
            (progn
              (message "DBear Setup: downloading %s (%s)..." archive ver)
              (dbear-setup--download-file archive-url tmp-archive)
              (dbear-setup--extract-binary tmp-archive bin-dir))
          (when (file-exists-p tmp-archive)
            (delete-file tmp-archive)))))
    ;; Download JDBC bridge JAR
    (when (or force (not (file-exists-p jar-path)))
      (message "DBear Setup: downloading dbear-jdbc.jar (%s)..." ver)
      (dbear-setup--download-file jar-url jar-path))
    (message "DBear Setup complete: binary=%s, bridge=%s" bin-path jar-path)
    (list :binary bin-path :jdbc-jar jar-path :version ver)))

;;;###autoload
(defun dbear-setup-status ()
  "Display installation status of DBear release components."
  (interactive)
  (let* ((bin (dbear-setup-binary-path))
         (jar (dbear-setup-jdbc-jar-path))
         (java (executable-find "java"))
         (plugins-dir (dbear-setup-plugins-dir))
         (plugin-count (if (file-directory-p plugins-dir)
                           (length (directory-files plugins-dir nil "\\.jar\\'"))
                         0)))
    (message "DBear Setup — binary: %s | jdbc-jar: %s | java: %s | plugins: %d"
             (if (file-executable-p bin) "OK" "MISSING")
             (if (file-exists-p jar) "OK" "MISSING")
             (if java "OK" "MISSING")
             plugin-count)))

(provide 'dbear-setup)
;;; dbear-setup.el ends here
