;;; dbear-health.el --- Multi-Connection Healthcheck Dashboard for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, health, monitor

;; This file is part of DBear.

;;; Commentary:
;;
;; Pings all active DBear connections in parallel and displays a unified
;; status, environment badge, and latency table (`M-x dbear-health-check').

;;; Code:

(require 'cl-lib)

(declare-function dbear-connect-list-active "dbear-connect")
(declare-function dbear-core-connection-ping "dbear-core")
(declare-function dbear-async-barrier-create "dbear-async")
(declare-function dbear-async-barrier-cb "dbear-async" (barrier key))
(declare-function dbear-async-barrier-err "dbear-async" (barrier key))
(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))

(defun dbear-health--format-report (entries)
  "Format healthcheck ENTRIES list into a readable table string.
Each entry is a plist with `:conn-id', `:status', `:latency-ms', `:detail'."
  (concat
   (format "%-22s | %-8s | %10s | %s\n" "CONNECTION" "STATUS" "LATENCY" "DETAIL")
   (make-string 74 ?-) "\n"
   (mapconcat
    (lambda (e)
      (format "%-22s | %-8s | %8.1fms | %s"
              (plist-get e :conn-id)
              (upcase (symbol-name (or (plist-get e :status) 'unknown)))
              (float (or (plist-get e :latency-ms) 0))
              (or (plist-get e :detail) "")))
    entries "\n")
   "\n"))

;;;###autoload
(defun dbear-health-check ()
  "Ping all active DBear connections and display a health dashboard."
  (interactive)
  (require 'dbear-connect)
  (require 'dbear-core)
  (require 'dbear-async)
  (let ((conns (dbear-connect-list-active)))
    (if (null conns)
        (message "No active DBear connections to check")
      (let* ((start-times (make-hash-table :test 'equal))
             (barrier
              (dbear-async-barrier-create
               :count (length conns)
               :timeout 15
               :callback
               (lambda (_results errors)
                 (let ((entries
                        (mapcar
                         (lambda (cid)
                           (let* ((t0 (or (gethash cid start-times) (float-time)))
                                  (ms (* 1000.0 (- (float-time) t0)))
                                  (err (alist-get cid errors nil nil #'equal)))
                             (if err
                                 (list :conn-id cid :status 'error :latency-ms ms :detail (format "%s" err))
                               (list :conn-id cid :status 'ok :latency-ms ms :detail "Connected"))))
                         conns))
                       (buf (get-buffer-create "*DBear Health*")))
                   (with-current-buffer buf
                     (let ((inhibit-read-only t))
                       (erase-buffer)
                       (insert (format "DBear Connection Health (%d active)\n\n" (length conns)))
                       (insert (dbear-health--format-report entries)))
                     (special-mode)
                     (goto-char (point-min)))
                   (require 'dbear-layout)
                   (dbear-layout-pop-to-buffer buf 'bottom))))))
        (dolist (cid conns)
          (puthash cid (float-time) start-times)
          (dbear-core-connection-ping
           cid
           :callback (dbear-async-barrier-cb barrier cid)
           :error-callback (dbear-async-barrier-err barrier cid)))))))

(provide 'dbear-health)
;;; dbear-health.el ends here
