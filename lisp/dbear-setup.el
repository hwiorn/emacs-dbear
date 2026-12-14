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
  (let ((bin (expand-file-name (file-name-nondirectory (dbear-setup-binary-path)) dest-dir)))
    (unless (file-exists-p bin)
      (error "Extracted archive %s did not contain expected binary %s" archive bin))
    (when (not (eq system-type 'windows-nt))
      (set-file-modes bin #o755))
    bin))

(defun dbear-setup--version-file ()
  "Return path to the installed version marker file."
  (expand-file-name ".installed-version" (file-name-directory (dbear-setup-jdbc-jar-path))))

(defun dbear-setup--installed-version ()
  "Return the recorded installed release version string, or nil."
  (let ((vf (dbear-setup--version-file)))
    (when (file-exists-p vf)
      (with-temp-buffer
        (insert-file-contents vf)
        (let ((s (string-trim (buffer-string))))
          (unless (string-empty-p s) s))))))

(defun dbear-setup--write-installed-version (ver)
  "Record VER in the installed version marker file."
  (let ((vf (dbear-setup--version-file)))
    (make-directory (file-name-directory vf) t)
    (with-temp-file vf
      (insert (or ver "latest") "\n"))))

(defun dbear-setup--resolve-release-version (ver)
  "Resolve VER (when \"latest\") once to a concrete GitHub release tag.
Uses `curl' redirect resolution first, then Emacs `url-retrieve-synchronously'
against the GitHub Releases API.  Signals an error if \"latest\" cannot be
resolved to a concrete tag so Core and JDBC versions never drift."
  (if (not (string= ver "latest"))
      ver
    (let* ((redirect-url (format "https://github.com/%s/releases/latest" dbear-setup-github-repo))
           (api-url (format "https://api.github.com/repos/%s/releases/latest" dbear-setup-github-repo))
           (resolved
            (or (when (executable-find "curl")
                  (with-temp-buffer
                    (when (zerop (call-process "curl" nil t nil
                                               "-fsSLI" "-o" "/dev/null" "-w" "%{url_effective}" redirect-url))
                      (let ((eff (string-trim (buffer-string))))
                        (when (string-match "/releases/tag/\\([^/?#]+\\)\\'" eff)
                          (match-string 1 eff))))))
                (condition-case nil
                    (let* ((url-request-extra-headers '(("Accept" . "application/vnd.github+json")
                                                        ("User-Agent" . "emacs-dbear")))
                           (buf (url-retrieve-synchronously api-url t t 15)))
                      (when (buffer-live-p buf)
                        (unwind-protect
                            (with-current-buffer buf
                              (goto-char (point-min))
                              (when (re-search-forward "\r?\n\r?\n" nil t)
                                (let* ((json-object-type 'alist)
                                       (data (json-parse-buffer :object-type 'alist))
                                       (tag (alist-get 'tag_name data)))
                                  (when (and (stringp tag) (not (string-empty-p tag)))
                                    tag))))
                          (kill-buffer buf))))
                  (error nil)))))
      (unless (and (stringp resolved)
                   (not (string-empty-p resolved))
                   (not (string= resolved "latest")))
        (error "Failed to resolve latest DBear release tag from %s; pass an explicit version tag (e.g. v0.2.8)"
               dbear-setup-github-repo))
      resolved)))

(defun dbear-setup--pid-alive-p (pid)
  "Return non-nil if OS process PID appears to be running (cross-platform)."
  (when (and (integerp pid) (> pid 0))
    (cond
     ((fboundp 'list-system-processes)
      (let ((procs (ignore-errors (list-system-processes))))
        (if procs
            (and (memq pid procs) t)
          (and (not (eq system-type 'windows-nt))
               (zerop (call-process "kill" nil nil nil "-0" (number-to-string pid)))))))
     ((eq system-type 'windows-nt) nil)
     (t (zerop (call-process "kill" nil nil nil "-0" (number-to-string pid)))))))

(defun dbear-setup--read-lock-meta (lock-dir)
  "Read (PID . OWNER-TOKEN) from LOCK-DIR, or nil if unreadable."
  (let ((owner-file (expand-file-name "owner" lock-dir)))
    (when (file-exists-p owner-file)
      (ignore-errors
        (with-temp-buffer
          (insert-file-contents owner-file)
          (let* ((lines (split-string (string-trim (buffer-string)) "\n" t))
                 (pid (and (car lines) (string-to-number (car lines))))
                 (tok (cadr lines)))
            (cons pid tok)))))))

(defun dbear-setup--lock-stale-p (dir)
  "Return non-nil if lock directory DIR belongs to a dead process or has no owner for >60s."
  (let* ((meta (dbear-setup--read-lock-meta dir))
         (pid (car meta))
         (attrs (file-attributes dir))
         (age (if attrs
                  (float-time (time-subtract (current-time) (file-attribute-modification-time attrs)))
                0)))
    (or (and (integerp pid) (> pid 0) (not (dbear-setup--pid-alive-p pid)))
        (and (or (null pid) (<= pid 0)) (> age 60)))))

(defun dbear-setup--acquire-lock (lock-dir)
  "Acquire exclusive directory LOCK-DIR and return its unique owner token.
Uses an atomic reclaim guard (which itself has owner metadata and stale recovery)
so neither concurrent setups nor crashes mid-reclaim can wedge installation."
  (let ((owner-token (format "%d:%s:%d" (emacs-pid) (format-time-string "%s") (random 1000000000)))
        (reclaim-dir (concat lock-dir ".reclaim"))
        (acquired nil)
        (attempts 0))
    (while (and (not acquired) (< attempts 2))
      (setq attempts (1+ attempts))
      (condition-case nil
          (progn
            (make-directory lock-dir nil)
            (let ((owner-file (expand-file-name "owner" lock-dir)))
              (with-temp-file owner-file
                (insert (format "%d\n%s\n" (emacs-pid) owner-token))))
            (setq acquired owner-token))
        (file-already-exists
         (let* ((meta (dbear-setup--read-lock-meta lock-dir))
                (pid (car meta))
                (tok (cdr meta))
                (attrs (file-attributes lock-dir))
                (inode (and attrs (file-attribute-inode-number attrs)))
                (mtime (and attrs (file-attribute-modification-time attrs))))
           (if (and (dbear-setup--lock-stale-p lock-dir) (< attempts 2))
               (let ((reclaim-acquired nil)
                     (reclaim-attempts 0))
                 (while (and (not reclaim-acquired) (< reclaim-attempts 2))
                   (setq reclaim-attempts (1+ reclaim-attempts))
                   (condition-case nil
                       (progn
                         (make-directory reclaim-dir nil)
                         (with-temp-file (expand-file-name "owner" reclaim-dir)
                           (insert (format "%d\n%s\n" (emacs-pid) owner-token)))
                         (setq reclaim-acquired t))
                     (file-already-exists
                      (if (and (dbear-setup--lock-stale-p reclaim-dir) (< reclaim-attempts 2))
                          (ignore-errors (delete-directory reclaim-dir t))
                        (user-error "Another DBear setup is already in progress (lock: %s)" lock-dir)))))
                 (when reclaim-acquired
                   (unwind-protect
                       (let* ((cur-meta (dbear-setup--read-lock-meta lock-dir))
                              (cur-attrs (file-attributes lock-dir))
                              (cur-inode (and cur-attrs (file-attribute-inode-number cur-attrs)))
                              (cur-mtime (and cur-attrs (file-attribute-modification-time cur-attrs))))
                         ;; Re-verify BOTH stale status AND directory identity (inode+mtime+owner)
                         ;; so two ownerless locks can never be confused.
                         (when (and cur-attrs
                                    (dbear-setup--lock-stale-p lock-dir)
                                    (equal cur-inode inode)
                                    (equal cur-mtime mtime)
                                    (equal (car cur-meta) pid)
                                    (equal (cdr cur-meta) tok))
                           (ignore-errors (delete-directory lock-dir t))))
                     (dbear-setup--release-lock reclaim-dir owner-token))))
             (user-error "Another DBear setup is already in progress (lock: %s)" lock-dir))))))
    acquired))

(defun dbear-setup--release-lock (lock-dir owner-token)
  "Release LOCK-DIR only if it is still owned by OWNER-TOKEN."
  (when (and owner-token (file-directory-p lock-dir))
    (let ((meta (dbear-setup--read-lock-meta lock-dir)))
      (when (equal (cdr meta) owner-token)
        (ignore-errors (delete-directory lock-dir t))))))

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
  (let* ((requested-ver (or version dbear-setup-release-version "latest"))
         (ver (dbear-setup--resolve-release-version requested-ver))
         (bin-path (dbear-setup-binary-path))
         (jar-path (dbear-setup-jdbc-jar-path))
         (ver-file (dbear-setup--version-file))
         (bin-dir (file-name-directory bin-path))
         (jar-dir (file-name-directory jar-path))
         (target (dbear-setup--detect-target))
         (archive (dbear-setup--archive-name target))
         (archive-url (dbear-setup--asset-url archive ver))
         (jar-url (dbear-setup--asset-url "dbear-jdbc.jar" ver))
         (lock-dir (expand-file-name ".setup.lock" jar-dir))
         (lock-acquired nil))
    (make-directory bin-dir t)
    (make-directory jar-dir t)
    (make-directory (dbear-setup-plugins-dir) t)
    (make-directory (dbear-setup-drivers-dir) t)
    ;; Acquire exclusive lock BEFORE checking installation state so concurrent
    ;; setups cannot observe a half-swapped installation and skip updating.
    (setq lock-acquired (dbear-setup--acquire-lock lock-dir))
    (unwind-protect
        (let* ((installed-ver (dbear-setup--installed-version))
               (missing-any (or (not (file-executable-p bin-path))
                                (not (file-exists-p jar-path))))
               (version-mismatch (or (null installed-ver)
                                     (not (equal installed-ver ver))))
               (need-update (or force missing-any version-mismatch)))
          (when need-update
            (let* ((stage-dir (make-temp-file "dbear-setup-stage-" t))
                   (staged-bin nil)
                   (staged-jar nil)
                   (staged-ver (expand-file-name ".installed-version" stage-dir))
                   (bin-bak (make-temp-name (concat bin-path ".bak-")))
                   (jar-bak (make-temp-name (concat jar-path ".bak-")))
                   (ver-bak (make-temp-name (concat ver-file ".bak-")))
                   (backed-up-bin nil)
                   (backed-up-jar nil)
                   (backed-up-ver nil)
                   (swapped-bin nil)
                   (swapped-jar nil)
                   (swapped-ver nil)
                   (completed nil))
              (unwind-protect
                  (progn
                    (let ((tmp-archive (expand-file-name archive stage-dir)))
                      (message "DBear Setup: downloading %s (%s)..." archive ver)
                      (dbear-setup--download-file archive-url tmp-archive)
                      (setq staged-bin (dbear-setup--extract-binary tmp-archive stage-dir)))
                    (let ((tmp-jar (expand-file-name "dbear-jdbc.jar" stage-dir)))
                      (message "DBear Setup: downloading dbear-jdbc.jar (%s)..." ver)
                      (dbear-setup--download-file jar-url tmp-jar)
                      (unless (and (file-exists-p tmp-jar)
                                   (> (file-attribute-size (file-attributes tmp-jar)) 0))
                        (error "Downloaded dbear-jdbc.jar is missing or empty"))
                      (setq staged-jar tmp-jar))
                    (with-temp-file staged-ver
                      (insert ver "\n"))
                    ;; Invalidate version marker BEFORE swapping core/JDBC so a hard kill
                    ;; mid-swap leaves version missing and forces a clean reinstall next run.
                    (when (file-exists-p ver-file)
                      (rename-file ver-file ver-bak t)
                      (setq backed-up-ver t))
                    (when (and staged-bin
                               (not (equal (expand-file-name staged-bin)
                                           (expand-file-name bin-path))))
                      (when (file-exists-p bin-path)
                        (rename-file bin-path bin-bak t)
                        (setq backed-up-bin t))
                      (rename-file staged-bin bin-path t)
                      (setq swapped-bin t))
                    (when (and staged-jar
                               (not (equal (expand-file-name staged-jar)
                                           (expand-file-name jar-path))))
                      (when (file-exists-p jar-path)
                        (rename-file jar-path jar-bak t)
                        (setq backed-up-jar t))
                      (rename-file staged-jar jar-path t)
                      (setq swapped-jar t))
                    (rename-file staged-ver ver-file t)
                    (setq swapped-ver t)
                    (setq completed t)
                    (when (file-exists-p bin-bak) (ignore-errors (delete-file bin-bak)))
                    (when (file-exists-p jar-bak) (ignore-errors (delete-file jar-bak)))
                    (when (file-exists-p ver-bak) (ignore-errors (delete-file ver-bak))))
                ;; Roll back core & JDBC first; restore version marker ONLY if both restored cleanly.
                (unless completed
                  (let ((bin-ok t)
                        (jar-ok t))
                    (when (or swapped-jar backed-up-jar)
                      (condition-case nil
                          (progn
                            (when (and swapped-jar (file-exists-p jar-path))
                              (delete-file jar-path))
                            (when (and backed-up-jar (file-exists-p jar-bak))
                              (rename-file jar-bak jar-path t)))
                        (error (setq jar-ok nil))))
                    (when (or swapped-bin backed-up-bin)
                      (condition-case nil
                          (progn
                            (when (and swapped-bin (file-exists-p bin-path))
                              (delete-file bin-path))
                            (when (and backed-up-bin (file-exists-p bin-bak))
                              (rename-file bin-bak bin-path t)))
                        (error (setq bin-ok nil))))
                    (when (and swapped-ver (file-exists-p ver-file))
                      (ignore-errors (delete-file ver-file)))
                    (when (and bin-ok jar-ok backed-up-ver (file-exists-p ver-bak))
                      (ignore-errors (rename-file ver-bak ver-file t)))))
                (when (file-directory-p stage-dir)
                  (ignore-errors (delete-directory stage-dir t)))))))
      (dbear-setup--release-lock lock-dir lock-acquired))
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
