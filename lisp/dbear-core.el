;;; dbear-core.el --- DBear Core IPC Layer -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Msgpack-based IPC with Rust backend.
;; Protocol: 4-byte length (little-endian) + msgpack data

;;; Code:

(require 'cl-lib)
(require 'bindat)

(declare-function dbear-remote-process-sentinel "dbear-remote")
(declare-function dbear-remote-stop-process "dbear-remote")

(defgroup dbear-core nil
  "DBear core IPC settings."
  :group 'dbear
  :prefix "dbear-core-")

(defcustom dbear-core-binary-path nil
  "Path to the dbear-core binary.
If nil, searches in `exec-path' and the package directory."
  :type '(choice (const :tag "Auto-detect" nil)
                 (file :tag "Path"))
  :group 'dbear-core)

(defcustom dbear-core-log-level "info"
  "Log level for the Rust backend."
  :type '(choice (const "trace")
                 (const "debug")
                 (const "info")
                 (const "warn")
                 (const "error"))
  :group 'dbear-core)

(defcustom dbear-core-request-timeout 30
  "Timeout in seconds for IPC requests."
  :type 'integer
  :group 'dbear-core)

(defcustom dbear-core-max-message-size (* 64 1024 1024)
  "Maximum IPC message size in bytes (default 64MB).
Messages exceeding this limit are rejected to prevent DoS from corrupted
streams."
  :type 'integer
  :group 'dbear-core)

(declare-function dbear-network-path-to-properties "dbear-eieio" (path))
(declare-function dbear-ssh-config-to-properties "dbear-eieio" (ssh-config))

(defcustom dbear-core-dbeaver-plugins-path nil
  "Path to DBeaver plugins directory for loading driver definitions.
If nil, searches in the project's references/dbeaver/plugins directory."
  :type '(choice (const :tag "Auto-detect" nil)
                 (directory :tag "Path"))
  :group 'dbear-core)

(defcustom dbear-core-auto-restart t
  "Whether to automatically restart dbear-core after unexpected termination."
  :type 'boolean
  :group 'dbear-core)

(defcustom dbear-core-auto-restart-delay 2
  "Delay in seconds before auto-restarting dbear-core."
  :type 'number
  :group 'dbear-core)

(defvar dbear-core--process nil)
(defvar dbear-core--request-id 0)
(defvar dbear-core--pending-requests (make-hash-table :test 'equal))
(defvar dbear-core--chunked-responses (make-hash-table :test 'equal))
(defvar dbear-core--request-timers (make-hash-table :test 'equal)
  "Timeout timers for pending async requests.")
(defvar dbear-core--response-buffer nil)
(defvar dbear-core--expected-length nil)
(defvar dbear-core--started-hook nil)
(defvar dbear-core--stopped-hook nil)
(defvar dbear-core--stopping nil
  "Non-nil when user explicitly stops the core.")
(defvar dbear-core--restart-count 0
  "Number of consecutive auto-restarts.")
(defvar dbear-core--max-restarts 3
  "Maximum consecutive auto-restarts before giving up.")

;;; Msgpack encoding/decoding

(defun dbear-core--alistp (obj)
  "Return t if OBJ is an alist (list of cons cells with symbol/string keys)."
  (and (listp obj)
       (consp obj)
       (cl-every (lambda (x)
                   (and (consp x)
                        (or (symbolp (car x)) (stringp (car x)))
                        ;; cdr can be any atom (including nil) but not a proper list
                        (or (atom (cdr x))
                            ;; Allow nested alists
                            (dbear-core--alistp (cdr x)))))
                 obj)))

(defun dbear-core--msgpack-encode (obj)
  "Encode OBJ to msgpack bytes."
  (cond
   ((null obj) (unibyte-string #xc0))
   ((eq obj t) (unibyte-string #xc3))
   ((eq obj :false) (unibyte-string #xc2))
   ((integerp obj) (dbear-core--msgpack-encode-int obj))
   ((floatp obj) (dbear-core--msgpack-encode-float obj))
   ((stringp obj) (dbear-core--msgpack-encode-string obj))
   ((vectorp obj) (dbear-core--msgpack-encode-array obj))
   ((hash-table-p obj)
    (let (entries)
      (maphash (lambda (k v) (push (cons k v) entries)) obj)
      (dbear-core--msgpack-encode-map (nreverse entries))))
   ((dbear-core--alistp obj) (dbear-core--msgpack-encode-map obj))
   ((listp obj) (dbear-core--msgpack-encode-array (vconcat obj)))
   (t (error "Cannot encode type: %S" (type-of obj)))))

(defun dbear-core--msgpack-encode-int (n)
  "Encode integer N."
  (cond
   ((and (>= n 0) (< n 128))
    (unibyte-string n))
   ((and (>= n -32) (< n 0))
    (unibyte-string (logand n #xff)))
   ((and (>= n 0) (< n 256))
    (unibyte-string #xcc n))
   ((and (>= n 0) (< n 65536))
    (unibyte-string #xcd (ash n -8) (logand n #xff)))
   ((and (>= n 0) (< n #x100000000))
    (unibyte-string #xce
                    (logand (ash n -24) #xff)
                    (logand (ash n -16) #xff)
                    (logand (ash n -8) #xff)
                    (logand n #xff)))
   ((and (>= n -128) (< n 0))
    (unibyte-string #xd0 (logand n #xff)))
   ((and (>= n -32768) (< n 0))
    (unibyte-string #xd1 (logand (ash n -8) #xff) (logand n #xff)))
   ((and (>= n -2147483648) (< n 0))
    (unibyte-string #xd2
                    (logand (ash n -24) #xff)
                    (logand (ash n -16) #xff)
                    (logand (ash n -8) #xff)
                    (logand n #xff)))
   ((and (>= n -9223372036854775808) (<= n 9223372036854775807))
    (unibyte-string #xd3
                    (logand (ash n -56) #xff)
                    (logand (ash n -48) #xff)
                    (logand (ash n -40) #xff)
                    (logand (ash n -32) #xff)
                    (logand (ash n -24) #xff)
                    (logand (ash n -16) #xff)
                    (logand (ash n -8) #xff)
                    (logand n #xff)))
   ((and (>= n 0) (<= n 18446744073709551615))
    (unibyte-string #xcf
                    (logand (ash n -56) #xff)
                    (logand (ash n -48) #xff)
                    (logand (ash n -40) #xff)
                    (logand (ash n -32) #xff)
                    (logand (ash n -24) #xff)
                    (logand (ash n -16) #xff)
                    (logand (ash n -8) #xff)
                    (logand n #xff)))
   (t (error "Integer out of range: %d" n))))

(defun dbear-core--msgpack-encode-float (f)
  "Encode float F as IEEE 754 binary64 big-endian MessagePack float64 (0xcb + 8 bytes)."
  (let* ((val (float f))
         (sign (if (or (< val 0.0)
                       (and (= val 0.0) (< (copysign 1.0 val) 0.0)))
                   1 0))
         (bits
          (cond
           ((isnan val)
            #x7ff8000000000000)
           ((= (abs val) 1.0e+INF)
            (logior (ash sign 63) #x7ff0000000000000))
           ((= val 0.0)
            (ash sign 63))
           (t
            (let* ((abs-val (abs val))
                   (fr (frexp abs-val))
                   (sig (car fr))
                   (exp (cdr fr))
                   (biased (+ exp 1022)))
              (if (<= biased 0)
                  ;; Subnormal number
                  (let ((mant (round (ldexp abs-val 1074))))
                    (logior (ash sign 63) (logand mant #xfffffffffffff)))
                (let ((mant (round (* (- (* sig 2.0) 1.0) (float (ash 1 52))))))
                  (when (>= mant (ash 1 52))
                    (setq mant 0
                          biased (1+ biased)))
                  (if (>= biased #x7ff)
                      (logior (ash sign 63) #x7ff0000000000000)
                    (logior (ash sign 63)
                            (ash biased 52)
                            (logand mant #xfffffffffffff))))))))))
    (unibyte-string
     #xcb
     (logand (ash bits -56) #xff)
     (logand (ash bits -48) #xff)
     (logand (ash bits -40) #xff)
     (logand (ash bits -32) #xff)
     (logand (ash bits -24) #xff)
     (logand (ash bits -16) #xff)
     (logand (ash bits -8) #xff)
     (logand bits #xff))))

(defun dbear-core--msgpack-encode-string (s)
  "Encode string S."
  (let* ((bytes (encode-coding-string s 'utf-8-unix))
         (len (length bytes)))
    (cond
     ((< len 32)
      (concat (unibyte-string (logior #xa0 len)) bytes))
     ((< len 256)
      (concat (unibyte-string #xd9 len) bytes))
     ((< len 65536)
      (concat (unibyte-string #xda (ash len -8) (logand len #xff)) bytes))
     (t
      (concat (unibyte-string #xdb
                              (logand (ash len -24) #xff)
                              (logand (ash len -16) #xff)
                              (logand (ash len -8) #xff)
                              (logand len #xff))
              bytes)))))

(defun dbear-core--msgpack-encode-array (arr)
  "Encode array ARR."
  (let* ((len (length arr))
         (header (cond
                  ((< len 16) (unibyte-string (logior #x90 len)))
                  ((< len 65536) (unibyte-string #xdc (ash len -8) (logand len #xff)))
                  (t (unibyte-string #xdd
                                     (logand (ash len -24) #xff)
                                     (logand (ash len -16) #xff)
                                     (logand (ash len -8) #xff)
                                     (logand len #xff))))))
    (apply #'concat header
           (mapcar #'dbear-core--msgpack-encode (append arr nil)))))

(defun dbear-core--msgpack-encode-map (alist)
  "Encode alist as msgpack map.
ALIST should be a proper alist like ((key1 . val1) (key2 . val2))."
  (let* ((len (length alist))
         (header (cond
                  ((< len 16) (unibyte-string (logior #x80 len)))
                  ((< len 65536) (unibyte-string #xde (ash len -8) (logand len #xff)))
                  (t (unibyte-string #xdf
                                     (logand (ash len -24) #xff)
                                     (logand (ash len -16) #xff)
                                     (logand (ash len -8) #xff)
                                     (logand len #xff))))))
    (apply #'concat header
           (cl-loop for pair in alist
                    for k = (car pair)
                    for v = (cdr pair)
                    collect (dbear-core--msgpack-encode
                             (cond
                              ((keywordp k) (substring (symbol-name k) 1))
                              ((symbolp k) (symbol-name k))
                              ((stringp k) k)
                              (t (format "%s" k))))
                    collect (dbear-core--msgpack-encode v)))))

(defvar dbear-core--msgpack-max-depth 128
  "Maximum nesting depth for msgpack decode to prevent stack overflow.")

(defvar dbear-core--msgpack-depth 0
  "Current recursion depth during msgpack decoding.")

(defun dbear-core--msgpack-decode (bytes)
  "Decode msgpack BYTES to Lisp object. Returns (value . remaining-bytes)."
  (when (= (length bytes) 0)
    (error "Empty msgpack data"))
  (when (> dbear-core--msgpack-depth dbear-core--msgpack-max-depth)
    (error "Msgpack nesting depth exceeded %d" dbear-core--msgpack-max-depth))
  (let ((dbear-core--msgpack-depth (1+ dbear-core--msgpack-depth))
        (byte (aref bytes 0))
        (rest (substring bytes 1)))
    (cond
     ((= byte #xc0) (cons nil rest))
     ((= byte #xc2) (cons :false rest))
     ((= byte #xc3) (cons t rest))
     ((< byte #x80) (cons byte rest))
     ((>= byte #xe0) (cons (- byte 256) rest))
     ((and (>= byte #x80) (< byte #x90))
      (dbear-core--msgpack-decode-map (logand byte #x0f) rest))
     ((and (>= byte #x90) (< byte #xa0))
      (dbear-core--msgpack-decode-array (logand byte #x0f) rest))
     ((and (>= byte #xa0) (< byte #xc0))
      (dbear-core--msgpack-decode-string (logand byte #x1f) rest))
     ((= byte #xc4) (dbear-core--msgpack-decode-bin 1 rest))
     ((= byte #xc5) (dbear-core--msgpack-decode-bin 2 rest))
     ((= byte #xc6) (dbear-core--msgpack-decode-bin 4 rest))
     ((= byte #xcc) (cons (aref rest 0) (substring rest 1)))
     ((= byte #xcd) (cons (logior (ash (aref rest 0) 8) (aref rest 1))
                          (substring rest 2)))
     ((= byte #xce) (cons (logior (ash (aref rest 0) 24)
                                  (ash (aref rest 1) 16)
                                  (ash (aref rest 2) 8)
                                  (aref rest 3))
                          (substring rest 4)))
     ((= byte #xd0) (let ((v (aref rest 0)))
                      (cons (if (>= v 128) (- v 256) v) (substring rest 1))))
     ((= byte #xd1) (let ((v (logior (ash (aref rest 0) 8) (aref rest 1))))
                      (cons (if (>= v 32768) (- v 65536) v) (substring rest 2))))
     ;; int32 signed (0xd2)
     ((= byte #xd2) (let ((v (logior (ash (aref rest 0) 24)
                                     (ash (aref rest 1) 16)
                                     (ash (aref rest 2) 8)
                                     (aref rest 3))))
                      (cons (if (>= v #x80000000) (- v #x100000000) v)
                            (substring rest 4))))
     ;; int64 signed (0xd3)
     ((= byte #xd3) (cons (dbear-core--msgpack-decode-int64
                            (substring rest 0 8))
                          (substring rest 8)))
     ;; uint64 (0xcf)
     ((= byte #xcf) (cons (dbear-core--msgpack-decode-uint64
                            (substring rest 0 8))
                          (substring rest 8)))
     ;; float64 (0xcb)
     ((= byte #xcb) (let ((bytes (substring rest 0 8)))
                      (cons (dbear-core--msgpack-decode-float64 bytes)
                            (substring rest 8))))
     ;; float32 (0xca)
     ((= byte #xca) (let ((bytes (substring rest 0 4)))
                      (cons (dbear-core--msgpack-decode-float32 bytes)
                            (substring rest 4))))
     ((= byte #xd9) (dbear-core--msgpack-decode-string (aref rest 0) (substring rest 1)))
     ((= byte #xda) (dbear-core--msgpack-decode-string
                     (logior (ash (aref rest 0) 8) (aref rest 1))
                     (substring rest 2)))
     ((= byte #xdb) (dbear-core--msgpack-decode-string
                     (logior (ash (aref rest 0) 24)
                             (ash (aref rest 1) 16)
                             (ash (aref rest 2) 8)
                             (aref rest 3))
                     (substring rest 4)))
     ((= byte #xdc) (dbear-core--msgpack-decode-array
                     (logior (ash (aref rest 0) 8) (aref rest 1))
                     (substring rest 2)))
     ((= byte #xdd) (dbear-core--msgpack-decode-array
                     (logior (ash (aref rest 0) 24)
                             (ash (aref rest 1) 16)
                             (ash (aref rest 2) 8)
                             (aref rest 3))
                     (substring rest 4)))
     ((= byte #xde) (dbear-core--msgpack-decode-map
                     (logior (ash (aref rest 0) 8) (aref rest 1))
                     (substring rest 2)))
     ((= byte #xdf) (dbear-core--msgpack-decode-map
                     (logior (ash (aref rest 0) 24)
                             (ash (aref rest 1) 16)
                             (ash (aref rest 2) 8)
                             (aref rest 3))
                     (substring rest 4)))
     (t (error "Unknown msgpack byte: %x" byte)))))

(defun dbear-core--msgpack-decode-float64 (bytes)
  "Decode 8 big-endian BYTES as an IEEE 754 double-precision float."
  (let* ((b0 (aref bytes 0))
         (b1 (aref bytes 1))
         (b2 (aref bytes 2))
         (b3 (aref bytes 3))
         (b4 (aref bytes 4))
         (b5 (aref bytes 5))
         (b6 (aref bytes 6))
         (b7 (aref bytes 7))
         (sign (if (/= (logand b0 #x80) 0) -1.0 1.0))
         (exp (logior (ash (logand b0 #x7f) 4)
                      (ash b1 -4)))
         (mant (logior (ash (logand b1 #x0f) 48)
                       (ash b2 40)
                       (ash b3 32)
                       (ash b4 24)
                       (ash b5 16)
                       (ash b6 8)
                       b7)))
    (cond
     ((= exp #x7ff)
      (if (= mant 0) (* sign 1.0e+INF) 0.0e+NaN))
     ((= exp 0)
      (if (= mant 0)
          (* sign 0.0)
        (* sign (ldexp (float mant) -1074))))
     (t
      (* sign (ldexp (+ 1.0 (ldexp (float mant) -52)) (- exp 1023)))))))

(defun dbear-core--msgpack-decode-float32 (bytes)
  "Decode 4 BYTES as IEEE 754 single-precision float."
  (let ((bits (logior (ash (aref bytes 0) 24)
                      (ash (aref bytes 1) 16)
                      (ash (aref bytes 2) 8)
                      (aref bytes 3))))
    (let* ((sign (if (zerop (logand bits #x80000000)) 1.0 -1.0))
           (exp (logand (ash bits -23) #xff))
           (frac (logand bits #x7fffff)))
      (cond
       ((= exp 0) (if (= frac 0) (* sign 0.0)
                    (* sign (ldexp (/ (float frac) #x800000) -126))))
       ((= exp #xff) (if (= frac 0) (* sign 1.0e+INF) 0.0e+NaN))
       (t (* sign (ldexp (+ 1.0 (/ (float frac) #x800000)) (- exp 127))))))))

(defun dbear-core--msgpack-decode-int64 (bytes)
  "Decode 8 BYTES as signed 64-bit integer.
Returns an Emacs integer or float for values outside fixnum range."
  (let ((hi (logior (ash (aref bytes 0) 24)
                    (ash (aref bytes 1) 16)
                    (ash (aref bytes 2) 8)
                    (aref bytes 3)))
        (lo (logior (ash (aref bytes 4) 24)
                    (ash (aref bytes 5) 16)
                    (ash (aref bytes 6) 8)
                    (aref bytes 7))))
    (let ((val (+ (* hi (expt 2 32)) lo)))
      (if (>= (aref bytes 0) #x80)
          (- val (expt 2 64))
        val))))

(defun dbear-core--msgpack-decode-uint64 (bytes)
  "Decode 8 BYTES as unsigned 64-bit integer.
Returns an Emacs integer or float for values outside fixnum range."
  (let ((hi (logior (ash (aref bytes 0) 24)
                    (ash (aref bytes 1) 16)
                    (ash (aref bytes 2) 8)
                    (aref bytes 3)))
        (lo (logior (ash (aref bytes 4) 24)
                    (ash (aref bytes 5) 16)
                    (ash (aref bytes 6) 8)
                    (aref bytes 7))))
    (+ (* hi (expt 2 32)) lo)))

(defun dbear-core--msgpack-decode-string (len bytes)
  "Decode string of LEN from BYTES."
  (cons (decode-coding-string (substring bytes 0 len) 'utf-8-unix)
        (substring bytes len)))

(defun dbear-core--msgpack-decode-bin (size-bytes bytes)
  "Decode binary with SIZE-BYTES length prefix from BYTES."
  (let ((len (cl-case size-bytes
               (1 (aref bytes 0))
               (2 (logior (ash (aref bytes 0) 8) (aref bytes 1)))
               (4 (logior (ash (aref bytes 0) 24)
                          (ash (aref bytes 1) 16)
                          (ash (aref bytes 2) 8)
                          (aref bytes 3))))))
    (cons (substring bytes size-bytes (+ size-bytes len))
          (substring bytes (+ size-bytes len)))))

(defun dbear-core--proper-list-p (obj)
  "Return non-nil if OBJ is a proper list."
  (while (consp obj)
    (setq obj (cdr obj)))
  (null obj))

(defun dbear-core--normalize-response (response)
  "Normalize RESPONSE into a proper alist when possible."
  (if (and (consp response) (not (dbear-core--proper-list-p response)))
      (list response)
    response))

(defun dbear-core--safe-alist-get (key response)
  "Safely read KEY from RESPONSE." 
  (condition-case nil
      (alist-get key response)
    (wrong-type-argument
     (when (consp response)
       (alist-get key (list response))))))

(defun dbear-core--msgpack-decode-key (key)
  "Normalize msgpack map KEY into a symbol." 
  (cond
   ((keywordp key) key)
   ((symbolp key) key)
   ((stringp key) (intern key))
   (t (intern (format "%s" key)))))

(defun dbear-core--msgpack-decode-array (len bytes)
  "Decode array of LEN elements from BYTES."
  (let ((result nil)
        (remaining bytes))
    (dotimes (_ len)
      (let ((decoded (dbear-core--msgpack-decode remaining)))
        (push (car decoded) result)
        (setq remaining (cdr decoded))))
    (cons (nreverse result) remaining)))

(defun dbear-core--msgpack-decode-map (len bytes)
  "Decode map of LEN pairs from BYTES."
  (let ((result nil)
        (remaining bytes))
    (dotimes (_ len)
      (let* ((key-decoded (dbear-core--msgpack-decode remaining))
             (val-decoded (dbear-core--msgpack-decode (cdr key-decoded))))
        (push (cons (dbear-core--msgpack-decode-key (car key-decoded))
                    (car val-decoded))
              result)
        (setq remaining (cdr val-decoded))))
    (cons (nreverse result) remaining)))

;;; Process Management

(defun dbear-core--setup-install-dir ()
  "Return the configured DBear install directory (respecting `dbear-setup-install-dir')."
  (require 'dbear-setup nil t)
  (expand-file-name (or (bound-and-true-p dbear-setup-install-dir) "~/.dbear")))

(defun dbear-core--find-binary ()
  "Find the dbear-core binary.
Prefers explicit `dbear-core-binary-path', then the version-matched install
directory pair (`<install-dir>/bin/dbear'), before falling back to PATH or
the local build tree."
  (or dbear-core-binary-path
      (let* ((install-dir (dbear-core--setup-install-dir))
             (installed (expand-file-name
                         (if (eq system-type 'windows-nt)
                             "bin/dbear.exe"
                           "bin/dbear")
                         install-dir))
             (jar-file (expand-file-name "lib/dbear-jdbc.jar" install-dir))
             (ver-file (expand-file-name "lib/.installed-version" install-dir)))
        (when (file-executable-p installed)
          (if (and (file-exists-p jar-file) (file-exists-p ver-file))
              installed
            (user-error "Incomplete DBear installation in %s (missing dbear-jdbc.jar or .installed-version); run M-x dbear-setup to repair"
                        install-dir))))
      (executable-find "dbear")
      (let* ((lib (locate-library "dbear-core"))
             (pkg-dir (file-name-directory (or lib load-file-name ".")))
             (exe (if (eq system-type 'windows-nt) "dbear.exe" "dbear")))
        (cl-some (lambda (rel)
                   (let ((path (expand-file-name rel pkg-dir)))
                     (when (file-executable-p path) path)))
                 (list (concat "../dbear-core/target/release/" exe)
                       (concat "../dbear-core/target/debug/" exe)
                       (concat "../target/release/" exe)
                       (concat "../target/debug/" exe))))))

(defcustom dbear-workspace-file nil
  "Path to the DBear workspace file (.dbear)."
  :type '(choice (const :tag "Auto" nil)
                 (file :must-match nil))
  :group 'dbear)

(defun dbear-core--workspace-file ()
  "Resolve the .dbear workspace file path."
  (or dbear-workspace-file
      (let* ((root (or (locate-dominating-file default-directory ".dbear")
                       (locate-dominating-file default-directory "AGENTS.md")
                       default-directory))
             (candidate (expand-file-name ".dbear" root)))
        (if (and (file-exists-p candidate) (not (file-directory-p candidate)))
            candidate
          (let* ((data-home (or (getenv "XDG_DATA_HOME")
                                (expand-file-name "~/.local/share")))
                 (config-home (or (getenv "XDG_CONFIG_HOME")
                                  (expand-file-name "~/.config")))
                 (data-workspace (expand-file-name "dbear/workspaces/default.dbear" data-home))
                 (config-workspace (expand-file-name "dbear/workspaces/default.dbear" config-home)))
            (if (file-exists-p data-workspace)
                data-workspace
              config-workspace))))))

(defun dbear-core-running-p ()
  "Return non-nil if the dbear-core process is running."
  (and dbear-core--process (process-live-p dbear-core--process)))

(defun dbear-core-start ()
  "Start the dbear-core process.
If `dbear-remote' is loaded and remote execution is configured,
starts dbear-core on the remote host via SSH."
  (interactive)
  (when (dbear-core-running-p)
    (user-error "DBear core is already running"))
  ;; Check for remote execution
  (let ((remote-args (and (featurep 'dbear-remote)
                          (fboundp 'dbear-remote-get-process-args)
                          (dbear-remote-get-process-args))))
    (if remote-args
        ;; Remote execution via SSH
        (dbear-core--start-remote remote-args)
      ;; Local execution
      (dbear-core--start-local))))

(defun dbear-core--reset-state ()
  "Reset IPC state for a fresh process start."
  (setq dbear-core--response-buffer nil)
  (setq dbear-core--expected-length nil)
  (clrhash dbear-core--pending-requests)
  (clrhash dbear-core--chunked-responses)
  ;; Cancel any pending request timers
  (maphash (lambda (_id timer) (when (timerp timer) (cancel-timer timer)))
           dbear-core--request-timers)
  (clrhash dbear-core--request-timers))

(defvar dbear-core--active-remote-host nil
  "Remote host bound to the currently running dbear-core process, or nil for local.")

(defvar dbear-core--active-remote-target nil
  "Canonical remote target plist bound to the currently running dbear-core process, or nil for local.")

(defun dbear-core--effective-target-spec ()
  "Return canonical target plist (host, port, hop, jumps, identity, options), or nil for local."
  (cond
   ((and (featurep 'dbear-remote) (fboundp 'dbear-remote-detect-target))
    (dbear-remote-detect-target))
   ((and (boundp 'dbear-remote-host) dbear-remote-host)
    (list :host dbear-remote-host
          :port (or (and (boundp 'dbear-remote-port) dbear-remote-port) 22)))
   (t nil)))

(defun dbear-core--effective-target-host ()
  "Return the effective target remote host (explicit or TRAMP auto-detected), or nil for local."
  (plist-get (dbear-core--effective-target-spec) :host))

(defun dbear-core--start-remote (ssh-args)
  "Start dbear-core remotely using SSH-ARGS.
SSH-ARGS is (PROGRAM . ARGS) from `dbear-remote-get-process-args'."
  (let* ((process-connection-type nil)
         (target (dbear-core--effective-target-spec))
         (host (or (plist-get target :host)
                   (and (fboundp 'dbear-remote-current-host)
                        (dbear-remote-current-host))))
         (proc (make-process
                :name "dbear-core"
                :buffer " *dbear-core*"
                :command (cons (car ssh-args) (cdr ssh-args))
                :connection-type 'pipe
                :coding 'binary
                :noquery t
                :filter #'dbear-core--process-filter
                :sentinel #'dbear-core--process-sentinel
                :stderr (get-buffer-create " *dbear-core-stderr*"))))
    (setq dbear-core--process proc
          dbear-core--active-remote-host host
          dbear-core--active-remote-target target)
    (process-put proc 'dbear-remote-host host)
    (process-put proc 'dbear-remote-target target)
    (when (boundp 'dbear-remote--current-host)
      (setq dbear-remote--current-host host))
    (when (boundp 'dbear-remote--current-args)
      (setq dbear-remote--current-args ssh-args))
    (when (boundp 'dbear-remote--current-process)
      (setq dbear-remote--current-process proc))
    (dbear-core--reset-state)
    (setq dbear-core--stopping nil)
    (run-with-timer 5 nil (lambda ()
                            (when (and dbear-core--process
                                       (process-live-p dbear-core--process))
                              (setq dbear-core--restart-count 0))))
    (message "DBear core started on %s (pid: %d)" (or host "remote") (process-id proc))
    (run-hooks 'dbear-core--started-hook)
    proc))

(defun dbear-core--start-local ()
  "Start dbear-core locally."
  (let ((binary (dbear-core--find-binary)))
    (when (and (null binary)
               (require 'dbear-setup nil t)
               (bound-and-true-p dbear-setup-auto-install)
               (fboundp 'dbear-setup))
      (dbear-setup)
      (setq binary (dbear-core--find-binary)))
    (unless binary
      (user-error "Cannot find dbear binary. Run M-x dbear-setup or build with: cd dbear-core && cargo build --release"))
    (let* ((process-connection-type nil)
           (project-root (locate-dominating-file binary "AGENTS.md"))
           (install-dir (dbear-core--setup-install-dir))
           (user-jdbc-jar (expand-file-name "lib/dbear-jdbc.jar" install-dir))
           (jdbc-jar (or (getenv "DBEAR_JDBC_JAR")
                         (when (file-exists-p user-jdbc-jar) user-jdbc-jar)
                         (when project-root
                           (expand-file-name "dbear-jdbc/target/dbear-jdbc-0.3.1.jar"
                                             project-root))))
           (driver-path (or (getenv "DBEAR_DRIVER_PATH")
                            ;; Use <install-dir>/drivers/ as primary, fallback to project drivers/
                            (let ((user-drivers (expand-file-name "drivers/" install-dir)))
                              (if (file-directory-p user-drivers)
                                  user-drivers
                                (when project-root
                                  (expand-file-name "drivers/" project-root))))))
           (plugin-path (or (getenv "DBEAR_PLUGIN_PATH")
                            (let ((user-plugins (expand-file-name "plugins/" install-dir)))
                              (if (file-directory-p user-plugins)
                                  user-plugins
                                (when project-root
                                  (expand-file-name "dbear-plugins/" project-root))))))
           (dbeaver-plugins (or dbear-core-dbeaver-plugins-path
                                (getenv "DBEAR_DBEAVER_PLUGINS")
                                (when project-root
                                  (let ((path (expand-file-name "references/dbeaver/plugins" project-root)))
                                    (when (file-directory-p path) path)))))
           (workspace-file (dbear-core--workspace-file))
           (process-environment (append (list (format "RUST_LOG=%s" dbear-core-log-level))
                                        (when jdbc-jar
                                          (list (format "DBEAR_JDBC_JAR=%s" jdbc-jar)))
                                        (when driver-path
                                          (list (format "DBEAR_DRIVER_PATH=%s" driver-path)))
                                        (when plugin-path
                                          (list (format "DBEAR_PLUGIN_PATH=%s" plugin-path)))
                                        (when workspace-file
                                          (list (format "DBEAR_WORKSPACE_FILE=%s" workspace-file)))
                                        (when dbeaver-plugins
                                          (list (format "DBEAR_DBEAVER_PLUGINS=%s" dbeaver-plugins)))
                                        process-environment))
           (proc (make-process
                  :name "dbear-core"
                  :buffer " *dbear-core*"
                  :command (list binary)
                  :connection-type 'pipe
                  :coding 'binary
                  :noquery t
                  :filter #'dbear-core--process-filter
                  :sentinel #'dbear-core--process-sentinel
                  :stderr (get-buffer-create " *dbear-core-stderr*"))))
      (setq dbear-core--process proc
            dbear-core--active-remote-host nil
            dbear-core--active-remote-target nil)
      (process-put proc 'dbear-remote-host nil)
      (process-put proc 'dbear-remote-target nil)
      (when (boundp 'dbear-remote--current-host)
        (setq dbear-remote--current-host nil))
      (dbear-core--reset-state)
      (setq dbear-core--stopping nil)
      ;; Only reset restart counter once the process stays alive for 5 seconds
      (let ((started-proc proc))
        (run-at-time 5 nil
                     (lambda ()
                       (when (and (eq dbear-core--process started-proc)
                                  (process-live-p started-proc))
                         (setq dbear-core--restart-count 0)))))
      (message "DBear core started (pid: %d)" (process-id proc))
      (run-hooks 'dbear-core--started-hook)
      proc)))

(defun dbear-core-stop ()
  "Stop the dbear-core process."
  (interactive)
  (when (dbear-core-running-p)
    (setq dbear-core--stopping t)
    (maphash (lambda (_id callbacks)
               (when (cdr callbacks)
                 (funcall (cdr callbacks) "Process stopped")))
             dbear-core--pending-requests)
    (clrhash dbear-core--pending-requests)
    (maphash (lambda (_id timer) (cancel-timer timer)) dbear-core--request-timers)
    (clrhash dbear-core--request-timers)
    (clrhash dbear-core--chunked-responses)
    (when (fboundp 'dbear-remote-stop-process)
      (ignore-errors (dbear-remote-stop-process)))
    (delete-process dbear-core--process)
    (setq dbear-core--process nil
          dbear-core--active-remote-host nil
          dbear-core--active-remote-target nil)
    (when (boundp 'dbear-remote--current-host)
      (setq dbear-remote--current-host nil))
    (message "DBear core stopped")))

(defun dbear-core-restart ()
  "Restart the dbear-core process."
  (interactive)
  (dbear-core-stop)
  (sit-for 0.5)
  (dbear-core-start))

(defun dbear-core--process-sentinel (process event)
  "Handle PROCESS state changes (EVENT)."
  (when (memq (process-status process) '(exit signal))
    (setq dbear-core--process nil)
    (maphash (lambda (_id callbacks)
               (when (cdr callbacks)
                 (funcall (cdr callbacks)
                          (format "Process terminated: %s" (string-trim event)))))
             dbear-core--pending-requests)
    (clrhash dbear-core--pending-requests)
    (maphash (lambda (_id timer) (cancel-timer timer)) dbear-core--request-timers)
    (clrhash dbear-core--request-timers)
    (clrhash dbear-core--chunked-responses)
    (run-hooks 'dbear-core--stopped-hook)
    (message "DBear core process %s" (string-trim event))
    (when (and (fboundp 'dbear-remote-process-sentinel)
               (boundp 'dbear-remote--current-host)
               dbear-remote--current-host)
      (dbear-remote-process-sentinel process event))
    (when (and dbear-core-auto-restart
               (not dbear-core--stopping)
               (not (and (boundp 'dbear-remote--current-host)
                         dbear-remote--current-host))
               (< dbear-core--restart-count dbear-core--max-restarts))
      (cl-incf dbear-core--restart-count)
      (message "DBear: Core process died. Auto-restarting in %ds... (%d/%d)"
               dbear-core-auto-restart-delay
               dbear-core--restart-count
               dbear-core--max-restarts)
      (run-with-timer dbear-core-auto-restart-delay nil
        (lambda ()
          (condition-case err
              (dbear-core-start)
            (error (message "DBear: Auto-restart failed: %s" err))))))))

(defun dbear-core--process-filter (_process output)
  "Handle OUTPUT from PROCESS."
  (setq dbear-core--response-buffer
        (concat dbear-core--response-buffer output))
  (dbear-core--process-pending-data))

(defun dbear-core--report-decode-error (err &optional msg-bytes)
  "Report decoding ERR and try to route to the request's error callback.
MSG-BYTES is the raw message; we attempt partial decode to extract the
request ID.  If that fails, log the error and let the timeout clean up."
  (let ((err-msg (error-message-string err))
        (request-id nil))
    ;; Try to extract request ID from the raw message bytes
    (when msg-bytes
      (condition-case nil
          (let* ((decoded (dbear-core--msgpack-decode msg-bytes))
                 (response (car decoded)))
            (when (listp response)
              (setq request-id (alist-get 'id response))))
        (error nil)))  ; partial decode failed, give up
    (if request-id
        ;; Route to the specific request's error callback
        (let ((callbacks (gethash request-id dbear-core--pending-requests)))
          (dbear-core--cancel-request-timer request-id)
          (remhash request-id dbear-core--chunked-responses)
          (remhash request-id dbear-core--pending-requests)
          (when (and callbacks (cdr callbacks))
            (funcall (cdr callbacks)
                     (format "Response decode error: %s" err-msg))))
      ;; Cannot determine request ID, log truncated to avoid leaking payload data
      (message "DBear: Failed to decode response: %s"
               (truncate-string-to-width err-msg 200 nil nil "...")))))

(defun dbear-core--read-u32-le (buffer pos)
  "Read a 4-byte little-endian unsigned integer from BUFFER at POS."
  (logior (aref buffer pos)
          (ash (aref buffer (+ pos 1)) 8)
          (ash (aref buffer (+ pos 2)) 16)
          (ash (aref buffer (+ pos 3)) 24)))

(cl-defun dbear-core--try-resync (buffer)
  "Attempt to find the next valid message frame in BUFFER.
Scans for a 4-byte length header that would indicate a reasonable message size.
Returns the position of the next valid frame, or nil."
  (let ((pos 0)
        (len (length buffer)))
    (while (< (+ pos 4) len)
      (let ((msg-len (dbear-core--read-u32-le buffer pos)))
        (when (and (> msg-len 0)
                   (< msg-len dbear-core-max-message-size)
                   (<= (+ pos 4 msg-len) len))
          ;; Potential valid frame found - try to decode
          (condition-case nil
              (let ((msg-bytes (substring buffer (+ pos 4) (+ pos 4 msg-len))))
                (dbear-core--msgpack-decode msg-bytes)
                ;; If decode succeeds, this is likely a valid frame
                (cl-return-from dbear-core--try-resync pos))
            (error nil)))  ;; Decode failed, keep scanning
        (cl-incf pos)))
    nil))

(defun dbear-core--process-pending-data ()
  "Process any complete messages in the response buffer."
  (let ((done nil))
    (while (and (not done) dbear-core--response-buffer)
      (if (null dbear-core--expected-length)
          (if (< (length dbear-core--response-buffer) 4)
              (setq done t)
            (let ((raw-len (logior (aref dbear-core--response-buffer 0)
                                   (ash (aref dbear-core--response-buffer 1) 8)
                                   (ash (aref dbear-core--response-buffer 2) 16)
                                   (ash (aref dbear-core--response-buffer 3) 24))))
              (if (or (<= raw-len 0) (> raw-len dbear-core-max-message-size))
                  (progn
                    (message "DBear: rejecting message with length %d (max %d)"
                             raw-len dbear-core-max-message-size)
                    (let ((resync-pos (dbear-core--try-resync dbear-core--response-buffer)))
                      (if resync-pos
                          (progn
                            (message "DBear: IPC stream re-synchronized at offset %d" resync-pos)
                            (setq dbear-core--response-buffer (substring dbear-core--response-buffer resync-pos))
                            (setq dbear-core--expected-length nil))
                        (message "DBear: IPC stream corruption - buffer discarded")
                        (setq dbear-core--response-buffer nil)
                        (setq dbear-core--expected-length nil)))
                    (setq done t))
                (setq dbear-core--expected-length raw-len)
                (setq dbear-core--response-buffer
                      (substring dbear-core--response-buffer 4))))))
      (when (and (not done) dbear-core--expected-length)
        (if (< (length dbear-core--response-buffer) dbear-core--expected-length)
            (setq done t)
          (let ((msg-bytes (substring dbear-core--response-buffer 0 dbear-core--expected-length)))
            (setq dbear-core--response-buffer
                  (substring dbear-core--response-buffer dbear-core--expected-length))
            (setq dbear-core--expected-length nil)
            (condition-case err
                (let ((response (car (dbear-core--msgpack-decode msg-bytes))))
                  (dbear-core--handle-response response))
              (error
               (dbear-core--report-decode-error err msg-bytes)))))))))

(defun dbear-core--handle-response (response)
  "Handle a decoded RESPONSE from the backend.
RESPONSE can be either:
- An alist with \\='type key (JSON-style)
- A list/vector where first element is the type (msgpack internally-tagged enum)"
  (setq response (dbear-core--normalize-response response))
  (let* ((type (cond
                ((and (listp response) (dbear-core--safe-alist-get 'type response))
                 (dbear-core--safe-alist-get 'type response))
                ((and (listp response) (stringp (car response)))
                 (car response))
                ((and (vectorp response) (stringp (aref response 0)))
                 (aref response 0))
                (t nil)))
         (data (cond
                ((and (listp response) (dbear-core--safe-alist-get 'data response))
                 (dbear-core--safe-alist-get 'data response))
                ((and (listp response) (> (length response) 2))
                 (nth 2 response))
                ((and (vectorp response) (> (length response) 2))
                 (aref response 2))
                (t nil)))
         (id (cond
              ((and (listp response) (dbear-core--safe-alist-get 'id response))
               (dbear-core--safe-alist-get 'id response))
              ((and (listp response) (stringp (car response)) (> (length response) 1))
               (nth 1 response))
              ((and (vectorp response) (stringp (aref response 0)) (> (length response) 1))
               (aref response 1))
              (t nil)))
         (callbacks (and id (gethash id dbear-core--pending-requests))))
    (when (and (consp data) (not (dbear-core--proper-list-p data)))
      (setq data (dbear-core--normalize-response data)))
    (when (and (null id) (null callbacks))
       (message "DBear: received response with no request ID, ignoring"))
    (cond
     ((and callbacks (null type)
           (or (dbear-core--safe-alist-get 'code response)
               (dbear-core--safe-alist-get 'message response)))
      (let ((message (or (dbear-core--safe-alist-get 'message response)
                         (dbear-core--safe-alist-get 'code response)
                         "Unknown error")))
        (dbear-core--cancel-request-timer id)
        (remhash id dbear-core--pending-requests)
        (when (cdr callbacks)
          (funcall (cdr callbacks) message))))
     ((and data (dbear-core--safe-alist-get 'chunk data) callbacks)
      (let* ((chunk (dbear-core--safe-alist-get 'chunk data))
             (chunk-index (dbear-core--safe-alist-get 'index chunk))
             (chunk-total (dbear-core--safe-alist-get 'total chunk))
             (query-result (dbear-core--safe-alist-get 'query_result data))
             (columns (dbear-core--safe-alist-get 'columns query-result))
             (rows (dbear-core--safe-alist-get 'rows query-result))
             (bin-cells (dbear-core--safe-alist-get 'binary_cells query-result))
             (bin-present (and (listp query-result) (assq 'binary_cells query-result) t))
             (row-count (dbear-core--safe-alist-get 'row_count query-result))
             (has-more (dbear-core--safe-alist-get 'has_more query-result))
             (cursor-id (dbear-core--safe-alist-get 'cursor_id query-result))
             (state (gethash id dbear-core--chunked-responses)))
        (unless state
          (setq state (list (cons 'columns columns)
                            (cons 'row-chunks nil)
                            (cons 'row-offset 0)
                            (cons 'binary-cells nil)
                            (cons 'binary-present nil)
                            (cons 'row_count row-count)
                            (cons 'has_more has-more)
                            (cons 'cursor_id cursor-id))))
        (when columns
          (setf (alist-get 'columns state) columns))
        (when bin-present
          (setf (alist-get 'binary-present state) t))
        (let ((chunk-rows (when rows (if (vectorp rows) (append rows nil) rows)))
              (offset (or (alist-get 'row-offset state) 0)))
          (when bin-cells
            (let ((cell-list (if (vectorp bin-cells) (append bin-cells nil) bin-cells)))
              (dolist (pair cell-list)
                (let* ((coords (if (vectorp pair) (append pair nil) pair))
                       (r (car coords))
                       (c (cadr coords)))
                  (when (and (integerp r) (integerp c))
                    (push (list (+ offset r) c) (alist-get 'binary-cells state)))))))
          (when chunk-rows
            (push chunk-rows (alist-get 'row-chunks state))
            (setf (alist-get 'row-offset state) (+ offset (length chunk-rows)))))
        (puthash id state dbear-core--chunked-responses)
        (if (and chunk-index chunk-total (< (1+ chunk-index) chunk-total))
            (dbear-core--send-ack id chunk-index)
          (remhash id dbear-core--chunked-responses)
          (dbear-core--cancel-request-timer id)
          (remhash id dbear-core--pending-requests)
          (when (car callbacks)
            (let* ((assembled-rows (apply #'nconc (nreverse (alist-get 'row-chunks state))))
                   (qr-alist (list (cons 'columns (alist-get 'columns state))
                                   (cons 'rows assembled-rows)
                                   (cons 'row_count (alist-get 'row_count state))
                                   (cons 'has_more (alist-get 'has_more state))
                                   (cons 'cursor_id (alist-get 'cursor_id state)))))
              (when (alist-get 'binary-present state)
                (setq qr-alist (cons (cons 'binary_cells (nreverse (alist-get 'binary-cells state)))
                                     qr-alist)))
              (funcall (car callbacks)
                       `((type . "success")
                         (data . ((query_result . ,qr-alist))))))))))
     (callbacks
      (dbear-core--cancel-request-timer id)
      (remhash id dbear-core--pending-requests)
      (pcase type
        ("error"
        (let ((message (or (dbear-core--safe-alist-get 'message response)
                           (dbear-core--safe-alist-get 'code response)
                           (and (listp response) (> (length response) 2) (nth 2 response))
                           "Unknown error")))
          (when (cdr callbacks)
            (funcall (cdr callbacks) message))))
        ("pong"
         (when (car callbacks)
           (funcall (car callbacks) `((type . "pong")))))
        ("success"
         (when (car callbacks)
           (funcall (car callbacks) `((type . "success") (data . ,data)))))
        (_
         (when (car callbacks)
           (funcall (car callbacks) response))))))))

(defun dbear-core--send-ack (request-id chunk-index)
  "Send an ack for REQUEST-ID and CHUNK-INDEX without tracking a response."
  (let ((ack-id (dbear-core--next-request-id)))
    (dbear-core--send-raw
     `((request_id . ,ack-id)
       (type . "ack")
       (target_request_id . ,request-id)
       (chunk_index . ,chunk-index)))))

(defun dbear-core--next-request-id ()
  "Generate the next request ID."
  (cl-incf dbear-core--request-id))

(defun dbear-core--send-raw (data)
  "Send msgpack-encoded DATA to the backend."
  (unless (dbear-core-running-p)
    (dbear-core-start))
  (let ((target-spec (dbear-core--effective-target-spec)))
    (when (and (or dbear-core--active-remote-target target-spec)
               (not (equal dbear-core--active-remote-target target-spec)))
      (error "DBear core is running on %s, but target is %s; run M-x dbear-core-restart"
             (or dbear-core--active-remote-target "local")
             (or target-spec "local"))))
  (let* ((msgpack-bytes (dbear-core--msgpack-encode data))
         (len (length msgpack-bytes))
         (len-bytes (unibyte-string (logand len #xff)
                                    (logand (ash len -8) #xff)
                                    (logand (ash len -16) #xff)
                                    (logand (ash len -24) #xff))))
    (process-send-string dbear-core--process (concat len-bytes msgpack-bytes))))

;;; Public API

(defvar dbear-core--last-request-id nil
  "ID of the last request sent, for matching responses.")

(cl-defun dbear-core-request (type params &key callback error-callback sync timeout)
  "Send a request of TYPE with PARAMS to the backend.
CALLBACK is called with the response on success.
ERROR-CALLBACK is called with error message on failure.
If SYNC is non-nil, wait synchronously for response.
TIMEOUT overrides `dbear-core-request-timeout' for this request."
  (unless (dbear-core-running-p)
    (dbear-core-start)
    (let ((wait-count 0))
      (while (and (not (dbear-core-running-p)) (< wait-count 50))
        (accept-process-output nil 0.1)
        (cl-incf wait-count))))
  (let* ((id (dbear-core--next-request-id))
         (request `((request_id . ,id) (type . ,type) ,@params))
         (timeout-secs (or timeout dbear-core-request-timeout)))
    (setq dbear-core--last-request-id id)
    (puthash id (cons callback error-callback) dbear-core--pending-requests)
    (condition-case err
        (dbear-core--send-raw request)
      (error
       (remhash id dbear-core--pending-requests)
       (remhash id dbear-core--chunked-responses)
       (signal (car err) (cdr err))))
    (if sync
        (let ((result nil) (error-result nil) (done nil))
          (puthash id
                   (cons (lambda (r) (setq result r done t))
                         (lambda (e) (setq error-result e done t)))
                   dbear-core--pending-requests)
          (let ((timeout-time (+ (float-time) timeout-secs)))
            (while (and (not done)
                        (< (float-time) timeout-time)
                        (dbear-core-running-p))
              (accept-process-output dbear-core--process 0.1)))
          (when error-result
            (error "DBear request failed: %s" error-result))
          (unless done
            (remhash id dbear-core--pending-requests)
            (remhash id dbear-core--chunked-responses)
            (error "DBear request timed out"))
          result)
      ;; Async mode: set a timeout timer to prevent request leaks
      (let* ((conn-id (and (listp params) (alist-get 'connection_id params)))
             (timer (run-with-timer
                     timeout-secs nil
                     #'dbear-core--request-timeout id type conn-id)))
        (puthash id timer dbear-core--request-timers))
      id)))

(defun dbear-core--cancel-request-timer (id)
  "Cancel the timeout timer for request ID, if any."
  (when-let* ((timer (gethash id dbear-core--request-timers)))
    (cancel-timer timer)
    (remhash id dbear-core--request-timers)))

(defun dbear-core--request-timeout (id type &optional conn-id)
  "Handle timeout for async request ID of TYPE.
When a SQL query times out on CONN-ID, also send `cancel_query' so the
backend does not silently complete a timed-out write."
  (remhash id dbear-core--request-timers)
  (remhash id dbear-core--chunked-responses)
  (when (and conn-id (member type '("query" "execute_query")) (dbear-core-running-p))
    (ignore-errors
      (dbear-core-request "cancel_query" `((connection_id . ,conn-id)
                                           (cancel_queued . :false)
                                           (target_request_id . ,id))
                          :callback #'ignore
                          :error-callback #'ignore
                          :timeout 5)))
  (when-let* ((callbacks (gethash id dbear-core--pending-requests)))
    (remhash id dbear-core--pending-requests)
    (when (cdr callbacks)
      (funcall (cdr callbacks)
               (format "Request timed out (%s, id=%s)" type id)))))

(defun dbear-core-ping (&optional callback)
  "Send a ping request. CALLBACK receives the response."
  (dbear-core-request "ping" nil
                      :callback (or callback (lambda (_) (message "DBear: pong")))
                      :error-callback (lambda (e) (message "DBear: ping failed: %s" e))))

(defun dbear-core-ping-sync ()
  "Send a synchronous ping request."
  (interactive)
  (let ((response (dbear-core-request "ping" nil :sync t)))
    (message "DBear: %s" (alist-get 'type response))
    response))

;;; Connection Management (delegated to Rust backend)

(cl-defun dbear-core-connect (&key id name driver host port database user password
                                   save-connection save-password
                                   ssh-config network-path properties
                                   callback error-callback)
  "Connect to a database. All params stored securely in Rust backend.
NETWORK-PATH is a dbear-network-path object for hop chaining (SSH/Proxy).
SSH-CONFIG is a dbear-ssh-config object for SSH tunnel connections (legacy).
PROPERTIES is an alist of additional connection properties."
  (let ((all-properties (copy-alist (or properties '()))))
    (when network-path
      (require 'dbear-eieio)
      (let ((path-props (dbear-network-path-to-properties network-path)))
        (dolist (prop path-props)
          (push prop all-properties))))
    (when (and ssh-config (not network-path))
      (require 'dbear-eieio)
      (let ((ssh-props (dbear-ssh-config-to-properties ssh-config)))
        (dolist (prop ssh-props)
          (push prop all-properties))))
    (dbear-core-request
     "connect"
     (delq nil
            `((id . ,id)
              ,(when name `(name . ,name))
              (driver . ,driver)
              ,(when host `(host . ,host))
              ,(when port `(port . ,port))
              (database . ,database)
              ,(when user `(user . ,user))
              ,(when password `(password . ,password))
              ,(when save-connection `(save_connection . ,save-connection))
              ,(when save-password `(save_password . ,save-password))
              ,(when all-properties `(properties . ,all-properties))))
     :callback callback
     :error-callback error-callback)))

(cl-defun dbear-core-disconnect (connection-id &key callback error-callback)
  "Disconnect CONNECTION-ID."
  (dbear-core-request
   "disconnect"
   `((connection_id . ,connection-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-connection-ping (connection-id &key callback error-callback)
  "Ping CONNECTION-ID to check if it's still alive."
  (dbear-core-request
   "connection_ping"
   `((connection_id . ,connection-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-test-connection (&key driver host port database user password
                                           network-path ssh-config
                                           properties callback error-callback)
  "Test a database connection without saving.
NETWORK-PATH, SSH-CONFIG, and PROPERTIES are merged identically to `dbear-core-connect'."
  (let ((all-properties (copy-alist (or properties '()))))
    (when network-path
      (require 'dbear-eieio)
      (dolist (prop (dbear-network-path-to-properties network-path))
        (push prop all-properties)))
    (when (and ssh-config (not network-path))
      (require 'dbear-eieio)
      (dolist (prop (dbear-ssh-config-to-properties ssh-config))
        (push prop all-properties)))
    (dbear-core-request
     "test_connection"
     (delq nil
           `((driver . ,driver)
             (host . ,host)
             (port . ,port)
             (database . ,database)
             (user . ,user)
             (password . ,password)
             ,(when all-properties `(properties . ,all-properties))))
     :callback callback
     :error-callback error-callback)))

(cl-defun dbear-core-list-saved-connections (&key callback error-callback)
  "List saved connections from Rust backend."
  (dbear-core-request
   "list_saved_connections" nil
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-get-saved-connection (id &key callback error-callback)
  "Get saved connection ID from Rust backend (password not returned)."
  (dbear-core-request
   "get_saved_connection"
   `((id . ,id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-delete-saved-connection (id &key callback error-callback)
  "Delete saved connection ID from Rust backend."
  (dbear-core-request
   "delete_saved_connection"
   `((id . ,id))
   :callback callback
   :error-callback error-callback))

;;; Query Execution

(cl-defun dbear-core-query (connection-id sql &key params fetch-size timeout-ms
                                          callback error-callback)
  "Execute SQL on CONNECTION-ID.
TIMEOUT-MS optionally limits execution time in milliseconds."
  (let* ((eff-timeout-ms (if (and timeout-ms (> timeout-ms 0))
                             timeout-ms
                           (* (or dbear-core-request-timeout 60) 1000)))
         (emacs-timeout (+ (/ (float eff-timeout-ms) 1000.0) 5.0)))
    (dbear-core-request
     "query"
     `((connection_id . ,connection-id)
       (sql . ,sql)
       (params . ,(or params []))
       (fetch_size . ,(or fetch-size 1000))
       (timeout_ms . ,eff-timeout-ms))
     :callback callback
     :error-callback error-callback
     :timeout emacs-timeout)))

(cl-defun dbear-core-fetch-more (connection-id &key cursor-id fetch-size callback error-callback)
  "Fetch more rows for CONNECTION-ID using optional CURSOR-ID."
  (let ((params `((connection_id . ,connection-id)
                  (fetch_size . ,(or fetch-size 1000)))))
    (when cursor-id
      (push (cons 'cursor_id cursor-id) params))
    (dbear-core-request
     "fetch_more"
     params
     :callback callback
     :error-callback error-callback)))

;;; Query Cancellation

(cl-defun dbear-core-cancel-query (connection-id &key callback error-callback
                                                 target-request-id cancel-queued)
  "Cancel the currently executing query on CONNECTION-ID.
When TARGET-REQUEST-ID is non-nil, cancels only that request (passing
`cancel_queued = :false' and `target_request_id') so other active or queued
queries on the same connection are unaffected."
  (dbear-core-request
   "cancel_query"
   (delq nil
         `((connection_id . ,connection-id)
           ,(if target-request-id
                `(cancel_queued . :false)
              (when (not (null cancel-queued))
                `(cancel_queued . ,cancel-queued)))
           ,(when target-request-id
              `(target_request_id . ,target-request-id))))
   :callback callback
   :error-callback error-callback))

;;; Metadata

(cl-defun dbear-core-metadata (connection-id metadata-type &key
                                             catalog schema table
                                             callback error-callback)
  "Fetch metadata of METADATA-TYPE for CONNECTION-ID."
  (dbear-core-request
   "metadata"
   `((connection_id . ,connection-id)
     (metadata_type . ,metadata-type)
     ,@(when catalog `((catalog . ,catalog)))
     ,@(when schema `((schema . ,schema)))
     ,@(when table `((table . ,table))))
   :callback callback
   :error-callback error-callback))

;;; Autocompletion (from Java bridge via Rust)

(cl-defun dbear-core-get-completions (connection-id &key prefix callback error-callback)
  "Get SQL completions for CONNECTION-ID with optional PREFIX filter."
  (dbear-core-request
   "get_completions"
   `((connection_id . ,connection-id)
     ,@(when prefix `((prefix . ,prefix))))
   :callback callback
   :error-callback error-callback))

;;; Query History (stored in Rust backend)

(cl-defun dbear-core-add-to-history (connection-id sql &key callback error-callback)
  "Add SQL query to history for CONNECTION-ID."
  (dbear-core-request
   "add_to_history"
   `((connection_id . ,connection-id)
     (sql . ,sql))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-get-history (&key connection-id limit callback error-callback)
  "Get query history, optionally filtered by CONNECTION-ID with LIMIT."
  (dbear-core-request
   "get_history"
   `(,@(when connection-id `((connection_id . ,connection-id)))
     ,@(when limit `((limit . ,limit))))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-clear-history (&key connection-id callback error-callback)
  "Clear query history, optionally for specific CONNECTION-ID."
  (dbear-core-request
   "clear_history"
   `(,@(when connection-id `((connection_id . ,connection-id))))
   :callback callback
   :error-callback error-callback))

;;; Driver Management

(cl-defun dbear-core-list-drivers (&key callback error-callback)
  "List available database drivers from the backend."
  (dbear-core-request
   "list_drivers" nil
   :callback callback
   :error-callback error-callback))

(defun dbear-core-list-drivers-sync ()
  "List available database drivers synchronously."
  (interactive)
  (let ((response (dbear-core-request "list_drivers" nil :sync t)))
    (if (equal (alist-get 'type response) "success")
        (let* ((data (alist-get 'data response))
               (drivers (alist-get 'drivers data)))
          (message "Available drivers: %s"
                   (mapconcat (lambda (d) (alist-get 'name d)) drivers ", "))
          drivers)
      (message "Failed to list drivers: %s" response)
      nil)))

(cl-defun dbear-core-check-driver (driver-id &key callback error-callback)
  "Check if DRIVER-ID is installed and available."
  (dbear-core-request
   "check_driver"
   `((driver_id . ,driver-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-download-driver (driver-id &key callback error-callback)
  "Download and install DRIVER-ID."
  (dbear-core-request
   "download_driver"
   `((driver_id . ,driver-id))
   :callback callback
   :error-callback error-callback))

;;; Plugin Management

(cl-defun dbear-core-list-plugins (&key include-installed include-available callback error-callback)
  "List available plugins from GitHub Releases.
INCLUDE-INSTALLED if non-nil includes locally installed plugins.
INCLUDE-AVAILABLE if non-nil includes plugins available for download."
  (dbear-core-request
   "list_plugins"
   `((include_installed . ,(if include-installed t :false))
     (include_available . ,(if include-available t :false)))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-download-plugin (plugin-id &key version callback error-callback)
  "Download and install PLUGIN-ID from GitHub Releases.
VERSION if specified downloads that specific version, otherwise latest."
  (dbear-core-request
   "download_plugin"
   (delq nil `((plugin_id . ,plugin-id)
               ,(when version `(version . ,version))))
   :callback callback
   :error-callback error-callback))

(defun dbear-core-list-plugins-sync ()
  "List plugins synchronously."
  (interactive)
  (let ((response (dbear-core-request "list_plugins"
                                      '((include_installed . t)
                                        (include_available . t))
                                      :sync t)))
    (if (equal (alist-get 'type response) "success")
        (let* ((data (alist-get 'data response))
               (plugins (alist-get 'plugins data)))
          (message "Found %d plugins" (length plugins))
          plugins)
      (message "Failed to list plugins: %s" response)
      nil)))

(defun dbear-core-download-plugin-sync (plugin-id)
  "Download PLUGIN-ID synchronously."
  (interactive "sPlugin ID: ")
  (message "Downloading plugin %s..." plugin-id)
  (let ((response (dbear-core-request "download_plugin"
                                      `((plugin_id . ,plugin-id))
                                      :sync t)))
    (if (equal (alist-get 'type response) "success")
        (let* ((data (alist-get 'data response))
               (success (alist-get 'success data))
               (path (alist-get 'installed_path data))
               (error-msg (alist-get 'error_message data)))
          (if success
              (message "Plugin %s downloaded to %s" plugin-id path)
            (message "Failed to download plugin: %s" error-msg))
          data)
      (message "Failed to download plugin: %s" response)
      nil)))

(cl-defun dbear-core-uninstall-plugin (plugin-id &key callback error-callback)
  "Uninstall PLUGIN-ID."
  (dbear-core-request
   "uninstall_plugin"
   `((plugin_id . ,plugin-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-reinstall-plugin (plugin-id &key version callback error-callback)
  "Reinstall PLUGIN-ID with optional VERSION."
  (dbear-core-request
   "reinstall_plugin"
   (delq nil `((plugin_id . ,plugin-id)
               ,(when version `(version . ,version))))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-update-all-plugins (&key dry-run callback error-callback)
  "Update all plugins. If DRY-RUN, just check what would be updated."
  (dbear-core-request
   "update_all_plugins"
   `((dry_run . ,(if dry-run t :false)))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-rollback-plugin (plugin-id &key callback error-callback)
  "Rollback PLUGIN-ID to previous version."
  (dbear-core-request
   "rollback_plugin"
   `((plugin_id . ,plugin-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-list-plugin-backups (&key plugin-id callback error-callback)
  "List plugin backups, optionally filtered by PLUGIN-ID."
  (dbear-core-request
   "list_plugin_backups"
   (delq nil `(,(when plugin-id `(plugin_id . ,plugin-id))))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-reload-plugin (&key plugin-path callback error-callback)
  "Hot reload a plugin from PLUGIN-PATH without restarting Java bridge."
  (dbear-core-request
   "reload_plugin"
   `((plugin_path . ,plugin-path))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-reload-all-plugins (&key callback error-callback)
  "Reload all plugins without restarting Java bridge."
  (dbear-core-request
   "reload_all_plugins" nil
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-disable-plugin (&key plugin-id callback error-callback)
  "Disable and unload PLUGIN-ID without deleting its JAR."
  (dbear-core-request
   "disable_plugin"
   `((plugin_id . ,plugin-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-enable-plugin (&key plugin-id callback error-callback)
  "Re-enable and hot-load a disabled PLUGIN-ID."
  (dbear-core-request
   "enable_plugin"
   `((plugin_id . ,plugin-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-unload-driver (&key driver-id callback error-callback)
  "Unload JDBC DRIVER-ID from JVM memory and close its URLClassLoader."
  (dbear-core-request
   "unload_driver"
   `((driver_id . ,driver-id))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-cleanup-unused-resources
    (&key (unload-plugins t) (unload-drivers t)
          (delete-driver-jars nil) (cleanup-backups nil) (dry-run nil)
          (min-idle-seconds 0)
          callback error-callback)
  "Unload unused plugins/drivers and optionally clean unused JARs and backups.
When MIN-IDLE-SECONDS is positive, only resources idle at least that long are unloaded."
  (dbear-core-request
   "cleanup_unused_resources"
   `((unload_plugins . ,(if unload-plugins t :json-false))
     (unload_drivers . ,(if unload-drivers t :json-false))
     (delete_driver_jars . ,(if delete-driver-jars t :json-false))
     (cleanup_backups . ,(if cleanup-backups t :json-false))
     (dry_run . ,(if dry-run t :json-false))
     (min_idle_seconds . ,(or min-idle-seconds 0)))
   :callback callback
   :error-callback error-callback))

(cl-defun dbear-core-list-loaded-resources (&key callback error-callback)
  "Query active/loaded/disabled plugins, loaded JDBC drivers, and cache sizes."
  (dbear-core-request
   "list_loaded_resources" nil
   :callback callback
   :error-callback error-callback))

;;; Bridge Management

(defun dbear-core--clear-client-connections ()
  "Clear cached active SQL/NoSQL connections in Emacs after a bridge restart."
  (when (and (boundp 'dbear-connect--active-connections)
             (hash-table-p dbear-connect--active-connections))
    (clrhash dbear-connect--active-connections))
  (when (and (boundp 'dbear-nosql--connections)
             (hash-table-p dbear-nosql--connections))
    (clrhash dbear-nosql--connections))
  (when (and (boundp 'dbear-query--conn-tx-state)
             (hash-table-p dbear-query--conn-tx-state))
    (clrhash dbear-query--conn-tx-state)
    (dolist (buf (buffer-list))
      (when (buffer-live-p buf)
        (with-current-buffer buf
          (when (derived-mode-p 'dbear-query-mode)
            (setq dbear-query--autocommit t
                  dbear-query--transaction-active nil
                  dbear-query--autocommit-pending nil))))))
  (when (fboundp 'dbear-home--load-data)
    (ignore-errors (dbear-home--load-data))))

(cl-defun dbear-core-restart-bridge (&key callback error-callback)
  "Restart the Java bridge process (kills and restarts Java, clears connections)."
  (dbear-core-request
   "restart_bridge" nil
   :callback (lambda (resp)
               (dbear-core--clear-client-connections)
               (when callback (funcall callback resp)))
   :error-callback (lambda (err)
                     (dbear-core--clear-client-connections)
                     (when error-callback (funcall error-callback err)))))

(defun dbear-core-restart-bridge-sync ()
  "Restart the Java bridge synchronously."
  (interactive)
  (message "Restarting Java bridge...")
  (let ((response (dbear-core-request "restart_bridge" nil :sync t)))
    (dbear-core--clear-client-connections)
    (if (equal (alist-get 'type response) "success")
        (let* ((data (alist-get 'data response))
               (pid (alist-get 'pid data)))
          (message "Java bridge restarted (pid: %s)" pid))
      (message "Failed to restart bridge: %s" response))
    response))

(cl-defun dbear-core-bridge-status (&key callback error-callback)
  "Get the status of the Java bridge process."
  (dbear-core-request
   "bridge_status" nil
   :callback callback
   :error-callback error-callback))

(defun dbear-core-bridge-status-sync ()
  "Get the Java bridge status synchronously."
  (interactive)
  (let ((response (dbear-core-request "bridge_status" nil :sync t)))
    (if (equal (alist-get 'type response) "success")
        (let* ((data (alist-get 'data response))
               (initialized (alist-get 'initialized data))
               (alive (alist-get 'process_alive data))
               (pid (alist-get 'pid data))
               (socket (alist-get 'socket_connected data)))
          (message "Java bridge: %s, process: %s (pid: %s), socket: %s"
                   (if initialized "initialized" "not initialized")
                   (if alive "alive" "dead")
                   (or pid "N/A")
                   (if socket "connected" "disconnected")))
      (message "Failed to get bridge status: %s" response))
    response))

;;; Utility

(defun dbear-core-quote-identifier (name &optional driver)
  "Quote SQL identifier NAME to prevent injection, using DRIVER dialect rules.
Normalizes plugin driver IDs (e.g. mysql5, mysql8, mysql_ndb, mssql_jdbc_*)
and applies backticks for MySQL-family, brackets for SQL Server, and
double-quotes for ANSI SQL dialects."
  (let ((d (downcase (or driver ""))))
    (cond
     ((and (not (string-match-p "oceanbase_oracle" d))
           (string-match-p "\\(?:mysql\\|mariadb\\|starrocks\\|tidb\\|doris\\|oceanbase\\|singlestore\\|polardb\\|clickhouse\\|bigquery\\|hive\\|spark\\)" d))
      (concat "`" (replace-regexp-in-string "`" "``" name) "`"))
     ((string-match-p "\\`\\(?:mssql\\|sqlserver\\|sybase\\|sap_ase\\)" d)
      (concat "[" (replace-regexp-in-string "\\]" "]]" name) "]"))
     (t
      (concat "\"" (replace-regexp-in-string "\"" "\"\"" name) "\"")))))

(defun dbear-core-ensure-started ()
  "Ensure the dbear-core process is running."
  (unless (dbear-core-running-p)
    (dbear-core-start)))

(defun dbear-core-status ()
  "Display the status of the dbear-core process."
  (interactive)
  (if (dbear-core-running-p)
      (message "DBear core: running (pid: %d, pending: %d)"
               (process-id dbear-core--process)
               (hash-table-count dbear-core--pending-requests))
    (message "DBear core: not running")))

(cl-defun dbear-core-save-connection (params &key callback error-callback)
  "Save a new connection without connecting.
PARAMS is an alist of connection parameters.
CALLBACK is called with the response on success.
ERROR-CALLBACK is called with the error message on failure."
  (dbear-core-request "save_connection" params
                      :callback callback
                      :error-callback error-callback))

(cl-defun dbear-core-update-saved-connection (id params &key callback error-callback)
  "Update an existing saved connection identified by ID.
PARAMS is an alist of updated connection parameters.
CALLBACK is called with the response on success.
ERROR-CALLBACK is called with the error message on failure."
  (dbear-core-request "update_saved_connection"
                      (cons `(id . ,id) params)
                      :callback callback
                      :error-callback error-callback))

(provide 'dbear-core)
;;; dbear-core.el ends here
