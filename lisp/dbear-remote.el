;;; dbear-remote.el --- DBear Remote Execution Support -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Remote execution support for DBear.
;; Allows running dbear-core + Java bridge on a remote server via SSH.
;;
;; Use cases:
;; - Database only accessible from remote server (firewall/network)
;; - JDK not available locally but present on remote
;; - TRAMP-based remote project development
;;
;; Architecture:
;;   [Emacs] <--SSH stdin/stdout--> [Remote: dbear-core + Java Bridge] <--> [DB]

;;; Code:

(require 'cl-lib)
(require 'tramp)

(declare-function dbear-layout-pop-to-buffer "dbear-layout")

(defgroup dbear-remote nil
  "DBear remote execution settings."
  :group 'dbear
  :prefix "dbear-remote-")

;;; Configuration

(defcustom dbear-remote-host nil
  "Remote host for DBear execution.
Format: user@host or just host (uses current user).
When set, dbear-core runs on this host via SSH instead of locally.
Set to nil for local execution."
  :type '(choice (const :tag "Local execution" nil)
                 (string :tag "Remote host (user@host)"))
  :group 'dbear-remote)

(defcustom dbear-remote-port 22
  "SSH port for remote connection."
  :type 'integer
  :group 'dbear-remote)

(defcustom dbear-remote-jump-hosts nil
  "Ordered list of SSH jump hops (`user@host[:port]') before remote host.
Used with `ssh -J hop1,hop2,...' for multi-hop execution and bootstrap."
  :type '(repeat string)
  :group 'dbear-remote)

(defcustom dbear-remote-identity-file nil
  "SSH identity file (private key) for remote connection.
If nil, uses default SSH key or agent."
  :type '(choice (const :tag "Default" nil)
                 (file :tag "Identity file"))
  :group 'dbear-remote)

(defcustom dbear-remote-dbear-path "~/.dbear"
  "Path to DBear installation on remote host.
Expected structure:
  ~/.dbear/bin/dbear-core
  ~/.dbear/lib/dbear-jdbc.jar
  ~/.dbear/plugins/*.jar (optional)
  ~/.dbear/drivers/ (auto-populated)"
  :type 'directory
  :group 'dbear-remote)

(defcustom dbear-remote-java-home nil
  "JAVA_HOME on remote host.
If nil, uses system default Java."
  :type '(choice (const :tag "System default" nil)
                 (directory :tag "JAVA_HOME path"))
  :group 'dbear-remote)

(defcustom dbear-remote-auto-detect-tramp t
  "Automatically switch to remote mode when in TRAMP buffer.
When non-nil and `default-directory' is a TRAMP path,
DBear will attempt to run on that remote host."
  :type 'boolean
  :group 'dbear-remote)

(defcustom dbear-remote-ssh-options '("-o" "BatchMode=yes"
                                       "-o" "StrictHostKeyChecking=accept-new"
                                       "-o" "ServerAliveInterval=60")
  "Additional SSH options for remote connection."
  :type '(repeat string)
  :group 'dbear-remote)

;;; State

(defvar dbear-remote--current-host nil
  "Currently active remote host, or nil for local.")

(defvar dbear-remote--process nil
  "The SSH process for remote dbear-core.")

(defvar dbear-remote--current-args nil
  "Arguments used for last remote connection, for reconnection.")

(defvar dbear-remote--reconnect-count 0
  "Number of consecutive reconnection attempts.")

(defcustom dbear-remote-max-reconnects 3
  "Maximum number of auto-reconnection attempts."
  :type 'integer
  :group 'dbear-remote)

(defcustom dbear-remote-reconnect-delay 3
  "Delay in seconds between reconnection attempts."
  :type 'number
  :group 'dbear-remote)

;;; Host Detection

(defun dbear-remote--parse-tramp-hop-jumps (hop)
  "Convert a TRAMP HOP string (e.g. \"ssh:bastion|\") into SSH -J jump specs.
Signals a `user-error' if HOP contains a non-SSH or unconvertible hop."
  (when (and (stringp hop) (not (string-empty-p hop)))
    (let ((segments (split-string hop "|" t))
          (jumps nil))
      (dolist (seg segments)
        (if (string-match
             "\\`\\([^:]+\\):\\(?:\\([^@#]+\\)@\\)?\\([^#:]+\\)\\(?:#\\([0-9]+\\)\\)?\\'"
             seg)
            (let ((method (downcase (match-string 1 seg)))
                  (user (match-string 2 seg))
                  (host (match-string 3 seg))
                  (port (match-string 4 seg)))
              (unless (member method '("ssh" "sshx" "scp" "scpx" "rsync"))
                (user-error "Unsupported TRAMP hop `%s' for SSH ProxyJump; configure `dbear-remote-jump-hosts' explicitly"
                            seg))
              (push (concat (if user (concat user "@") "")
                            host
                            (if port (concat ":" port) ""))
                    jumps))
          (user-error "Cannot convert TRAMP hop `%s' to SSH ProxyJump; configure `dbear-remote-jump-hosts' explicitly"
                      seg)))
      (nreverse jumps))))

(defun dbear-remote-detect-target ()
  "Detect canonical remote execution target plist from current context.
Returns nil for local execution, or a plist:
`(:host HOST :port PORT :hop HOP :jumps JUMPS :identity ID :options OPTS)'."
  (cond
   ;; Explicit configuration takes precedence
   (dbear-remote-host
    (list :host dbear-remote-host
          :port (or dbear-remote-port 22)
          :hop nil
          :jumps dbear-remote-jump-hosts
          :identity dbear-remote-identity-file
          :options dbear-remote-ssh-options))
   ;; Auto-detect from TRAMP (preserving user, host, port, and hop chain)
   ((and dbear-remote-auto-detect-tramp
         (tramp-tramp-file-p default-directory))
    (let* ((vec (tramp-dissect-file-name default-directory))
           (user (tramp-file-name-user vec))
           (host (tramp-file-name-host vec))
           (raw-port (tramp-file-name-port vec))
           (port (cond
                  ((integerp raw-port) raw-port)
                  ((and (stringp raw-port) (string-match-p "\\`[0-9]+\\'" raw-port))
                   (string-to-number raw-port))
                  (t (or dbear-remote-port 22))))
           (hop (tramp-file-name-hop vec))
           (hop-jumps (dbear-remote--parse-tramp-hop-jumps hop))
           (all-jumps (append hop-jumps dbear-remote-jump-hosts))
           (host-str (if user (format "%s@%s" user host) host)))
      (list :host host-str
            :port port
            :hop hop
            :jumps all-jumps
            :identity dbear-remote-identity-file
            :options dbear-remote-ssh-options)))
   ;; Local execution
   (t nil)))

