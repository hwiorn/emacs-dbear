;;; dbear-erd-test.el --- Tests for ERD interactive viewer -*- lexical-binding: t; -*-

;;; Code:

(require 'ert)
(require 'dbear-erd)

;;; Mock Data Tests

(ert-deftest dbear-erd-test-mock-data-structure ()
  "Test mock data has correct structure."
  (let ((mock (dbear-erd--mock-ecommerce-schema)))
    (should (plist-get mock :entities))
    (should (plist-get mock :associations))
    (should (listp (plist-get mock :entities)))
    (should (listp (plist-get mock :associations)))))

(ert-deftest dbear-erd-test-mock-entities-count ()
  "Test mock data has expected number of entities."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities)))
    (should (= (length entities) 10))))

(ert-deftest dbear-erd-test-mock-associations-count ()
  "Test mock data has expected number of associations."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (associations (plist-get mock :associations)))
    (should (= (length associations) 12))))

(ert-deftest dbear-erd-test-mock-entity-structure ()
  "Test mock entity has required fields."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entity (car (plist-get mock :entities))))
    (should (plist-get entity :name))
    (should (plist-get entity :attributes))
    (should (listp (plist-get entity :attributes)))))

(ert-deftest dbear-erd-test-mock-attribute-structure ()
  "Test mock attribute has required fields."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entity (car (plist-get mock :entities)))
         (attr (car (plist-get entity :attributes))))
    (should (plist-get attr :name))
    (should (plist-get attr :dataType))))

;;; Buffer Creation Tests

(ert-deftest dbear-erd-test-show-creates-buffer ()
  "Test that dbear-erd-show creates a buffer."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (should (get-buffer "*DBear ERD*")))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-buffer-mode ()
  "Test that ERD buffer uses correct mode."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (should (eq major-mode 'dbear-erd-mode))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-buffer-has-content ()
  "Test that ERD buffer has content."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (should (> (buffer-size) 0))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

;;; State Tests

(ert-deftest dbear-erd-test-initial-zoom ()
  "Test initial zoom level."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (should (= dbear-erd--zoom dbear-erd-default-zoom))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-initial-pan ()
  "Test initial pan position."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (should (= dbear-erd--pan-x 0))
            (should (= dbear-erd--pan-y 0))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-graph-stored ()
  "Test that graph is stored in buffer."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (should dbear-erd--graph)
            (should (dbear-erd-graph-p dbear-erd--graph))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

;;; Zoom Tests

(ert-deftest dbear-erd-test-zoom-in ()
  "Test zoom in increases zoom level."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Force GUI mode for testing zoom
            (setq dbear-erd--ascii-mode nil)
            (let ((initial-zoom dbear-erd--zoom))
              (dbear-erd-zoom-in)
              (should (> dbear-erd--zoom initial-zoom)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-zoom-out ()
  "Test zoom out decreases zoom level."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Force GUI mode for testing zoom
            (setq dbear-erd--ascii-mode nil)
            (let ((initial-zoom dbear-erd--zoom))
              (dbear-erd-zoom-out)
              (should (< dbear-erd--zoom initial-zoom)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-zoom-reset ()
  "Test zoom reset restores default."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Force GUI mode for testing zoom
            (setq dbear-erd--ascii-mode nil)
            (dbear-erd-zoom-in)
            (dbear-erd-zoom-in)
            (dbear-erd-zoom-reset)
            (should (= dbear-erd--zoom dbear-erd-default-zoom))
            (should (= dbear-erd--pan-x 0))
            (should (= dbear-erd--pan-y 0))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-zoom-max-limit ()
  "Test zoom doesn't exceed max."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Force GUI mode for testing zoom
            (setq dbear-erd--ascii-mode nil)
            (dotimes (_ 100)
              (dbear-erd-zoom-in))
            (should (<= dbear-erd--zoom dbear-erd-max-zoom))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-zoom-min-limit ()
  "Test zoom doesn't go below min."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Force GUI mode for testing zoom
            (setq dbear-erd--ascii-mode nil)
            (dotimes (_ 100)
              (dbear-erd-zoom-out))
            (should (>= dbear-erd--zoom dbear-erd-min-zoom))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

;;; Pan Tests

(ert-deftest dbear-erd-test-pan-left ()
  "Test pan left changes pan-x."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Force GUI mode for testing pan
            (setq dbear-erd--ascii-mode nil)
            (let ((initial-x dbear-erd--pan-x))
              (dbear-erd-pan-left)
              (should (< dbear-erd--pan-x initial-x)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-pan-right ()
  "Test pan right changes pan-x."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Force GUI mode for testing pan
            (setq dbear-erd--ascii-mode nil)
            (let ((initial-x dbear-erd--pan-x))
              (dbear-erd-pan-right)
              (should (> dbear-erd--pan-x initial-x)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-center ()
  "Test center resets pan."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (dbear-erd-pan-right)
            (dbear-erd-pan-down)
            (dbear-erd-center)
            (should (= dbear-erd--pan-x 0))
            (should (= dbear-erd--pan-y 0))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

;;; Navigation Tests

(ert-deftest dbear-erd-test-next-entity ()
  "Test next entity navigation."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (should (null dbear-erd--selected-entity))
            (dbear-erd-next-entity)
            (should dbear-erd--selected-entity)))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-prev-entity ()
  "Test previous entity navigation."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (dbear-erd-next-entity)
            (dbear-erd-next-entity)
            (let ((second-entity dbear-erd--selected-entity))
              (dbear-erd-prev-entity)
              (should (not (equal dbear-erd--selected-entity second-entity))))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-navigation-wraps ()
  "Test navigation wraps around."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (dbear-erd-next-entity)
            (let ((first-entity dbear-erd--selected-entity))
              (dotimes (_ (length entities))
                (dbear-erd-next-entity))
              (should (equal dbear-erd--selected-entity first-entity)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

;;; Toggle Tests

(ert-deftest dbear-erd-test-toggle-theme ()
  "Test theme toggle."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations))
         (original-theme dbear-erd-render-theme))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (let ((initial-theme dbear-erd-render-theme))
              (dbear-erd-toggle-theme)
              (should (not (eq dbear-erd-render-theme initial-theme))))))
      (setq dbear-erd-render-theme original-theme)
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-toggle-notation ()
  "Test notation toggle."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations))
         (original-notation dbear-erd-render-notation))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (let ((initial-notation dbear-erd-render-notation))
              (dbear-erd-toggle-notation)
              (should (not (eq dbear-erd-render-notation initial-notation))))))
      (setq dbear-erd-render-notation original-notation)
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-toggle-shadow ()
  "Test shadow toggle."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations))
         (original-shadow dbear-erd-render-shadow-enabled))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (let ((initial-shadow dbear-erd-render-shadow-enabled))
              (dbear-erd-toggle-shadow)
              (should (not (eq dbear-erd-render-shadow-enabled initial-shadow))))))
      (setq dbear-erd-render-shadow-enabled original-shadow)
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

