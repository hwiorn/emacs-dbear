;;; test-config-storage.el --- Test DuckDB encrypted config storage -*- lexical-binding: t; -*-

;; This script tests the encrypted configuration storage:
;; 1. Save a connection with password
;; 2. List saved connections
;; 3. Load a saved connection
;; 4. Verify password is not returned
;; 5. Delete a saved connection

;;; Code:

(add-to-list 'load-path (expand-file-name "../lisp" (file-name-directory load-file-name)))

(require 'dbear-core)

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
  "Wait for PREDICATE to return non-nil, up to TIMEOUT seconds."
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
  "Run the config storage test."
  (setq test-passed nil)
  (setq test-errors nil)
  
  (test-log "Starting config storage test...")
  
  ;; Step 1: Start dbear-core
  (test-log "Step 1: Starting dbear-core...")
  (dbear-core-start)
  (test-wait-for #'dbear-core-running-p 5 "dbear-core failed to start")
  (test-assert (dbear-core-running-p) "dbear-core should be running")
  (test-log "✓ dbear-core started (pid: %d)" (process-id dbear-core--process))
  
  ;; Step 2: Save a connection
  (test-log "Step 2: Saving a connection with password...")
  (let ((save-done nil)
        (save-error nil)
        (conn-id "test-saved-conn"))
    (dbear-core-connect
     :id conn-id
     :driver "postgresql"
     :host "localhost"
     :port 5432
     :database "testdb"
     :user "testuser"
     :password "secret123"
     :save-password t
     :callback (lambda (response)
                 (test-log "Save response: %S" response)
                 (setq save-done t))
     :error-callback (lambda (err)
                       (setq save-error err)
                       (setq save-done t)))
    
    (test-wait-for (lambda () save-done) 10 "Save connection timed out")
    
    ;; Note: Connection will fail because PostgreSQL isn't running,
    ;; but the config should still be saved
    (test-log "Connection attempt completed (expected to fail without PostgreSQL)")
    
    ;; Step 3: List saved connections
    (test-log "Step 3: Listing saved connections...")
    (let ((list-done nil)
          (list-error nil)
          (connections nil))
      (dbear-core-list-saved-connections
       :callback (lambda (response)
                   (test-log "List response: %S" response)
                   (let ((data (alist-get 'data response)))
                     (setq connections (alist-get 'connections data)))
                   (setq list-done t))
       :error-callback (lambda (err)
                         (setq list-error err)
                         (setq list-done t)))
      
      (test-wait-for (lambda () list-done) 10 "List connections timed out")
      
      (if list-error
          (test-error "List connections failed: %s" list-error)
        (progn
          (test-assert connections "Should have connections list")
          (test-assert (> (length connections) 0) "Should have at least 1 saved connection")
          (test-log "✓ Found %d saved connection(s)" (length connections))
          
          ;; Step 4: Load the saved connection
          (test-log "Step 4: Loading saved connection...")
          (let ((load-done nil)
                (load-error nil)
                (loaded-config nil))
            (dbear-core-get-saved-connection
             conn-id
             :callback (lambda (response)
                         (test-log "Load response: %S" response)
                         (setq loaded-config (alist-get 'data response))
                         (setq load-done t))
             :error-callback (lambda (err)
                               (setq load-error err)
                               (setq load-done t)))
            
            (test-wait-for (lambda () load-done) 10 "Load connection timed out")
            
            (if load-error
                (test-error "Load connection failed: %s" load-error)
              (progn
                (test-assert loaded-config "Should have loaded config")
                (test-assert (equal (alist-get 'id loaded-config) conn-id)
                             "Loaded config should have correct ID")
                (test-assert (equal (alist-get 'driver loaded-config) "postgresql")
                             "Loaded config should have correct driver")
                (test-assert (equal (alist-get 'database loaded-config) "testdb")
                             "Loaded config should have correct database")
                (test-assert (equal (alist-get 'user loaded-config) "testuser")
                             "Loaded config should have correct user")
                (test-assert (alist-get 'has_password loaded-config)
                             "Should indicate password is stored")
                (test-assert (not (alist-get 'password loaded-config))
                             "Password should NOT be returned")
                (test-log "✓ Connection loaded successfully (password not exposed)")
                
                ;; Step 5: Delete the saved connection
                (test-log "Step 5: Deleting saved connection...")
                (let ((delete-done nil)
                      (delete-error nil))
                  (dbear-core-request
                   "delete_saved_connection"
                   `((id . ,conn-id))
                   :callback (lambda (response)
                               (test-log "Delete response: %S" response)
                               (setq delete-done t))
                   :error-callback (lambda (err)
                                     (setq delete-error err)
                                     (setq delete-done t)))
                  
                  (test-wait-for (lambda () delete-done) 10 "Delete connection timed out")
                  
                  (if delete-error
                      (test-error "Delete connection failed: %s" delete-error)
                    (progn
                      (test-log "✓ Connection deleted successfully")
                      
                      ;; Verify it's gone
                      (test-log "Step 6: Verifying deletion...")
                      (let ((verify-done nil)
                            (verify-error nil))
                        (dbear-core-get-saved-connection
                         conn-id
                         :callback (lambda (response)
                                     (test-error "Should not find deleted connection")
                                     (setq verify-done t))
                         :error-callback (lambda (err)
                                           (test-log "Expected error: %s" err)
                                           (setq verify-error err)
                                           (setq verify-done t)))
                        
                        (test-wait-for (lambda () verify-done) 10 "Verify deletion timed out")
                        
                        (test-assert verify-error "Should get error when loading deleted connection")
                        (test-log "✓ Deletion verified")
                        
                        ;; Test complete
                        (test-finish))))))))))))
  
  ;; If we get here without calling test-finish, something went wrong
  (unless test-passed
    (test-finish)))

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

;;; test-config-storage.el ends here
