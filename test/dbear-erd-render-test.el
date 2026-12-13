;;; dbear-erd-render-test.el --- Tests for ERD SVG rendering -*- lexical-binding: t; -*-

;; Copyright (C) 2025

;; Author: DBear Team

;;; Commentary:

;; ERT tests for dbear-erd-render.el
;; Tests cover:
;; - SVG generation
;; - Node rendering
;; - Edge rendering
;; - Complete diagram rendering
;; - SVG structure validation

;;; Code:

(require 'ert)
(require 'dom)
(require 'dbear-erd-layout)
(require 'dbear-erd-render)

;;; Test Fixtures

(defun dbear-erd-render-test--make-entity (name attrs)
  "Create entity plist with NAME and ATTRS."
  (list :name name :attributes attrs))

(defun dbear-erd-render-test--make-attr (name type &optional pk fk)
  "Create attribute plist with NAME, TYPE, and optional PK/FK flags."
  (list :name name
        :dataType type
        :isPrimaryKey pk
        :isForeignKey fk
        :isNullable (not pk)))

(defun dbear-erd-render-test--make-assoc (source target)
  "Create association from SOURCE to TARGET."
  (list :sourceTable source
        :targetTable target
        :constraintName (format "fk_%s_%s" source target)))

(defun dbear-erd-render-test--simple-graph ()
  "Create a simple test graph with layout applied."
  (let* ((entities
          (list
           (dbear-erd-render-test--make-entity
            "users"
            (list (dbear-erd-render-test--make-attr "id" "INT" t)
                  (dbear-erd-render-test--make-attr "name" "VARCHAR(100)")))
           (dbear-erd-render-test--make-entity
            "orders"
            (list (dbear-erd-render-test--make-attr "id" "INT" t)
                  (dbear-erd-render-test--make-attr "user_id" "INT" nil t)
                  (dbear-erd-render-test--make-attr "total" "DECIMAL")))))
         (associations
          (list (dbear-erd-render-test--make-assoc "orders" "users")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    graph))

(defun dbear-erd-render-test--svg-to-dom (svg)
  "Convert SVG object to DOM for inspection."
  (with-temp-buffer
    (svg-print svg)
    (libxml-parse-xml-region (point-min) (point-max))))

(defun dbear-erd-render-test--find-elements (dom tag)
  "Find all elements with TAG in DOM."
  (let ((result '()))
    (when (and (listp dom) (symbolp (car dom)))
      (when (eq (car dom) tag)
        (push dom result))
      (dolist (child (cddr dom))
        (when (listp child)
          (setq result (append result (dbear-erd-render-test--find-elements child tag))))))
    result))

(defun dbear-erd-render-test--get-attr (element attr)
  "Get attribute ATTR from ELEMENT."
  (cdr (assq attr (cadr element))))

;;; Basic SVG Generation Tests

(ert-deftest dbear-erd-render-test-create-svg ()
  "Test that render creates a valid SVG object."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph)))
    (should svg)
    (should (listp svg))
    (should (eq (car svg) 'svg))))

(ert-deftest dbear-erd-render-test-svg-dimensions ()
  "Test that SVG has proper dimensions."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg)))
    (should dom)
    (let ((width (dbear-erd-render-test--get-attr dom 'width))
          (height (dbear-erd-render-test--get-attr dom 'height)))
      (should width)
      (should height)
      (should (> (string-to-number width) 0))
      (should (> (string-to-number height) 0)))))

(ert-deftest dbear-erd-render-test-svg-has-background ()
  "Test that SVG has a background rectangle."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (rects (dbear-erd-render-test--find-elements dom 'rect)))
    ;; Should have at least one rect (background)
    (should (> (length rects) 0))
    ;; First rect should be at 0,0
    (let ((first-rect (car rects)))
      (should (equal (dbear-erd-render-test--get-attr first-rect 'x) "0"))
      (should (equal (dbear-erd-render-test--get-attr first-rect 'y) "0")))))

;;; Marker Definition Tests

(ert-deftest dbear-erd-render-test-has-defs ()
  "Test that SVG has defs section with markers."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (defs (dbear-erd-render-test--find-elements dom 'defs)))
    (should (= (length defs) 1))))

(ert-deftest dbear-erd-render-test-has-arrow-marker ()
  "Test that SVG has arrow marker defined."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (markers (dbear-erd-render-test--find-elements dom 'marker)))
    ;; Should have at least the arrow marker
    (should (>= (length markers) 1))
    ;; Find arrow marker
    (let ((arrow-marker (cl-find-if
                        (lambda (m)
                          (equal (dbear-erd-render-test--get-attr m 'id) "arrow"))
                        markers)))
      (should arrow-marker))))

;;; Node Rendering Tests

(ert-deftest dbear-erd-render-test-renders-all-nodes ()
  "Test that all nodes are rendered."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (groups (dbear-erd-render-test--find-elements dom 'g)))
    ;; Should have groups for entities
    (let ((entity-groups (cl-remove-if-not
                         (lambda (g)
                           (let ((id (dbear-erd-render-test--get-attr g 'id)))
                             (and id (string-prefix-p "entity-" id))))
                         groups)))
      (should (= (length entity-groups) 2)))))

(ert-deftest dbear-erd-render-test-node-has-box ()
  "Test that each node has a box (rect)."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (groups (dbear-erd-render-test--find-elements dom 'g)))
    (let ((entity-groups (cl-remove-if-not
                         (lambda (g)
                           (let ((id (dbear-erd-render-test--get-attr g 'id)))
                             (and id (string-prefix-p "entity-" id))))
                         groups)))
      (dolist (group entity-groups)
        (let ((rects (dbear-erd-render-test--find-elements group 'rect)))
          ;; Each entity should have at least 2 rects (box + header)
          (should (>= (length rects) 2)))))))

(ert-deftest dbear-erd-render-test-node-has-text ()
  "Test that each node has text elements."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (groups (dbear-erd-render-test--find-elements dom 'g)))
    (let ((entity-groups (cl-remove-if-not
                         (lambda (g)
                           (let ((id (dbear-erd-render-test--get-attr g 'id)))
                             (and id (string-prefix-p "entity-" id))))
                         groups)))
      (dolist (group entity-groups)
        (let ((texts (dbear-erd-render-test--find-elements group 'text)))
          ;; Each entity should have text (name + attributes)
          (should (> (length texts) 0)))))))

(ert-deftest dbear-erd-render-test-node-contains-name ()
  "Test that node contains its name."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (svg-string (dbear-erd-render-to-string svg)))
    ;; SVG should contain table names
    (should (string-match-p "users" svg-string))
    (should (string-match-p "orders" svg-string))))

(ert-deftest dbear-erd-render-test-node-contains-attributes ()
  "Test that node contains its attributes."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (svg-string (dbear-erd-render-to-string svg)))
    ;; SVG should contain attribute names
    (should (string-match-p "id" svg-string))
    (should (string-match-p "name" svg-string))
    (should (string-match-p "user_id" svg-string))
    (should (string-match-p "total" svg-string))))

(ert-deftest dbear-erd-render-test-pk-icon ()
  "Test that primary key icon is rendered."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (svg-string (dbear-erd-render-to-string svg)))
    ;; SVG should contain PK icon
    (should (string-match-p dbear-erd-render-pk-icon svg-string))))

(ert-deftest dbear-erd-render-test-fk-icon ()
  "Test that foreign key icon is rendered."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (svg-string (dbear-erd-render-to-string svg)))
    ;; SVG should contain FK icon
    (should (string-match-p dbear-erd-render-fk-icon svg-string))))

;;; Edge Rendering Tests

(ert-deftest dbear-erd-render-test-renders-edges ()
  "Test that edges are rendered as paths."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (paths (dbear-erd-render-test--find-elements dom 'path)))
    ;; Should have at least one path for the edge
    ;; (plus arrow marker path)
    (should (>= (length paths) 1))))

(ert-deftest dbear-erd-render-test-edge-has-marker ()
  "Test that edges have arrow markers."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (paths (dbear-erd-render-test--find-elements dom 'path)))
    ;; Find edge paths (not marker paths) - now uses idef1x or crowsfoot markers
    (let ((edge-paths (cl-remove-if-not
                      (lambda (p)
                        (let ((marker-end (dbear-erd-render-test--get-attr p 'marker-end)))
                          (and marker-end 
                               (or (string-match-p "arrow" marker-end)
                                   (string-match-p "idef1x" marker-end)
                                   (string-match-p "crowsfoot" marker-end)))))
                      paths)))
      (should (= (length edge-paths) 1)))))

(ert-deftest dbear-erd-render-test-edge-path-valid ()
  "Test that edge path has valid d attribute."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (dom (dbear-erd-render-test--svg-to-dom svg))
         (paths (dbear-erd-render-test--find-elements dom 'path)))
    (let ((edge-paths (cl-remove-if-not
                      (lambda (p)
                        (dbear-erd-render-test--get-attr p 'marker-end))
                      paths)))
      (dolist (path edge-paths)
        (let ((d (dbear-erd-render-test--get-attr path 'd)))
          (should d)
          ;; Path should start with M (moveto)
          (should (string-prefix-p "M" d))
          ;; Path should contain L (lineto)
          (should (string-match-p "L" d)))))))

;;; Complete Diagram Tests

(ert-deftest dbear-erd-render-test-render-diagram ()
  "Test high-level render-diagram function."
  (let* ((entities
          (list
           (dbear-erd-render-test--make-entity
            "users"
            (list (dbear-erd-render-test--make-attr "id" "INT" t)))
           (dbear-erd-render-test--make-entity
            "posts"
            (list (dbear-erd-render-test--make-attr "id" "INT" t)
                  (dbear-erd-render-test--make-attr "user_id" "INT" nil t)))))
         (associations
          (list (dbear-erd-render-test--make-assoc "posts" "users")))
         (svg (dbear-erd-render-diagram entities associations)))
    (should svg)
    (should (eq (car svg) 'svg))))

(ert-deftest dbear-erd-render-test-empty-diagram ()
  "Test rendering empty diagram."
  (let ((svg (dbear-erd-render-diagram '() '())))
    (should svg)
    (should (eq (car svg) 'svg))))

(ert-deftest dbear-erd-render-test-single-entity ()
  "Test rendering single entity without relations."
  (let* ((entities
          (list
           (dbear-erd-render-test--make-entity
            "users"
            (list (dbear-erd-render-test--make-attr "id" "INT" t)
                  (dbear-erd-render-test--make-attr "name" "VARCHAR")))))
         (svg (dbear-erd-render-diagram entities '())))
    (should svg)
    (let ((svg-string (dbear-erd-render-to-string svg)))
      (should (string-match-p "users" svg-string))
      (should (string-match-p "id" svg-string))
      (should (string-match-p "name" svg-string)))))

;;; SVG Output Tests

(ert-deftest dbear-erd-render-test-to-string ()
  "Test SVG to string conversion."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (svg-string (dbear-erd-render-to-string svg)))
    (should (stringp svg-string))
    (should (> (length svg-string) 0))
    ;; Should be valid XML
    (should (string-prefix-p "<svg" svg-string))))

(ert-deftest dbear-erd-render-test-to-file ()
  "Test SVG to file saving."
  (let* ((graph (dbear-erd-render-test--simple-graph))
         (svg (dbear-erd-render-graph graph))
         (temp-file (make-temp-file "erd-test-" nil ".svg")))
    (unwind-protect
        (progn
          (dbear-erd-render-to-file svg temp-file)
          (should (file-exists-p temp-file))
          (let ((content (with-temp-buffer
                          (insert-file-contents temp-file)
                          (buffer-string))))
            (should (string-match-p "<?xml" content))
            (should (string-match-p "<svg" content))))
      (when (file-exists-p temp-file)
        (delete-file temp-file)))))

;;; Style Customization Tests

(ert-deftest dbear-erd-render-test-custom-colors ()
  "Test that theme colors are applied."
  ;; Test light theme colors
  (let ((dbear-erd-render-theme 'light))
    (let* ((graph (dbear-erd-render-test--simple-graph))
           (svg (dbear-erd-render-graph graph))
           (svg-string (dbear-erd-render-to-string svg)))
      ;; Light theme uses #008FCF for header/lines
      (should (string-match-p "#008FCF" svg-string))
      ;; Light theme uses #FFFFFF for background
      (should (string-match-p "#FFFFFF" svg-string))))
  ;; Test dark theme colors
  (let ((dbear-erd-render-theme 'dark))
    (let* ((graph (dbear-erd-render-test--simple-graph))
           (svg (dbear-erd-render-graph graph))
           (svg-string (dbear-erd-render-to-string svg)))
      ;; Dark theme uses #2F2F2F for background
      (should (string-match-p "#2F2F2F" svg-string))
      ;; Dark theme uses #0064AE for lines
      (should (string-match-p "#0064AE" svg-string)))))

;;; Complex Scenario Tests

(ert-deftest dbear-erd-render-test-many-entities ()
  "Test rendering many entities."
  (let* ((n 10)
         (entities (cl-loop for i from 1 to n
                           collect (dbear-erd-render-test--make-entity
                                   (format "table_%d" i)
                                   (list (dbear-erd-render-test--make-attr "id" "INT" t)))))
         (associations (cl-loop for i from 1 below n
                               collect (dbear-erd-render-test--make-assoc
                                       (format "table_%d" i)
                                       (format "table_%d" (1+ i)))))
         (svg (dbear-erd-render-diagram entities associations)))
    (should svg)
    (let ((svg-string (dbear-erd-render-to-string svg)))
      ;; All tables should be present
      (dotimes (i n)
        (should (string-match-p (format "table_%d" (1+ i)) svg-string))))))

(ert-deftest dbear-erd-render-test-many-attributes ()
  "Test rendering entity with many attributes."
  (let* ((attrs (cl-loop for i from 1 to 20
                        collect (dbear-erd-render-test--make-attr
                                (format "column_%d" i)
                                "VARCHAR(100)"
                                (= i 1))))
         (entities (list (dbear-erd-render-test--make-entity "big_table" attrs)))
         (svg (dbear-erd-render-diagram entities '())))
    (should svg)
    (let ((svg-string (dbear-erd-render-to-string svg)))
      ;; All columns should be present
      (dotimes (i 20)
        (should (string-match-p (format "column_%d" (1+ i)) svg-string))))))

(ert-deftest dbear-erd-render-test-special-characters ()
  "Test rendering with special characters in names."
  (let* ((entities
          (list
           (dbear-erd-render-test--make-entity
            "user_data"
            (list (dbear-erd-render-test--make-attr "id" "INT" t)
                  (dbear-erd-render-test--make-attr "email_address" "VARCHAR(255)")))))
         (svg (dbear-erd-render-diagram entities '())))
    (should svg)
    (let ((svg-string (dbear-erd-render-to-string svg)))
      (should (string-match-p "user_data" svg-string))
      (should (string-match-p "email_address" svg-string)))))

(ert-deftest dbear-erd-render-test-unicode-in-types ()
  "Test rendering with various data types."
  (let* ((entities
          (list
           (dbear-erd-render-test--make-entity
            "test_table"
            (list (dbear-erd-render-test--make-attr "id" "BIGINT" t)
                  (dbear-erd-render-test--make-attr "price" "DECIMAL(10,2)")
                  (dbear-erd-render-test--make-attr "data" "JSON")
                  (dbear-erd-render-test--make-attr "created" "TIMESTAMP WITH TIME ZONE")))))
         (svg (dbear-erd-render-diagram entities '())))
    (should svg)
    (let ((svg-string (dbear-erd-render-to-string svg)))
      (should (string-match-p "BIGINT" svg-string))
      (should (string-match-p "DECIMAL" svg-string))
      (should (string-match-p "JSON" svg-string)))))

;;; Integration Tests

(ert-deftest dbear-erd-render-test-full-workflow ()
  "Test complete workflow: build -> layout -> render."
  (let* ((entities
          (list
           (list :name "customers"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "name" :dataType "VARCHAR(100)")
                                  (list :name "email" :dataType "VARCHAR(255)")))
           (list :name "orders"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "customer_id" :dataType "INT" :isForeignKey t)
                                  (list :name "total" :dataType "DECIMAL(10,2)")
                                  (list :name "status" :dataType "VARCHAR(20)")))
           (list :name "order_items"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "order_id" :dataType "INT" :isForeignKey t)
                                  (list :name "product_id" :dataType "INT" :isForeignKey t)
                                  (list :name "quantity" :dataType "INT")
                                  (list :name "price" :dataType "DECIMAL(10,2)")))
           (list :name "products"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "name" :dataType "VARCHAR(200)")
                                  (list :name "price" :dataType "DECIMAL(10,2)")))))
         (associations
          (list
           (list :sourceTable "orders" :targetTable "customers" :constraintName "fk_order_customer")
           (list :sourceTable "order_items" :targetTable "orders" :constraintName "fk_item_order")
           (list :sourceTable "order_items" :targetTable "products" :constraintName "fk_item_product"))))
    
    ;; Build graph
    (let ((graph (dbear-erd-graph-build entities associations)))
      (should (= (length (dbear-erd-graph-nodes graph)) 4))
      (should (= (length (dbear-erd-graph-edges graph)) 3))
      
      ;; Layout
      (dbear-erd-layout-graph graph)
      (dolist (node (dbear-erd-graph-nodes graph))
        (should (>= (dbear-erd-node-x node) 0))
        (should (>= (dbear-erd-node-y node) 0)))
      
      ;; Render
      (let ((svg (dbear-erd-render-graph graph)))
        (should svg)
        (let ((svg-string (dbear-erd-render-to-string svg)))
          ;; Verify all entities are rendered
          (should (string-match-p "customers" svg-string))
          (should (string-match-p "orders" svg-string))
          (should (string-match-p "order_items" svg-string))
          (should (string-match-p "products" svg-string))
          ;; Verify edges are rendered (arrow markers)
          (should (string-match-p "marker-end" svg-string)))))))

(provide 'dbear-erd-render-test)
;;; dbear-erd-render-test.el ends here
