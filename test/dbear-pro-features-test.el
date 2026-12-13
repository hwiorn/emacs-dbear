;;; dbear-pro-features-test.el --- Tests for analytics, codegen, lint, cloud auth, health, evil -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-analytics)
(require 'dbear-codegen)
(require 'dbear-lint)
(require 'dbear-cloud-auth)
(require 'dbear-health)
(require 'dbear-evil)

(ert-deftest dbear-analytics-test-sparkline-bars-pivot-json ()
  "Tests sparkline, horizontal bar chart, in-memory pivot, and JSON pretty print."
  (let ((spark (dbear-analytics--sparkline '(1 2 4 8)))
        (bars (dbear-analytics--bar-chart '(("prod" . 100) ("dev" . 25)) 20))
        (piv (dbear-analytics--pivot
              '(("kr" 10) ("kr" 30) ("us" 50)) 0 1))
        (pretty (dbear-analytics--pretty-json "{\"a\":1,\"b\":[2,3]}")))
    (should (= (length spark) 4))
    (should (string-match-p "prod" bars))
    (should (string-match-p "█" bars))
    (should (= (length piv) 2))
    (should (= (plist-get (car piv) :sum) 40.0))
    (should (= (plist-get (car piv) :avg) 20.0))
    (should (string-match-p "\n" pretty))))

(ert-deftest dbear-codegen-test-five-languages ()
  "Generates typed models in Rust, Go, TypeScript, Python, and Java."
  (let ((cols '((:name "id" :type "BIGINT" :nullable nil)
                (:name "email" :type "VARCHAR" :nullable t)
                (:name "is_active" :type "BOOLEAN" :nullable nil))))
    (let ((rs (dbear-codegen-generate "user_profiles" cols 'rust))
          (go (dbear-codegen-generate "user_profiles" cols 'go))
          (ts (dbear-codegen-generate "user_profiles" cols 'typescript))
          (py (dbear-codegen-generate "user_profiles" cols 'python))
          (jv (dbear-codegen-generate "user_profiles" cols 'java)))
      (should (string-match-p "pub struct UserProfiles" rs))
      (should (string-match-p "pub email: Option<String>," rs))
      (should (string-match-p "type UserProfiles struct" go))
      (should (string-match-p "Email \\*string" go))
      (should (string-match-p "export interface UserProfiles" ts))
      (should (string-match-p "email: string | null;" ts))
      (should (string-match-p "class UserProfiles:" py))
      (should (string-match-p "email: Optional\\[str\\]" py))
      (should (string-match-p "public record UserProfiles" jv))
      (should (string-match-p "boolean isActive" jv)))))

(ert-deftest dbear-lint-test-anti-patterns ()
  "Detects all 6 SQL anti-pattern lint rules."
  (let* ((bad-sql "SELECT * FROM a, b WHERE name LIKE '%foo' AND id NOT IN (SELECT id FROM c) LIMIT 10")
         (rules (mapcar (lambda (f) (plist-get f :rule)) (dbear-lint-sql bad-sql))))
    (should (memq 'select-star rules))
    (should (memq 'leading-wildcard rules))
    (should (memq 'not-in-subquery rules))
    (should (memq 'limit-without-order rules))
    (should (memq 'implicit-cross-join rules)))
  (let ((dml-rules (mapcar (lambda (f) (plist-get f :rule))
                           (dbear-lint-sql "DELETE FROM users"))))
    (should (memq 'unbounded-dml dml-rules)))
  (should (null (dbear-lint-sql "SELECT id, name FROM users ORDER BY id LIMIT 10"))))

(ert-deftest dbear-cloud-auth-test-cli-builders ()
  "Builds valid CLI commands for AWS RDS IAM, GCP Cloud SQL, and Azure AD."
  (let ((aws (dbear-cloud-auth--build-command
              'aws-rds '((host . "db.rds.amazonaws.com") (port . 5432) (user . "iamuser") (region . "ap-northeast-2"))))
        (gcp (dbear-cloud-auth--build-command 'gcp-sql nil))
        (az (dbear-cloud-auth--build-command 'azure-ad nil)))
    (should (equal (car aws) "aws"))
    (should (member "generate-db-auth-token" aws))
    (should (equal gcp '("gcloud" "auth" "print-access-token")))
    (should (equal (car az) "az"))))

(ert-deftest dbear-health-test-format-report-and-evil-safe ()
  "Formats connection health report and loads `dbear-evil-setup' safely."
  (let ((rep (dbear-health--format-report
              '((:conn-id "prod" :status ok :latency-ms 4.5 :detail "Connected")
                (:conn-id "replica" :status error :latency-ms 120.0 :detail "Timeout")))))
    (should (string-match-p "prod" rep))
    (should (string-match-p "OK" rep))
    (should (string-match-p "ERROR" rep)))
  (should (progn (dbear-evil-setup) t)))

(provide 'dbear-pro-features-test)
;;; dbear-pro-features-test.el ends here