(defun dbear-remote-detect-host ()
  "Detect remote host from current context.
Returns host string or nil for local execution."
  (plist-get (dbear-remote-detect-target) :host))

(defun dbear-remote-p ()
  "Return non-nil if DBear should run remotely."
  (not (null (dbear-remote-detect-host))))

(defun dbear-remote-current-host ()
  "Return the current remote host or nil."
  (or dbear-remote--current-host
      (dbear-remote-detect-host)))

;;; SSH Command Building

(defun dbear-remote--ssh-command (host command &optional port jumps)
  "Build SSH command to run COMMAND on HOST using optional PORT and JUMPS."
  (let ((args (list "ssh"))
        (effective-port (or port dbear-remote-port 22))
        (effective-jumps (or jumps dbear-remote-jump-hosts)))
    ;; Add ProxyJump hops if configured or derived from TRAMP
    (when (and effective-jumps (> (length effective-jumps) 0))
      (setq args (append args (list "-J" (string-join effective-jumps ",")))))
    ;; Add port if non-standard
    (unless (= effective-port 22)
      (setq args (append args (list "-p" (number-to-string effective-port)))))
    ;; Add identity file if specified
    (when dbear-remote-identity-file
      (setq args (append args (list "-i" (expand-file-name dbear-remote-identity-file)))))
    ;; Add custom SSH options
    (setq args (append args dbear-remote-ssh-options))
    ;; Add host
    (setq args (append args (list host)))
    ;; Add command
    (setq args (append args (list command)))
    args))

