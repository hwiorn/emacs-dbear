;;; dbear-cloud-auth.el --- Cloud IAM / OAuth Short-Lived DB Auth Tokens -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, cloud, auth, iam

;; This file is part of DBear.

;;; Commentary:
;;
;; Generates short-lived cloud database authentication tokens using
;; standard cloud CLIs (`aws rds generate-db-auth-token',
;; `gcloud auth print-access-token', `az account get-access-token').

;;; Code:

(require 'cl-lib)
(require 'subr-x)

(defun dbear-cloud-auth--build-command (provider params)
  "Build CLI command list `(PROGRAM . ARGS)' for cloud PROVIDER and PARAMS.
PROVIDER is `aws-rds', `gcp-sql', or `azure-ad'."
  (pcase provider
    ('aws-rds
     (let ((host (or (alist-get 'host params) (user-error "AWS RDS requires host")))
           (port (format "%s" (or (alist-get 'port params) 5432)))
           (user (or (alist-get 'user params) (user-error "AWS RDS requires user")))
           (region (alist-get 'region params)))
       (delq nil
             (list "aws" "rds" "generate-db-auth-token"
                   "--hostname" host
                   "--port" port
                   "--username" user
                   (when region "--region") region))))
    ('gcp-sql
     '("gcloud" "auth" "print-access-token"))
    ('azure-ad
     (let ((resource (or (alist-get 'resource params)
                         "https://ossrdbms-aad.database.windows.net")))
       (list "az" "account" "get-access-token"
             "--resource" resource
             "--query" "accessToken"
             "-o" "tsv")))
    (_ (user-error "Unsupported cloud auth provider: %s" provider))))

;;;###autoload
(defun dbear-cloud-auth-fetch-token (provider &optional params)
  "Fetch a short-lived DB auth token from cloud PROVIDER."
  (interactive
   (let ((prov (intern (completing-read "Cloud IAM provider: "
                                        '("aws-rds" "gcp-sql" "azure-ad") nil t))))
     (list prov
           (when (eq prov 'aws-rds)
             `((host . ,(read-string "RDS hostname: "))
               (port . ,(read-string "RDS port: " "5432"))
               (user . ,(read-string "DB username: "))
               (region . ,(read-string "AWS region (optional): ")))))))
  (let* ((cmd (dbear-cloud-auth--build-command provider params))
         (prog (car cmd)))
    (unless (executable-find prog)
      (user-error "Cloud CLI not found on PATH: %s" prog))
    (with-temp-buffer
      (let ((rc (apply #'call-process prog nil t nil (cdr cmd))))
        (unless (zerop rc)
          (error "%s failed (exit %d): %s" prog rc (string-trim (buffer-string))))
        (let ((token (string-trim (buffer-string))))
          (when (called-interactively-p 'interactive)
            (kill-new token)
            (message "Fetched %s DB auth token and copied to kill-ring" provider))
          token)))))

(provide 'dbear-cloud-auth)
;;; dbear-cloud-auth.el ends here
