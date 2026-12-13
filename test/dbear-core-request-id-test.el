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

(ert-deftest dbear-core-handle-response-ignores-missing-id ()
  "Responses without a request ID are safely ignored (security contract)."
  (let ((dbear-core--pending-requests (make-hash-table :test 'eql))
        (dbear-core--last-request-id 7)
        (result nil))
    (puthash 7 (cons (lambda (r) (setq result r)) nil)
             dbear-core--pending-requests)

    (dbear-core--handle-response '((type . "success")
                                  (data (value . 7))))

    (should-not result)
    (should (gethash 7 dbear-core--pending-requests))))

(ert-deftest dbear-core-query-timeout-param ()
  (let ((captured nil))
    (cl-letf (((symbol-function 'dbear-core-request)
               (lambda (_type params &rest _args)
                 (setq captured params))))
      (dbear-core-query "conn-1" "select 1" :timeout-ms 1500))
    (should captured)
    (should (assoc 'timeout_ms captured))
    (should (equal (cdr (assoc 'timeout_ms captured)) 1500))))

(ert-deftest dbear-core-handle-chunked-response ()
  (let ((dbear-core--pending-requests (make-hash-table :test 'equal))
        (dbear-core--chunked-responses (make-hash-table :test 'equal))
        (ack-calls nil)
        (result nil))
    (puthash 5 (cons (lambda (r) (setq result r)) nil)
             dbear-core--pending-requests)
    (cl-letf (((symbol-function 'dbear-core--send-ack)
               (lambda (request-id chunk-index)
                 (push (list request-id chunk-index) ack-calls))))
      (dbear-core--handle-response
       '((type . "success")
         (id . 5)
         (data
          (query_result
           (columns . [((name . "id"))])
           (rows . [[1]])
           (row_count . 2)
           (has_more . nil)
           (cursor_id . ""))
          (chunk (index . 0) (total . 2)))))
      (should (equal ack-calls '((5 0))))
      (should (null result))
      (dbear-core--handle-response
       '((type . "success")
         (id . 5)
         (data
          (query_result
           (columns . [((name . "id"))])
           (rows . [[2]])
           (row_count . 2)
           (has_more . nil)
           (cursor_id . ""))
          (chunk (index . 1) (total . 2))))))
    (should result)
    (should-not (gethash 5 dbear-core--pending-requests))))

(provide 'dbear-core-request-id-test)
