;;; dbear-analytics.el --- Inline Charts, Pivot & JSONB Viewer for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, analytics, chart, json

;; This file is part of DBear.

;;; Commentary:
;;
;; In-memory analytics and visualization tools for DBear result grids:
;; 1. Inline Unicode sparklines and horizontal bar charts (`dbear-analytics--sparkline',
;;    `dbear-analytics--bar-chart', `dbear-result-chart')
;; 2. In-memory group-by pivot aggregation (`dbear-analytics--pivot', `dbear-result-pivot')
;; 3. JSON / JSONB pretty-printer and optional `jq' filter (`dbear-analytics--pretty-json',
;;    `dbear-result-view-json')

;;; Code:

(require 'cl-lib)
(require 'json)
(require 'subr-x)

(declare-function dbear-layout-pop-to-buffer "dbear-layout" (buffer &optional role session-id))

;;; 1. Inline Sparkline & Bar Chart

(defconst dbear-analytics--spark-blocks "▁▂▃▄▅▆▇█"
  "Eight Unicode vertical bar blocks for inline sparklines.")

(defun dbear-analytics--normalize-decimal (mant exp)
  "Normalize exact decimal `(MANT . EXP)' by stripping trailing decimal zeros."
  (if (= mant 0)
      (cons 0 0)
    (let* ((neg (< mant 0))
           (s (number-to-string (abs mant)))
           (len (length s))
           (trimmed (if (string-match "0+\\'" s)
                        (substring s 0 (match-beginning 0))
                      s))
           (dropped (- len (length trimmed)))
           (m (string-to-number trimmed)))
      (cons (if neg (- m) m) (+ exp dropped)))))