;;; Helper Function Tests

(ert-deftest dbear-erd-test-entity-at-position ()
  "Test entity detection at position."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (let* ((node (car (dbear-erd-graph-nodes dbear-erd--graph)))
                   (x (+ (dbear-erd-node-x node) 10))
                   (y (+ (dbear-erd-node-y node) 10)))
              (should (equal (dbear-erd--entity-at-position x y)
                            (dbear-erd-node-name node))))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-point-in-node ()
  "Test point-in-node detection."
  (let ((node (dbear-erd-node-create :name "test" :x 100 :y 100 :width 150 :height 80)))
    (should (dbear-erd--point-in-node-p 150 140 node))
    (should (dbear-erd--point-in-node-p 100 100 node))
    (should (dbear-erd--point-in-node-p 250 180 node))
    (should-not (dbear-erd--point-in-node-p 50 50 node))
    (should-not (dbear-erd--point-in-node-p 300 200 node))))

;;; Entity Open Tests

(ert-deftest dbear-erd-test-open-entity-function-exists ()
  "Test that dbear-erd-open-entity function exists."
  (should (fboundp 'dbear-erd-open-entity)))

(ert-deftest dbear-erd-test-select-entity-calls-open ()
  "Test that RET on selected entity triggers open."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations))
         (opened-entity nil))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Select an entity first
            (dbear-erd-next-entity)
            (should dbear-erd--selected-entity)
            ;; Mock the open function to track calls
            (cl-letf (((symbol-function 'dbear-erd-open-entity)
                       (lambda (entity) (setq opened-entity entity))))
              (dbear-erd-select-entity)
              (should (equal opened-entity dbear-erd--selected-entity)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-open-entity-demo-mode ()
  "Test open entity in demo mode shows details buffer."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; No connection-id means demo mode
            (should (null dbear-erd--connection-id))
            ;; Open an entity
            (dbear-erd-open-entity "users")
            ;; Should create entity details buffer
            (should (get-buffer "*DBear Entity: users*"))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*"))
      (when (get-buffer "*DBear Entity: users*")
        (kill-buffer "*DBear Entity: users*")))))

(ert-deftest dbear-erd-test-entity-details-buffer-content ()
  "Test entity details buffer has expected content."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (dbear-erd-open-entity "users")
            (with-current-buffer "*DBear Entity: users*"
              ;; Check buffer has entity name
              (goto-char (point-min))
              (should (search-forward "users" nil t))
              ;; Check buffer has columns section
              (goto-char (point-min))
              (should (search-forward "Columns:" nil t))
              ;; Check buffer has some column names
              (goto-char (point-min))
              (should (search-forward "id" nil t)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*"))
      (when (get-buffer "*DBear Entity: users*")
        (kill-buffer "*DBear Entity: users*")))))

(ert-deftest dbear-erd-test-entity-details-shows-relationships ()
  "Test entity details shows relationships."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; users has incoming relationships from user_profiles, addresses, etc.
            (dbear-erd-open-entity "users")
            (with-current-buffer "*DBear Entity: users*"
              (goto-char (point-min))
              (should (search-forward "Relationships:" nil t)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*"))
      (when (get-buffer "*DBear Entity: users*")
        (kill-buffer "*DBear Entity: users*")))))

(ert-deftest dbear-erd-test-double-click-keymap ()
  "Test double-click is bound in keymap."
  (should (lookup-key dbear-erd-mode-map [double-mouse-1])))

(ert-deftest dbear-erd-test-mouse-double-click-function-exists ()
  "Test that dbear-erd-mouse-double-click function exists."
  (should (fboundp 'dbear-erd-mouse-double-click)))

;;; Edge Navigation Tests

(ert-deftest dbear-erd-test-next-edge ()
  "Test next edge navigation."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (should (null dbear-erd--selected-edge))
            (dbear-erd-next-edge)
            (should dbear-erd--selected-edge)
            ;; Entity selection should be cleared
            (should (null dbear-erd--selected-entity))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-prev-edge ()
  "Test previous edge navigation."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; First select an edge
            (dbear-erd-next-edge)
            (should dbear-erd--selected-edge)
            (let ((first-edge dbear-erd--selected-edge))
              ;; Move to next twice
              (dbear-erd-next-edge)
              (dbear-erd-next-edge)
              (let ((third-edge dbear-erd--selected-edge))
                ;; Move back once
                (dbear-erd-prev-edge)
                ;; Should be at second edge now (not third)
                (should (not (eq dbear-erd--selected-edge third-edge)))))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-clear-selection ()
  "Test clear selection command."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (dbear-erd-next-entity)
            (should dbear-erd--selected-entity)
            (dbear-erd-clear-selection)
            (should (null dbear-erd--selected-entity))
            (should (null dbear-erd--selected-edge))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-edge-has-cardinality ()
  "Test that edges have cardinality data."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            (let ((edges (dbear-erd-graph-edges dbear-erd--graph)))
              (should edges)
              ;; Check first edge has cardinality
              (let* ((edge (car edges))
                     (data (dbear-erd-edge-data edge))
                     (cardinality (plist-get data :cardinality)))
                (should cardinality)
                (should (member cardinality '("1:1" "1:N" "N:1" "N:N")))))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-edge-navigation-keymap ()
  "Test edge navigation keys are bound."
  (should (lookup-key dbear-erd-mode-map (kbd "N")))
  (should (lookup-key dbear-erd-mode-map (kbd "P")))
  (should (lookup-key dbear-erd-mode-map (kbd "ESC"))))

(ert-deftest dbear-erd-test-render-fast-function-exists ()
  "Test that fast render function exists."
  (should (fboundp 'dbear-erd--render-fast)))

(ert-deftest dbear-erd-test-scroll-functions-exist ()
  "Test that scroll functions exist."
  (should (fboundp 'dbear-erd-scroll-up))
  (should (fboundp 'dbear-erd-scroll-down))
  (should (fboundp 'dbear-erd-scroll-left))
  (should (fboundp 'dbear-erd-scroll-right)))

(ert-deftest dbear-erd-test-scroll-keymap ()
  "Test scroll keys are bound correctly."
  ;; Scroll = pan
  (should (lookup-key dbear-erd-mode-map [wheel-up]))
  (should (lookup-key dbear-erd-mode-map [wheel-down]))
  ;; Ctrl+Scroll = zoom
  (should (lookup-key dbear-erd-mode-map [C-wheel-up]))
  (should (lookup-key dbear-erd-mode-map [C-wheel-down])))

(ert-deftest dbear-erd-test-edge-click-detection ()
  "Test edge click detection function exists."
  (should (fboundp 'dbear-erd--edge-at-position))
  (should (fboundp 'dbear-erd--point-near-edge-p))
  (should (fboundp 'dbear-erd--point-near-segment-p)))

(ert-deftest dbear-erd-test-point-near-segment ()
  "Test point near segment detection."
  ;; Point on horizontal line
  (should (dbear-erd--point-near-segment-p 50 100 0 100 100 100 5))
  ;; Point near horizontal line
  (should (dbear-erd--point-near-segment-p 50 103 0 100 100 100 5))
  ;; Point too far from horizontal line
  (should-not (dbear-erd--point-near-segment-p 50 110 0 100 100 100 5))
  ;; Point on vertical line
  (should (dbear-erd--point-near-segment-p 100 50 100 0 100 100 5))
  ;; Point outside segment (but on line extension)
  (should-not (dbear-erd--point-near-segment-p 150 100 0 100 100 100 5)))

(ert-deftest dbear-erd-test-selected-edge-variable ()
  "Test that selected-edge variable exists."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (dbear-erd-show entities associations nil "Test")
          (with-current-buffer "*DBear ERD*"
            ;; Variable should exist and be nil initially
            (should (boundp 'dbear-erd--selected-edge))
            (should (null dbear-erd--selected-edge))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-build-schema-data ()
  "Test building ERD entities and deduplicated FK associations from metadata."
  (let* ((tables '(((name . "users") (schema . "public"))
                   ((name . "orders") (schema . "public"))))
         (details '(("users"
                     :columns (((name . "id") (type . "BIGINT") (nullable . nil))
                               ((name . "email") (type . "VARCHAR") (nullable . t)))
                     :primary-keys (((pk_name . "users_pkey") (column . "id")))
                     :foreign-keys nil)
                    ("orders"
                     :columns (((name . "id") (type . "BIGINT") (nullable . nil))
                               ((name . "user_id") (type . "BIGINT") (nullable . nil)))
                     :primary-keys (((pk_name . "orders_pkey") (column . "id")))
                     :foreign-keys (((fk_name . "fk_orders_user")
                                     (fk_column . "user_id")
                                     (pk_table . "users")
                                     (pk_column . "id"))
                                    ;; Duplicate composite FK entry with same constraint name
                                    ((fk_name . "fk_orders_user")
                                     (fk_column . "user_id")
                                     (pk_table . "users")
                                     (pk_column . "id"))))))
         (result (dbear-erd--build-schema-data tables details))
         (entities (plist-get result :entities))
         (associations (plist-get result :associations)))
    (should (= (length entities) 2))
    (should (= (length associations) 1))
    (let* ((orders (cl-find-if (lambda (e) (equal (plist-get e :name) "orders")) entities))
           (attrs (plist-get orders :attributes))
           (id-attr (cl-find-if (lambda (a) (equal (plist-get a :name) "id")) attrs))
           (uid-attr (cl-find-if (lambda (a) (equal (plist-get a :name) "user_id")) attrs))
           (assoc1 (car associations)))
      (should (plist-get id-attr :isPrimaryKey))
      (should-not (plist-get id-attr :isForeignKey))
      (should (plist-get uid-attr :isForeignKey))
      (should (equal (plist-get assoc1 :sourceTable) "orders"))
      (should (equal (plist-get assoc1 :targetTable) "users"))
      (should (equal (plist-get assoc1 :constraintName) "fk_orders_user")))))

(ert-deftest dbear-erd-test-open-live-schema ()
  "Test `dbear-erd-open' fetches tables/columns/PK/FK metadata and opens ERD."
  (require 'dbear-core)
  (let ((shown-entities nil)
        (shown-associations nil)
        (shown-conn nil)
        (shown-schema nil))
    (cl-letf (((symbol-function 'dbear-core-metadata)
               (lambda (_conn-id metadata-type &rest args)
                 (let ((cb (plist-get args :callback))
                       (tbl (plist-get args :table)))
                   (pcase metadata-type
                     ("tables"
                      (funcall cb '((data . ((tables . (((name . "users") (schema . "public"))
                                                         ((name . "orders") (schema . "public")))))))))
                     ("columns"
                      (funcall cb `((data . ((columns . ,(if (equal tbl "users")
                                                             '(((name . "id") (type . "INT") (nullable . nil)))
                                                           '(((name . "id") (type . "INT") (nullable . nil))
                                                             ((name . "user_id") (type . "INT") (nullable . nil))))))))))
                     ("primary_keys"
                      (funcall cb '((data . ((primary_keys . (((pk_name . "pk") (column . "id")))))))))
                     ("foreign_keys"
                      (funcall cb `((data . ((foreign_keys . ,(if (equal tbl "orders")
                                                                  '(((fk_name . "fk_u") (fk_column . "user_id")
                                                                     (pk_table . "users") (pk_column . "id")))
                                                                nil)))))))))))
              ((symbol-function 'dbear-erd-show)
               (lambda (entities associations &optional conn-id schema)
                 (setq shown-entities entities
                       shown-associations associations
                       shown-conn conn-id
                       shown-schema schema))))
      (dbear-erd-open "conn-1" "public")
      (should (equal shown-conn "conn-1"))
      (should (equal shown-schema "public"))
      (should (= (length shown-entities) 2))
      (should (= (length shown-associations) 1)))))

(ert-deftest dbear-erd-test-toggle-ascii-blocked-in-terminal ()
  "In non-graphic mode, toggling from ASCII to GUI stays in ASCII mode."
  (with-temp-buffer
    (dbear-erd-mode)
    (setq dbear-erd--ascii-mode t)
    (cl-letf (((symbol-function 'display-graphic-p) (lambda (&rest _) nil)))
      (dbear-erd-toggle-ascii)
      (should dbear-erd--ascii-mode))))

(ert-deftest dbear-erd-test-ascii-vertical-connection-centered ()
  "Vertical ASCII edges anchor inside the horizontal overlap of boxes, not outside."
  (let* ((conn (dbear-erd--ascii-calc-connection 10 0 30 8 10 14 30 8 0))
         (start-x (nth 0 conn))
         (end-x (nth 2 conn)))
    ;; Must be strictly inside [11, 38], NOT at 40 (= sx + sw)
    (should (> start-x 10))
    (should (< start-x 40))
    (should (> end-x 10))
    (should (< end-x 40))))

(ert-deftest dbear-erd-test-ascii-no-overlapping-boxes ()
  "ASCII rendering resolves overlaps so no two entity boxes intersect."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (let ((dbear-erd-prefer-ascii t))
            (dbear-erd-show entities associations nil "OverlapCheck"))
          (with-current-buffer "*DBear ERD*"
            (let ((boxes nil))
              (maphash (lambda (k v) (push (cons k v) boxes))
                       dbear-erd--ascii-node-char-bounds)
              (should (> (length boxes) 2))
              (dolist (a boxes)
                (dolist (b boxes)
                  (unless (equal (car a) (car b))
                    (cl-destructuring-bind (ax ay aw ah) (cdr a)
                      (cl-destructuring-bind (bx by bw bh) (cdr b)
                        (let ((overlap-x (and (< ax (+ bx bw)) (> (+ ax aw) bx)))
                              (overlap-y (and (< ay (+ by bh)) (> (+ ay ah) by))))
                          (should-not (and overlap-x overlap-y)))))))))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-ascii-no-ambiguous-diamond-icons ()
  "ASCII boxes avoid ambiguous-width diamond glyphs that misalign borders."
  (let* ((mock (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock :entities))
         (associations (plist-get mock :associations)))
    (unwind-protect
        (progn
          (let ((dbear-erd-prefer-ascii t))
            (dbear-erd-show entities associations nil "WidthCheck"))
          (with-current-buffer "*DBear ERD*"
            (let ((content (buffer-string)))
              (should-not (string-match-p "[◆◇]" content)))))
      (when (get-buffer "*DBear ERD*")
        (kill-buffer "*DBear ERD*")))))

(ert-deftest dbear-erd-test-subgraph-neighborhood-depth ()
  "Neighborhood filter extracts only tables within N FK hops."
  (let* ((entities '((:name "a") (:name "b") (:name "c") (:name "d")))
         (assocs '((:sourceTable "a" :targetTable "b")
                   (:sourceTable "b" :targetTable "c")
                   (:sourceTable "c" :targetTable "d")))
         (hop1 (dbear-erd--subgraph-by-depth entities assocs "a" 1))
         (hop2 (dbear-erd--subgraph-by-depth entities assocs "a" 2)))
    (should (equal (sort (mapcar (lambda (e) (plist-get e :name)) (plist-get hop1 :entities)) #'string<)
                   '("a" "b")))
    (should (= (length (plist-get hop1 :associations)) 1))
    (should (equal (sort (mapcar (lambda (e) (plist-get e :name)) (plist-get hop2 :entities)) #'string<)
                   '("a" "b" "c")))
    (should (= (length (plist-get hop2 :associations)) 2))))

(provide 'dbear-erd-test)
;;; dbear-erd-test.el ends here
