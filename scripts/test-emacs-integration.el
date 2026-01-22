;;; test-emacs-integration.el --- Test Emacs vtable integration -*- lexical-binding: t; -*-

;; This script tests the full Emacs integration:
;; 1. Start dbear-core (Rust)
;; 2. Connect to SQLite
;; 3. Execute a query
;; 4. Display results in vtable
;; 5. Verify the vtable is rendered correctly

;;; Code:

(add-to-list 'load-path (expand-file-name "../lisp" (file-name-directory load-file-name)))

(require 'dbear-core)
(require 'dbear-result)
(require 'dbear-query)

(defvar test-passed nil)
(defvar test-errors nil)

(defun test-log (msg &rest args)
  "Log a test message."
  (message "[TEST] %s" (apply #'format msg args)))

(defun test-error (msg &rest args)
  "Log a test error."
  (let ((err-msg (apply #'format msg args)))
    (push err-msg test-errors)
    (message "[ERROR] %s" err-msg)))

(defun test-assert (condition msg &rest args)
  "Assert CONDITION is true, otherwise log error MSG."
  (unless condition
    (apply #'test-error msg args)))

(defun test-wait-for (predicate timeout msg)
  "Wait for PREDICATE to return non-nil, up to TIMEOUT seconds.
MSG is displayed on timeout."
  (let ((start (float-time))
        (result nil))
    (while (and (not result)
                (< (- (float-time) start) timeout))
      (setq result (funcall predicate))
      (unless result
        (sleep-for 0.1)))
    (unless result
      (test-error "Timeout: %s" msg))
    result))

(defun test-run ()
  "Run the integration test."
  (setq test-passed nil)
  (setq test-errors nil)
  
  (test-log "Starting Emacs integration test...")
  
  ;; Step 1: Start dbear-core
  (test-log "Step 1: Starting dbear-core...")
  (condition-case err
      (progn
        (dbear-core-start)
        (test-wait-for #'dbear-core-running-p 5 "dbear-core failed to start")
        (test-assert (dbear-core-running-p) "dbear-core should be running")
        (test-log "✓ dbear-core started (pid: %d)" (process-id dbear-core--process)))
    (error
     (test-error "Failed to start dbear-core: %s" (error-message-string err))
     (test-finish)))
  
  ;; Step 2: Download SQLite driver
  (test-log "Step 2: Downloading SQLite driver...")
  (let ((download-done nil)
        (download-error nil))
    (dbear-core-download-driver
     "sqlite"
     :callback (lambda (response)
                 (test-log "Driver download response: %S" response)
                 (setq download-done t))
     :error-callback (lambda (err)
                       (setq download-error err)
                       (setq download-done t)))
    
    (test-wait-for (lambda () download-done) 30 "Driver download timed out")
    
    (if download-error
        (test-error "Driver download failed: %s" download-error)
      (test-log "✓ SQLite driver ready")))
  
  ;; Step 3: Connect to SQLite
  (test-log "Step 3: Connecting to SQLite...")
  (let ((conn-id nil)
        (connect-done nil)
        (connect-error nil))
    (dbear-core-connect
     :id "test-conn"
     :driver "sqlite"
     :database ":memory:"
     :callback (lambda (response)
                 (test-log "Connect response: %S" response)
                 (let ((data (alist-get 'data response)))
                   (setq conn-id (alist-get 'connection_id data))
                   (test-log "✓ Connected: %s" conn-id)
                   (setq connect-done t)))
     :error-callback (lambda (err)
                       (setq connect-error err)
                       (setq connect-done t)))
    
    (test-wait-for (lambda () connect-done) 10 "Connection timed out")
    
    (if connect-error
        (progn
          (test-error "Connection failed: %s" connect-error)
          (test-finish))
      (progn
        (test-assert conn-id "Connection ID should be set")
        
        ;; Step 4: Execute query
        (test-log "Step 4: Executing query...")
        (let ((query-done nil)
              (query-error nil)
              (query-response nil))
          (dbear-core-query
           conn-id
           "SELECT 1 as id, 'Alice' as name, 30 as age UNION SELECT 2, 'Bob', 25"
           :callback (lambda (response)
                       (test-log "Query response: %S" response)
                       (setq query-response response)
                       (setq query-done t))
           :error-callback (lambda (err)
                             (setq query-error err)
                             (setq query-done t)))
          
          (test-wait-for (lambda () query-done) 10 "Query execution timed out")
          
          (if query-error
              (progn
                (test-error "Query failed: %s" query-error)
                (test-finish))
            (progn
              ;; Step 5: Verify response structure
              (test-log "Step 5: Verifying query response...")
              (let* ((data (alist-get 'data query-response))
                     (query-result (alist-get 'query_result data))
                     (columns (alist-get 'columns query-result))
                     (rows (alist-get 'rows query-result)))
                
                (test-assert columns "Response should have columns")
                (test-assert rows "Response should have rows")
                (test-assert (= (length columns) 3) "Should have 3 columns, got %d" (length columns))
                (test-assert (= (length rows) 2) "Should have 2 rows, got %d" (length rows))
                
                (test-log "✓ Query returned %d columns, %d rows" (length columns) (length rows))
                
                ;; Step 6: Display in vtable
                (test-log "Step 6: Displaying results in vtable...")
                (dbear-result-display
                 columns rows
                 :title "Test Query Results"
                 :sql "SELECT 1 as id, 'Alice' as name, 30 as age UNION SELECT 2, 'Bob', 25"
                 :connection-id conn-id)
                
                ;; Verify the result buffer was created
                (let ((result-buf (get-buffer (format "*DBear Results %d*" dbear-result--buffer-counter))))
                  (test-assert result-buf "Result buffer should be created")
                  
                  (when result-buf
                    (with-current-buffer result-buf
                      (test-assert (eq major-mode 'dbear-result-mode)
                                   "Buffer should be in dbear-result-mode")
                      (test-assert dbear-result--columns
                                   "Buffer should have columns")
                      (test-assert dbear-result--rows
                                   "Buffer should have rows")
                      (test-assert (= (length dbear-result--rows) 2)
                                   "Buffer should have 2 rows")
                      
                      ;; Check buffer content
                      (let ((content (buffer-substring-no-properties (point-min) (point-max))))
                        (test-assert (string-match-p "Test Query Results" content)
                                     "Buffer should contain title")
                        (test-assert (string-match-p "Rows: 2" content)
                                     "Buffer should show row count")
                        (test-assert (string-match-p "Alice" content)
                                     "Buffer should contain data: Alice")
                        (test-assert (string-match-p "Bob" content)
                                     "Buffer should contain data: Bob"))
                      
                      (test-log "✓ vtable rendered successfully")
                      (test-log "Buffer content preview:")
                      (test-log "%s" (buffer-substring-no-properties (point-min) (min (+ (point-min) 500) (point-max)))))))
                
                ;; Test complete
                (test-finish)))))))))

(defun test-finish ()
  "Finish the test and report results."
  (test-log "")
  (test-log "========================================")
  (if test-errors
      (progn
        (test-log "TEST FAILED with %d errors:" (length test-errors))
        (dolist (err (reverse test-errors))
          (test-log "  - %s" err))
        (setq test-passed nil))
    (progn
      (test-log "TEST PASSED ✓")
      (setq test-passed t)))
  (test-log "========================================")
  
  ;; Cleanup
  (test-log "Cleaning up...")
  (when (dbear-core-running-p)
    (dbear-core-stop))
  
  ;; Exit with appropriate code
  (kill-emacs (if test-passed 0 1)))

;; Run the test immediately in batch mode
(when noninteractive
  (test-run))

;;; test-emacs-integration.el ends here
