;;; dbear-nosql-connect-test.el --- Tests for all NoSQL connection types -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-nosql)
(require 'dbear-nosql-connect-form)

(defconst dbear-test--http-forms
  '(("couchdb" 5984 basic (database . ""))
    ("arangodb" 8529 basic (database . "_system"))
    ("opensearch-doc" 9200 basic (database . "default"))
    ("elasticsearch-doc" 9200 basic (database . "default"))
    ("meilisearch" 7700 token (database . "default"))
    ("typesense" 8108 token (database . "default"))
    ("influxdb2" 8086 token (user . "") (database . ""))
    ("vespa" 8080 basic (namespace . "") (document-type . ""))
    ("weaviate" 8080 token)
    ("vearch" 9001 basic (database . ""))
    ("infinity" 23820 basic (database . "default_db"))
    ("cratedb-http" 4200 basic (database . "doc"))
    ("duckdb-http" 443 token (database . "main"))
    ("manticore-http" 9308 basic (database . "default") (table . "")))
  "HTTP driver IDs, ports, credential kinds and scopes.")

(defconst dbear-test--all-nosql-drivers
  (append '("mongodb" "redis" "valkey" "dragonfly" "keydb" "garnet" "kvrocks"
            "hazelcast" "ignite" "neo4j" "cassandra" "scylladb" "milvus"
            "qdrant" "datastax" "turso" "chroma" "surrealdb" "redis-search" "redis-vectorset" "falkordb")
          (mapcar #'car dbear-test--http-forms))
  "All implemented NoSQL backend plugins.")

(ert-deftest dbear-nosql-connect-all-drivers-defined ()
  "Every implemented NoSQL plugin has defaults, title, URL builder, and command."
  (dolist (driver dbear-test--all-nosql-drivers)
    (should (assoc driver dbear-nosql-connect-form--driver-defaults))
    (should (assoc driver dbear-nosql-connect-form--driver-titles))
    (let ((cmd (intern (format "dbear-nosql-connect-%s" driver))))
      (should (fboundp cmd))
      (should (commandp cmd)))
    (let* ((defaults (cdr (assoc driver dbear-nosql-connect-form--driver-defaults)))
           (url (dbear-nosql-connect-form--build-url
                 driver
                 (or (alist-get 'host defaults) "localhost")
                 (or (alist-get 'port defaults) 0)
                 defaults)))
      (should (stringp url))
      (should (string-match-p "://" url)))))

(defun dbear-test--with-nosql-form (driver check)
  "Open DRIVER interactively and run CHECK in its form buffer."
  (let (buf)
    (unwind-protect
        (save-window-excursion
          (call-interactively (intern (concat "dbear-nosql-connect-" driver)))
          (setq buf (current-buffer))
          (should (equal dbear-nosql-connect-form--driver driver))
          (funcall check (dbear-widget-form-read buf)))
      (when (and (buffer-live-p buf) (buffer-local-value 'dbear-nosql-connect-form--driver buf))
        (kill-buffer buf)))))

(defun dbear-test--nosql-submission ()
  "Submit the current form, capturing its actual core request without I/O."
  (let (sent)
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (method payload &rest _)
                 (should (equal method "nosql_connect"))
                 (setq sent payload))))
      (dbear-nosql-connect-form--do-connect)
      (should sent)
      sent)))

(ert-deftest dbear-nosql-connect-no-unimplemented-phantom-drivers ()
  "Every advertised form must have an implementation, not a dangling autoload."
  (dolist (spec dbear-nosql-connect-form--driver-defaults)
    (let ((cmd (intern (concat "dbear-nosql-connect-" (car spec)))))
      (should (commandp cmd))
      (should-not (autoloadp (symbol-function cmd))))))

(ert-deftest dbear-nosql-http-resolves-commands-and-masks-credentials ()
  "Every HTTP command opens the declared form and submits safe, scoped values."
  (dolist (spec dbear-test--http-forms)
    (pcase-let* ((`(,driver ,port ,auth . ,scope) spec)
                 (default-db (alist-get 'database scope))
                 (db (if (member default-db '("default" "doc" "main")) default-db "db")))
      (dbear-test--with-nosql-form
       driver
       (lambda (defaults)
         (should (equal (alist-get 'port defaults) (number-to-string port)))
         (should (assq 'ssl defaults))
         (dolist (pair scope)
           (should (equal (assq (car pair) defaults) pair)))
         (should (alist-get 'ssl defaults))
         (should (eq ?* (widget-get (gethash 'password dbear-widget-form--fields) :secret)))
         (dbear-widget-form-set (current-buffer) '((password . "test-only")))
         (when (or (eq auth 'basic) (equal driver "influxdb2"))
           (dbear-widget-form-set (current-buffer) '((user . "account"))))
         (dbear-widget-form-set (current-buffer)
                                `((host . "::1") (port . "1337") (document-type . "book")
                                  (namespace . "catalog") (database . ,db)))
         (let* ((request (dbear-test--nosql-submission))
                (props (alist-get 'properties request)))
           (should (equal (alist-get 'driver request) driver))
           (should (equal (alist-get 'url request)
                          (if (alist-get 'ssl defaults) "https://[::1]:1337" "http://[::1]:1337")))
           (should (equal (alist-get 'password request) "test-only"))
           (should (equal (alist-get 'user request)
                          (if (or (eq auth 'basic) (equal driver "influxdb2")) "account" "")))
           (should (equal (cdr (assoc "database" props)) (and (assq 'database scope) db)))
           (when (equal driver "vespa")
             (should (equal (cdr (assoc "documentType" props)) "book"))
             (should (equal (cdr (assoc "namespace" props)) "catalog")))
           (should-not (string-match-p "test-only" (format "%S" props)))))))))

(ert-deftest dbear-nosql-http-rejects-credentials-on-plaintext-and-url-in-host ()
  "Reject ambiguous authorities and never send HTTP credentials in plaintext."
  (dolist (spec dbear-test--http-forms)
    (let ((driver (car spec)))
      (should (equal (dbear-nosql-connect-form--build-url driver "localhost" 1234 nil)
                     "http://localhost:1234"))
      (dolist (host '("http://bad" "user@host" "host:8888" "host/path" "host?key" "host#key" ""))
        (should-error (dbear-nosql-connect-form--build-url driver host 1234 nil) :type 'user-error))
       (dbear-test--with-nosql-form
        driver
        (lambda (_)
          (dbear-widget-form-set (current-buffer)
                                 '((user . "account") (database . "db") (password . "test-only")))
          (widget-value-set (gethash 'ssl dbear-widget-form--fields) nil)
          (should-error (dbear-test--nosql-submission) :type 'user-error))))))

(ert-deftest dbear-nosql-connect-vespa-auth-pair ()
  "Use both credentials or neither, and still support anonymous local Vespa."
  (dbear-test--with-nosql-form
   "vespa"
   (lambda (_)
     (dolist (incomplete '(((user . "account") (password . ""))
                           ((user . "") (password . "test-only"))))
       (dbear-widget-form-set (current-buffer) incomplete)
       (should-error (dbear-test--nosql-submission) :type 'user-error))
     (dbear-widget-form-set (current-buffer) '((user . "") (password . "")))
     (widget-value-set (gethash 'ssl dbear-widget-form--fields) nil)
     (should (equal "http://localhost:8080" (alist-get 'url (dbear-test--nosql-submission)))))))

(ert-deftest dbear-nosql-http-requires-mandatory-scope ()
  "Refuse incomplete InfluxDB and Vearch forms before dispatch."
  (dolist (driver '("influxdb2" "vearch"))
    (dbear-test--with-nosql-form
     driver (lambda (_) (should-error (dbear-test--nosql-submission) :type 'user-error)))))

(ert-deftest dbear-nosql-connect-manticore-optional-table ()
  "Manticore sends the optional table through properties, never in its URL."
  (dbear-test--with-nosql-form
   "manticore-http"
   (lambda (_)
     (should-not (assoc "table" (alist-get 'properties (dbear-test--nosql-submission))))
     (dbear-widget-form-set (current-buffer) '((table . "products")))
     (let ((request (dbear-test--nosql-submission)))
       (should (equal (alist-get 'url request) "https://localhost:9308"))
       (should (equal (cdr (assoc "table" (alist-get 'properties request))) "products"))))))

(ert-deftest dbear-nosql-connect-native-redis-protocols ()
  "Redis Search and FalkorDB must use native TLS, not HTTPS."
  (dolist (driver '("redis-search" "redis-vectorset" "falkordb"))
    (dbear-test--with-nosql-form
     driver
     (lambda (defaults)
       (should (equal (alist-get 'port defaults) "6379"))
       (should (alist-get 'ssl defaults))
       (should (eq ?* (widget-get (gethash 'password dbear-widget-form--fields) :secret)))
       (should (string-match-p "Use TLS" (buffer-string)))
       (if (equal driver "falkordb")
           (progn
             (should-error (dbear-test--nosql-submission) :type 'user-error)
             (dbear-widget-form-set (current-buffer) '((graph . "customers"))))
         (should-not (assq 'graph defaults)))
       (widget-value-set (gethash 'ssl dbear-widget-form--fields) nil)
       (let ((anonymous (dbear-test--nosql-submission)))
         (should (equal (alist-get 'url anonymous) "redis://localhost:6379"))
         (should-not (assoc "ssl" (alist-get 'properties anonymous))))
       (dbear-widget-form-set (current-buffer)
                              '((host . "::1") (port . "17421")
                                (user . "user1") (password . "test-only")))
       (should-error (dbear-test--nosql-submission) :type 'user-error)
       (widget-value-set (gethash 'ssl dbear-widget-form--fields) t)
       (let* ((request (dbear-test--nosql-submission))
              (props (alist-get 'properties request)))
         (should (equal (alist-get 'driver request) driver))
         (should (equal (alist-get 'url request) "rediss://[::1]:17421"))
         (should (equal (alist-get 'user request) "user1"))
         (should (equal (alist-get 'password request) "test-only"))
         (should (equal (cdr (assoc "ssl" props)) "true"))
         (should (equal (cdr (assoc "graph" props)) (and (equal driver "falkordb") "customers")))
         (should-not (string-match-p "user1\\|test-only" (format "%S" props))))
       (dolist (host '("redis://host" "user:pass@host" "host:9999" "host/path" "host?key" ""))
         (should-error (dbear-nosql-connect-form--build-url driver host 6379 nil) :type 'user-error))))))

(ert-deftest dbear-nosql-connect-qdrant-grpc-and-masked-key ()
  "The Qdrant client uses the gRPC port, not a REST endpoint."
  (dbear-test--with-nosql-form
   "qdrant"
   (lambda (defaults)
     (should (equal (alist-get 'port defaults) "6334"))
     (should (eq ?* (widget-get (gethash 'api-key dbear-widget-form--fields) :secret)))
     (dbear-widget-form-set (current-buffer) '((port . "7350") (api-key . "test-only")))
     (should-error (dbear-test--nosql-submission) :type 'user-error)
     (dbear-widget-form-set (current-buffer) '((ssl . t)))
     (let ((request (dbear-test--nosql-submission)))
       (should (equal (alist-get 'url request) "qdrant://localhost:7350"))
       (should (equal (cdr (assoc "ssl" (alist-get 'properties request))) "true"))
       (should (equal (cdr (assoc "apiKey" (alist-get 'properties request))) "test-only"))))))

(ert-deftest dbear-nosql-connect-chroma-basic-auth ()
  "Basic credentials stay separate from the URL and tenant scope."
  (dbear-test--with-nosql-form
   "chroma"
   (lambda (_)
     (should (gethash 'user dbear-widget-form--fields))
     (dbear-widget-form-set (current-buffer) '((ssl . t) (user . "dbear")))
     (should-error (dbear-test--nosql-submission) :type 'user-error)
     (dbear-widget-form-set (current-buffer) '((password . "test-only")))
     (let ((req (dbear-test--nosql-submission)))
       (should (equal (alist-get 'user req) "dbear"))
       (should (equal (alist-get 'password req) "test-only"))
       (should (equal (alist-get 'url req) "https://localhost:8000"))))))

(ert-deftest dbear-nosql-connect-milvus-token-masked ()
  "Milvus credentials must not appear as ordinary text in the form."
  (dbear-test--with-nosql-form
   "milvus"
   (lambda (_)
     (should (eq ?* (widget-get (gethash 'token dbear-widget-form--fields) :secret))))))

(ert-deftest dbear-nosql-connect-legacy-native-urls ()
  "Adding HTTP drivers must preserve native database and TLS Redis URLs."
  (dolist (spec '(("mongodb" 27017 ((database . "demo")) "mongodb://db:27017/demo")
                  ("milvus" 19530 nil "milvus://db:19530/default")
                  ("redis" 6379 ((ssl . "false")) "redis://db:6379")
                  ("redis" 6379 ((ssl . "yes")) "rediss://db:6379")
                  ("qdrant" 6333 ((grpc-port . "6339")) "qdrant://db:6339")))
    (should (equal (dbear-nosql-connect-form--build-url (car spec) "db" (nth 1 spec) (nth 2 spec))
                   (nth 3 spec)))))

(ert-deftest dbear-nosql-connect-http-database-options ()
  "Pass scope separately from an HTTP origin and credentials."
  (dolist (spec '(("chroma" tenant "t1") ("surrealdb" namespace "ns1")))
    (with-temp-buffer
      (let* ((dbear-nosql-connect-form--driver (car spec))
             (values (list '(host . "localhost") '(port . "9911")
                           '(database . "db1") '(ssl . t) '(password . "test-only")
                           (cons (cadr spec) (caddr spec))))
             sent)
        (cl-letf (((symbol-function 'dbear-widget-form-read) (lambda (_) values))
                  ((symbol-function 'dbear-widget-form-validate) (lambda (_) nil))
                  ((symbol-function 'dbear-nosql-connect)
                   (lambda (driver url user password props _success)
                     (setq sent (list driver url user password props)))))
          (dbear-nosql-connect-form--do-connect)
          (should (equal (seq-take sent 4)
                         (list (car spec) "https://localhost:9911" nil "test-only")))
          (should (equal (cdr (assoc (symbol-name (cadr spec)) (nth 4 sent))) (caddr spec)))
          (should (equal (cdr (assoc "database" (nth 4 sent))) "db1"))
          (should-not (assoc "password" (nth 4 sent)))
          (should (equal (dbear-nosql-connect-form--build-url (car spec) "::1" 8000 nil)
                         "http://[::1]:8000"))
          (dolist (host '("http://bad" "host/path" "user@host" "host?token" "host#part" ""))
            (should-error (dbear-nosql-connect-form--build-url (car spec) host 8000 nil)
                          :type 'user-error)))))))

(ert-deftest dbear-nosql-connect-http-commands-open-scoped-forms ()
  "Interactive commands must expose actual fields and defaults."
  (dolist (spec '(("chroma" tenant "default_tenant" "default_database")
                  ("surrealdb" namespace "test" "test")))
    (let (buf)
      (unwind-protect
          (save-window-excursion
            (call-interactively (intern (format "dbear-nosql-connect-%s" (car spec))))
            (setq buf (current-buffer))
            (let ((values (dbear-widget-form-read buf)))
              (should (equal dbear-nosql-connect-form--driver (car spec)))
              (should (equal (alist-get (cadr spec) values) (nth 2 spec)))
              (should (equal (alist-get 'database values) (nth 3 spec)))
              (should (assq 'ssl values))
              (should (assq 'password values))))
        (when (and (buffer-live-p buf) (buffer-local-value 'dbear-nosql-connect-form--driver buf))
          (kill-buffer buf))))))

(provide 'dbear-nosql-connect-test)
;;; dbear-nosql-connect-test.el ends here
