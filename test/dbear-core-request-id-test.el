;;; -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-core)

(defmacro dbear-core-test--with-session (&rest body)
  "Run BODY with private in-memory request and timer tables."
  (declare (indent 0))
  `(let ((dbear-core--pending-requests (make-hash-table :test 'equal))
         (dbear-core--request-timers (make-hash-table :test 'equal))
         (dbear-core--chunked-responses (make-hash-table :test 'equal))
         (dbear-core--response-buffer nil)
         (dbear-core--expected-length nil)
         (dbear-core--last-request-id nil)
         (dbear-core--stopped-hook nil)
         (dbear-core-auto-restart nil)
         (dbear-core--process 'test-process))
     (unwind-protect
         (progn ,@body)
       (dbear-core--reset-state))))

(defun dbear-core-test--immediate-response (request)
  "Simulate a response arriving before the send of REQUEST returns."
  (dbear-core--handle-response
   `((id . ,(alist-get 'request_id request)) (type . "success") (data (ok . t)))))

(defun dbear-core-test--chunk (index total)
  "Deliver chunk INDEX of TOTAL for test request 4."
  (dbear-core--handle-response
   `((type . "success") (id . 4)
     (data (chunk (index . ,index) (total . ,total))
           (query_result (columns . [((name . "a"))])
                         (rows . ([,index])) (binary_cells . [[0 0]]))))))

(defun dbear-core-test--short-frame (id)
  "Return a short framed response for ID."
  (let* ((payload (dbear-core--msgpack-encode `((type . "pong") (id . ,id))))
         (size (length payload)))
    (concat (unibyte-string size 0 0 0) payload)))

(ert-deftest dbear-core-resync-preserves-fragmented-next-frame ()
  "Discard a corrupt prefix, not the beginning of a fragmented response."
  (let ((frame (dbear-core-test--short-frame 7)))
    (dotimes (split (1+ (length frame)))
      (dbear-core-test--with-session
        (let ((count 0))
          (puthash 7 (cons (lambda (_) (cl-incf count)) nil) dbear-core--pending-requests)
          (dbear-core--process-filter
           'test-process (concat (unibyte-string 255 255 255 255)
                                 (substring frame 0 split)))
          (dbear-core--process-filter 'test-process (substring frame split))
          (should (= count 1)))))))

(ert-deftest dbear-core-fragments-join-once-and-preserve-tail ()
  "Do not rebuild the full prefix for each byte of an incomplete payload."
  (dbear-core-test--with-session
    (let ((first (dbear-core-test--short-frame 1))
          (second (dbear-core-test--short-frame 2))
          received)
      (puthash 1 (cons (lambda (_) (push 1 received)) nil) dbear-core--pending-requests)
      (puthash 2 (cons (lambda (_) (push 2 received)) nil) dbear-core--pending-requests)
      (dotimes (idx (1- (length first)))
        (dbear-core--process-filter 'test-process (substring first idx (1+ idx))))
      (should-not received)
      (should (< (length dbear-core--response-buffer) (- (length first) 5)))
      (dbear-core--process-filter 'test-process (concat (substring first -1) second))
      (should (equal received '(2 1))))))

(ert-deftest dbear-core-resync-processes-complete-frame-immediately ()
  "A valid frame after corruption must not wait for another process event."
  (dbear-core-test--with-session
    (let (received)
      (puthash 3 (cons (lambda (_) (setq received t)) nil) dbear-core--pending-requests)
      (dbear-core--process-filter
       'test-process (concat (unibyte-string 255 255 255) (dbear-core-test--short-frame 3)))
      (should received))))

(ert-deftest dbear-core-chunk-stream-rejects-discontinuities ()
  "Never return incomplete or duplicated rows as a successful query."
  (dolist (bad '((0 3) (2 3) (1 2) (1 0) (nil 3)))
    (dbear-core-test--with-session
      (let (result failure acks)
        (puthash 4 (cons (lambda (r) (setq result r)) (lambda (e) (setq failure e)))
                 dbear-core--pending-requests)
        (cl-letf (((symbol-function 'dbear-core--send-ack)
                   (lambda (_id i) (push i acks))))
          (dbear-core-test--chunk 0 3)
          (apply #'dbear-core-test--chunk bad))
        (should failure)
        (should-not result)
        (should (equal acks '(0)))
        (should-not (gethash 4 dbear-core--pending-requests))
        (should-not (gethash 4 dbear-core--chunked-responses))))))

(ert-deftest dbear-core-chunk-stream-cleans-up-after-error ()
  "Both error encodings must release partial rows and stop the timer."
  (dolist (response '(((id . 4) (type . "error") (message . "failed"))
                      ((id . 4) (code . "ERROR") (message . "failed"))))
    (dbear-core-test--with-session
      (let (failure)
        (puthash 4 (cons nil (lambda (e) (setq failure e))) dbear-core--pending-requests)
        (puthash 4 (run-with-timer 30 nil #'ignore) dbear-core--request-timers)
        (cl-letf (((symbol-function 'dbear-core--send-ack) #'ignore))
          (dbear-core-test--chunk 0 2)
          (dbear-core--handle-response response))
        (should (equal failure "failed"))
        (should-not (gethash 4 dbear-core--chunked-responses))
        (should-not (gethash 4 dbear-core--request-timers))))))

(ert-deftest dbear-core-chunk-stream-preserves-binary-offsets ()
  (dbear-core-test--with-session
    (let (qr)
      (puthash 4 (cons (lambda (r) (setq qr (alist-get 'query_result (alist-get 'data r)))) nil)
               dbear-core--pending-requests)
      (cl-letf (((symbol-function 'dbear-core--send-ack) #'ignore))
        (dotimes (i 3) (dbear-core-test--chunk i 3)))
      (should (equal (alist-get 'rows qr) '([0] [1] [2])))
      (should (equal (alist-get 'binary_cells qr) '((0 0) (1 0) (2 0)))))))

(ert-deftest dbear-core-exit-finishes-hooks-before-reentry ()
  "Old shutdown hooks must not clear state created by a retry callback."
  (dbear-core-test--with-session
    (let (events)
      (setq dbear-core--stopped-hook (list (lambda () (push 'stopped events))))
      (puthash 9 (cons nil (lambda (_) (push 'started events)))
               dbear-core--pending-requests)
      (dbear-core--finish-session "disconnected")
      (should (equal (nreverse events) '(stopped started))))))

(ert-deftest dbear-core-exit-hook-failure-isolated ()
  "Faulty shutdown listeners must not prevent remaining listeners or callbacks."
  (dbear-core-test--with-session
    (let (notified stopped)
      (setq dbear-core--stopped-hook
            (list (lambda () (error "Faulty hook")) (lambda () (setq stopped t))))
      (puthash 9 (cons nil (lambda (_) (setq notified t))) dbear-core--pending-requests)
      (dbear-core--finish-session "disconnected")
      (should stopped)
      (should notified))))

(ert-deftest dbear-core-manual-stop-cleans-up-before-callbacks ()
  "Manual shutdown detaches the process even if user callbacks signal."
  (dbear-core-test--with-session
    (let* ((dbear-core--stopping nil)
           (proc (make-process :name "dbear-manual" :command '("cat")
                               :noquery t :connection-type 'pipe
                               :sentinel #'dbear-core--process-sentinel))
           (dbear-core--process proc)
           (notified 0)
           saw-process)
      (unwind-protect
          (cl-letf (((symbol-function 'dbear-remote-stop-process) #'ignore))
            (puthash 1 (cons nil (lambda (_)
                                   (cl-incf notified)
                                   (setq saw-process dbear-core--process)
                                   (error "Callback failed")))
                     dbear-core--pending-requests)
            (dbear-core-stop)
            (should-not (process-live-p proc))
            (should-not dbear-core--process)
            (should-not saw-process)
            (should (= notified 1)))
        (when (process-live-p proc)
          (set-process-sentinel proc #'ignore)
          (delete-process proc))))))

(ert-deftest dbear-core-old-process-cannot-affect-replacement ()
  "Late output and exit events belong to the original process only."
  (dbear-core-test--with-session
    (let ((old (make-pipe-process :name "dbear-old" :noquery t :sentinel #'ignore)))
      (unwind-protect
          (progn
            (puthash 8 (cons #'ignore #'ignore) dbear-core--pending-requests)
            (dbear-core--process-filter old "x")
            (should-not dbear-core--response-buffer)
            (delete-process old)
            (dbear-core--process-sentinel old "finished")
            (should (eq dbear-core--process 'test-process))
            (should (gethash 8 dbear-core--pending-requests)))
        (when (process-live-p old) (delete-process old))))))

(ert-deftest dbear-core-exit-isolates-callback-failures-and-new-requests ()
  "A broken callback cannot prevent cleanup or erase a new session's work."
  (dbear-core-test--with-session
    (let ((proc (make-process :name "dbear-exit" :command '("true")
                              :noquery t :sentinel #'ignore))
          (called 0) stopped)
      (while (process-live-p proc) (accept-process-output proc 0.05))
      (setq dbear-core--process proc
            dbear-core--stopped-hook (list (lambda () (setq stopped t))))
      (puthash 1 (cons nil (lambda (_) (cl-incf called) (error "Broken callback")))
               dbear-core--pending-requests)
      (puthash 2 (cons nil (lambda (_)
                             (cl-incf called)
                             (puthash 3 (cons #'ignore nil) dbear-core--pending-requests)))
               dbear-core--pending-requests)
      (puthash 1 "partial" dbear-core--chunked-responses)
      (puthash 1 (run-with-timer 30 nil #'ignore) dbear-core--request-timers)
      (dbear-core--process-sentinel proc "exited")
      (should (= called 2))
      (should stopped)
      (should (= 1 (hash-table-count dbear-core--pending-requests)))
      (should (gethash 3 dbear-core--pending-requests))
      (should (zerop (hash-table-count dbear-core--request-timers)))
      (should (zerop (hash-table-count dbear-core--chunked-responses))))))

(ert-deftest dbear-core-sync-receives-early-response ()
  (dbear-core-test--with-session
    (cl-letf (((symbol-function 'dbear-core-running-p) (lambda () t))
              ((symbol-function 'dbear-core--send-raw) #'dbear-core-test--immediate-response))
      (should (alist-get 'ok (alist-get 'data (dbear-core-request "ping" nil :sync t :timeout 0))))
      (should (zerop (hash-table-count dbear-core--pending-requests))))))

(ert-deftest dbear-core-async-early-response-leaves-no-timer ()
  (dbear-core-test--with-session
    (let ((count 0))
      (cl-letf (((symbol-function 'dbear-core-running-p) (lambda () t))
                ((symbol-function 'dbear-core--send-raw) #'dbear-core-test--immediate-response))
        (dbear-core-request "ping" nil :callback (lambda (_) (cl-incf count)))
        (should (= count 1))
        (should (zerop (hash-table-count dbear-core--request-timers)))))))

(ert-deftest dbear-core-timeout-cancels-only-live-query-once ()
  (dbear-core-test--with-session
    (let (cancelled failed)
      (puthash 7 (cons nil (lambda (_) (push 7 failed))) dbear-core--pending-requests)
      (cl-letf (((symbol-function 'dbear-core-running-p) (lambda () t))
                ((symbol-function 'dbear-core-request)
                 (lambda (_op args &rest _) (push (alist-get 'target_request_id args) cancelled))))
        (dbear-core--request-timeout 7 "query" "db")
        (dbear-core--request-timeout 7 "query" "db")
        (should (equal failed '(7)))
        (should (equal cancelled '(7)))))))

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
