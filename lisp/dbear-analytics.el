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

(defun dbear-analytics--parse-exact-decimal (val)
  "Parse VAL into exact fixed-point `(MANTISSA . SCALE)' where MANTISSA is an
exact Emacs integer (bignum) and SCALE >= 0 is the decimal place count.
Normalizes trailing zeros before checking the exponent cap (`|net-exp| <= 1000')
so equivalent forms like `1E-400' and `-10E-401' are both parsed exactly."
  (let ((s (cond
            ((integerp val) (number-to-string val))
            ((floatp val) (format "%.17g" val))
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
          (let* ((lead-len (length no-lead))
                 (no-trail (if (string-match "0+\\'" no-lead)
                               (substring no-lead 0 (match-beginning 0))
                             no-lead))
                 (stripped-zeros (- lead-len (length no-trail)))
                 (net-exp (+ (- exp (length frac-p)) stripped-zeros)))
            (when (<= (abs net-exp) 1000)
              (let* ((mant (string-to-number no-trail))
                     (signed-mant (if neg (- mant) mant)))
                (if (>= net-exp 0)
                    (cons (* signed-mant (expt 10 net-exp)) 0)
                  (cons signed-mant (- net-exp)))))))))))

(defun dbear-analytics--decimal-add (a b)
  "Add two exact decimals A and B (`(MANT . SCALE)')."
  (let* ((sa (cdr a))
         (sb (cdr b))
         (s (max sa sb))
         (ma (if (< sa s) (* (car a) (expt 10 (- s sa))) (car a)))
         (mb (if (< sb s) (* (car b) (expt 10 (- s sb))) (car b))))
    (cons (+ ma mb) s)))

(defun dbear-analytics--decimal-cmp (a b)
  "Compare two exact decimals A and B; return -1, 0, or 1."
  (let* ((sa (cdr a))
         (sb (cdr b))
         (s (max sa sb))
         (ma (if (< sa s) (* (car a) (expt 10 (- s sa))) (car a)))
         (mb (if (< sb s) (* (car b) (expt 10 (- s sb))) (car b))))
    (cond ((< ma mb) -1)
          ((> ma mb) 1)
          (t 0))))

(defun dbear-analytics--decimal-to-string (dec)
  "Format exact decimal DEC `(MANT . SCALE)' as an exact base-10 string without float rounding."
  (let* ((m (car dec))
         (s (cdr dec))
         (neg (< m 0))
         (abs-m (abs m)))
    (cond
     ((= m 0) "0")
     ((= s 0) (format "%s%d" (if neg "-" "") abs-m))
     (t
      (let* ((digits (number-to-string abs-m))
             (padded (if (<= (length digits) s)
                         (concat (make-string (1+ (- s (length digits))) ?0) digits)
                       digits))
             (split (- (length padded) s)))
        (format "%s%s.%s"
                (if neg "-" "")
                (substring padded 0 split)
                (substring padded split)))))))

(defun dbear-analytics--decimal-avg-string (sum-dec count)
  "Format exact average of SUM-DEC divided by integer COUNT to at least 2 decimal places."
  (let* ((m (car sum-dec))
         (s (cdr sum-dec))
         (out-scale (max 2 s))
         (extra (- out-scale s))
         (scaled-m (* (abs m) (expt 10 extra)))
         ;; Half-up rounded integer division: (2*scaled-m + count) / (2*count)
         (q (/ (+ (* 2 scaled-m) count) (* 2 count)))
         (signed-q (if (< m 0) (- q) q)))
    (dbear-analytics--decimal-to-string (cons signed-q out-scale))))

(defun dbear-analytics--decimal-to-number (dec)
  "Convert exact decimal DEC `(MANT . SCALE)' to exact integer (if scale=0) or float."
  (if (= (cdr dec) 0)
      (car dec)
    (/ (float (car dec)) (expt 10.0 (cdr dec)))))

(defun dbear-analytics--to-number (val)
  "Convert VAL to an exact integer or float if numeric (including scientific notation), otherwise nil."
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
   (t nil)))

(defun dbear-analytics--sparkline (values)
  "Render numeric VALUES list as a Unicode sparkline string."
  (let ((nums (delq nil (mapcar #'dbear-analytics--to-number values))))
    (if (null nums)
        ""
      (let* ((lo (apply #'min nums))
             (hi (apply #'max nums))
             (span (- hi lo))
             (max-idx (1- (length dbear-analytics--spark-blocks))))
        (apply #'string
               (mapcar (lambda (n)
                         (let ((idx (if (<= span 0.0)
                                        (/ max-idx 2)
                                      (round (* max-idx (/ (float (- n lo)) (float span)))))))
                           (aref dbear-analytics--spark-blocks
                                 (max 0 (min max-idx idx)))))
                       nums))))))

(defun dbear-analytics--bar-chart (pairs &optional max-width)
  "Render `(LABEL . NUMBER)' PAIRS as an aligned horizontal Unicode bar chart."
  (let* ((width (or max-width 32))
         (valid (cl-loop for (lbl . v) in pairs
                         for num = (dbear-analytics--to-number v)
                         when num collect (cons (format "%s" (or lbl "NULL")) num))))
    (if (null valid)
        "(No numeric data to chart)"
      (let* ((max-v (max 1e-9 (apply #'max (mapcar (lambda (p) (abs (cdr p))) valid))))
             (lbl-w (min 24 (apply #'max 1 (mapcar (lambda (p) (string-width (car p))) valid)))))
        (mapconcat
         (lambda (pair)
           (let* ((lbl (truncate-string-to-width (car pair) lbl-w nil ?\s))
                  (num (cdr pair))
                  (bar-len (max 1 (round (* width (/ (float (abs num)) (float max-v)))))))
             (format "%s | %s  %g" lbl (make-string bar-len ?█) num)))
         valid "\n")))))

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
                  ;; Exact arbitrary-precision fixed-point aggregation (zero float64 cancellation)
                  (let ((sum-dec (car decs))
                        (min-dec (car decs))
                        (max-dec (car decs)))
                    (dolist (d (cdr decs))
                      (setq sum-dec (dbear-analytics--decimal-add sum-dec d))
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
                  (let* ((sum-dec
                          (when decs
                            (let ((acc (car decs)))
                              (dolist (d (cdr decs))
                                (setq acc (dbear-analytics--decimal-add acc d)))
                              acc)))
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
