;;; dbear-session.el --- DBear Session and Connection Management -*- lexical-binding: t; -*-

;;; Commentary:
;;
;; Manages database connections and request lifecycle.
;; Key features:
;; - Buffer-aware callbacks (safe when buffer is killed)
;; - Request cancellation on buffer kill
;; - Heartbeat for hang detection
;; - Multi-connection session management

;;; Code:

(require 'cl-lib)
(require 'dbear-core)

;;; Session State

(defvar dbear-session--connections (make-hash-table :test 'equal)
  "Hash table of connection-id -> connection-info.")

(defvar dbear-session--buffer-requests (make-hash-table :test 'eq)
  "Hash table of buffer -> list of pending request-ids.")

(defvar dbear-session--request-buffers (make-hash-table :test 'equal)
  "Hash table of request-id -> originating buffer.")

(defvar dbear-session--heartbeat-timer nil
  "Timer for periodic heartbeat checks.")

(defvar dbear-session--last-heartbeat-response nil
  "Timestamp of last successful heartbeat response.")

(defcustom dbear-session-heartbeat-interval 30
  "Seconds between heartbeat checks."
  :type 'integer
  :group 'dbear)

(defcustom dbear-session-heartbeat-timeout 10
  "Seconds to wait for heartbeat response before considering backend hung."
  :type 'integer
  :group 'dbear)

;;; Connection Info Structure

(cl-defstruct (dbear-session-conn-info
               (:constructor dbear-session-conn-info--create))
  "Lightweight connection info for session tracking.
Distinct from the EIEIO `dbear-connection' class in dbear-eieio.el."
  id
  name
  driver
  host
  port
  database
  user
  state
  created-at
  last-used-at
  buffers)

;;; Buffer-Aware Request Wrapper

(defun dbear-session--wrap-callback (buffer callback)
  "Wrap CALLBACK to only execute if BUFFER is still alive."
  (lambda (response)
    (when (and buffer (buffer-live-p buffer))
      (with-current-buffer buffer
        (funcall callback response)))))

(defun dbear-session--wrap-error-callback (buffer error-callback)
  "Wrap ERROR-CALLBACK to only execute if BUFFER is still alive."
  (lambda (error-msg)
    (when (and buffer (buffer-live-p buffer))
      (with-current-buffer buffer
        (funcall error-callback error-msg)))))

(defun dbear-session--register-request (request-id buffer)
  "Register REQUEST-ID as originating from BUFFER."
  (when buffer
    (puthash request-id buffer dbear-session--request-buffers)
    (let ((requests (gethash buffer dbear-session--buffer-requests)))
      (puthash buffer (cons request-id requests) dbear-session--buffer-requests))))

(defvar dbear-session--request-meta (make-hash-table :test 'equal)
  "Map from request-id to plist (:connection-id CONN-ID :on-cancel FN).")

(defun dbear-session--unregister-request (request-id)
  "Unregister REQUEST-ID from tracking."
  (remhash request-id dbear-session--request-meta)
  (let ((buffer (gethash request-id dbear-session--request-buffers)))
    (when buffer
      (remhash request-id dbear-session--request-buffers)
      (let ((requests (gethash buffer dbear-session--buffer-requests)))
        (puthash buffer (delete request-id requests) dbear-session--buffer-requests)))))

(defun dbear-session--cancel-buffer-requests (buffer)
  "Cancel all pending requests for BUFFER, closing any backend cursors they return."
  (let ((request-ids (gethash buffer dbear-session--buffer-requests)))
    (dolist (request-id request-ids)
      (let* ((meta (gethash request-id dbear-session--request-meta))
             (meta-conn-id (plist-get meta :connection-id))
             (on-cancel (plist-get meta :on-cancel)))
        (remhash request-id dbear-session--request-meta)
        (dbear-core--cancel-request-timer request-id)
        (remhash request-id dbear-core--chunked-responses)
        (remhash request-id dbear-session--request-buffers)
        (when on-cancel
          (ignore-errors (funcall on-cancel)))
        (when (gethash request-id dbear-core--pending-requests)
          (puthash request-id
                   (cons (lambda (resp)
                           (let* ((data (alist-get 'data resp))
                                  (qr (or (alist-get 'query_result data) data))
                                  (conn-id (or meta-conn-id
                                               (alist-get 'connection_id data)
                                               (alist-get 'connection_id qr)))
                                  (cid (alist-get 'cursor_id qr))
                                  (hm (eq (alist-get 'has_more qr) t)))
                             (when (and hm cid conn-id (fboundp 'dbear-core-running-p) (dbear-core-running-p))
                               (ignore-errors
                                 (dbear-core-request "close_cursor"
                                                     `((connection_id . ,conn-id)
                                                       (cursor_id . ,cid))
                                                     :callback #'ignore
                                                     :error-callback #'ignore
                                                     :timeout 5)))))
                         #'ignore)
                   dbear-core--pending-requests))))
    (remhash buffer dbear-session--buffer-requests)))