(defun dbear-analytics--parse-exact-decimal (val)
  "Parse VAL into exact floating-exponent decimal `(MANTISSA . EXP)' representing
MANTISSA * 10^EXP with arbitrary-precision Emacs integer MANTISSA and any integer EXP.
Supports arbitrarily large or small exponents (e.g. `1E-1000', `-1.1E-1000') without
float64 underflow or overflow.  Returns nil if VAL is not a finite decimal."
  (let ((s (cond
            ((integerp val) (number-to-string val))
            ((floatp val) (if (and (not (isnan val)) (not (= val 1.0e+INF)) (not (= val -1.0e+INF)))
                              (format "%.17g" val)
                            nil))
            ((stringp val) (string-trim val))
            (t nil))))
    (when (and s (string-match
                  "\\`\\([+-]\\)?\\(?:\\([0-9]+\\)\\(?:\\.\\([0-9]*\\)\\)?\\|\\.\\([0-9]+\\)\\)\\(?:[eE]\\([+-]?[0-9]+\\)\\)?\\'"
                  s))
      (let* ((neg (equal (match-string 1 s) "-"))
             (int-p (or (match-string 2 s) ""))
             (frac-p (or (match-string 3 s) (match-string 4 s) ""))
             (exp-str (match-string 5 s))
             (exp (if exp-str (string-to-number exp-str) 0))
             (raw-digits (concat int-p frac-p))
             (no-lead (if (string-match "\\`0+" raw-digits)
                          (substring raw-digits (match-end 0))
                        raw-digits)))
        (if (string-empty-p no-lead)
            (cons 0 0)
          (let* ((mant (string-to-number no-lead))
                 (signed-mant (if neg (- mant) mant))
                 (net-exp (- exp (length frac-p))))
            (dbear-analytics--normalize-decimal signed-mant net-exp)))))))

(defun dbear-analytics--decimal-magnitude (dec)
  "Return base-10 order of magnitude of non-zero exact decimal DEC `(MANT . EXP)'."
  (if (= (car dec) 0)
      0
    (+ (length (number-to-string (abs (car dec)))) (cdr dec))))

(defconst dbear-analytics--decimal-max-exact-span 200000
  "Maximum exponent span for exact bignum decimal alignment.
Covers PostgreSQL NUMERIC full range (131,072 + 16,383 digits) while guarding
against pathological OOM exponents.")

(defun dbear-analytics--decimal-add (a b)
  "Add two exact floating-exponent decimals A and B (`(MANT . EXP)')."
  (let ((ma (car a)) (ea (cdr a))
        (mb (car b)) (eb (cdr b)))
    (cond
     ((= ma 0) b)
     ((= mb 0) a)
     ((= ea eb) (dbear-analytics--normalize-decimal (+ ma mb) ea))
     (t
      ;; Ensure a has the larger exponent
      (when (< ea eb)
        (let ((tm ma) (te ea))
          (setq ma mb ea eb mb tm eb te)))
      (let* ((exp-diff (- ea eb))
             (maga (dbear-analytics--decimal-magnitude (cons ma ea)))
             (magb (dbear-analytics--decimal-magnitude (cons mb eb))))
        (if (<= exp-diff dbear-analytics--decimal-max-exact-span)
            (dbear-analytics--normalize-decimal (+ (* ma (expt 10 exp-diff)) mb) eb)
          ;; Exponent span exceeds exact bignum safety cap: larger magnitude dominates.
          (if (>= maga magb) (cons ma ea) (cons mb eb))))))))

(defun dbear-analytics--decimal-sum-list (decs)
  "Sum a non-empty list of exact decimals DECS without order-dependent cancellation.
First iteratively combines terms whose magnitudes are within 2000 orders of
magnitude so opposite extreme values cancel cleanly.  Any surviving clusters
whose total exponent span fits within `dbear-analytics--decimal-max-exact-span'
are then summed exactly at a common exponent using GMP bignums."
  (let ((terms (cl-remove-if (lambda (d) (= (car d) 0)) decs))
        (merged t))
    (while (and merged (> (length terms) 1))
      (setq merged nil)
      (let* ((sorted (sort (copy-sequence terms)
                           (lambda (a b)
                             (> (dbear-analytics--decimal-magnitude a)
                                (dbear-analytics--decimal-magnitude b)))))
             (next-terms nil)
             (cur-acc (car sorted)))
        (dolist (d (cdr sorted))
          (cond
           ((= (car cur-acc) 0)
            (setq cur-acc d))
           ((<= (abs (- (dbear-analytics--decimal-magnitude cur-acc)
                        (dbear-analytics--decimal-magnitude d)))
                2000)
            (setq cur-acc (dbear-analytics--decimal-add cur-acc d)
                  merged t))
           (t
            (push cur-acc next-terms)
            (setq cur-acc d))))
        (unless (= (car cur-acc) 0)
          (push cur-acc next-terms))
        (setq terms next-terms)))
    (cond
     ((null terms) (cons 0 0))
     ((= (length terms) 1) (car terms))
     (t
      (let* ((min-exp (apply #'min (mapcar #'cdr terms)))
             (max-exp (apply #'max (mapcar #'cdr terms))))
        (if (<= (- max-exp min-exp) dbear-analytics--decimal-max-exact-span)
            (let ((total 0))
              (dolist (d terms)
                (setq total (+ total (* (car d) (expt 10 (- (cdr d) min-exp))))))
              (dbear-analytics--normalize-decimal total min-exp))
          (let* ((sorted (sort (copy-sequence terms)
                               (lambda (a b)
                                 (> (dbear-analytics--decimal-magnitude a)
                                    (dbear-analytics--decimal-magnitude b)))))
                 (acc (car sorted)))
            (dolist (d (cdr sorted))
              (when (<= (abs (- (cdr acc) (cdr d)))
                        dbear-analytics--decimal-max-exact-span)
                (setq acc (dbear-analytics--decimal-add acc d))))
            acc)))))))

(defun dbear-analytics--decimal-cmp (a b)
  "Compare two exact floating-exponent decimals A and B; return -1, 0, or 1."
  (let ((ma (car a)) (ea (cdr a))
        (mb (car b)) (eb (cdr b)))
    (cond
     ((and (= ma 0) (= mb 0)) 0)
     ((= ma 0) (if (> mb 0) -1 1))
     ((= mb 0) (if (> ma 0) 1 -1))
     ((and (< ma 0) (> mb 0)) -1)
     ((and (> ma 0) (< mb 0)) 1)
     (t
      ;; Same sign: compare order of magnitude = digit_count(|m|) + exp
      (let* ((sa (number-to-string (abs ma)))
             (sb (number-to-string (abs mb)))
             (maga (+ (length sa) ea))
             (magb (+ (length sb) eb))
             (pos (> ma 0)))
        (cond
         ((/= maga magb)
          (if pos (if (< maga magb) -1 1) (if (< maga magb) 1 -1)))
         ((string= sa sb) 0)
         (t
          (let ((cmp (if (string< sa sb) -1 1)))
            (if pos cmp (- cmp))))))))))

(defun dbear-analytics--decimal-to-string (dec)
  "Format exact decimal DEC `(MANT . EXP)' as an exact base-10 string without float rounding."
  (let* ((norm (dbear-analytics--normalize-decimal (car dec) (cdr dec)))
         (m (car norm))
         (e (cdr norm)))
    (cond
     ((= m 0) "0")
     ((and (>= e 0) (<= e 20))
      (format "%d%s" m (make-string e ?0)))
     ((and (< e 0) (<= (- e) 20))
      (let* ((neg (< m 0))
             (digits (number-to-string (abs m)))
             (s (- e))
             (padded (if (<= (length digits) s)
                         (concat (make-string (1+ (- s (length digits))) ?0) digits)
                       digits))
             (split (- (length padded) s)))
        (format "%s%s.%s"
                (if neg "-" "")
                (substring padded 0 split)
                (substring padded split))))
     (t
      ;; Scientific notation for extreme exponents (|exp| > 20): exact sign & digits
      (let* ((neg (< m 0))
             (digits (number-to-string (abs m)))
             (sci-exp (+ e (1- (length digits)))))
        (if (= (length digits) 1)
            (format "%s%se%s%d" (if neg "-" "") digits (if (>= sci-exp 0) "+" "") sci-exp)
          (format "%s%s.%se%s%d"
                  (if neg "-" "")
                  (substring digits 0 1)
                  (substring digits 1)
                  (if (>= sci-exp 0) "+" "")
                  sci-exp)))))))

(defun dbear-analytics--decimal-avg-string (sum-dec count)
  "Format exact average of SUM-DEC `(MANT . EXP)' divided by integer COUNT."
  (let* ((norm (dbear-analytics--normalize-decimal (car sum-dec) (cdr sum-dec)))
         (m (car norm))
         (e (cdr norm)))
    (if (= m 0)
        "0"
      (let* ((extra (cond
                     ((and (> e 0) (<= e 100)) (+ e 6))
                     ((> (abs e) 100) 20)
                     (t 6)))
             (scaled-m (* (abs m) (expt 10 extra)))
             (q (/ (+ (* 2 scaled-m) count) (* 2 count)))
             (signed-q (if (< m 0) (- q) q)))
        (dbear-analytics--decimal-to-string (cons signed-q (- e extra)))))))

(defun dbear-analytics--decimal-to-number (dec)
  "Convert exact decimal DEC `(MANT . EXP)' to exact integer (if integer within range) or float."
  (let* ((norm (dbear-analytics--normalize-decimal (car dec) (cdr dec)))
         (m (car norm))
         (e (cdr norm)))
    (cond
     ((= m 0) 0)
     ((and (>= e 0) (<= e 100)) (* m (expt 10 e)))
     ((> e 308) (if (> m 0) 1.0e+INF -1.0e+INF))
     ((< e -324) (if (> m 0) 0.0 -0.0))
     ((>= e 0) (* (float m) (expt 10.0 e)))
     (t (/ (float m) (expt 10.0 (- e)))))))

(defun dbear-analytics--finite-number-p (n)
  "Return non-nil if N is a number representable as a finite IEEE 754 float."
  (when (numberp n)
    (let ((f (float n)))
      (and (not (isnan f))
           (/= f 1.0e+INF)
           (/= f -1.0e+INF)))))

(defun dbear-analytics--to-number (val)
  "Convert VAL to a finite integer or float if numeric (including scientific notation), otherwise nil."
  (let ((num
         (cond
          ((integerp val) val)
          ((numberp val) (float val))
          ((and (stringp val)
                (string-match-p "\\`[ \t]*[+-]?[0-9]+[ \t]*\\'" val))
           (string-to-number (string-trim val)))
          ((and (stringp val)
                (string-match-p
                 "\\`[ \t]*[+-]?\\(?:[0-9]+\\(?:\\.[0-9]*\\)?\\|\\.[0-9]+\\)\\(?:[eE][+-]?[0-9]+\\)?[ \t]*\\'"
                 val))
           (float (string-to-number (string-trim val))))
          (t nil))))
    (when (dbear-analytics--finite-number-p num)
      num)))

(defun dbear-analytics--sparkline (values)
  "Render numeric VALUES list as a Unicode sparkline string."
  (let ((decs (delq nil (mapcar #'dbear-analytics--parse-exact-decimal values)))
        (max-idx (1- (length dbear-analytics--spark-blocks))))
    (cond
     ((null decs) "")
     ((<= (- (apply #'max (mapcar #'cdr decs))
             (apply #'min (mapcar #'cdr decs)))
          dbear-analytics--decimal-max-exact-span)
      ;; Exact decimal-aligned integer arithmetic preserves full precision for
      ;; >53-bit integers, DECIMAL strings (e.g. 9007199254740992.0 vs .93.0),
      ;; and extreme exponents without IEEE 754 overflow or rounding.
      (let* ((min-exp (apply #'min (mapcar #'cdr decs)))
             (scaled (mapcar (lambda (d)
                               (* (car d) (expt 10 (- (cdr d) min-exp))))
                             decs))
             (lo (apply #'min scaled))
             (hi (apply #'max scaled))
             (span (- hi lo)))
        (apply #'string
               (mapcar (lambda (n)
                         (let ((idx (if (<= span 0)
                                        (/ max-idx 2)
                                      (/ (+ (* 2 max-idx (- n lo)) span) (* 2 span)))))
                           (aref dbear-analytics--spark-blocks
                                 (max 0 (min max-idx idx)))))
                       scaled))))
     (t
      (let ((nums (delq nil (mapcar #'dbear-analytics--to-number values))))
        (if (null nums)
            ""
          (let* ((lo-f (float (apply #'min nums)))
                 (hi-f (float (apply #'max nums)))
                 (span (- hi-f lo-f))
                 (overflow (= span 1.0e+INF))
                 (half-lo (* 0.5 lo-f))
                 (half-span (if overflow (- (* 0.5 hi-f) half-lo) 0.0)))
            (apply #'string
                   (mapcar (lambda (n)
                             (let* ((nf (float n))
                                    (idx
                                     (cond
                                      (overflow
                                       (let ((ratio (max 0.0 (min 1.0 (/ (- (* 0.5 nf) half-lo) half-span)))))
                                         (round (* max-idx ratio))))
                                      ((<= span 0.0)
                                       (/ max-idx 2))
                                      (t
                                       (let ((ratio (max 0.0 (min 1.0 (/ (- nf lo-f) span)))))
                                         (round (* max-idx ratio)))))))
                               (aref dbear-analytics--spark-blocks
                                     (max 0 (min max-idx idx)))))
                           nums)))))))))

(defun dbear-analytics--bar-chart (pairs &optional max-width)
  "Render `(LABEL . NUMBER)' PAIRS as an aligned horizontal Unicode bar chart."
  (let* ((width (or max-width 32))
         (exact-valid (cl-loop for (lbl . v) in pairs
                               for dec = (dbear-analytics--parse-exact-decimal v)
                               when dec collect (list (format "%s" (or lbl "NULL")) dec v))))
    (cond
     ((null exact-valid)
      "(No numeric data to chart)")
     ((<= (- (apply #'max (mapcar (lambda (p) (cdr (nth 1 p))) exact-valid))
             (apply #'min (mapcar (lambda (p) (cdr (nth 1 p))) exact-valid)))
          dbear-analytics--decimal-max-exact-span)
      ;; Exact decimal-aligned integer scaling avoids float underflow/overflow
      ;; for extreme values such as 1e-400 vs 2e-400.
      (let* ((min-exp (apply #'min (mapcar (lambda (p) (cdr (nth 1 p))) exact-valid)))
             (scaled (mapcar (lambda (p)
                               (let* ((dec (nth 1 p))
                                      (abs-int (abs (* (car dec) (expt 10 (- (cdr dec) min-exp))))))
                                 (list (nth 0 p) abs-int (nth 1 p) (nth 2 p))))
                             exact-valid))
             (max-abs (apply #'max (mapcar (lambda (p) (nth 1 p)) scaled)))
             (lbl-w (min 24 (apply #'max 1 (mapcar (lambda (p) (string-width (nth 0 p))) scaled)))))
        (mapconcat
         (lambda (item)
           (let* ((lbl (truncate-string-to-width (nth 0 item) lbl-w nil ?\s))
                  (abs-int (nth 1 item))
                  (dec (nth 2 item))
                  (raw (nth 3 item))
                  (bar-len (if (<= max-abs 0)
                               1
                             (max 1 (/ (+ (* 2 width abs-int) max-abs) (* 2 max-abs)))))
                  (val-str (if (numberp raw)
                               (format "%g" raw)
                             (dbear-analytics--decimal-to-string dec))))
             (format "%s | %s  %s" lbl (make-string bar-len ?█) val-str)))
         scaled "\n")))
     (t
      (let ((valid (cl-loop for (lbl . v) in pairs
                            for num = (dbear-analytics--to-number v)
                            when num collect (cons (format "%s" (or lbl "NULL")) num))))
        (if (null valid)
            "(No numeric data to chart)"
          (let* ((max-v (apply #'max (mapcar (lambda (p) (abs (float (cdr p)))) valid)))
                 (lbl-w (min 24 (apply #'max 1 (mapcar (lambda (p) (string-width (car p))) valid)))))
            (mapconcat
             (lambda (pair)
               (let* ((lbl (truncate-string-to-width (car pair) lbl-w nil ?\s))
                      (num (cdr pair))
                      (ratio (if (<= max-v 0.0)
                                 0.0
                               (max 0.0 (min 1.0 (/ (abs (float num)) max-v)))))
                      (bar-len (max 1 (round (* width ratio)))))
                 (format "%s | %s  %g" lbl (make-string bar-len ?█) num)))
             valid "\n"))))))))

;;; 2. In-Memory Group-By Pivot Aggregation

(defun dbear-analytics--pivot (rows group-col value-col)
  "Group ROWS by GROUP-COL and aggregate numeric VALUE-COL.
Returns list of plists `(:key K :count N :sum S :avg A :min LO :max HI)'."
  (let ((groups (make-hash-table :test 'equal))
        (order nil))
    (dolist (row rows)
      (let* ((vals (if (vectorp row) (append row nil) row))
             (raw-k (nth group-col vals))
             (k (if (or (null raw-k) (eq raw-k :null))
                    :dbear-null
                  raw-k))
             (raw-v (and value-col (nth value-col vals)))
             (dec-v (and value-col (dbear-analytics--parse-exact-decimal raw-v)))
             (flt-v (and value-col (not dec-v) (dbear-analytics--to-number raw-v))))
        (unless (gethash k groups)
          (push k order)
          ;; (count exact-decimals fallback-floats)
          (puthash k (list 0 nil nil) groups))
        (let ((entry (gethash k groups)))
          (setcar entry (1+ (car entry)))
          (cond
           (dec-v (setcar (cdr entry) (cons dec-v (nth 1 entry))))
           (flt-v (setcar (cddr entry) (cons flt-v (nth 2 entry))))))))
    (mapcar (lambda (k)
              (let* ((entry (gethash k groups))
                     (cnt (nth 0 entry))
                     (decs (nth 1 entry))
                     (flts (nth 2 entry))
                     (display-key (if (eq k :dbear-null) "<NULL>" k)))
                (cond
                 ((and decs (null flts))
                  ;; Exact arbitrary-precision order-independent aggregation
                  (let ((sum-dec (dbear-analytics--decimal-sum-list decs))
                        (min-dec (car decs))
                        (max-dec (car decs)))
                    (dolist (d (cdr decs))
                      (when (< (dbear-analytics--decimal-cmp d min-dec) 0)
                        (setq min-dec d))
                      (when (> (dbear-analytics--decimal-cmp d max-dec) 0)
                        (setq max-dec d)))
                    (let ((s (dbear-analytics--decimal-to-number sum-dec)))
                      (list :key display-key :count cnt
                            :sum s
                            :sum-str (dbear-analytics--decimal-to-string sum-dec)
                            :avg (/ (float s) (float (length decs)))
                            :avg-str (dbear-analytics--decimal-avg-string sum-dec (length decs))
                            :min (dbear-analytics--decimal-to-number min-dec)
                            :min-str (dbear-analytics--decimal-to-string min-dec)
                            :max (dbear-analytics--decimal-to-number max-dec)
                            :max-str (dbear-analytics--decimal-to-string max-dec)))))
                 ((or decs flts)
                  ;; Always sum exact decimals first so extreme-exponent floats (e.g. 1E-401)
                  ;; never cause float64 cancellation or promote an exact integer to float64
                  ;; when flt-sum is 0.0.
                  (let* ((sum-dec (when decs (dbear-analytics--decimal-sum-list decs)))
                         (dec-sum-num (and sum-dec (dbear-analytics--decimal-to-number sum-dec)))
                         (flt-sum (if flts (apply #'+ flts) 0.0))
                         (s (cond
                             ((and dec-sum-num (= flt-sum 0.0)) dec-sum-num)
                             (dec-sum-num (+ dec-sum-num flt-sum))
                             (t flt-sum)))
                         (sum-str (and sum-dec (= flt-sum 0.0)
                                       (dbear-analytics--decimal-to-string sum-dec)))
                         (total-nums (+ (length decs) (length flts)))
                         (all-nums (append (mapcar #'dbear-analytics--decimal-to-number decs) flts)))
                    (append
                     (list :key display-key :count cnt
                           :sum s
                           :avg (/ (float s) (float total-nums))
                           :min (apply #'min all-nums)
                           :max (apply #'max all-nums))
                     (when sum-str (list :sum-str sum-str)))))
                 (t
                  (list :key display-key :count cnt)))))
            (nreverse order))))

;;; 3. JSON / JSONB Pretty Viewer

(defun dbear-analytics--pretty-json (raw)
  "Pretty-print JSON/JSONB string RAW with 2-space indentation."
  (let ((text (string-trim (format "%s" (or raw "")))))
    (with-temp-buffer
      (insert text)
      (json-pretty-print-buffer)
      (buffer-string))))

;;; Interactive Entrypoints (called from `dbear-result-mode')

(defun dbear-analytics-show-chart (title label-col value-col rows)
  "Display sparkline and bar chart buffer for ROWS using LABEL-COL and VALUE-COL."
  (let* ((pairs (mapcar (lambda (r)
                          (let ((v (if (vectorp r) (append r nil) r)))
                            (cons (nth label-col v) (nth value-col v))))
                        rows))
         (spark (dbear-analytics--sparkline (mapcar #'cdr pairs)))
         (bars (dbear-analytics--bar-chart pairs))
         (buf (get-buffer-create "*DBear Chart*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "DBear Chart: %s\n\nSparkline: %s\n\n%s\n" title spark bars)))
      (special-mode)
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(defun dbear-analytics-show-pivot (group-name value-name groups)
  "Display formatted pivot aggregation summary buffer."
  (let ((buf (get-buffer-create "*DBear Pivot*")))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert (format "DBear Pivot: GROUP BY %s (agg: %s)\n\n"
                        group-name (or value-name "COUNT")))
        (insert (format "%-24s | %8s | %12s | %12s | %10s | %10s\n"
                        group-name "COUNT" "SUM" "AVG" "MIN" "MAX"))
        (insert (make-string 88 ?-) "\n")
        (dolist (g groups)
          (insert (format "%-24s | %8d | %12s | %12s | %10s | %10s\n"
                          (truncate-string-to-width (format "%s" (plist-get g :key)) 24)
                          (plist-get g :count)
                          (or (plist-get g :sum-str)
                              (if (plist-get g :sum) (format "%.2f" (plist-get g :sum)) "-"))
                          (or (plist-get g :avg-str)
                              (if (plist-get g :avg) (format "%.2f" (plist-get g :avg)) "-"))
                          (or (plist-get g :min-str)
                              (if (plist-get g :min) (format "%g" (plist-get g :min)) "-"))
                          (or (plist-get g :max-str)
                              (if (plist-get g :max) (format "%g" (plist-get g :max)) "-"))))))
      (special-mode)
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(defun dbear-analytics-show-json (raw &optional title)
  "Open a formatted JSON/JSONB viewer buffer for RAW."
  (let ((pretty (condition-case nil
                    (dbear-analytics--pretty-json raw)
                  (error (format "%s" raw))))
        (buf (get-buffer-create (format "*DBear JSON: %s*" (or title "cell")))))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer)
        (insert pretty "\n"))
      (if (fboundp 'js-json-mode) (js-json-mode) (special-mode))
      (setq buffer-read-only t)
      (goto-char (point-min)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'bottom)))

(provide 'dbear-analytics)
;;; dbear-analytics.el ends here
