;;; dbear-refactor.el --- DataGrip-Style SQL Refactoring & Quick-Fixes -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, sql, refactor

;; This file is part of DBear.

;;; Commentary:
;;
;; DataGrip-inspired SQL refactorings and code transformations:
;; - Extract selection/query into a CTE (`WITH <name> AS (...)')
;; - Uppercase SQL keywords safely (preserving string literals)
;; - Rename table alias across declarations and `alias.column' qualifiers

;;; Code:

(require 'cl-lib)
(require 'subr-x)

(defconst dbear-refactor--sql-keywords
  '("SELECT" "FROM" "WHERE" "AND" "OR" "NOT" "IN" "EXISTS" "LIKE" "ILIKE"
    "JOIN" "INNER" "LEFT" "RIGHT" "FULL" "OUTER" "CROSS" "ON" "USING"
    "GROUP" "BY" "HAVING" "ORDER" "ASC" "DESC" "NULLS" "FIRST" "LAST"
    "LIMIT" "OFFSET" "FETCH" "NEXT" "ROWS" "ONLY" "UNION" "ALL" "DISTINCT"
    "AS" "CASE" "WHEN" "THEN" "ELSE" "END" "IS" "NULL" "TRUE" "FALSE"
    "WITH" "RECURSIVE" "INSERT" "INTO" "VALUES" "UPDATE" "SET" "DELETE"
    "CREATE" "ALTER" "DROP" "TABLE" "VIEW" "INDEX" "PRIMARY" "FOREIGN"
    "KEY" "REFERENCES" "CONSTRAINT" "DEFAULT" "BEGIN" "COMMIT" "ROLLBACK")
  "Canonical SQL keywords uppercased by `dbear-refactor--uppercase-keywords'.")

(defun dbear-refactor--extract-cte (sql cte-name)
  "Wrap SQL query into a CTE named CTE-NAME."
  (let ((body (string-trim (replace-regexp-in-string ";[ \t\n]*\\'" "" (or sql "")))))
    (format "WITH %s AS (\n  %s\n)\nSELECT *\nFROM %s;\n"
            cte-name
            (replace-regexp-in-string "\n" "\n  " body)
            cte-name)))

(defun dbear-refactor--uppercase-keywords (sql)
  "Uppercase SQL keywords in SQL while preserving single-quoted string literals."
  (let ((i 0)
        (len (length sql))
        (in-quote nil)
        (out nil))
    (while (< i len)
      (let ((ch (aref sql i)))
        (cond
         ((= ch ?')
          (if (and in-quote (< (1+ i) len) (= (aref sql (1+ i)) ?'))
              (progn (push "''" out) (setq i (+ i 2)))
            (setq in-quote (not in-quote))
            (push "'" out)
            (setq i (1+ i))))
         (in-quote
          (push (char-to-string ch) out)
          (setq i (1+ i)))
         ((string-match-p "[A-Za-z_]" (char-to-string ch))
          (let ((start i))
            (while (and (< i len)
                        (string-match-p "[A-Za-z0-9_]" (char-to-string (aref sql i))))
              (setq i (1+ i)))
            (let* ((word (substring sql start i))
                   (up (upcase word)))
              (push (if (member up dbear-refactor--sql-keywords) up word) out))))
         (t
          (push (char-to-string ch) out)
          (setq i (1+ i))))))
    (apply #'concat (nreverse out))))

(defun dbear-refactor--rename-alias (sql old-alias new-alias)
  "Rename table alias OLD-ALIAS to NEW-ALIAS in SQL (qualifiers and FROM/JOIN)."
  (let* ((q-old (regexp-quote old-alias))
         (s (replace-regexp-in-string
             (format "\\b%s\\." q-old)
             (concat new-alias ".")
             sql t t)))
    (replace-regexp-in-string
     (format "\\(\\b\\(?:FROM\\|JOIN\\)[ \t\n]+[A-Za-z0-9_.\" ]+[ \t\n]+\\(?:AS[ \t\n]+\\)?\\)\\b%s\\b" q-old)
     (concat "\\1" new-alias)
     s t)))

;;; Interactive Commands

;;;###autoload
(defun dbear-refactor-extract-cte (cte-name)
  "Extract the active region (or whole buffer) into a CTE named CTE-NAME."
  (interactive "sCTE name: ")
  (let* ((beg (if (use-region-p) (region-beginning) (point-min)))
         (end (if (use-region-p) (region-end) (point-max)))
         (sql (buffer-substring-no-properties beg end))
         (wrapped (dbear-refactor--extract-cte sql cte-name)))
    (delete-region beg end)
    (insert wrapped)))

;;;###autoload
(defun dbear-refactor-uppercase-keywords ()
  "Uppercase SQL keywords in the active region or entire buffer."
  (interactive)
  (let* ((beg (if (use-region-p) (region-beginning) (point-min)))
         (end (if (use-region-p) (region-end) (point-max)))
         (sql (buffer-substring-no-properties beg end))
         (updated (dbear-refactor--uppercase-keywords sql)))
    (delete-region beg end)
    (insert updated)))

;;;###autoload
(defun dbear-refactor-rename-alias (old-alias new-alias)
  "Rename SQL table alias OLD-ALIAS to NEW-ALIAS in the current buffer."
  (interactive "sOld alias: \nsNew alias: ")
  (let* ((sql (buffer-substring-no-properties (point-min) (point-max)))
         (updated (dbear-refactor--rename-alias sql old-alias new-alias)))
    (erase-buffer)
    (insert updated)))

;;; FK-Aware JOIN ON Suggestion & SQL Dialect Converter (PG <-> MySQL <-> SQLite)

(defun dbear-refactor--suggest-join-on (left-table right-table foreign-keys &optional left-alias right-alias)
  "Suggest `JOIN ... ON' clauses between LEFT-TABLE and RIGHT-TABLE.
Each entry in FOREIGN-KEYS is an alist with `source_table', `fk_column',
`pk_table', `pk_column'.  Returns a list of `ON ...' strings."
  (let ((la (or left-alias left-table))
        (ra (or right-alias right-table))
        (clauses nil))
    (dolist (fk foreign-keys)
      (let ((st (alist-get 'source_table fk))
            (fc (alist-get 'fk_column fk))
            (pt (alist-get 'pk_table fk))
            (pc (alist-get 'pk_column fk)))
        (cond
         ((and (equal st left-table) (equal pt right-table))
          (push (format "ON %s.%s = %s.%s" la fc ra pc) clauses))
         ((and (equal st right-table) (equal pt left-table))
          (push (format "ON %s.%s = %s.%s" ra fc la pc) clauses)))))
    (nreverse (delete-dups clauses))))

(defun dbear-refactor--convert-dialect (sql from-dialect to-dialect)
  "Convert common SQL syntax constructs in SQL from FROM-DIALECT to TO-DIALECT.
Supported dialects: `postgresql', `mysql', `sqlite'."
  (let ((s (or sql "")))
    (pcase (cons from-dialect to-dialect)
      ('(postgresql . mysql)
       (setq s (replace-regexp-in-string "\\bILIKE\\b" "LIKE" s t))
       (setq s (replace-regexp-in-string "\\bBIGSERIAL\\b" "BIGINT AUTO_INCREMENT" s t))
       (setq s (replace-regexp-in-string "\\bSERIAL\\b" "INT AUTO_INCREMENT" s t))
       (setq s (replace-regexp-in-string "\\([A-Za-z0-9_]+\\)::\\([A-Za-z0-9_()]+\\)" "CAST(\\1 AS \\2)" s)))
      ('(postgresql . sqlite)
       (setq s (replace-regexp-in-string "\\bILIKE\\b" "LIKE" s t))
       (setq s (replace-regexp-in-string "\\b\\(BIG\\)?SERIAL\\b" "INTEGER" s t))
       (setq s (replace-regexp-in-string "\\bNOW()" "CURRENT_TIMESTAMP" s t))
       (setq s (replace-regexp-in-string "\\([A-Za-z0-9_]+\\)::\\([A-Za-z0-9_()]+\\)" "CAST(\\1 AS \\2)" s)))
      ('(mysql . postgresql)
       (setq s (replace-regexp-in-string "`\\([^`]+\\)`" "\"\\1\"" s))
       (setq s (replace-regexp-in-string "\\bBIGINT[ \t]+AUTO_INCREMENT\\b" "BIGSERIAL" s t))
       (setq s (replace-regexp-in-string "\\bINT\\(?:EGER\\)?[ \t]+AUTO_INCREMENT\\b" "SERIAL" s t))
       (setq s (replace-regexp-in-string "\\bIFNULL(" "COALESCE(" s t)))
      ('(mysql . sqlite)
       (setq s (replace-regexp-in-string "`\\([^`]+\\)`" "\"\\1\"" s))
       (setq s (replace-regexp-in-string "\\b\\(?:BIG\\)?INT\\(?:EGER\\)?[ \t]+AUTO_INCREMENT\\b" "INTEGER" s t))
       (setq s (replace-regexp-in-string "\\bNOW()" "CURRENT_TIMESTAMP" s t)))
      ('(sqlite . postgresql)
       (setq s (replace-regexp-in-string "\\bINTEGER[ \t]+PRIMARY[ \t]+KEY[ \t]+AUTOINCREMENT\\b" "SERIAL PRIMARY KEY" s t))
       (setq s (replace-regexp-in-string "\\bIFNULL(" "COALESCE(" s t)))
      ('(sqlite . mysql)
       (setq s (replace-regexp-in-string "\\bINTEGER[ \t]+PRIMARY[ \t]+KEY[ \t]+AUTOINCREMENT\\b" "INT PRIMARY KEY AUTO_INCREMENT" s t)))
      (_ s))
    s))

;;;###autoload
(defun dbear-refactor-convert-dialect (from-dialect to-dialect)
  "Convert SQL in region or buffer from FROM-DIALECT to TO-DIALECT."
  (interactive
   (list (intern (completing-read "From dialect: " '("postgresql" "mysql" "sqlite") nil t))
         (intern (completing-read "To dialect: " '("postgresql" "mysql" "sqlite") nil t))))
  (let* ((beg (if (use-region-p) (region-beginning) (point-min)))
         (end (if (use-region-p) (region-end) (point-max)))
         (sql (buffer-substring-no-properties beg end))
         (converted (dbear-refactor--convert-dialect sql from-dialect to-dialect)))
    (delete-region beg end)
    (insert converted)
    (message "Converted SQL from %s to %s" from-dialect to-dialect)))

(provide 'dbear-refactor)
;;; dbear-refactor.el ends here