;;; Safe Request API

(cl-defun dbear-session-request (type params &key callback error-callback buffer on-cancel)
  "Send request with buffer-aware callbacks.
TYPE and PARAMS are passed to backend.
CALLBACK and ERROR-CALLBACK are wrapped to check BUFFER liveness.
If BUFFER is nil, uses current buffer."
  (let* ((buf (or buffer (current-buffer)))
         (wrapped-callback (when callback
                            (dbear-session--wrap-callback buf callback)))
         (wrapped-error (when error-callback
                         (dbear-session--wrap-error-callback buf error-callback)))
         (original-callback wrapped-callback)
         (original-error wrapped-error))
    ;; Use a mutable cell to capture request-id for callbacks.
    ;; The cell is filled after dbear-core-request returns, but before
    ;; any async callback fires (Emacs is single-threaded).
    (let* ((id-cell (list nil))
           (request-id
            (dbear-core-request
             type params
             :callback (lambda (response)
                        (dbear-session--unregister-request (car id-cell))
                        (when original-callback
                          (funcall original-callback response)))
             :error-callback (lambda (err)
                              (dbear-session--unregister-request (car id-cell))
                              (when original-error
                                (funcall original-error err))))))
      (setcar id-cell request-id)
      (puthash request-id
               (list :connection-id (and (listp params) (alist-get 'connection_id params))
                     :on-cancel on-cancel)
               dbear-session--request-meta)
      (dbear-session--register-request request-id buf)
      request-id)))

;;; Buffer Kill Hook

(defun dbear-session--buffer-kill-hook ()
  "Clean up pending requests when buffer is killed."
  (dbear-session--cancel-buffer-requests (current-buffer)))

(add-hook 'kill-buffer-hook #'dbear-session--buffer-kill-hook)

;;; Heartbeat / Watchdog

(defun dbear-session--heartbeat ()
  "Send heartbeat ping to detect hung backend."
  (when (dbear-core-running-p)
    (dbear-core-request
     "ping" nil
     :callback (lambda (_response)
                (setq dbear-session--last-heartbeat-response (float-time)))
     :error-callback (lambda (_err)
                      (dbear-session--handle-backend-failure "Heartbeat failed")))))

(defun dbear-session--check-heartbeat ()
  "Check if backend is responsive."
  (when (and dbear-session--last-heartbeat-response
             (dbear-core-running-p))
    (let ((elapsed (- (float-time) dbear-session--last-heartbeat-response)))
      (when (> elapsed (+ dbear-session-heartbeat-interval
                          dbear-session-heartbeat-timeout))
        (dbear-session--handle-backend-failure
         (format "Backend unresponsive for %.1f seconds" elapsed))))))

(defun dbear-session--handle-backend-failure (reason)
  "Handle backend failure with REASON.
Uses non-blocking notification to avoid freezing Emacs in timer context."
  (message "DBear: Backend failure - %s. Use M-x dbear-core-restart to restart." reason)
  (run-with-timer 0 nil
    (lambda ()
      (when (y-or-n-p (format "DBear backend issue (%s). Restart? " reason))
        (dbear-core-restart)))))

(defun dbear-session-start-heartbeat ()
  "Start the heartbeat timer."
  (dbear-session-stop-heartbeat)
  (setq dbear-session--last-heartbeat-response (float-time))
  (setq dbear-session--heartbeat-timer
        (run-with-timer
         dbear-session-heartbeat-interval
         dbear-session-heartbeat-interval
         (lambda ()
           (dbear-session--heartbeat)
           (run-with-timer 2 nil #'dbear-session--check-heartbeat)))))

(defun dbear-session-stop-heartbeat ()
  "Stop the heartbeat timer."
  (when dbear-session--heartbeat-timer
    (cancel-timer dbear-session--heartbeat-timer)
    (setq dbear-session--heartbeat-timer nil)))

;;; Connection Management

(defun dbear-session-get-connection (connection-id)
  "Get connection info for CONNECTION-ID."
  (gethash connection-id dbear-session--connections))

(defun dbear-session-list-connections ()
  "List all active connections."
  (let (connections)
    (maphash (lambda (_id conn) (push conn connections))
             dbear-session--connections)
    (nreverse connections)))

(cl-defun dbear-session-connect (&key id driver host port database user password
                                      save-password callback error-callback buffer)
  "Connect to database with session tracking."
  (let ((conn-id (or id (format "conn-%s-%d"
                                (format-time-string "%s")
                                (random 10000)))))
    (dbear-session-request
     "connect"
     `((id . ,conn-id)
       (driver . ,driver)
       (host . ,host)
       (port . ,port)
       (database . ,database)
       (user . ,user)
       (password . ,password)
       (save_password . ,save-password))
     :buffer buffer
     :callback (lambda (response)
                (let ((conn (dbear-session-conn-info--create
                             :id conn-id
                             :name (format "%s@%s" database (or host "localhost"))
                             :driver driver
                             :host host
                             :port port
                             :database database
                             :user user
                             :state 'connected
                             :created-at (current-time)
                             :last-used-at (current-time)
                             :buffers nil)))
                  (puthash conn-id conn dbear-session--connections)
                  (when callback (funcall callback response))))
     :error-callback error-callback)))

(cl-defun dbear-session-disconnect (connection-id &key callback error-callback buffer)
  "Disconnect CONNECTION-ID with cleanup."
  (dbear-session-request
   "disconnect"
   `((connection_id . ,connection-id))
   :buffer buffer
   :callback (lambda (response)
              (remhash connection-id dbear-session--connections)
              (when callback (funcall callback response)))
   :error-callback error-callback))

(defun dbear-session-connection-touch (connection-id)
  "Update last-used timestamp for CONNECTION-ID."
  (let ((conn (gethash connection-id dbear-session--connections)))
    (when conn
      (setf (dbear-session-conn-info-last-used-at conn) (current-time)))))

;;; Query with Session Tracking

(cl-defun dbear-session-execute (connection-id sql &key params fetch-size
                                               callback error-callback buffer)
  "Execute SQL on CONNECTION-ID with session tracking."
  (dbear-session-connection-touch connection-id)
  (dbear-session-request
   "query"
   `((connection_id . ,connection-id)
     (sql . ,sql)
     (params . ,(or params []))
     (fetch_size . ,(or fetch-size 1000)))
   :buffer buffer
   :callback callback
   :error-callback error-callback))

;;; Initialization

(defun dbear-session--on-core-started ()
  "Handle core process start: begin heartbeat."
  (dbear-session-start-heartbeat))

(defun dbear-session--on-core-stopped ()
  "Handle core process stop: clean up all session state."
  (dbear-session-stop-heartbeat)
  (clrhash dbear-session--connections)
  (clrhash dbear-session--buffer-requests)
  (clrhash dbear-session--request-buffers))

(add-hook 'dbear-core--started-hook #'dbear-session--on-core-started)
(add-hook 'dbear-core--stopped-hook #'dbear-session--on-core-stopped)

;;; Sync from dbear-connect module

(defun dbear-session--sync-from-connect (conn-id)
  "Sync connection info from dbear-connect module."
  (when (fboundp 'dbear-connect-get-active)
    (let ((info (dbear-connect-get-active conn-id)))
      (when info
        (puthash conn-id
                 (dbear-session-conn-info--create
                  :id conn-id
                  :name (or (alist-get 'name info) conn-id)
                  :driver (alist-get 'driver info)
                  :host (alist-get 'host info)
                  :port (alist-get 'port info)
                  :database (alist-get 'database info)
                  :user (alist-get 'user info)
                  :state 'connected
                  :created-at (current-time)
                  :last-used-at (current-time))
                 dbear-session--connections)))))

(defun dbear-session--remove-connection (conn-id)
  "Remove connection from session tracking."
  (remhash conn-id dbear-session--connections))

(add-hook 'dbear-connect--connection-added-hook #'dbear-session--sync-from-connect)
(add-hook 'dbear-connect--connection-removed-hook #'dbear-session--remove-connection)

(provide 'dbear-session)
;;; dbear-session.el ends here
