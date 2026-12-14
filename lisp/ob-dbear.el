;;; ob-dbear.el --- Org-Babel Integration for DBear SQL Execution -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: org, babel, database, sql

;; This file is part of DBear.

;;; Commentary:
;;
;; Execute SQL source blocks inside Org-mode documents using active DBear
;; connections and insert results directly as Org tables, raw text, or JSON:
;;
;;   #+begin_src dbear :conn prod :var tenant=42 :format table
;;   SELECT id, name FROM users WHERE tenant_id = :tenant LIMIT 10;
;;   #+end_src

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'dbear-query)

(declare-function dbear-core-query "dbear-core")
(declare-function dbear-safety-check-execution "dbear-safety" (conn-id sql))

(defvar org-babel-default-header-args:dbear
  '((:results . "table")
    (:format  . "table")
    (:timeout . 30))
  "Default Org-Babel header arguments for `dbear' source blocks.")

(defun ob-dbear--extract-vars (params)
  "Extract `((NAME . VALUE) ...)' alist from Org-Babel PARAMS `:var' entries."
  (cl-loop for (k . v) in params
           when (eq k :var)
           collect (cons (format "%s" (car v)) (format "%s" (cdr v)))))

(defun ob-dbear--format-org-table (columns rows)
  "Convert DBear COLUMNS and ROWS into an Org-Babel table with `hline'."
  (let* ((col-list (if (vectorp columns) (append columns nil) columns))
         (row-list (if (vectorp rows) (append rows nil) rows))
         (headers (mapcar (lambda (c)
                            (or (alist-get 'name c)
                                (alist-get 'label c)
                                (format "%s" c)))
                          col-list))
         (norm-rows (mapcar (lambda (r)
                              (mapcar (lambda (cell)
                                        (cond
                                         ((or (null cell) (eq cell :null)) "NULL")
                                         (t cell)))
                                      (if (vectorp r) (append r nil) r)))
                            row-list)))
    (cons headers (cons 'hline norm-rows))))

(defun ob-dbear--format-result (data format-type)
  "Format query response DATA according to FORMAT-TYPE (`table', `json', `raw')."
  (let ((columns (alist-get 'columns data))
        (rows (alist-get 'rows data)))
    (pcase (format "%s" (or format-type "table"))
      ("json" (json-encode data))
      ("raw" (format "%S" rows))
      (_ (ob-dbear--format-org-table columns rows)))))

;;;###autoload
(defun org-babel-execute:dbear (body params)
  "Execute SQL BODY via DBear using Org-Babel header PARAMS.
Supported headers: `:conn', `:format' (table|json|raw), `:timeout', `:var'."
  (require 'dbear-core)
  (require 'dbear-safety)
  (let* ((conn-id (cdr (assq :conn params)))
         (format-type (or (cdr (assq :format params)) "table"))
         (timeout (or (cdr (assq :timeout params)) 30))
         (vars (ob-dbear--extract-vars params))
         (sql (if vars
                  (dbear-query--substitute-parameters body vars)
                body))
         (done nil)
         (result-data nil)
         (err-msg nil))
    (unless conn-id
      (user-error "Org-Babel dbear block requires :conn header argument"))
    (dbear-safety-check-execution conn-id sql)
    (dbear-core-query
     conn-id sql
     :callback (lambda (resp)
                 (let ((data (alist-get 'data resp)))
                   (setq result-data (or (alist-get 'query_result data) data)
                         done t)))
     :error-callback (lambda (err)
                       (setq err-msg err
                             done t)))
    (let ((deadline (+ (float-time) timeout)))
      (while (and (not done) (< (float-time) deadline))
        (accept-process-output nil 0.05)))
    (cond
     (err-msg (error "DBear Org-Babel error: %s" err-msg))
     ((not done) (error "DBear Org-Babel query timed out after %ds" timeout))
     (t (ob-dbear--format-result result-data format-type)))))

(provide 'ob-dbear)
;;; ob-dbear.el ends here
