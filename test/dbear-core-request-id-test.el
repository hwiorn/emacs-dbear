;;; -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-core)

(ert-deftest dbear-core-handle-response-out-of-order ()
  (let ((dbear-core--pending-requests (make-hash-table :test 'eql))
        (dbear-core--last-request-id 2)
        (results nil))
    (puthash 1 (cons (lambda (r) (push (cons 1 r) results)) nil)
             dbear-core--pending-requests)
    (puthash 2 (cons (lambda (r) (push (cons 2 r) results)) nil)
             dbear-core--pending-requests)

    (dbear-core--handle-response '((type . "success")
                                  (id . 2)
                                  (data (value . 2))))
    (dbear-core--handle-response '((type . "success")
                                  (id . 1)
                                  (data (value . 1))))

    (should (equal (length results) 2))
    (should (assoc 1 results))
    (should (assoc 2 results))
    (should-not (gethash 1 dbear-core--pending-requests))
    (should-not (gethash 2 dbear-core--pending-requests))))

(ert-deftest dbear-core-handle-response-fallback-last-id ()
  (let ((dbear-core--pending-requests (make-hash-table :test 'eql))
        (dbear-core--last-request-id 7)
        (result nil))
    (puthash 7 (cons (lambda (r) (setq result r)) nil)
             dbear-core--pending-requests)

    (dbear-core--handle-response '((type . "success")
                                  (data (value . 7))))

    (should result)
    (should-not (gethash 7 dbear-core--pending-requests))))

(ert-deftest dbear-core-query-timeout-param ()
  (let ((captured nil))
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (_type params &rest _args)
                 (setq captured params))))
      (dbear-core-query "conn-1" "select 1" :timeout-ms 1500))
    (should captured)
    (should (assoc 'timeout_ms captured))
    (should (equal (cdr (assoc 'timeout_ms captured)) 1500))))

(provide 'dbear-core-request-id-test)
