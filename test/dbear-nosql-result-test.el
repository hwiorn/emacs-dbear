;;; dbear-nosql-result-test.el --- Tests for DBear NoSQL result viewer -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear)
(require 'dbear-nosql)
(require 'dbear-nosql-result)
(require 'dbear-nosql-query)

(ert-deftest dbear-vector-editor-lifecycle ()
  "Use the same connection, preserve original vector JSON, and confirm destructive actions."
  (let ((dbear-nosql-query--connection-id "vec")
        (dbear-nosql-query--category "VECTOR")
        (dbear-safety--profiles (make-hash-table :test 'equal))
        (dbear-safety-enabled t)
        (vectors "[{\"id\":\"a\",\"vector\":[0.3,0.4],\"metadata\":{\"name\":\"서울\"}}]")
        payloads prompts)
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (op data &rest _)
                 (should (equal (alist-get 'connectionId data) "vec"))
                 (should (equal (alist-get 'collectionName data) "books"))
                 (push (cons op data) payloads)))
              ((symbol-function 'yes-or-no-p) (lambda (prompt) (push prompt prompts) t)))
      (dbear-nosql-query--dispatch "{\"action\":\"create\",\"collection\":\"books\",\"dimension\":2,\"metric\":\"cosine\"}")
      (should (equal (caar payloads) "nosql_vector_create_collection"))
      (should (= (alist-get 'dimension (cdar payloads)) 2))
      (should (equal (alist-get 'metricType (cdr (pop payloads))) "COSINE"))
      (dolist (op '("insert" "upsert"))
        (dbear-nosql-query--dispatch
         (format "{\"action\":\"%s\",\"collection\":\"books\",\"vectors\":%s}" op vectors))
        (should (equal (caar payloads) (concat "nosql_vector_" op)))
        (should (equal (alist-get 'vectors (cdr (pop payloads))) vectors)))
      (dbear-nosql-query--dispatch "{\"collection\":\"books\",\"vector\":[0.5,0.5],\"top_k\":3}")
      (should (equal (caar payloads) "nosql_vector_search"))
      (should (= (alist-get 'limit (cdr (pop payloads))) 3))
      (dbear-nosql-query--dispatch "{\"action\":\"delete\",\"collection\":\"books\",\"ids\":[\"a\"]}")
      (should (equal (caar payloads) "nosql_vector_delete"))
      (should (equal (alist-get 'ids (cdr (pop payloads))) ["a"]))
      (dbear-nosql-query--dispatch "{\"action\":\"drop\",\"collection\":\"books\"}")
      (should (equal (car (pop payloads)) "nosql_vector_drop_collection"))
      (should (= 2 (length prompts)))
      (dolist (p prompts) (should (string-match-p "books" p))))))

(ert-deftest dbear-vector-editor-fails-closed ()
  (let ((dbear-nosql-query--connection-id "vec") (dbear-nosql-query--collection "ambient")
        (dbear-safety--profiles (make-hash-table :test 'equal))
        (dbear-safety-enabled t) confirmed)
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (&rest _) (ert-fail "Unexpected vector request")))
              ((symbol-function 'yes-or-no-p) (lambda (_) (setq confirmed t) nil)))
      (dolist (json '("{\"action\":\"drop\"}" "{\"action\":\"unknown\"}"
                      "{\"action\":\"create\",\"collection\":\"x\",\"dimension\":0}"
                      "{\"action\":\"delete\",\"collection\":\"x\",\"ids\":[]}"
                      "{\"action\":\"delete\",\"collection\":\"x\",\"ids\":[\"\"]}"
                      "{\"action\":\"upsert\",\"collection\":\"x\",\"vectors\":[]}"
                      "{\"action\":\"drop\",\"collection\":\"x\"} {}"))
        (should-error (dbear-nosql-query--execute-vector-query json) :type 'user-error))
      (should-not confirmed)
      (dbear-nosql-query--execute-vector-query "{\"action\":\"drop\",\"collection\":\"x\"}")
      (should confirmed)
      (setq confirmed nil)
      (dbear-safety-set-profile "vec" 'dev t)
      (dolist (json '("{\"action\":\"create\",\"collection\":\"x\",\"dimension\":2}"
                      "{\"action\":\"drop\",\"collection\":\"x\"}"
                      "{\"action\":\"delete\",\"collection\":\"x\",\"ids\":[\"a\"]}"
                      "{\"action\":\"upsert\",\"collection\":\"x\",\"vectors\":[{\"id\":\"a\",\"vector\":[1]}]}"))
        (should-error (dbear-nosql-query--execute-vector-query json) :type 'user-error))
      (should-not confirmed))))

(ert-deftest dbear-nosql-kv-collection-results-and-guards ()
  "Send tokenized arguments once, render actual rows, honor the write guard."
  (require 'dbear-result)
  (let ((dbear-safety--profiles (make-hash-table :test 'equal))
        (dbear-safety-enabled t)
        (dbear-nosql-query--connection-id "cache")
        seen rows)
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (op data &rest args)
                 (should (equal op "nosql_kv_execute"))
                 (should (equal (alist-get 'connectionId data) "cache"))
                 (let* ((cmd (alist-get 'command data))
                        (result (pcase cmd
                                  ("HSET" "OK")
                                  ("HGETALL" '(("name" "테스트") ("x" "")))
                                  ("LRANGE" '("one" ""))
                                  ("SMEMBERS" nil)
                                  (_ 2))))
                   (push (cons cmd (alist-get 'args data)) seen)
                   (funcall (plist-get args :callback)
                            (list (cons 'data (list (cons 'result result))))))))
              ((symbol-function 'dbear-result-display)
               (lambda (_cols values &rest _) (setq rows values))))
      (dolist (example '(("hset 'h i' key ''" "HSET" . ["h i" "key" ""])
                         ("lpush a b c" "LPUSH" . ["a" "b" "c"])
                         ("SADD s x y" "SADD" . ["s" "x" "y"])))
        (dbear-nosql-query--execute-kv-command (car example))
        (should (equal (pop seen) (cdr example)))
        (let ((dbear-nosql-query--connection-id "locked"))
          (dbear-safety-set-profile "locked" 'dev t)
          (should-error (dbear-nosql-query--execute-kv-command (car example)) :type 'user-error)))
      (should-not seen)
      (dbear-safety-set-profile "cache" 'dev t)
      (dbear-nosql-query--execute-kv-command "HGETALL h")
      (should (equal rows '(("name" "테스트") ("x" ""))))
      (dbear-nosql-query--execute-kv-command "LRANGE a 0 -1")
      (should (equal rows '(("one") (""))))
      (dbear-nosql-query--execute-kv-command "SMEMBERS s")
      (should-not rows)
      (should (= 3 (length seen))))))

(ert-deftest dbear-nosql-kv-collection-malformed-does-not-send ()
  (let ((dbear-nosql-query--connection-id "cache"))
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (&rest _) (ert-fail "Unexpected request"))))
      (dolist (cmd '("HSET k f" "HSET k f v f2" "HGETALL" "SADD k" "LPUSH k"
                     "LRANGE k start 99" "LRANGE k 0 -9223372036854775809"
                     "SMEMBERS k another" "HDEL a b"))
        (should-error (dbear-nosql-query--execute-kv-command cmd) :type 'user-error)))))

(ert-deftest dbear-nosql-kv-completions-match-help ()
  (let (help)
    (unwind-protect
        (cl-letf (((symbol-function 'pop-to-buffer) (lambda (buf &rest _) (setq help buf))))
          (dbear-nosql-query-help)
          (with-current-buffer help
            (should-not (string-match-p "HDEL\\|DBSIZE\\|PERSIST" (buffer-string)))
            (dolist (op '("SET" "MGET" "SCAN" "EXISTS" "DEL" "PING" "RENAME"
                          "HSET" "HGETALL" "LPUSH" "LRANGE" "SADD" "SMEMBERS"))
              (should (member op dbear-nosql-completion--redis-commands)))
            (dolist (op dbear-nosql-completion--redis-commands)
              (should (string-match-p (concat "^  " op "\\b") (buffer-string))))))
      (when (buffer-live-p help) (kill-buffer help)))))

(ert-deftest dbear-nosql-kv-atomic-options ()
  "Preserve empty/quoted values and use the bridge's conditional write modes."
  (let ((dbear-nosql-query--connection-id "dev") sent)
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (op data &rest _)
                 (should (equal op "nosql_kv_set"))
                 (push (list (alist-get 'key data) (alist-get 'value data)
                             (alist-get 'ttlSeconds data)) sent))))
      (dolist (example '(("SET item \"\" nx" "item" "" -3)
                         ("SET 'a b' '두 단어' XX KEEPTTL" "a b" "두 단어" -2)
                         ("SET item 'kept' keepttl xx" "item" "kept" -2)
                         ("SET x abc" "x" "abc" nil)
                         ("SET x 'EX' PX 3000" "x" "EX" 3)
                         ("SET x foo EX 1" "x" "foo" 1)))
        (dbear-nosql-query--execute-kv-command (car example))
        (should (equal (pop sent) (cdr example))))
      (should-not sent))))

(ert-deftest dbear-nosql-kv-refuses-ambiguous-writes ()
  "Never silently drop a guard, overflow a Thrift i64 or send invalid arities."
  (let ((dbear-nosql-query--connection-id "dev") sent)
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (&rest args) (push args sent))))
      (dolist (command '("SET x y XX" "SET x y KEEPTTL" "SET x y NX XX"
                         "SET x y NX EX 5" "SET x y EX 5 NX"
                         "SET x y KEEPTTL KEEPTTL" "SET x y EX 0"
                         "SET x y EX 9223372036854775808" "SET x y PX 2001"
                         "EXPIRE x 9223372036854775808" "EXPIRE x -3"
                         "DEL" "MGET" "EXISTS" "RENAME a" "RENAME x y z"))
        (should-error (dbear-nosql-query--execute-kv-command command) :type 'user-error))
      (should-not sent))))

(ert-deftest dbear-nosql-kv-template-only-suggests-runnable-commands ()
  (with-temp-buffer
    (setq dbear-nosql-query--category "KEY_VALUE")
    (dbear-nosql-query--insert-template)
    (should-not (string-match-p "HDEL\\|DBSIZE\\|PERSIST" (buffer-string)))
    (should (string-match-p "HSET" (buffer-string)))
    (should (string-match-p "SCAN" (buffer-string)))
    (should (string-match-p "XX KEEPTTL" (buffer-string)))))

(ert-deftest dbear-nosql-write-profile-enforced-before-send ()
  "Typed mutations and raw RENAME observe the target connection, not the buffer."
  (require 'dbear-safety)
  (let ((dbear-safety--profiles (make-hash-table :test 'equal))
        (dbear-safety-enabled t)
        (dbear-nosql-query--connection-id "ro")
        sent)
    (dbear-safety-set-profile "ro" 'dev t)
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (type payload &rest _)
                 (push (cons type (alist-get 'connectionId payload)) sent))))
      (dolist (call '((dbear-nosql-insert "db" "docs" ("{}"))
                      (dbear-nosql-update "db" "docs" "{}" "{}")
                      (dbear-nosql-delete "db" "docs" "{}")
                      (dbear-nosql-kv-set "key" "value" -3)
                      (dbear-nosql-kv-delete ("a"))
                      (dbear-nosql-kv-expire "a" 30)
                      (dbear-nosql-graph-create-node ("Label") nil)
                      (dbear-nosql-graph-create-relationship 1 2 "LINK" nil)
                      (dbear-nosql-graph-update-node 1 nil)
                      (dbear-nosql-graph-update-relationship 1 nil)
                      (dbear-nosql-graph-delete-node 1)
                      (dbear-nosql-graph-delete-relationship 1)
                      (dbear-nosql-vector-upsert "docs" [])))
        (should-error (apply (car call) "ro" (cdr call)) :type 'user-error)
        (should-not sent)
        (apply (car call) "rw" (cdr call))
        (should (equal (cdr (pop sent)) "rw")))
      (dolist (command '("RENAME a b" "SET a b" "DEL a" "EXPIRE a 30"))
        (should-error (dbear-nosql-query--execute-kv-command command) :type 'user-error))
      (should-not sent)
      (dbear-nosql-query--execute-kv-command "GET a")
      (dbear-nosql-query--execute-kv-command "EXISTS a")
      (should (equal sent '(("nosql_kv_execute" . "ro") ("nosql_kv_get" . "ro"))))
      (let ((dbear-safety-enabled nil))
        (dbear-nosql-query--execute-kv-command "SET a b")
        (should (equal (pop sent) '("nosql_kv_set" . "ro")))))))

(ert-deftest dbear-nosql-turso-catalog-command ()
  "Run the management API from the editor, never send arbitrary SQL."
  (require 'dbear-result)
  (with-temp-buffer
    (setq dbear-nosql-query--connection-id "management"
          dbear-nosql-query--category "DISTRIBUTED_SQL")
    (let (rows request-id)
      (cl-letf (((symbol-function 'dbear-nosql-list-databases)
                 (lambda (id callback)
                   (setq request-id id)
                   (funcall callback '("one" "two"))))
                ((symbol-function 'dbear-result-display)
                 (lambda (_cols data &rest _) (setq rows data))))
        (dbear-nosql-query--insert-template)
        (should (string-match-p "SHOW DATABASES" (buffer-string)))
        (dbear-nosql-query--dispatch (downcase (dbear-nosql-query--get-query)))
        (should (equal request-id "management"))
        (should (equal rows '(("one") ("two"))))
        (setq request-id nil)
        (should-error (dbear-nosql-query--dispatch "SELECT 1") :type 'user-error)
        (should-not request-id)))))

(ert-deftest dbear-nosql-empty-catalog-is-empty ()
  "Handle both direct Rust arrays and wrapped empty catalogs."
  (dolist (data '(nil [] ((databases . nil))))
    (let ((result :missing))
      (cl-letf (((symbol-function 'dbear-core-request)
                 (lambda (_type _params &rest args)
                   (funcall (plist-get args :callback) (list (cons 'data data))))))
        (dbear-nosql-list-databases "management" (lambda (names) (setq result names)))
        (should-not result)))))

(ert-deftest dbear-nosql-result-extract-all-keys ()
  "Extracts union of top-level keys across heterogeneous `dbear-nosql-document' structs."
  (let* ((docs (list (dbear-nosql-document-create :id "1" :json "{\"id\":1,\"name\":\"Alice\"}")
                     (dbear-nosql-document-create :id "2" :json "{\"id\":2,\"email\":\"bob@example.com\"}")))
         (keys (dbear-nosql-result--extract-all-keys docs)))
    (should (equal keys '("id" "name" "email")))))

(ert-deftest dbear-nosql-result-show-and-navigate ()
  "Displaying documents supports single/table toggle and index navigation."
  (let ((docs (list (dbear-nosql-document-create :id "1" :json "{\"id\":1,\"name\":\"First\"}")
                    (dbear-nosql-document-create :id "2" :json "{\"id\":2,\"name\":\"Second\"}")
                    (dbear-nosql-document-create :id "3" :json "{\"id\":3,\"name\":\"Third\"}"))))
    (unwind-protect
        (progn
          (dbear-nosql-result-show docs 3 nil "conn-1" "app" "users")
          (let ((buf (get-buffer "*DBear NoSQL Results*")))
            (should (buffer-live-p buf))
            (with-current-buffer buf
              (should (eq major-mode 'dbear-nosql-result-mode))
              (should (= dbear-nosql-result--current-index 0))
              (dbear-nosql-result-next)
              (should (= dbear-nosql-result--current-index 1))
              (dbear-nosql-result-last)
              (should (= dbear-nosql-result--current-index 2))
              (dbear-nosql-result-first)
              (should (= dbear-nosql-result--current-index 0))
              (dbear-nosql-result-toggle-view)
              (should (eq dbear-nosql-result--view-mode 'table))
              (should (string-match-p "First" (buffer-string))))))
      (when-let* ((buf (get-buffer "*DBear NoSQL Results*")))
        (kill-buffer buf)))))

(ert-deftest dbear-nosql-result-show-value-and-keys ()
  "Key-value display helpers render value and key list buffers cleanly."
  (unwind-protect
      (progn
        (dbear-nosql-result-show-value "session:42" "active")
        (let ((vbuf (get-buffer "*DBear NoSQL Value*")))
          (should (buffer-live-p vbuf))
          (with-current-buffer vbuf
            (should (string-match-p "active" (buffer-string)))))
        (dbear-nosql-result-show-keys '("k1" "k2" "k3"))
        (let ((kbuf (get-buffer "*DBear NoSQL Keys*")))
          (should (buffer-live-p kbuf))
          (with-current-buffer kbuf
            (should (string-match-p "k2" (buffer-string))))))
    (dolist (name '("*DBear NoSQL Value*" "*DBear NoSQL Keys*"))
      (when-let* ((b (get-buffer name))) (kill-buffer b)))))

(ert-deftest dbear-nosql-result-autoloaded-in-dbear ()
  "Verify `dbear.el' wires autoloads for `dbear-nosql-result' entrypoints."
  (should (fboundp 'dbear-nosql-result-show))
  (should (fboundp 'dbear-nosql-result-show-value))
  (should (fboundp 'dbear-nosql-result-show-keys))
  (should (fboundp 'dbear-nosql-result-show-graph)))

(defmacro dbear-document-row-test--with-doc (driver id json &rest body)
  "Prepare a result buffer for DRIVER with one document ID and JSON."
  (declare (indent 3))
  `(with-temp-buffer
     (let ((dbear-nosql--connections (make-hash-table :test 'equal))
           (dbear-safety-enabled t)
           (dbear-safety--profiles (make-hash-table :test 'equal)))
       (puthash "test" (dbear-nosql-connection-create :id "test" :driver ,driver)
                dbear-nosql--connections)
       (setq dbear-nosql-result--connection-id "test"
             dbear-nosql-result--origin-connection (gethash "test" dbear-nosql--connections)
             dbear-nosql-result--database "db"
             dbear-nosql-result--collection "books"
             dbear-nosql-result--view-mode 'single
             dbear-nosql-result--documents (list (dbear-nosql-document-create :id ,id :json ,json)))
       ,@body)))

(ert-deftest dbear-document-row-read-only-and-confirmation-race ()
  (dolist (read-only '(t nil))
    (dbear-document-row-test--with-doc "datastax" "one" "{}"
      (dbear-safety-set-profile "test" 'dev read-only)
      (cl-letf (((symbol-function 'yes-or-no-p)
                 (lambda (_)
                   (should-not read-only)
                   (dbear-safety-set-profile "test" 'dev t)
                   t))
                ((symbol-function 'dbear-core-request) (lambda (&rest _) (ert-fail "Write sent"))))
        (should-error (dbear-nosql-result-delete-current) :type 'user-error)
        (should (zerop dbear-nosql-result--pending-deletes))))))

(ert-deftest dbear-document-row-exact-provider-filters ()
  (dolist (case '(("datastax" "one" "{\"_id\":\"other\"}" ((_id . "one")))
                  ("surrealdb" "books:one" "{\"_id\":\"other\",\"id\":\"books:one\"}" ((id . "books:one")))
                  ("cratedb-http" "one" "{\"_id\":\"other\"}" ((id . "one")))
                  ("duckdb-http" "one" "{}" ((id . "one")))
                  ("arangodb" "one" "{\"_id\":\"books/one\"}" ((_key . "one")))
                  ("couchdb" "one" "{\"_id\":\"one\",\"_rev\":\"2-r\"}" ((_id . "one") (_rev . "2-r")))
                  ("influxdb2" "one@2026-12-01T00:00:00Z" "{\"_id\":\"other\"}"
                   ((id . "one") (timestamp . "2026-12-01T00:00:00Z")))
                  ("manticore-http" "42" "{\"_id\":99}" ((_id . 42)))
                  ("meilisearch" "one" "{\"_id\":\"other\"}" ((id . "one")))
                  ("typesense" "one" "{\"_id\":\"other\"}" ((id . "one")))
                  ("elasticsearch-doc" "one" "{\"_id\":\"other\"}" ((_id . "one")))
                  ("opensearch-doc" "one" "{\"_id\":\"other\"}" ((_id . "one")))
                  ("vespa" "one" "{\"_id\":\"other\"}" ((_id . "one")))
                  ("mongodb" "17" "{\"_id\":17}" ((_id . 17)))
                  ("mongodb" "0123456789abcdef01234567" "{\"_id\":{\"$oid\":\"0123456789abcdef01234567\"}}"
                   ((_id ($oid . "0123456789abcdef01234567"))))))
    (dbear-document-row-test--with-doc (nth 0 case) (nth 1 case) (nth 2 case)
      (let (sent)
        (cl-letf (((symbol-function 'yes-or-no-p) (lambda (_) t))
                  ((symbol-function 'dbear-core-request)
                   (lambda (op params &rest _)
                     (should (equal op "nosql_document_delete"))
                     (should (eq (alist-get 'multi params) :false))
                     (setq sent (json-parse-string (alist-get 'filter params) :object-type 'alist)))))
          (dbear-nosql-result-delete-current)
          (should (equal sent (nth 3 case))))))))

(ert-deftest dbear-document-row-rejects-unsafe-identities ()
  (dolist (case '(("unrecognized" "one" "{\"_id\":\"one\"}")
                  ("datastax" "" "{\"_id\":\"other\"}")
                  ("influxdb2" "one" "{}")
                  ("manticore-http" "0" "{}")
                  ("couchdb" "one" "{\"_id\":\"two\",\"_rev\":\"1-r\"}")
                  ("couchdb" "one" "{\"_id\":\"one\"}")
                  ("mongodb" "one" "{\"_id\":\"two\"}")
                  ("mongodb" "one" "{\"_id\":{\"$ne\":null}}")
                  ("mongodb" "one" "{}")))
    (dbear-document-row-test--with-doc (nth 0 case) (nth 1 case) (nth 2 case)
      (cl-letf (((symbol-function 'yes-or-no-p) (lambda (_) (ert-fail "Unverified identity")))
                ((symbol-function 'dbear-core-request) (lambda (&rest _) (ert-fail "Write sent"))))
        (should-error (dbear-nosql-result-delete-current) :type 'user-error)))))

(ert-deftest dbear-document-row-removes-only-on-confirmed-count ()
  (dolist (count '(nil 0 1))
    (dbear-document-row-test--with-doc "datastax" "one" "{}"
      (let (callback)
        (cl-letf (((symbol-function 'yes-or-no-p) (lambda (_) t))
                  ((symbol-function 'dbear-nosql-result--render) #'ignore)
                  ((symbol-function 'dbear-core-request)
                   (lambda (_op _params &rest options) (setq callback (plist-get options :callback)))))
          (dbear-nosql-result-delete-current)
          (funcall callback `((data (deletedCount . ,count))))
          (should (zerop dbear-nosql-result--pending-deletes))
          (should (eq (null dbear-nosql-result--documents) (equal count 1))))))))

(ert-deftest dbear-document-row-rejects-replaced-connection ()
  (require 'dbear-layout)
  (dbear-document-row-test--with-doc "datastax" "one" "{}"
    (let ((buffer (current-buffer))
          (docs dbear-nosql-result--documents))
      (cl-letf (((symbol-function 'get-buffer-create) (lambda (&rest _) buffer))
                ((symbol-function 'dbear-layout-pop-to-buffer) #'ignore)
                ((symbol-function 'dbear-nosql-result--render) #'ignore)
                ((symbol-function 'yes-or-no-p) (lambda (_) (ert-fail "Reconnected")))
                ((symbol-function 'dbear-core-request) (lambda (&rest _) (ert-fail "Write sent"))))
        (dbear-nosql-result-show docs 1 nil "test" "db" "books")
        (puthash "test" (dbear-nosql-connection-create :id "test" :driver "datastax")
                 dbear-nosql--connections)
        (should-error (dbear-nosql-result-delete-current) :type 'user-error)))))

(ert-deftest dbear-document-row-releases-pending-after-request-failures ()
  (dbear-document-row-test--with-doc "datastax" "one" "{}"
    (cl-letf (((symbol-function 'yes-or-no-p) (lambda (_) t))
              ((symbol-function 'dbear-core-request)
               (lambda (&rest _) (error "Transport unavailable"))))
      (should-error (dbear-nosql-result-delete-current))
      (should (zerop dbear-nosql-result--pending-deletes))
      (cl-letf (((symbol-function 'dbear-core-request)
                 (lambda (_op _params &rest options)
                   (funcall (plist-get options :error-callback) "revision conflict"))))
        (dbear-nosql-result-delete-current)
        (should (zerop dbear-nosql-result--pending-deletes))
        (should (length= dbear-nosql-result--documents 1))))))

(defmacro dbear-nosql-raw-test--with-guard (&rest body)
  "Run BODY with a read-only connection and captured requests."
  (declare (indent 0))
  `(let ((dbear-safety-enabled t)
         (dbear-safety--profiles (make-hash-table :test 'equal))
         sent)
     (dbear-safety-set-profile "reader" 'dev t)
     (cl-letf (((symbol-function 'dbear-core-request)
                (lambda (op payload &rest _) (push (cons op payload) sent))))
       ,@body)))

(ert-deftest dbear-nosql-raw-graph-rejects-unsafe-reads ()
  (dbear-nosql-raw-test--with-guard
    (dolist (query '("CREATE (n)" "MATCH (n) SET n.flag = 1 RETURN n"
                     "MATCH(n)DETACH DELETE n" "MERGE (n) RETURN n"
                     "MATCH(n) REMOVE n.label RETURN n" "MATCH(n) INSERT (:Tag) RETURN n"
                     "MATCH (n) CALL apoc.create.node([], {}) RETURN n"
                     "CALL dbms.security.clearAuthCache()" "RETURN 1; CREATE (n)"
                     "RETURN 1 /* x */ UNION CREATE (n) RETURN n"
                     "MATCH (n) \\u0053ET n.x=1 RETURN n"))
      (should-error (dbear-nosql-graph-query "reader" query) :type 'user-error))
    (should-not sent)))

(ert-deftest dbear-nosql-raw-cql-rejects-unsafe-reads ()
  (dbear-nosql-raw-test--with-guard
    (dolist (query '("DELETE FROM records" "INSERT INTO t (id) VALUES (1)"
                     "UPDATE t SET x=1" "BEGIN BATCH DELETE FROM t; APPLY BATCH;"
                     "SELECT * FROM t; DROP TABLE t" "SELECT * FROM t; SELECT * FROM u;"
                     "TRUNCATE t" "CALL custom()" "SELECT * FROM t /* bad */"))
      (should-error (dbear-nosql-wide-column-query "reader" query) :type 'user-error))
    (should-not sent)))

(ert-deftest dbear-nosql-raw-aggregation-rejects-output-stages ()
  (dbear-nosql-raw-test--with-guard
    (dolist (pipeline '("[{\"$out\":\"archive\"}]" "[{\"$merge\":{\"into\":\"orders\"}}]"
                        "[{\"\\u0024out\":\"archive\"}]"
                        "[{\"$facet\":{\"branch\":[{\"$merge\":\"destination\"}]}}]"
                        "[{\"$match\":{},\"$out\":\"orders\"}]" "[{}]" "[{\"$unknown\":{}}]" "null" "{bad"))
      (should-error (dbear-nosql-aggregate "reader" "db" "orders" pipeline) :type 'user-error))
    (should-not sent)))

(ert-deftest dbear-nosql-raw-safe-reads-and-unrestricted-mutations ()
  (dbear-nosql-raw-test--with-guard
    (dbear-nosql-graph-query "reader" "match ()-[r:KNOWS]->() return r limit 5;")
    (dbear-nosql-graph-query "reader" "RETURN 42")
    (dbear-nosql-wide-column-query "reader" " select * from ks.records LIMIT 10; ")
    (dbear-nosql-aggregate "reader" "db" "orders"
                           "[{\"$match\":{\"status\":\"$out\"}},{\"$count\":\"total\"}]")
    (dbear-nosql-aggregate "reader" "db" "orders" "[]")
    (should (= (length sent) 5))
    (dolist (connection '("reader" "writer"))
      (let ((dbear-safety-enabled (equal connection "writer")))
        (dbear-nosql-graph-query connection "CREATE (n)")
        (dbear-nosql-wide-column-query connection "DROP TABLE t")
        (dbear-nosql-aggregate connection "db" "orders" "[{\"$out\":\"table\"}]")))
    (should (= (length sent) 11))))

(provide 'dbear-nosql-result-test)
;;; dbear-nosql-result-test.el ends here
