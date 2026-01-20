;;; dbear-query.el --- SQL query editor for DBear -*- lexical-binding: t; -*-

;;; Code:

(require 'dbear)
(require 'sql)

(defvar dbear-query-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map sql-mode-map)
    (define-key map (kbd "C-c C-c") #'dbear-query-execute)
    (define-key map (kbd "C-c C-e") #'dbear-query-explain)
    (define-key map (kbd "C-c C-q") #'dbear-query-quit)
    map))

(define-derived-mode dbear-query-mode sql-mode "DBear-SQL"
  "Major mode for DBear SQL queries."
  :group 'dbear)

(defvar-local dbear-query--connection nil)

(defun dbear-query-open (connection)
  "Open a query editor for CONNECTION."
  (interactive
   (list (dbear-select-connection)))
  (let ((buf (generate-new-buffer
              (format "*DBear Query: %s*" (oref connection name)))))
    (with-current-buffer buf
      (dbear-query-mode)
      (setq dbear-query--connection connection)
      (setq header-line-format
            (format " Connection: %s" (oref connection name))))
    (pop-to-buffer buf)))

(defun dbear-select-connection ()
  "Prompt user to select a connection."
  (let ((connections nil))
    (maphash (lambda (id conn)
               (push (cons (oref conn name) conn) connections))
             dbear--connections)
    (if connections
        (let ((name (completing-read "Connection: " connections nil t)))
          (cdr (assoc name connections)))
      (user-error "No connections available. Use M-x dbear-connect"))))

(defun dbear-query-execute ()
  "Execute the current query."
  (interactive)
  (unless dbear-query--connection
    (user-error "No connection for this buffer"))
  (let ((sql (if (use-region-p)
                 (buffer-substring-no-properties (region-beginning) (region-end))
               (buffer-substring-no-properties (point-min) (point-max)))))
    (message "Executing: %s" (truncate-string-to-width sql 50))
    (dbear--execute-query dbear-query--connection sql)))

(defun dbear--execute-query (connection sql)
  "Execute SQL on CONNECTION and display results."
  (message "Executing query on %s..." (oref connection name))
  (let ((columns '("id" "name" "value"))
        (rows '((1 "test1" "value1")
                (2 "test2" "value2")
                (3 "test3" "value3"))))
    (require 'dbear-result)
    (dbear-display-results columns rows)))

(defun dbear-query-explain ()
  "Explain the current query."
  (interactive)
  (message "Explain not yet implemented"))

(defun dbear-query-quit ()
  "Quit the query editor."
  (interactive)
  (kill-buffer))

(provide 'dbear-query)
;;; dbear-query.el ends here
