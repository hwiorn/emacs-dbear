;;; dbear-async.el --- DBear Async Utilities -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Async coordination utilities for DBear.
;; Provides `dbear-async-barrier' for coordinating multiple parallel
;; async requests with error aggregation and timeout support.
;;
;; Usage:
;;   (let ((barrier (dbear-async-barrier-create
;;                   :count 3
;;                   :callback (lambda (results errors)
;;                               (message "Done: %d results, %d errors"
;;                                        (length results) (length errors)))
;;                   :timeout 30
;;                   :buffer (current-buffer))))
;;     (dbear-core-metadata conn "tables"
;;       :callback (dbear-async-barrier-cb barrier 'tables)
;;       :error-callback (dbear-async-barrier-err barrier 'tables))
;;     ...)

;;; Code:

(require 'cl-lib)

;;; Barrier Structure

(cl-defstruct (dbear-async-barrier
               (:constructor dbear-async-barrier--create))
  "Coordinates multiple parallel async operations.
Collects results and errors, calls final callback when all complete."
  (count 0 :documentation "Total number of expected completions.")
  (pending 0 :documentation "Remaining pending operations.")
  (results nil :documentation "Alist of (KEY . VALUE) for successful results.")
  (errors nil :documentation "Alist of (KEY . ERROR-MESSAGE) for failures.")
  (callback nil :documentation "Function called with (RESULTS ERRORS) on completion.")
  (buffer nil :documentation "Buffer to check liveness before calling callback.")
  (timer nil :documentation "Timeout timer, if any.")
  (completed-p nil :documentation "Whether the barrier has already fired.")
  (cancelled-p nil :documentation "Non-nil when barrier has been cancelled."))

(defun dbear-async-barrier-create (&rest args)
  "Create a new async barrier.
Keyword arguments:
  :count     - Number of expected completions (required).
  :callback  - Function called with (RESULTS ERRORS) when all complete.
  :buffer    - If non-nil, callback only fires if buffer is alive.
  :timeout   - Timeout in seconds.  If exceeded, fires with partial results."
  (let* ((count (plist-get args :count))
         (callback (plist-get args :callback))
         (buffer (plist-get args :buffer))
         (timeout (plist-get args :timeout))
         (barrier (dbear-async-barrier--create
                   :count count
                   :pending count
                   :callback callback
                   :buffer buffer)))
    (when (and timeout (> timeout 0))
      (setf (dbear-async-barrier-timer barrier)
            (run-with-timer
             timeout nil
             (lambda ()
               (unless (dbear-async-barrier-completed-p barrier)
                 (push (cons '__timeout
                             (format "Barrier timed out after %ds with %d/%d pending"
                                     timeout
                                     (dbear-async-barrier-pending barrier)
                                     count))
                       (dbear-async-barrier-errors barrier))
                 (dbear-async-barrier--fire barrier))))))
    ;; Handle count=0: fire immediately (no operations expected)
    (when (<= count 0)
      (dbear-async-barrier--fire barrier))
    barrier))

(defun dbear-async-barrier-cancel (barrier)
  "Cancel BARRIER, preventing future callbacks from firing.
Also cancels the timeout timer if active."
  (setf (dbear-async-barrier-cancelled-p barrier) t)
  (setf (dbear-async-barrier-completed-p barrier) t)
  (let ((timer (dbear-async-barrier-timer barrier)))
    (when (and timer (timerp timer))
      (cancel-timer timer)
      (setf (dbear-async-barrier-timer barrier) nil))))

(defun dbear-async-barrier--fire (barrier)
  "Fire the BARRIER callback if not already completed."
  (when (dbear-async-barrier-cancelled-p barrier)
    (cl-return-from dbear-async-barrier--fire nil))
  (unless (dbear-async-barrier-completed-p barrier)
    (setf (dbear-async-barrier-completed-p barrier) t)
    ;; Cancel timeout timer if still active
    (when-let ((timer (dbear-async-barrier-timer barrier)))
      (cancel-timer timer)
      (setf (dbear-async-barrier-timer barrier) nil))
    ;; Call callback, checking buffer liveness; protect against callback errors
    ;; so they don't break the process filter call stack.
    (let ((cb (dbear-async-barrier-callback barrier))
          (buf (dbear-async-barrier-buffer barrier))
          (results (nreverse (dbear-async-barrier-results barrier)))
          (errors (nreverse (dbear-async-barrier-errors barrier))))
      (when cb
        (condition-case err
            (if buf
                (when (buffer-live-p buf)
                  (with-current-buffer buf
                    (funcall cb results errors)))
              (funcall cb results errors))
          (error
           (message "DBear barrier callback error: %s"
                    (error-message-string err))))))))

(defun dbear-async-barrier--decrement (barrier)
  "Decrement pending count on BARRIER and fire if done."
  (cl-decf (dbear-async-barrier-pending barrier))
  (when (<= (dbear-async-barrier-pending barrier) 0)
    (dbear-async-barrier--fire barrier)))

(defun dbear-async-barrier-cb (barrier key)
  "Return a success callback for BARRIER that stores result under KEY."
  (lambda (response)
    (unless (or (dbear-async-barrier-cancelled-p barrier)
                (dbear-async-barrier-completed-p barrier))
      (push (cons key response) (dbear-async-barrier-results barrier))
      (dbear-async-barrier--decrement barrier))))

(defun dbear-async-barrier-err (barrier key)
  "Return an error callback for BARRIER that stores error under KEY."
  (lambda (error-message)
    (unless (or (dbear-async-barrier-cancelled-p barrier)
                (dbear-async-barrier-completed-p barrier))
      (push (cons key error-message) (dbear-async-barrier-errors barrier))
      (dbear-async-barrier--decrement barrier))))

(defun dbear-async-barrier-report-errors (errors &optional context)
  "Report ERRORS from a barrier completion to the user.
CONTEXT is an optional string describing what was being done."
  (when errors
    (let ((timeout-err (assq '__timeout errors))
          (other-errs (cl-remove-if (lambda (e) (eq (car e) '__timeout)) errors)))
      (when timeout-err
        (message "DBear: %s" (cdr timeout-err)))
      (when other-errs
        (message "DBear%s: %d error(s): %s"
                 (if context (format " [%s]" context) "")
                 (length other-errs)
                 (mapconcat (lambda (e) (format "%s: %s" (car e) (cdr e)))
                            other-errs "; "))))))

(provide 'dbear-async)
;;; dbear-async.el ends here
