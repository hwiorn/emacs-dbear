;;; dbear-nosql-result-test.el --- Tests for DBear NoSQL result viewer -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear)
(require 'dbear-nosql)
(require 'dbear-nosql-result)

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

(provide 'dbear-nosql-result-test)
;;; dbear-nosql-result-test.el ends here
