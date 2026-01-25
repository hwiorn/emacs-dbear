;;; dbear-error.el --- DBear Error Handling -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Centralized error handling for DBear.
;; Provides:
;; - Error classification and categorization
;; - User-friendly error messages
;; - Error recovery suggestions
;; - Error logging and history

;;; Code:

(require 'cl-lib)

;;; Customization

(defgroup dbear-error nil
  "DBear error handling settings."
  :group 'dbear
  :prefix "dbear-error-")

(defcustom dbear-error-show-details t
  "Whether to show detailed error information."
  :type 'boolean
  :group 'dbear-error)

(defcustom dbear-error-show-suggestions nil
  "Whether to show recovery suggestions in error messages."
  :type 'boolean
  :group 'dbear-error)

(defcustom dbear-error-log-to-buffer t
  "Whether to log errors to *DBear Errors* buffer."
  :type 'boolean
  :group 'dbear-error)

(defcustom dbear-error-max-history 100
  "Maximum number of errors to keep in history."
  :type 'integer
  :group 'dbear-error)

;;; Error Categories

(defconst dbear-error-categories
  '((connection . "Connection Error")
    (authentication . "Authentication Error")
    (query . "Query Error")
    (syntax . "SQL Syntax Error")
    (permission . "Permission Denied")
    (timeout . "Timeout")
    (network . "Network Error")
    (driver . "Driver Error")
    (internal . "Internal Error")
    (unknown . "Unknown Error"))
  "Error category definitions.")

;;; Error Patterns

(defconst dbear-error-patterns
  '(;; Connection errors
    ("Connection refused" . connection)
    ("Connection reset" . connection)
    ("Connection timed out" . timeout)
    ("Unable to connect" . connection)
    ("No route to host" . network)
    ("Host not found" . network)
    ("Unknown host" . network)
    ("Socket closed" . connection)
    ("Connection closed" . connection)
    ("SSL.*handshake" . connection)
    ("TLS.*error" . connection)
    
    ;; Authentication errors
    ("password authentication failed" . authentication)
    ("Access denied" . authentication)
    ("Login failed" . authentication)
    ("Invalid username" . authentication)
    ("Invalid password" . authentication)
    ("Authentication failed" . authentication)
    ("ORA-01017" . authentication)
    ("SQLSTATE 28" . authentication)
    
    ;; Permission errors
    ("permission denied" . permission)
    ("Access denied for user" . permission)
    ("Insufficient privileges" . permission)
    ("ORA-01031" . permission)
    ("SQLSTATE 42" . permission)
    
    ;; SQL syntax errors
    ("syntax error" . syntax)
    ("Syntax error" . syntax)
    ("parse error" . syntax)
    ("unexpected token" . syntax)
    ("near \"" . syntax)
    ("SQL_ERROR" . syntax)
    ("SQLITE_ERROR" . syntax)
    ("ORA-00900" . syntax)
    ("ORA-00933" . syntax)
    ("ORA-00942" . syntax)
    ("SQLSTATE 42000" . syntax)
    
    ;; Query errors
    ("column.*does not exist" . query)
    ("table.*does not exist" . query)
    ("relation.*does not exist" . query)
    ("Unknown column" . query)
    ("Unknown table" . query)
    ("Duplicate entry" . query)
    ("Constraint violation" . query)
    ("Foreign key constraint" . query)
    ("ORA-00904" . query)
    ("ORA-00001" . query)
    
    ;; Timeout errors
    ("timeout" . timeout)
    ("Timeout" . timeout)
    ("timed out" . timeout)
    ("Query timed out" . timeout)
    ("QUERY_TIMEOUT" . timeout)
    ("Query cancelled" . timeout)
    ("Statement cancelled" . timeout)
    
    ;; Driver errors
    ("Driver not found" . driver)
    ("No suitable driver" . driver)
    ("JDBC driver" . driver)
    ("ClassNotFoundException" . driver))
  "Patterns to categorize errors.")

;;; Recovery Suggestions

(defconst dbear-error-recovery-suggestions
  '((connection . ("Check if the database server is running"
                   "Verify the host and port are correct"
                   "Check firewall settings"
                   "Try using SSH tunnel if connecting remotely"))
    (authentication . ("Verify username and password"
                       "Check if the user has access to the database"
                       "Ensure the authentication method is correct"))
    (permission . ("Request necessary permissions from DBA"
                   "Check if the user has required grants"
                   "Verify schema/table ownership"))
    (syntax . ("Check SQL syntax for typos"
               "Verify table and column names"
               "Use the query formatter (C-c C-f)"))
    (query . ("Verify table and column names exist"
              "Check for constraint violations"
              "Review the query logic"))
    (timeout . ("Optimize the query for better performance"
                "Add appropriate indexes"
                "Consider breaking into smaller queries"
                "Increase timeout setting (DBEAR_QUERY_TIMEOUT_MS or timeout_ms)"))
    (network . ("Check network connectivity"
                "Verify DNS resolution"
                "Check proxy settings"))
    (driver . ("Download the required driver"
               "Check driver compatibility"
               "Verify JDBC URL format"))
    (internal . ("Try restarting DBear"
                 "Check the *DBear Errors* buffer for details"
                 "Report the issue if it persists")))
  "Recovery suggestions for each error category.")

;;; Error History

(defvar dbear-error--history nil
  "List of recent errors.")

(defvar dbear-error--buffer-name "*DBear Errors*"
  "Name of the error log buffer.")

;;; Error Structure

(cl-defstruct (dbear-error (:constructor dbear-error--create))
  "Structure representing a DBear error."
  timestamp
  category
  message
  details
  context
  suggestions)

;;; Core Functions