(defun dbear-remote--shell-quote-path (path)
  "Quote remote filesystem PATH safely for POSIX shells, expanding leading `~/'."
  (cond
   ((string= path "~") "\"$HOME\"")
   ((string-prefix-p "~/" path)
    (concat "\"$HOME/\"" (shell-quote-argument (substring path 2))))
   (t (shell-quote-argument path))))

(defun dbear-remote--build-remote-command ()
  "Build the command to run dbear on remote host."
  (let* ((dbear-bin (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/bin/dbear")))
         (dbear-legacy-bin (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/bin/dbear-core")))
         (jdbc-jar (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/lib/dbear-jdbc.jar")))
         (plugins-dir (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/plugins")))
         (drivers-dir (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/drivers")))
         (workspace-file (dbear-remote--workspace-file))
         (env-vars (list (format "DBEAR_JDBC_JAR=%s" jdbc-jar)
                         (format "DBEAR_DRIVER_PATH=%s" drivers-dir)
                         (format "DBEAR_PLUGIN_PATH=%s" plugins-dir)
                         "RUST_LOG=info")))
    (when workspace-file
      (push (format "DBEAR_WORKSPACE_FILE=%s" (shell-quote-argument workspace-file)) env-vars))
    ;; Add JAVA_HOME if specified
    (when dbear-remote-java-home
      (push (format "JAVA_HOME=%s" (shell-quote-argument dbear-remote-java-home)) env-vars)
      (push (format "PATH=%s/bin:$PATH" (shell-quote-argument dbear-remote-java-home)) env-vars))
    ;; Prefer bin/dbear (release archive layout), fallback to bin/dbear-core
    (format "export %s && if [ -x %s ]; then exec %s; else exec %s; fi"
            (mapconcat #'identity env-vars " ")
            dbear-bin dbear-bin dbear-legacy-bin)))

(defun dbear-remote--workspace-file ()
  "Resolve the remote workspace file path.
Returns a remote-local path or nil when unavailable."
  (let* ((explicit (and (boundp 'dbear-workspace-file) dbear-workspace-file))
         (path (or explicit
                   (when (and dbear-remote-auto-detect-tramp
                              (tramp-tramp-file-p default-directory))
                     (let* ((root (or (locate-dominating-file default-directory ".dbear")
                                      (locate-dominating-file default-directory "AGENTS.md")
                                      default-directory))
                            (candidate (expand-file-name ".dbear" root)))
                       candidate)))))
    (cond
     ((and path (file-remote-p path))
      (file-remote-p path 'localname))
     ((and path (not (file-remote-p path)))
      path)
     (t nil))))

;;; Remote Process Management

(defun dbear-remote-start-process ()
  "Start dbear-core on remote host via SSH.
Returns the process object."
  (let* ((host (dbear-remote-detect-host))
         (remote-cmd (dbear-remote--build-remote-command))
         (ssh-args (dbear-remote--ssh-command host remote-cmd))
         (process-connection-type nil))
    (message "DBear: Starting remote process on %s..." host)
    (let ((proc (apply #'start-process
                       "dbear-core-remote"
                       " *dbear-core*"
                       (car ssh-args)
                       (cdr ssh-args))))
      (set-process-coding-system proc 'binary 'binary)
      (setq dbear-remote--current-host host)
      (setq dbear-remote--current-args ssh-args)
      (setq dbear-remote--reconnect-count 0)
      (setq dbear-remote--process proc)
      (message "DBear: Remote process started on %s (pid: %d)"
               host (process-id proc))
      proc)))

(defun dbear-remote-stop-process ()
  "Stop the remote dbear-core process."
  (when (and dbear-remote--process
             (process-live-p dbear-remote--process))
    (delete-process dbear-remote--process))
  (setq dbear-remote--process nil)
  (setq dbear-remote--current-host nil)
  (setq dbear-remote--current-args nil)
  (setq dbear-remote--reconnect-count 0))

(defun dbear-remote-process-live-p ()
  "Return non-nil if remote process is running."
  (and dbear-remote--process
       (process-live-p dbear-remote--process)))

(defun dbear-remote--reconnect ()
  "Attempt to reconnect to the remote host."
  (when (and dbear-remote--current-host
             dbear-remote--current-args
             (< dbear-remote--reconnect-count dbear-remote-max-reconnects))
    (cl-incf dbear-remote--reconnect-count)
    (message "DBear: SSH connection lost. Reconnecting (%d/%d)..."
             dbear-remote--reconnect-count
             dbear-remote-max-reconnects)
    (condition-case err
        (dbear-remote-start-process)
      (error
       (if (< dbear-remote--reconnect-count dbear-remote-max-reconnects)
           (run-with-timer dbear-remote-reconnect-delay nil
                           #'dbear-remote--reconnect)
         (message "DBear: SSH reconnection failed after %d attempts: %s"
                  dbear-remote-max-reconnects err))))))

(defun dbear-remote-process-sentinel (_process event)
  "Sentinel for the remote SSH process.
PROCESS is the SSH process (ignored); EVENT is the event string.
Call this from the core process sentinel when running remotely."
  (when (string-match-p "\\(?:finished\\|exited\\|failed\\|connection broken\\)"
                        event)
    ;; Only auto-reconnect when there is a known host and we are not
    ;; stopping intentionally (dbear-remote--current-host is cleared by
    ;; dbear-remote-stop-process before the sentinel fires on clean shutdown).
    (when dbear-remote--current-host
      (run-with-timer dbear-remote-reconnect-delay nil
                      #'dbear-remote--reconnect))))

;;; Installation

(defun dbear-remote--resolve-target (&optional host)
  "Resolve canonical target plist for HOST, inheriting TRAMP port/jumps when HOST matches."
  (let ((detected (dbear-remote-detect-target)))
    (if (and detected (or (null host) (equal host (plist-get detected :host))))
        detected
      (list :host host
            :port (or dbear-remote-port 22)
            :hop nil
            :jumps dbear-remote-jump-hosts
            :identity dbear-remote-identity-file
            :options dbear-remote-ssh-options))))

(defun dbear-remote--ssh-command-for-target (target command)
  "Build SSH command to run COMMAND on canonical TARGET plist."
  (dbear-remote--ssh-command
   (plist-get target :host)
   command
   (plist-get target :port)
   (plist-get target :jumps)))

(defun dbear-remote-check-installation (host)
  "Check if DBear is installed on HOST.
Returns an alist with installation status."
  (interactive
   (list (read-string "Remote host: " (dbear-remote-detect-host))))
  (let* ((target (dbear-remote--resolve-target host))
         (q-bin (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/bin/dbear")))
         (q-legacy (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/bin/dbear-core")))
         (q-jar (dbear-remote--shell-quote-path (concat dbear-remote-dbear-path "/lib/dbear-jdbc.jar")))
         (check-cmd (format "(test -x %s || test -x %s) && echo 'core:ok' || echo 'core:missing'; \
test -f %s && echo 'jdbc:ok' || echo 'jdbc:missing'; \
java -version 2>&1 | head -1 || echo 'java:missing'"
                            q-bin q-legacy q-jar))
         (ssh-args (dbear-remote--ssh-command-for-target target check-cmd))
         (output (with-temp-buffer
                   (apply #'call-process (car ssh-args) nil t nil (cdr ssh-args))
                   (buffer-string)))
         (result '()))
    (when (string-match "core:\\(ok\\|missing\\)" output)
      (push (cons 'core (equal (match-string 1 output) "ok")) result))
    (when (string-match "jdbc:\\(ok\\|missing\\)" output)
      (push (cons 'jdbc (equal (match-string 1 output) "ok")) result))
    (when (string-match "java version\\|openjdk version" output)
      (push (cons 'java t) result))
    (unless (assq 'java result)
      (push (cons 'java nil) result))
    (when (called-interactively-p 'any)
      (message "DBear installation on %s: core=%s, jdbc=%s, java=%s"
               host
               (if (alist-get 'core result) "OK" "MISSING")
               (if (alist-get 'jdbc result) "OK" "MISSING")
               (if (alist-get 'java result) "OK" "MISSING")))
    result))

(defun dbear-remote-install (host &optional source-dir)
  "Install DBear on remote HOST.
SOURCE-DIR is the local DBear project directory.
Copies dbear-core binary and dbear-jdbc.jar to remote ~/.dbear/."
  (interactive
   (list (read-string "Remote host: " (dbear-remote-detect-host))
         (read-directory-name "Local DBear directory: "
                              (locate-dominating-file default-directory "AGENTS.md"))))
  (let* ((source-dir (or source-dir
                         (locate-dominating-file default-directory "AGENTS.md")
                         (error "Cannot find DBear project directory")))
         (core-binary (let ((cand (expand-file-name "dbear-core/target/release/dbear" source-dir)))
                        (if (file-exists-p cand)
                            cand
                          (expand-file-name "dbear-core/target/release/dbear-core" source-dir))))
         (jdbc-jar (expand-file-name "dbear-jdbc/target/dbear-jdbc-0.3.0.jar" source-dir))
         (target (dbear-remote--resolve-target host))
         (remote-base dbear-remote-dbear-path))
    ;; Verify local files exist
    (unless (file-exists-p core-binary)
      (error "dbear binary not found. Run: cd dbear-core && cargo build --release"))
    (unless (file-exists-p jdbc-jar)
      (error "dbear-jdbc.jar not found. Run: cd dbear-jdbc && mvn package -DskipTests"))
    ;; Create remote directories
    (message "Creating remote directories on %s..." host)
    (let ((mkdir-cmd (format "mkdir -p %s %s %s %s"
                             (dbear-remote--shell-quote-path (concat remote-base "/bin"))
                             (dbear-remote--shell-quote-path (concat remote-base "/lib"))
                             (dbear-remote--shell-quote-path (concat remote-base "/plugins"))
                             (dbear-remote--shell-quote-path (concat remote-base "/drivers")))))
      (with-temp-buffer
        (let ((rc (apply #'call-process "ssh" nil t nil
                         (append (cdr (dbear-remote--ssh-command-for-target target mkdir-cmd))))))
          (unless (and (integerp rc) (zerop rc))
            (error "Failed to create remote directories on %s (exit %s): %s"
                   host rc (string-trim (buffer-string)))))))
    ;; Copy files using scp
    (message "Copying dbear binary to %s..." host)
    (dbear-remote--scp-file core-binary target (format "%s/bin/dbear" remote-base))
    (message "Copying dbear-jdbc.jar to %s..." host)
    (dbear-remote--scp-file jdbc-jar target (format "%s/lib/dbear-jdbc.jar" remote-base))
    ;; Make binary executable
    (let ((chmod-cmd (format "chmod +x %s"
                             (dbear-remote--shell-quote-path (concat remote-base "/bin/dbear")))))
      (with-temp-buffer
        (let ((rc (apply #'call-process "ssh" nil t nil
                         (append (cdr (dbear-remote--ssh-command-for-target target chmod-cmd))))))
          (unless (and (integerp rc) (zerop rc))
            (error "Failed to set executable permission on %s/bin/dbear on %s (exit %s): %s"
                   remote-base host rc (string-trim (buffer-string)))))))
    (message "DBear installed on %s at %s" host remote-base)))

(defun dbear-remote--scp-args (local-path host-or-target remote-path)
  "Build `scp' command arguments for LOCAL-PATH to HOST-OR-TARGET:REMOTE-PATH."
  (let* ((target (if (listp host-or-target)
                     host-or-target
                   (dbear-remote--resolve-target host-or-target)))
         (host (plist-get target :host))
         (port (or (plist-get target :port) dbear-remote-port 22))
         (jumps (plist-get target :jumps))
         (identity (or (plist-get target :identity) dbear-remote-identity-file))
         (options (or (plist-get target :options) dbear-remote-ssh-options))
         (args (list "scp")))
    (unless (= port 22)
      (setq args (append args (list "-P" (number-to-string port)))))
    (when (and jumps (> (length jumps) 0))
      (setq args (append args (list "-o" (format "ProxyJump=%s"
                                                 (mapconcat #'identity jumps ","))))))
    (when identity
      (setq args (append args (list "-i" (expand-file-name identity)))))
    (when options
      (setq args (append args options)))
    (append args (list local-path (format "%s:%s" host remote-path)))))

(defun dbear-remote--scp-file-async (local-path host remote-path &optional callback)
  "Copy LOCAL-PATH to REMOTE-PATH on HOST asynchronously via `start-process'.
Calls CALLBACK with exit status integer on completion."
  (let* ((args (dbear-remote--scp-args local-path host remote-path))
         (buf (get-buffer-create "*dbear-remote-scp*"))
         (proc (apply #'start-process "dbear-remote-scp" buf (car args) (cdr args))))
    (set-process-sentinel
     proc
     (lambda (p _event)
       (when (memq (process-status p) '(exit signal))
         (let ((code (process-exit-status p)))
           (if (zerop code)
               (message "DBear: transferred %s to %s:%s"
                        (file-name-nondirectory local-path) host remote-path)
             (message "DBear: scp failed (exit %d) for %s" code local-path))
           (when callback (funcall callback code))))))
    proc))

(defun dbear-remote--scp-file (local-path host remote-path &optional async-callback)
  "Copy LOCAL-PATH to REMOTE-PATH on HOST using scp.
When ASYNC-CALLBACK is non-nil, transfers asynchronously via `start-process'."
  (if async-callback
      (dbear-remote--scp-file-async local-path host remote-path async-callback)
    (let* ((args (dbear-remote--scp-args local-path host remote-path))
           (exit-code (apply #'call-process (car args) nil nil nil (cdr args))))
      (unless (zerop exit-code)
        (error "scp failed with exit code %d" exit-code)))))

;;; Plugin Installation

(defun dbear-remote-install-plugins (host &optional source-dir)
  "Install DBear plugins on remote HOST.
SOURCE-DIR is the local DBear project directory."
  (interactive
   (list (read-string "Remote host: " (dbear-remote-detect-host))
         (read-directory-name "Local DBear directory: "
                              (locate-dominating-file default-directory "AGENTS.md"))))
  (let* ((source-dir (or source-dir
                         (locate-dominating-file default-directory "AGENTS.md")
                         (error "Cannot find DBear project directory")))
         (plugins-dir (expand-file-name "dbear-plugins" source-dir))
         (remote-plugins (format "%s/plugins" dbear-remote-dbear-path)))
    ;; Find all plugin JARs across dbear-plugins/*/target/
    (let ((plugin-jars nil))
      (when (file-directory-p plugins-dir)
        (dolist (mod-dir (directory-files plugins-dir t "^dbear-"))
          (let ((target-dir (expand-file-name "target" mod-dir)))
            (when (file-directory-p target-dir)
              (dolist (jar (directory-files target-dir t "\\.jar\\'"))
                (let ((name (file-name-nondirectory jar)))
                  (when (and (string-prefix-p "dbear-" name)
                             (not (string-prefix-p "dbear-plugin-api-" name))
                             (not (string-match-p "-\\(sources\\|javadoc\\|tests\\)\\.jar\\'" name)))
                    (push jar plugin-jars))))))))
      (setq plugin-jars (nreverse plugin-jars))
      (if (null plugin-jars)
          (message "No plugin JARs found. Run: cd dbear-plugins && mvn package -DskipTests")
        (message "Installing %d plugins to %s..." (length plugin-jars) host)
        (dolist (jar plugin-jars)
          (let ((jar-name (file-name-nondirectory jar)))
            (message "  Copying %s..." jar-name)
            (dbear-remote--scp-file jar host (format "%s/%s" remote-plugins jar-name))))
        (message "Plugins installed on %s" host)))))

;;; Status

(defun dbear-remote-status ()
  "Display remote execution status."
  (interactive)
  (let ((host (dbear-remote-current-host)))
    (if host
        (let ((status (dbear-remote-check-installation host)))
          (message "DBear Remote: %s\n  Process: %s\n  Installation: core=%s, jdbc=%s, java=%s"
                   host
                   (if (dbear-remote-process-live-p) "running" "stopped")
                   (if (alist-get 'core status) "OK" "MISSING")
                   (if (alist-get 'jdbc status) "OK" "MISSING")
                   (if (alist-get 'java status) "OK" "MISSING")))
      (message "DBear Remote: disabled (local execution)"))))

;;; Integration with dbear-core

(defun dbear-remote-get-process-args ()
  "Get process arguments for starting dbear-core.
Returns (PROGRAM . ARGS) for local or remote execution."
  (let ((target (dbear-remote-detect-target)))
    (if target
        (let* ((host (plist-get target :host))
               (port (plist-get target :port))
               (jumps (plist-get target :jumps))
               (remote-cmd (dbear-remote--build-remote-command))
               (ssh-args (dbear-remote--ssh-command host remote-cmd port jumps)))
          (cons (car ssh-args) (cdr ssh-args)))
      ;; Local execution - return nil to use default behavior
      nil)))

;;; Multi-Hop SSH ProxyJump & Final-Server Auto-Bootstrap

(defcustom dbear-remote-release-repo "hwiorn/emacs-dbear"
  "GitHub repo (`owner/repo') used when bootstrapping DBear on remote hosts."
  :type 'string
  :group 'dbear-remote)

(defun dbear-remote--build-hop-ssh-args (target-host &optional jump-hosts port identity-file)
  "Build SSH argument list to reach TARGET-HOST via optional JUMP-HOSTS chain.
When JUMP-HOSTS is the symbol `none', omit `-J' without falling back to
`dbear-remote-jump-hosts'."
  (let ((jumps (cond
                ((eq jump-hosts 'none) nil)
                ((null jump-hosts) dbear-remote-jump-hosts)
                (t jump-hosts)))
        (p (or port dbear-remote-port 22))
        (id (or identity-file dbear-remote-identity-file))
        (args (copy-sequence dbear-remote-ssh-options)))
    (when (and jumps (> (length jumps) 0))
      (setq args (append args (list "-J" (string-join jumps ",")))))
    (when (and p (/= p 22))
      (setq args (append args (list "-p" (number-to-string p)))))
    (when (and id (not (string-empty-p id)))
      (setq args (append args (list "-i" (expand-file-name id)))))
    (append args (list target-host))))

(defun dbear-remote--build-bootstrap-script (&optional version install-dir repo plugins)
  "Build POSIX shell script to install DBear modules on a remote server.
Detects remote OS/arch, downloads prebuilt `dbear' binary and `dbear-jdbc.jar'
from GitHub Releases into INSTALL-DIR (default `~/.dbear').
Optional PLUGINS is a list of plugin slugs (e.g. `(\"postgresql\" \"mongodb\")')."
  (let* ((ver (or version "latest"))
         (dir (or install-dir dbear-remote-dbear-path "~/.dbear"))
         (gh (or repo dbear-remote-release-repo "hwiorn/emacs-dbear"))
         (base-url (if (equal ver "latest")
                       (format "https://github.com/%s/releases/latest/download" gh)
                     (format "https://github.com/%s/releases/download/%s" gh ver)))
         (plugin-cmds
          (mapconcat
           (lambda (slug)
             (format "curl -fSL \"$BASE/dbear-plugin-%s.jar\" -o \"$DIR/plugins/dbear-plugin-%s.jar\" && "
                     slug slug))
           plugins "")))
    (concat
     "set -eu; "
     (format "DIR=%s; " (dbear-remote--shell-quote-path dir))
     "mkdir -p \"$DIR/bin\" \"$DIR/lib\" \"$DIR/plugins\" \"$DIR/drivers\"; "
     "OS=$(uname -s); ARCH=$(uname -m); "
     "if [ \"$OS\" = \"Darwin\" ]; then "
     "  if [ \"$ARCH\" = \"arm64\" ] || [ \"$ARCH\" = \"aarch64\" ]; then TGT=aarch64-apple-darwin; else TGT=x86_64-apple-darwin; fi; "
     "elif [ \"$OS\" = \"Linux\" ]; then "
     "  if [ \"$ARCH\" = \"aarch64\" ] || [ \"$ARCH\" = \"arm64\" ]; then TGT=aarch64-unknown-linux-gnu; "
     "  elif [ \"$ARCH\" = \"x86_64\" ] || [ \"$ARCH\" = \"amd64\" ]; then TGT=x86_64-unknown-linux-gnu; "
     "  else echo \"Unsupported Linux architecture: $ARCH\" >&2; exit 1; fi; "
     "else echo \"Unsupported OS: $OS\" >&2; exit 1; fi; "
     (format "BASE=%s; " base-url)
     "curl -fSL \"$BASE/dbear-$TGT.tar.gz\" -o /tmp/dbear-core.tar.gz && "
     "tar -xzf /tmp/dbear-core.tar.gz -C \"$DIR/bin\" && rm -f /tmp/dbear-core.tar.gz && "
     "chmod +x \"$DIR/bin/dbear\" && "
     "curl -fSL \"$BASE/dbear-jdbc.jar\" -o \"$DIR/lib/dbear-jdbc.jar\" && "
     plugin-cmds
     "echo \"DBear remote bootstrap OK: $DIR/bin/dbear ($TGT)\"")))

;;;###autoload
(defun dbear-remote-bootstrap (target-host &optional jump-hosts version)
  "Install DBear binary and JDBC bridge on final SSH server TARGET-HOST.
Optional JUMP-HOSTS is a list of intermediate bastion hops (`-J')."
  (interactive
   (list (read-string "Final remote server (user@host): " (or dbear-remote-host ""))
         (let ((j (string-trim
                   (read-string "SSH jump hops (comma-separated, empty for direct): "
                                (string-join (or dbear-remote-jump-hosts nil) ",")))))
           (if (string-empty-p j)
               'none
             (split-string j "," t "[ \t]+")))
         (read-string "Release version (latest or v0.1.0): " "latest")))
  (let* ((effective-jumps (cond
                           ((eq jump-hosts 'none) nil)
                           ((null jump-hosts) dbear-remote-jump-hosts)
                           (t jump-hosts)))
         (ssh-args (dbear-remote--build-hop-ssh-args target-host (or effective-jumps 'none)))
         (script (dbear-remote--build-bootstrap-script version))
         (buf (get-buffer-create "*DBear Remote Bootstrap*")))
    (setq dbear-remote-host target-host
          dbear-remote-jump-hosts effective-jumps)
    (with-current-buffer buf
      (erase-buffer)
      (insert (format "Bootstrapping DBear on %s%s...\n\n"
                      target-host
                      (if effective-jumps (format " via %s" (string-join effective-jumps " -> ")) ""))))
    (apply #'start-process "dbear-remote-bootstrap" buf "ssh"
           (append ssh-args (list script)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(provide 'dbear-remote)
;;; dbear-remote.el ends here
