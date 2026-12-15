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

(defun ob-dbear--fetch-all-pages (conn-id result-data deadline)
  "Fetch remaining cursor pages for CONN-ID and RESULT-DATA before DEADLINE.
Closes the cursor on error or timeout so backend resources are never leaked."
  (let* ((has-more (eq (alist-get 'has_more result-data) t))
         (cursor-id (alist-get 'cursor_id result-data))
         (all-rows (let ((r (alist-get 'rows result-data)))
                     (if (vectorp r) (append r nil) (copy-sequence r)))))
    (if (not (and has-more cursor-id))
        result-data
      (unwind-protect
          (progn
            (while (and has-more cursor-id)
              (let ((remaining (- deadline (float-time))))
                (when (<= remaining 0)
                  (error "DBear Org-Babel pagination timed out (partial result discarded)")))
              (let ((page-done nil)
                    (page-data nil)
                    (page-err nil))
                (dbear-core-fetch-more
                 conn-id
                 :cursor-id cursor-id
                 :fetch-size 1000
                 :callback (lambda (resp)
                             (let ((d (alist-get 'data resp)))
                               (setq page-data (or (alist-get 'query_result d) d)
                                     page-done t)))
                 :error-callback (lambda (err)
                                   (setq page-err err
                                         page-done t)))
                (while (and (not page-done) (< (float-time) deadline))
                  (accept-process-output nil 0.05))
                (cond
                 (page-err (error "DBear Org-Babel fetch_more error: %s" page-err))
                 ((not page-done) (error "DBear Org-Babel fetch_more timed out"))
                 (t
                  (let ((new-rows (alist-get 'rows page-data)))
                    (setq all-rows (nconc all-rows
                                          (if (vectorp new-rows)
                                              (append new-rows nil)
                                            (copy-sequence new-rows)))
                          has-more (eq (alist-get 'has_more page-data) t)
                          cursor-id (or (alist-get 'cursor_id page-data) cursor-id)))))))
            (let ((merged (copy-alist result-data)))
              (setf (alist-get 'rows merged) all-rows
                    (alist-get 'has_more merged) :false)
              merged))
        (when (and cursor-id (fboundp 'dbear-core-running-p) (dbear-core-running-p))
          (ignore-errors
            (dbear-core-request "close_cursor"
                                `((connection_id . ,conn-id)
                                  (cursor_id . ,cursor-id))
                                :callback #'ignore
                                :error-callback #'ignore
                                :timeout 5)))))))

;;;###autoload
(defun org-babel-execute:dbear (body params)
  "Execute SQL BODY via DBear using Org-Babel header PARAMS.
Supported headers: `:conn', `:format' (table|json|raw), `:timeout', `:var'."
  (require 'dbear-core)
  (require 'dbear-safety)
  (require 'dbear-query)
  (let* ((conn-id (cdr (assq :conn params)))
         (format-type (or (cdr (assq :format params)) "table"))
         (timeout (max 1 (or (cdr (assq :timeout params)) 30)))
         (timeout-ms (* (round timeout) 1000))
         (vars (ob-dbear--extract-vars params))
         (done nil)
         (result-data nil)
         (err-msg nil)
         (req-id nil)
         (deadline (+ (float-time) timeout)))
    (unless conn-id
      (user-error "Org-Babel dbear block requires :conn header argument"))
    (let* ((dbear-query--connection-id conn-id)
           (sql (if vars
                    (dbear-query--substitute-parameters body vars)
                  body)))
      (dbear-query--ensure-tx-ready conn-id)
      (let ((stmts (dbear-query--split-statements sql)))
        (unless stmts
          (user-error "Org-Babel dbear block contains no SQL statements"))
        (dolist (stmt stmts)
          (dbear-safety-check-execution conn-id stmt)))
      (dbear-core-query
       conn-id sql
       :timeout-ms timeout-ms
       :callback (lambda (resp)
                   (let ((data (alist-get 'data resp)))
                     (setq result-data (or (alist-get 'query_result data) data)
                           done t)))
       :error-callback (lambda (err)
                         (setq err-msg err
                               done t))))
    (setq req-id (and (boundp 'dbear-core--last-request-id) dbear-core--last-request-id))
    (while (and (not done) (< (float-time) deadline))
      (accept-process-output nil 0.05))
    (cond
     (err-msg (error "DBear Org-Babel error: %s" err-msg))
     ((not done)
      (when (and (fboundp 'dbear-core-running-p) (dbear-core-running-p))
        (ignore-errors
          (dbear-core-request "cancel_query"
                              (delq nil
                                    `((connection_id . ,conn-id)
                                      (cancel_queued . :false)
                                      ,(when req-id `(target_request_id . ,req-id))))
                              :callback #'ignore
                              :error-callback #'ignore
                              :timeout 5)))
      (error "DBear Org-Babel query timed out after %ds (cancel requested; verify DB state before retrying)"
             timeout))
     (t
      (let ((complete-data (ob-dbear--fetch-all-pages conn-id result-data deadline)))
        (ob-dbear--format-result complete-data format-type))))))

(provide 'ob-dbear)
;;; ob-dbear.el ends here
