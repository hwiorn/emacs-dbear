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

(provide 'dbear-erd-test)
;;; dbear-erd-test.el ends here
