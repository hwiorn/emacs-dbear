;;; dbear-codegen.el --- Table Schema to Source Code Model Generator -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, codegen, tools

;; This file is part of DBear.

;;; Commentary:
;;
;; Generates typed data models from database table column metadata in
;; Rust (`struct'), Go (`struct'), TypeScript (`interface'), Python
;; (`@dataclass'), and Java (`record').

;;; Code:

(require 'cl-lib)
(require 'subr-x)

(declare-function dbear-core-metadata "dbear-core")
(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))

(defun dbear-codegen--pascal-case (name)
  "Convert snake_case or kebab-case NAME to PascalCase."
  (mapconcat #'capitalize (split-string (or name "") "[_-]+" t) ""))

(defun dbear-codegen--camel-case (name)
  "Convert snake_case NAME to camelCase."
  (let ((parts (split-string (or name "") "[_-]+" t)))
    (if (null parts)
        ""
      (concat (downcase (car parts))
              (mapconcat #'capitalize (cdr parts) "")))))

(defun dbear-codegen--map-type (sql-type lang nullable)
  "Map SQL-TYPE string to LANG (`rust', `go', `typescript', `python', `java')."
  (let* ((u (upcase (or sql-type "TEXT")))
         (base
          (cond
           ((string-match-p "BOOL" u)
            (pcase lang ('rust "bool") ('go "bool") ('typescript "boolean") ('python "bool") ('java "boolean")))
           ((string-match-p "BIGINT\\|INT8\\|BIGSERIAL" u)
            (pcase lang ('rust "i64") ('go "int64") ('typescript "number") ('python "int") ('java "long")))
           ((string-match-p "INT\\|SERIAL" u)
            (pcase lang ('rust "i32") ('go "int32") ('typescript "number") ('python "int") ('java "int")))
           ((string-match-p "DEC\\|NUM\\|FLOAT\\|DOUBLE\\|REAL" u)
            (pcase lang ('rust "f64") ('go "float64") ('typescript "number") ('python "float") ('java "double")))
           ((string-match-p "JSON" u)
            (pcase lang ('rust "serde_json::Value") ('go "json.RawMessage") ('typescript "Record<string, unknown>") ('python "dict[str, Any]") ('java "String")))
           (t
            (pcase lang ('rust "String") ('go "string") ('typescript "string") ('python "str") ('java "String"))))))
    (if (not nullable)
        base
      (pcase lang
        ('rust (format "Option<%s>" base))
        ('go (format "*%s" base))
        ('typescript (format "%s | null" base))
        ('python (format "Optional[%s]" base))
        ('java (pcase base
                 ("int" "Integer") ("long" "Long") ("double" "Double") ("boolean" "Boolean")
                 (_ base)))))))

(defun dbear-codegen-generate (table columns lang)
  "Generate model source code for TABLE and COLUMNS in LANG.
COLUMNS is a list of plists `(:name NAME :type TYPE :nullable BOOL)'.
LANG is one of `rust', `go', `typescript', `python', `java'."
  (let ((type-name (dbear-codegen--pascal-case table)))
    (pcase lang
      ('rust
       (concat "#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]\n"
               (format "pub struct %s {\n" type-name)
               (mapconcat
                (lambda (c)
                  (format "    pub %s: %s,"
                          (plist-get c :name)
                          (dbear-codegen--map-type (plist-get c :type) 'rust (plist-get c :nullable))))
                columns "\n")
               "\n}\n"))
      ('go
       (concat (format "type %s struct {\n" type-name)
               (mapconcat
                (lambda (c)
                  (let ((col (plist-get c :name)))
                    (format "\t%s %s `db:\"%s\" json:\"%s\"`"
                            (dbear-codegen--pascal-case col)
                            (dbear-codegen--map-type (plist-get c :type) 'go (plist-get c :nullable))
                            col col)))
                columns "\n")
               "\n}\n"))
      ('typescript
       (concat (format "export interface %s {\n" type-name)
               (mapconcat
                (lambda (c)
                  (format "  %s: %s;"
                          (plist-get c :name)
                          (dbear-codegen--map-type (plist-get c :type) 'typescript (plist-get c :nullable))))
                columns "\n")
               "\n}\n"))
      ('python
       (concat "from dataclasses import dataclass\nfrom typing import Any, Optional\n\n"
               "@dataclass\n"
               (format "class %s:\n" type-name)
               (mapconcat
                (lambda (c)
                  (format "    %s: %s"
                          (plist-get c :name)
                          (dbear-codegen--map-type (plist-get c :type) 'python (plist-get c :nullable))))
                columns "\n")
               "\n"))
      ('java
       (concat (format "public record %s(\n" type-name)
               (mapconcat
                (lambda (c)
                  (format "    %s %s"
                          (dbear-codegen--map-type (plist-get c :type) 'java (plist-get c :nullable))
                          (dbear-codegen--camel-case (plist-get c :name))))
                columns ",\n")
               "\n) {}\n"))
      (_ (user-error "Unsupported codegen language: %s" lang)))))

;;;###autoload
(defun dbear-codegen-from-table (conn-id table lang &optional schema)
  "Fetch columns for TABLE on CONN-ID and generate a typed model in LANG."
  (interactive
   (list (or (and (boundp 'dbear-query--connection-id) dbear-query--connection-id)
             (and (boundp 'dbear-browser--connection-id) dbear-browser--connection-id)
             (read-string "Connection ID: "))
         (read-string "Table name: ")
         (intern (completing-read "Target language: "
                                  '("rust" "go" "typescript" "python" "java") nil t))
         (let ((s (read-string "Schema (optional): ")))
           (unless (string-empty-p s) s))))
  (require 'dbear-core)
  (dbear-core-metadata
   conn-id "columns"
   :schema schema
   :table table
   :callback
   (lambda (resp)
     (let* ((raw-cols (alist-get 'columns (alist-get 'data resp)))
            (col-list (if (vectorp raw-cols) (append raw-cols nil) raw-cols))
            (cols (mapcar (lambda (c)
                            (list :name (alist-get 'name c)
                                  :type (or (alist-get 'type c) (alist-get 'data_type c) "TEXT")
                                  :nullable (alist-get 'nullable c)))
                          col-list))
            (code (dbear-codegen-generate table cols lang))
            (buf (get-buffer-create (format "*DBear Model: %s (%s)*" table lang))))
       (with-current-buffer buf
         (erase-buffer)
         (insert code)
         (goto-char (point-min)))
       (require 'dbear-layout)
       (dbear-layout-pop-to-buffer buf 'main conn-id)
       (message "Generated %s model for %s (%d columns)" lang table (length cols))))
   :error-callback (lambda (err) (message "Codegen metadata fetch failed: %s" err))))

(provide 'dbear-codegen)
;;; dbear-codegen.el ends here
