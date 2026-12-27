;;; dbear-core-msgpack-test.el --- Tests for DBear msgpack IPC & core helpers -*- lexical-binding: t; -*-

(require 'ert)
(require 'dbear-core)

(defun dbear-test--roundtrip (val)
  "Encode VAL with msgpack and decode back."
  (let* ((encoded (dbear-core--msgpack-encode val))
         (decoded (dbear-core--msgpack-decode encoded)))
    (car decoded)))

(ert-deftest dbear-core-msgpack-nested-values-share-input ()
  "Only the outer decode should materialize the remaining bytes."
  (let* ((bytes (concat (dbear-core--msgpack-encode [1 ["서울" 2] ((x . -5))])
                        (unibyte-string #x00 #xff)))
         (decode (symbol-function 'dbear-core--msgpack-decode))
         (calls 0))
    (cl-letf (((symbol-function 'dbear-core--msgpack-decode)
               (lambda (input)
                 (cl-incf calls)
                 (funcall decode input))))
      (should (equal (dbear-core--msgpack-decode bytes)
                     (cons '(1 ("서울" 2) ((x . -5))) (unibyte-string #x00 #xff))))
      (should (= 1 calls)))))

(ert-deftest dbear-core-msgpack-boundaries-and-truncation ()
  "Decode signed and unsigned extremes and reject incomplete nested values."
  (let ((bytes (unibyte-string #x95
                               #xd3 128 0 0 0 0 0 0 0
                               #xcf 255 255 255 255 255 255 255 255
                               #xc5 0 2 0 255 #xdc 0 0 #xdf 0 0 0 0)))
    (should (equal (car (dbear-core--msgpack-decode bytes))
                   (list -9223372036854775808 18446744073709551615
                         (unibyte-string 0 255) nil nil)))
    (dotimes (size (length bytes))
      (should-error (dbear-core--msgpack-decode (substring bytes 0 size)))))
  (let ((dbear-core--msgpack-max-depth 1))
    (should-error (dbear-core--msgpack-decode (unibyte-string #x91 #x91 1)))))

(ert-deftest dbear-core-msgpack-roundtrip-scalars ()
  "Test msgpack encode/decode for nil, booleans, ints, floats, strings."
  (should (eq (dbear-test--roundtrip nil) nil))
  (should (eq (dbear-test--roundtrip t) t))
  (should (equal (dbear-test--roundtrip 0) 0))
  (should (equal (dbear-test--roundtrip 42) 42))
  (should (equal (dbear-test--roundtrip -7) -7))
  (should (equal (dbear-test--roundtrip 100000) 100000))
  (should (equal (dbear-test--roundtrip -50000) -50000))
  (should (equal (dbear-test--roundtrip "hello") "hello"))
  (should (equal (dbear-test--roundtrip "한글-UTF8-🎉") "한글-UTF8-🎉")))

(ert-deftest dbear-core-msgpack-roundtrip-collections ()
  "Test msgpack encode/decode for arrays and alists (maps)."
  (should (equal (dbear-test--roundtrip [1 2 3]) '(1 2 3)))
  (let ((decoded (dbear-test--roundtrip '((type . "ping") (id . 99)))))
    (should (equal (alist-get 'type decoded) "ping"))
    (should (equal (alist-get 'id decoded) 99))))

(ert-deftest dbear-core-try-resync-finds-valid-frame ()
  "Test `dbear-core--try-resync' skips garbage prefix and locates valid frame."
  (let* ((payload (dbear-core--msgpack-encode '((type . "pong") (id . 1))))
         (len (length payload))
         (header (unibyte-string (logand len #xff)
                                 (logand (ash len -8) #xff)
                                 (logand (ash len -16) #xff)
                                 (logand (ash len -24) #xff)))
         (garbage (unibyte-string #xff #xff #xff))
         (buf (concat garbage header payload)))
    (should (equal (dbear-core--try-resync buf) 3))))

(ert-deftest dbear-core-try-resync-returns-nil-for-corrupt-buffer ()
  "Test `dbear-core--try-resync' returns nil when no valid frame exists."
  (should (null (dbear-core--try-resync (unibyte-string 0 0 0 0 1 2)))))

(ert-deftest dbear-core-msgpack-encode-float-ieee754 ()
  "Test IEEE 754 binary64 encoding bytes and round-trip decoding."
  (should (equal (dbear-core--msgpack-encode 1.5)
                 (unibyte-string #xcb #x3f #xf8 0 0 0 0 0 0)))
  (should (equal (dbear-core--msgpack-encode -2.25)
                 (unibyte-string #xcb #xc0 #x02 0 0 0 0 0 0)))
  (should (equal (dbear-core--msgpack-encode 0.0)
                 (unibyte-string #xcb 0 0 0 0 0 0 0 0)))
  (should (equal (dbear-core--msgpack-encode -0.0)
                 (unibyte-string #xcb #x80 0 0 0 0 0 0 0)))
  (should (equal (dbear-core--msgpack-encode 3.141592653589793)
                 (unibyte-string #xcb #x40 #x09 #x21 #xfb #x54 #x44 #x2d #x18)))
  ;; Round-trip decode verification
  (should (equal (dbear-test--roundtrip 1.5) 1.5))
  (should (equal (dbear-test--roundtrip -2.25) -2.25))
  (should (equal (dbear-test--roundtrip 0.0) 0.0))
  (should (equal (dbear-test--roundtrip 3.141592653589793) 3.141592653589793)))

(ert-deftest dbear-core-quote-identifier-escapes-quotes ()
  "Test `dbear-core-quote-identifier' safely escapes embedded double quotes."
  (should (equal (dbear-core-quote-identifier "users") "\"users\""))
  (should (equal (dbear-core-quote-identifier "my\"table") "\"my\"\"table\""))
  (should (equal (dbear-core-quote-identifier "a\"; DROP TABLE x;--")
                 "\"a\"\"; DROP TABLE x;--\"")))

(provide 'dbear-core-msgpack-test)
;;; dbear-core-msgpack-test.el ends here
