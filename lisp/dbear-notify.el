;;; dbear-notify.el --- DBear Desktop Notifications -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, notifications

;;; Commentary:
;;
;; This file implements cross-platform desktop notifications for DBear.
;; Notifications are shown when DBear is not focused and operations complete.
;;
;; Supported platforms:
;; - macOS: Uses osascript (AppleScript) or terminal-notifier
;; - Linux: Uses notify-send (libnotify) or dbus
;; - Windows: Uses powershell toast notifications

;;; Code:

(require 'cl-lib)

(declare-function dbus-call-method "dbus")
(declare-function dbus-ping "dbus")

;;; Customization

(defgroup dbear-notify nil
  "DBear notification settings."
  :group 'dbear
  :prefix "dbear-notify-")

(defcustom dbear-notify-on-completion t
  "Whether to show desktop notifications when operations complete.
Notifications are only shown when Emacs or DBear buffers are not focused."
  :type 'boolean
  :group 'dbear-notify)

(defcustom dbear-notify-on-error t
  "Whether to show desktop notifications on errors."
  :type 'boolean
  :group 'dbear-notify)

(defcustom dbear-notify-min-duration 2
  "Minimum query duration (seconds) before showing notification.
Queries completing faster than this won't trigger notifications."
  :type 'number
  :group 'dbear-notify)

(defcustom dbear-notify-sound t
  "Whether to play a sound with notifications (platform dependent)."
  :type 'boolean
  :group 'dbear-notify)

(defcustom dbear-notify-method 'auto
  "Method to use for notifications.
`auto' will detect the best method for the current platform."
  :type '(choice (const :tag "Auto-detect" auto)
                 (const :tag "macOS osascript" osascript)
                 (const :tag "terminal-notifier (macOS)" terminal-notifier)
                 (const :tag "notify-send (Linux)" notify-send)
                 (const :tag "D-Bus (Linux)" dbus)
                 (const :tag "PowerShell (Windows)" powershell)
                 (const :tag "Disabled" none))
  :group 'dbear-notify)

;;; Internal Variables

(defvar dbear-notify--method-cache nil
  "Cached notification method after auto-detection.")

;;; Platform Detection

(defun dbear-notify--detect-method ()
  "Detect the best notification method for the current platform."
  (or dbear-notify--method-cache
      (setq dbear-notify--method-cache
            (cond
             ;; Explicit setting
             ((not (eq dbear-notify-method 'auto))
              dbear-notify-method)
             ;; macOS
             ((eq system-type 'darwin)
              (cond
               ((executable-find "terminal-notifier") 'terminal-notifier)
               (t 'osascript)))
             ;; Linux
             ((memq system-type '(gnu/linux gnu))
              (cond
               ((executable-find "notify-send") 'notify-send)
               ((and (featurep 'dbusbind) (dbus-ping :session "org.freedesktop.Notifications")) 'dbus)
               (t 'none)))
             ;; Windows
             ((memq system-type '(windows-nt cygwin ms-dos))
              'powershell)
             ;; Unknown
             (t 'none)))))

;;; Focus Detection

(defun dbear-notify--dbear-focused-p ()
  "Return non-nil if a DBear buffer is currently focused."
  (and (frame-focus-state)
       (let ((buf (current-buffer)))
         (or (string-prefix-p "*DBear" (buffer-name buf))
             (with-current-buffer buf
               (derived-mode-p 'dbear-query-mode
                               'dbear-result-mode
                               'dbear-browser-mode))))))

(defun dbear-notify--should-notify-p ()
  "Return non-nil if we should show a notification."
  (and dbear-notify-on-completion
       (not (dbear-notify--dbear-focused-p))))

;;; Notification Senders

(defun dbear-notify--escape-string (str)
  "Escape STR for shell command use."
  (replace-regexp-in-string "[\\\\\"]" "\\\\\\&"
                            (replace-regexp-in-string "'" "'\\\\''" str)))

(defun dbear-notify--escape-xml (str)
  "Escape STR for safe embedding in XML content."
  (let ((s (replace-regexp-in-string "&" "&amp;" str)))
    (setq s (replace-regexp-in-string "<" "&lt;" s))
    (setq s (replace-regexp-in-string ">" "&gt;" s))
    (setq s (replace-regexp-in-string "\"" "&quot;" s))
    (replace-regexp-in-string "'" "&apos;" s)))

(defun dbear-notify--send-osascript (title message)
  "Send notification using macOS osascript.
TITLE is the notification title, MESSAGE is the body."
  (let ((script (format "display notification %S with title %S%s"
                        message
                        title
                        (if dbear-notify-sound " sound name \"Glass\"" ""))))
    (start-process "dbear-notify" nil "osascript" "-e" script)))

(defun dbear-notify--send-terminal-notifier (title message)
  "Send notification using terminal-notifier on macOS.
TITLE is the notification title, MESSAGE is the body."
  (let ((args (list "-title" title
                    "-message" message
                    "-group" "dbear"
                    "-sender" "org.gnu.Emacs")))
    (when dbear-notify-sound
      (setq args (append args '("-sound" "Glass"))))
    (apply #'start-process "dbear-notify" nil "terminal-notifier" args)))

(defun dbear-notify--send-notify-send (title message)
  "Send notification using notify-send on Linux.
TITLE is the notification title, MESSAGE is the body."
  (let ((args (list "-a" "DBear"
                    "-i" "emacs"
                    title
                    message)))
    (apply #'start-process "dbear-notify" nil "notify-send" args)))

(defun dbear-notify--send-dbus (title message)
  "Send notification using D-Bus on Linux.
TITLE is the notification title, MESSAGE is the body."
  (when (featurep 'dbusbind)
    (dbus-call-method
     :session
     "org.freedesktop.Notifications"
     "/org/freedesktop/Notifications"
     "org.freedesktop.Notifications"
     "Notify"
     "DBear"                            ; app_name
     0                                  ; replaces_id
     "emacs"                            ; app_icon
     title                              ; summary
     message                            ; body
     '(:array)                          ; actions
     '(:array :signature "{sv}")        ; hints
     5000)))                            ; timeout (ms)

(defun dbear-notify--send-powershell (title message)
  "Send notification using PowerShell on Windows.
TITLE is the notification title, MESSAGE is the body."
  (let* ((xml-title (dbear-notify--escape-xml title))
         (xml-message (dbear-notify--escape-xml message))
         (escaped-title (dbear-notify--escape-string xml-title))
         (escaped-message (dbear-notify--escape-string xml-message))
         (script (format
                  "[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null; \
[Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null; \
$template = '<toast><visual><binding template=\"ToastText02\"><text id=\"1\">%s</text><text id=\"2\">%s</text></binding></visual></toast>'; \
$xml = New-Object Windows.Data.Xml.Dom.XmlDocument; \
$xml.LoadXml($template); \
$toast = [Windows.UI.Notifications.ToastNotification]::new($xml); \
[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('DBear').Show($toast)"
                  escaped-title escaped-message)))
    (start-process "dbear-notify" nil "powershell" "-Command" script)))

;;; Public API

(defun dbear-notify (title message &optional type)
  "Show a desktop notification with TITLE and MESSAGE.
TYPE can be `success', `error', or `info' (default)."
  (when (or (and (eq type 'error) dbear-notify-on-error)
            (dbear-notify--should-notify-p))
    (let ((method (dbear-notify--detect-method))
          (full-title (format "DBear: %s" title)))
      (pcase method
        ('osascript (dbear-notify--send-osascript full-title message))
        ('terminal-notifier (dbear-notify--send-terminal-notifier full-title message))
        ('notify-send (dbear-notify--send-notify-send full-title message))
        ('dbus (dbear-notify--send-dbus full-title message))
        ('powershell (dbear-notify--send-powershell full-title message))
        ('none nil)
        (_ nil)))))

(defun dbear-notify-query-complete (sql row-count duration)
  "Notify that a query completed.
SQL is the query, ROW-COUNT is the number of rows, DURATION is seconds."
  (when (and dbear-notify-on-completion
             (>= duration dbear-notify-min-duration)
             (dbear-notify--should-notify-p))
    (let* ((sql-preview (if (> (length sql) 50)
                            (concat (substring sql 0 47) "...")
                          sql))
           (message (format "%d rows in %.1fs\n%s" row-count duration sql-preview)))
      (dbear-notify "Query Complete" message 'success))))

(defun dbear-notify-query-error (sql error-message)
  "Notify that a query failed.
SQL is the query, ERROR-MESSAGE is the error."
  (when (and dbear-notify-on-error
             (not (dbear-notify--dbear-focused-p)))
    (let* ((sql-preview (if (> (length sql) 30)
                            (concat (substring sql 0 27) "...")
                          sql))
           (message (format "%s\n%s" error-message sql-preview)))
      (dbear-notify "Query Failed" message 'error))))

(defun dbear-notify-connection-established (database)
  "Notify that a connection to DATABASE was established."
  (when (dbear-notify--should-notify-p)
    (dbear-notify "Connected" (format "Connected to %s" database) 'success)))

(defun dbear-notify-connection-lost (database)
  "Notify that connection to DATABASE was lost."
  (dbear-notify "Connection Lost" (format "Lost connection to %s" database) 'error))

;;; Test Function

(defun dbear-notify-test ()
  "Test the notification system."
  (interactive)
  (let ((method (dbear-notify--detect-method)))
    (message "Notification method: %s" method)
    (if (eq method 'none)
        (message "No notification method available!")
      (dbear-notify "Test" "This is a test notification from DBear." 'info)
      (message "Notification sent using %s" method))))

(provide 'dbear-notify)
;;; dbear-notify.el ends here
