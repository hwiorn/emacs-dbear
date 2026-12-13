;;; dbear-nosql-connect-test.el --- Tests for all 16 NoSQL connection types -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-nosql)
(require 'dbear-nosql-connect-form)

(defconst dbear-test--all-nosql-drivers
  '("mongodb" "redis" "valkey" "dragonfly" "keydb" "garnet" "kvrocks"
    "hazelcast" "ignite" "neo4j" "cassandra" "scylladb" "milvus"
    "qdrant" "datastax" "turso")
  "All 16 implemented NoSQL backend plugins.")

(ert-deftest dbear-nosql-connect-all-16-drivers-defined ()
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

(ert-deftest dbear-nosql-connect-no-unimplemented-phantom-drivers ()
  "Removed phantom drivers without backend plugins are not advertised."
  (should-not (assoc "arangodb" dbear-nosql-connect-form--driver-defaults))
  (should-not (assoc "couchdb" dbear-nosql-connect-form--driver-defaults)))

(provide 'dbear-nosql-connect-test)
;;; dbear-nosql-connect-test.el ends here