(defun dbear-error-categorize (error-message)
  "Categorize ERROR-MESSAGE into an error category."
  (let ((category 'unknown))
    (cl-loop for (pattern . cat) in dbear-error-patterns
             when (string-match-p pattern error-message)
             do (setq category cat)
             and return category)
    category))

(defun dbear-error-get-suggestions (category)
  "Get recovery suggestions for error CATEGORY."
  (or (alist-get category dbear-error-recovery-suggestions)
      '("Check the error message for details"
        "Try the operation again"
        "Contact support if the issue persists")))

(defun dbear-error-format-message (error-message &optional context)
  "Format ERROR-MESSAGE for display with optional CONTEXT."
  (let* ((category (dbear-error-categorize error-message))
         (category-name (alist-get category dbear-error-categories))
         (suggestions (dbear-error-get-suggestions category)))
    (concat
     (propertize (format "[%s] " category-name) 'face 'error)
     error-message
      (when (and dbear-error-show-details dbear-error-show-suggestions suggestions)
        (concat "\n\n"
                (propertize "Suggestions:\n" 'face 'bold)
                (mapconcat (lambda (s) (concat "  • " s))
                           suggestions "\n"))))))

(defun dbear-error-handle (error-message &optional context silent)
  "Handle ERROR-MESSAGE with optional CONTEXT.
If SILENT is non-nil, don't display to user."
  (let* ((category (dbear-error-categorize error-message))
         (suggestions (dbear-error-get-suggestions category))
         (err (dbear-error--create
               :timestamp (current-time)
               :category category
               :message error-message
               :details nil
               :context context
               :suggestions suggestions)))
    ;; Add to history
    (push err dbear-error--history)
    (when (> (length dbear-error--history) dbear-error-max-history)
      (setq dbear-error--history
            (cl-subseq dbear-error--history 0 dbear-error-max-history)))
    ;; Log to buffer
    (when dbear-error-log-to-buffer
      (dbear-error--log-to-buffer err))
    ;; Display to user
    (unless silent
      (message "%s" (dbear-error-format-message error-message context)))
    err))

(defun dbear-error--log-to-buffer (err)
  "Log error ERR to the error buffer."
  (let ((buf (get-buffer-create dbear-error--buffer-name)))
    (with-current-buffer buf
      (goto-char (point-max))
      (let ((inhibit-read-only t))
        (insert (format-time-string "[%Y-%m-%d %H:%M:%S] "
                                    (dbear-error-timestamp err)))
        (insert (propertize
                 (format "[%s] "
                         (alist-get (dbear-error-category err)
                                    dbear-error-categories))
                 'face 'error))
        (insert (dbear-error-message err))
        (when (dbear-error-context err)
          (insert (format "\n  Context: %s" (dbear-error-context err))))
        (insert "\n")))))

;;; Interactive Commands

(defun dbear-error-show-log ()
  "Show the DBear error log buffer."
  (interactive)
  (let ((buf (get-buffer-create dbear-error--buffer-name)))
    (with-current-buffer buf
      (unless (eq major-mode 'special-mode)
        (special-mode)
        (setq-local truncate-lines t)))
    (pop-to-buffer buf)))

(defun dbear-error-clear-log ()
  "Clear the DBear error log."
  (interactive)
  (setq dbear-error--history nil)
  (when-let ((buf (get-buffer dbear-error--buffer-name)))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer))))
  (message "DBear error log cleared"))

(defun dbear-error-show-last ()
  "Show details of the last error."
  (interactive)
  (if dbear-error--history
      (let* ((err (car dbear-error--history))
             (category (dbear-error-category err))
             (suggestions (dbear-error-suggestions err)))
        (with-help-window "*DBear Last Error*"
          (princ (format "Category: %s\n\n"
                         (alist-get category dbear-error-categories)))
          (princ (format "Message:\n%s\n\n" (dbear-error-message err)))
          (when (dbear-error-context err)
            (princ (format "Context:\n%s\n\n" (dbear-error-context err))))
          (when dbear-error-show-suggestions
            (princ "Suggestions:\n")
            (dolist (s suggestions)
              (princ (format "  • %s\n" s))))
          (princ (format "\nTime: %s\n"
                         (format-time-string "%Y-%m-%d %H:%M:%S"
                                             (dbear-error-timestamp err))))))
    (message "No errors in history")))

;;; Wrapper Functions

(defun dbear-error-wrap-callback (callback context)
  "Wrap CALLBACK to handle errors with CONTEXT."
  (lambda (response)
    (if (and (listp response)
             (equal (alist-get 'type response) "error"))
        (dbear-error-handle (alist-get 'message response) context)
      (funcall callback response))))

(defun dbear-error-wrap-error-callback (error-callback context)
  "Wrap ERROR-CALLBACK to handle errors with CONTEXT."
  (lambda (error-message)
    (dbear-error-handle error-message context)
    (when error-callback
      (funcall error-callback error-message))))

;;; Connection-specific Helpers

(defun dbear-error-connection-failed (host port error-message)
  "Handle connection failure to HOST:PORT with ERROR-MESSAGE."
  (dbear-error-handle
   error-message
   (format "Connecting to %s:%s" host port)))

(defun dbear-error-query-failed (sql error-message)
  "Handle query failure for SQL with ERROR-MESSAGE."
  (let ((sql-preview (if (> (length sql) 100)
                         (concat (substring sql 0 97) "...")
                       sql)))
    (dbear-error-handle
     error-message
     (format "Executing: %s" sql-preview))))

(defun dbear-error-driver-missing (driver-id)
  "Handle missing driver DRIVER-ID."
  (dbear-error-handle
   (format "Driver '%s' is not available" driver-id)
   "Loading database driver"))

(provide 'dbear-error)
;;; dbear-error.el ends here
