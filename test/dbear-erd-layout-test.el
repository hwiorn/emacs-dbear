;;; dbear-erd-layout-test.el --- Tests for ERD layout algorithm -*- lexical-binding: t; -*-

;; Copyright (C) 2025

;; Author: DBear Team

;;; Commentary:

;; ERT tests for dbear-erd-layout.el
;; Tests cover:
;; - Data structure creation
;; - Graph building
;; - Layout algorithm steps
;; - Edge cases and complex scenarios

;;; Code:

(require 'ert)
(require 'dbear-erd-layout)

;;; Test Fixtures

(defun dbear-erd-test--make-simple-entity (name &optional attrs)
  "Create a simple entity plist with NAME and optional ATTRS."
  (list :name name
        :attributes (or attrs
                       (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                             (list :name "name" :dataType "VARCHAR(100)")))))

(defun dbear-erd-test--make-association (source target &optional name)
  "Create an association from SOURCE to TARGET with optional NAME."
  (list :sourceTable source
        :targetTable target
        :constraintName (or name (format "fk_%s_%s" source target))
        :sourceColumns (list "id")
        :targetColumns (list "id")))

;;; Data Structure Tests

(ert-deftest dbear-erd-layout-test-node-creation ()
  "Test node structure creation."
  (let ((node (dbear-erd-node-create
               :name "users"
               :x 100 :y 200
               :width 150 :height 80
               :incoming '()
               :outgoing '()
               :data '(:name "users"))))
    (should (equal (dbear-erd-node-name node) "users"))
    (should (= (dbear-erd-node-x node) 100))
    (should (= (dbear-erd-node-y node) 200))
    (should (= (dbear-erd-node-width node) 150))
    (should (= (dbear-erd-node-height node) 80))
    (should (null (dbear-erd-node-incoming node)))
    (should (null (dbear-erd-node-outgoing node)))))

(ert-deftest dbear-erd-layout-test-edge-creation ()
  "Test edge structure creation."
  (let* ((source (dbear-erd-node-create :name "orders"))
         (target (dbear-erd-node-create :name "users"))
         (edge (dbear-erd-edge-create
                :source source
                :target target
                :label "fk_orders_users"
                :points '())))
    (should (eq (dbear-erd-edge-source edge) source))
    (should (eq (dbear-erd-edge-target edge) target))
    (should (equal (dbear-erd-edge-label edge) "fk_orders_users"))))

(ert-deftest dbear-erd-layout-test-graph-creation ()
  "Test graph structure creation."
  (let ((graph (dbear-erd-graph-create
                :nodes '()
                :edges '()
                :node-map (make-hash-table :test 'equal))))
    (should (null (dbear-erd-graph-nodes graph)))
    (should (null (dbear-erd-graph-edges graph)))
    (should (hash-table-p (dbear-erd-graph-node-map graph)))))

;;; Graph Building Tests

(ert-deftest dbear-erd-layout-test-build-empty-graph ()
  "Test building an empty graph."
  (let ((graph (dbear-erd-graph-build '() '())))
    (should (null (dbear-erd-graph-nodes graph)))
    (should (null (dbear-erd-graph-edges graph)))))

(ert-deftest dbear-erd-layout-test-build-single-entity ()
  "Test building a graph with a single entity."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "users")))
         (graph (dbear-erd-graph-build entities '())))
    (should (= (length (dbear-erd-graph-nodes graph)) 1))
    (should (null (dbear-erd-graph-edges graph)))
    (let ((node (car (dbear-erd-graph-nodes graph))))
      (should (equal (dbear-erd-node-name node) "users"))
      (should (> (dbear-erd-node-width node) 0))
      (should (> (dbear-erd-node-height node) 0)))))

(ert-deftest dbear-erd-layout-test-build-two-entities-with-relation ()
  "Test building a graph with two entities and one relation."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "users")
                        (dbear-erd-test--make-simple-entity "orders")))
         (associations (list (dbear-erd-test--make-association "orders" "users")))
         (graph (dbear-erd-graph-build entities associations)))
    (should (= (length (dbear-erd-graph-nodes graph)) 2))
    (should (= (length (dbear-erd-graph-edges graph)) 1))
    
    ;; Check edge connections
    (let* ((edge (car (dbear-erd-graph-edges graph)))
           (source (dbear-erd-edge-source edge))
           (target (dbear-erd-edge-target edge)))
      (should (equal (dbear-erd-node-name source) "orders"))
      (should (equal (dbear-erd-node-name target) "users"))
      
      ;; Check node edge lists
      (should (= (length (dbear-erd-node-outgoing source)) 1))
      (should (= (length (dbear-erd-node-incoming target)) 1)))))

(ert-deftest dbear-erd-layout-test-build-node-map ()
  "Test that node-map is correctly populated."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "users")
                        (dbear-erd-test--make-simple-entity "orders")
                        (dbear-erd-test--make-simple-entity "products")))
         (graph (dbear-erd-graph-build entities '())))
    (should (= (hash-table-count (dbear-erd-graph-node-map graph)) 3))
    (should (dbear-erd-graph-get-node graph "users"))
    (should (dbear-erd-graph-get-node graph "orders"))
    (should (dbear-erd-graph-get-node graph "products"))
    (should-not (dbear-erd-graph-get-node graph "nonexistent"))))

(ert-deftest dbear-erd-layout-test-build-invalid-association ()
  "Test that invalid associations (missing tables) are ignored."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "users")))
         (associations (list (dbear-erd-test--make-association "orders" "users")))
         (graph (dbear-erd-graph-build entities associations)))
    ;; Association should be ignored because "orders" doesn't exist
    (should (= (length (dbear-erd-graph-nodes graph)) 1))
    (should (null (dbear-erd-graph-edges graph)))))

;;; Layout Algorithm Tests

(ert-deftest dbear-erd-layout-test-layout-empty-graph ()
  "Test layout of empty graph."
  (let ((graph (dbear-erd-graph-build '() '())))
    (dbear-erd-layout-graph graph)
    (should (null (dbear-erd-graph-nodes graph)))))

(ert-deftest dbear-erd-layout-test-layout-single-node ()
  "Test layout of single node."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "users")))
         (graph (dbear-erd-graph-build entities '())))
    (dbear-erd-layout-graph graph)
    (let ((node (car (dbear-erd-graph-nodes graph))))
      ;; Node should be positioned at offset
      (should (>= (dbear-erd-node-x node) dbear-erd-layout-offset-left))
      (should (>= (dbear-erd-node-y node) dbear-erd-layout-offset-top)))))

(ert-deftest dbear-erd-layout-test-layout-chain ()
  "Test layout of a chain: A -> B -> C."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "A")
                        (dbear-erd-test--make-simple-entity "B")
                        (dbear-erd-test--make-simple-entity "C")))
         (associations (list (dbear-erd-test--make-association "A" "B")
                            (dbear-erd-test--make-association "B" "C")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    (let ((node-a (dbear-erd-graph-get-node graph "A"))
          (node-b (dbear-erd-graph-get-node graph "B"))
          (node-c (dbear-erd-graph-get-node graph "C")))
      ;; Nodes should be arranged left to right
      (should (< (dbear-erd-node-x node-a) (dbear-erd-node-x node-b)))
      (should (< (dbear-erd-node-x node-b) (dbear-erd-node-x node-c))))))

(ert-deftest dbear-erd-layout-test-layout-star ()
  "Test layout of star pattern: A -> B, A -> C, A -> D."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "A")
                        (dbear-erd-test--make-simple-entity "B")
                        (dbear-erd-test--make-simple-entity "C")
                        (dbear-erd-test--make-simple-entity "D")))
         (associations (list (dbear-erd-test--make-association "A" "B")
                            (dbear-erd-test--make-association "A" "C")
                            (dbear-erd-test--make-association "A" "D")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    (let ((node-a (dbear-erd-graph-get-node graph "A"))
          (node-b (dbear-erd-graph-get-node graph "B"))
          (node-c (dbear-erd-graph-get-node graph "C"))
          (node-d (dbear-erd-graph-get-node graph "D")))
      ;; A should be to the left of B, C, D
      (should (< (dbear-erd-node-x node-a) (dbear-erd-node-x node-b)))
      (should (< (dbear-erd-node-x node-a) (dbear-erd-node-x node-c)))
      (should (< (dbear-erd-node-x node-a) (dbear-erd-node-x node-d)))
      ;; B, C, D should be in same column (same X)
      (should (= (dbear-erd-node-x node-b) (dbear-erd-node-x node-c)))
      (should (= (dbear-erd-node-x node-c) (dbear-erd-node-x node-d))))))

(ert-deftest dbear-erd-layout-test-layout-isolated-pair ()
  "Test layout of isolated pair (single connection)."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "A")
                        (dbear-erd-test--make-simple-entity "B")))
         (associations (list (dbear-erd-test--make-association "A" "B")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    (let ((node-a (dbear-erd-graph-get-node graph "A"))
          (node-b (dbear-erd-graph-get-node graph "B")))
      ;; Both nodes should have valid positions
      (should (>= (dbear-erd-node-x node-a) 0))
      (should (>= (dbear-erd-node-y node-a) 0))
      (should (>= (dbear-erd-node-x node-b) 0))
      (should (>= (dbear-erd-node-y node-b) 0))
      ;; A should be to the left of B
      (should (< (dbear-erd-node-x node-a) (dbear-erd-node-x node-b))))))

(ert-deftest dbear-erd-layout-test-layout-disconnected-nodes ()
  "Test layout of completely disconnected nodes."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "A")
                        (dbear-erd-test--make-simple-entity "B")
                        (dbear-erd-test--make-simple-entity "C")))
         (graph (dbear-erd-graph-build entities '())))
    (dbear-erd-layout-graph graph)
    
    ;; All nodes should have valid positions
    (dolist (node (dbear-erd-graph-nodes graph))
      (should (>= (dbear-erd-node-x node) 0))
      (should (>= (dbear-erd-node-y node) 0)))
    
    ;; Nodes should not overlap
    (let ((nodes (dbear-erd-graph-nodes graph)))
      (dotimes (i (length nodes))
        (dotimes (j (length nodes))
          (when (< i j)
            (let ((n1 (nth i nodes))
                  (n2 (nth j nodes)))
              (should-not (dbear-erd-test--nodes-overlap-p n1 n2)))))))))

(defun dbear-erd-test--nodes-overlap-p (n1 n2)
  "Check if nodes N1 and N2 overlap."
  (let ((x1 (dbear-erd-node-x n1))
        (y1 (dbear-erd-node-y n1))
        (w1 (dbear-erd-node-width n1))
        (h1 (dbear-erd-node-height n1))
        (x2 (dbear-erd-node-x n2))
        (y2 (dbear-erd-node-y n2))
        (w2 (dbear-erd-node-width n2))
        (h2 (dbear-erd-node-height n2)))
    (and (< x1 (+ x2 w2))
         (< x2 (+ x1 w1))
         (< y1 (+ y2 h2))
         (< y2 (+ y1 h1)))))

(ert-deftest dbear-erd-layout-test-layout-mixed-graph ()
  "Test layout with connected and disconnected nodes."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "users")
                        (dbear-erd-test--make-simple-entity "orders")
                        (dbear-erd-test--make-simple-entity "products")
                        (dbear-erd-test--make-simple-entity "categories")
                        (dbear-erd-test--make-simple-entity "logs")))  ; disconnected
         (associations (list (dbear-erd-test--make-association "orders" "users")
                            (dbear-erd-test--make-association "products" "categories")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    ;; All nodes should have valid positions
    (dolist (node (dbear-erd-graph-nodes graph))
      (should (>= (dbear-erd-node-x node) 0))
      (should (>= (dbear-erd-node-y node) 0)))))

;;; Edge Point Calculation Tests

(ert-deftest dbear-erd-layout-test-edge-points ()
  "Test that edge points are calculated."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "A")
                        (dbear-erd-test--make-simple-entity "B")))
         (associations (list (dbear-erd-test--make-association "A" "B")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    (let ((edge (car (dbear-erd-graph-edges graph))))
      (should (dbear-erd-edge-points edge))
      (should (>= (length (dbear-erd-edge-points edge)) 2))
      ;; Points should be cons cells (x . y)
      (dolist (point (dbear-erd-edge-points edge))
        (should (consp point))
        (should (numberp (car point)))
        (should (numberp (cdr point)))))))

;;; Bounds Calculation Tests

(ert-deftest dbear-erd-layout-test-bounds-empty ()
  "Test bounds calculation for empty graph."
  (let* ((graph (dbear-erd-graph-build '() '()))
         (bounds (dbear-erd-layout-get-bounds graph)))
    (should (plist-get bounds :x))
    (should (plist-get bounds :y))
    (should (plist-get bounds :width))
    (should (plist-get bounds :height))))

(ert-deftest dbear-erd-layout-test-bounds-single-node ()
  "Test bounds calculation for single node."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "users")))
         (graph (dbear-erd-graph-build entities '())))
    (dbear-erd-layout-graph graph)
    (let ((bounds (dbear-erd-layout-get-bounds graph))
          (node (car (dbear-erd-graph-nodes graph))))
      (should (<= (plist-get bounds :x) (dbear-erd-node-x node)))
      (should (<= (plist-get bounds :y) (dbear-erd-node-y node)))
      (should (>= (plist-get bounds :width) (dbear-erd-node-width node)))
      (should (>= (plist-get bounds :height) (dbear-erd-node-height node))))))

(ert-deftest dbear-erd-layout-test-bounds-multiple-nodes ()
  "Test bounds calculation encompasses all nodes."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "A")
                        (dbear-erd-test--make-simple-entity "B")
                        (dbear-erd-test--make-simple-entity "C")))
         (associations (list (dbear-erd-test--make-association "A" "B")
                            (dbear-erd-test--make-association "B" "C")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    (let ((bounds (dbear-erd-layout-get-bounds graph)))
      ;; All nodes should be within bounds
      (dolist (node (dbear-erd-graph-nodes graph))
        (should (>= (dbear-erd-node-x node) (plist-get bounds :x)))
        (should (>= (dbear-erd-node-y node) (plist-get bounds :y)))
        (should (<= (+ (dbear-erd-node-x node) (dbear-erd-node-width node))
                   (+ (plist-get bounds :x) (plist-get bounds :width))))
        (should (<= (+ (dbear-erd-node-y node) (dbear-erd-node-height node))
                   (+ (plist-get bounds :y) (plist-get bounds :height))))))))

;;; Entity Size Calculation Tests

(ert-deftest dbear-erd-layout-test-entity-width-calculation ()
  "Test entity width calculation based on content."
  (let* ((short-entity (list :name "A" :attributes '()))
         (long-entity (list :name "very_long_table_name_here"
                           :attributes (list (list :name "some_column_name"
                                                  :dataType "VARCHAR(255)"))))
         (short-width (dbear-erd-layout--calculate-entity-width short-entity))
         (long-width (dbear-erd-layout--calculate-entity-width long-entity)))
    (should (> short-width 0))
    (should (> long-width short-width))))

(ert-deftest dbear-erd-layout-test-entity-height-calculation ()
  "Test entity height calculation based on attributes."
  (let* ((no-attrs (list :name "A" :attributes '()))
         (few-attrs (list :name "B" :attributes (list (list :name "id")
                                                      (list :name "name"))))
         (many-attrs (list :name "C" :attributes (list (list :name "a1")
                                                       (list :name "a2")
                                                       (list :name "a3")
                                                       (list :name "a4")
                                                       (list :name "a5"))))
         (h0 (dbear-erd-layout--calculate-entity-height no-attrs))
         (h2 (dbear-erd-layout--calculate-entity-height few-attrs))
         (h5 (dbear-erd-layout--calculate-entity-height many-attrs)))
    (should (> h0 0))
    (should (> h2 h0))
    (should (> h5 h2))))

;;; Complex Scenario Tests

(ert-deftest dbear-erd-layout-test-realistic-schema ()
  "Test layout with a realistic e-commerce schema."
  (let* ((entities
          (list
           (list :name "users"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "email" :dataType "VARCHAR(255)")
                                  (list :name "name" :dataType "VARCHAR(100)")
                                  (list :name "created_at" :dataType "TIMESTAMP")))
           (list :name "orders"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "user_id" :dataType "INT" :isForeignKey t)
                                  (list :name "total" :dataType "DECIMAL(10,2)")
                                  (list :name "status" :dataType "VARCHAR(20)")))
           (list :name "order_items"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "order_id" :dataType "INT" :isForeignKey t)
                                  (list :name "product_id" :dataType "INT" :isForeignKey t)
                                  (list :name "quantity" :dataType "INT")))
           (list :name "products"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "name" :dataType "VARCHAR(200)")
                                  (list :name "price" :dataType "DECIMAL(10,2)")
                                  (list :name "category_id" :dataType "INT" :isForeignKey t)))
           (list :name "categories"
                 :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                  (list :name "name" :dataType "VARCHAR(100)")))))
         (associations
          (list
           (dbear-erd-test--make-association "orders" "users")
           (dbear-erd-test--make-association "order_items" "orders")
           (dbear-erd-test--make-association "order_items" "products")
           (dbear-erd-test--make-association "products" "categories")))
         (graph (dbear-erd-graph-build entities associations)))
    
    (dbear-erd-layout-graph graph)
    
    ;; All nodes should have valid positions
    (should (= (length (dbear-erd-graph-nodes graph)) 5))
    (dolist (node (dbear-erd-graph-nodes graph))
      (should (>= (dbear-erd-node-x node) 0))
      (should (>= (dbear-erd-node-y node) 0))
      (should (> (dbear-erd-node-width node) 0))
      (should (> (dbear-erd-node-height node) 0)))
    
    ;; All edges should have points
    (should (= (length (dbear-erd-graph-edges graph)) 4))
    (dolist (edge (dbear-erd-graph-edges graph))
      (should (dbear-erd-edge-points edge))
      (should (>= (length (dbear-erd-edge-points edge)) 2)))))

(ert-deftest dbear-erd-layout-test-self-reference ()
  "Test layout with self-referencing table."
  (let* ((entities (list (list :name "employees"
                              :attributes (list (list :name "id" :dataType "INT" :isPrimaryKey t)
                                               (list :name "manager_id" :dataType "INT" :isForeignKey t)
                                               (list :name "name" :dataType "VARCHAR(100)")))))
         (associations (list (list :sourceTable "employees"
                                  :targetTable "employees"
                                  :constraintName "fk_manager")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    ;; Should handle self-reference without error
    (should (= (length (dbear-erd-graph-nodes graph)) 1))
    (let ((node (car (dbear-erd-graph-nodes graph))))
      (should (>= (dbear-erd-node-x node) 0))
      (should (>= (dbear-erd-node-y node) 0)))))

(ert-deftest dbear-erd-layout-test-circular-reference ()
  "Test layout with circular references: A -> B -> C -> A."
  (let* ((entities (list (dbear-erd-test--make-simple-entity "A")
                        (dbear-erd-test--make-simple-entity "B")
                        (dbear-erd-test--make-simple-entity "C")))
         (associations (list (dbear-erd-test--make-association "A" "B")
                            (dbear-erd-test--make-association "B" "C")
                            (dbear-erd-test--make-association "C" "A")))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    ;; Should handle circular reference without infinite loop
    (should (= (length (dbear-erd-graph-nodes graph)) 3))
    (dolist (node (dbear-erd-graph-nodes graph))
      (should (>= (dbear-erd-node-x node) 0))
      (should (>= (dbear-erd-node-y node) 0)))))

(ert-deftest dbear-erd-layout-test-large-graph ()
  "Test layout with many nodes."
  (let* ((n 20)
         (entities (cl-loop for i from 1 to n
                           collect (dbear-erd-test--make-simple-entity
                                   (format "table_%d" i))))
         ;; Create a chain of relationships
         (associations (cl-loop for i from 1 below n
                               collect (dbear-erd-test--make-association
                                       (format "table_%d" i)
                                       (format "table_%d" (1+ i)))))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    
    (should (= (length (dbear-erd-graph-nodes graph)) n))
    ;; All nodes should have valid positions
    (dolist (node (dbear-erd-graph-nodes graph))
      (should (>= (dbear-erd-node-x node) 0))
      (should (>= (dbear-erd-node-y node) 0)))))

(ert-deftest dbear-erd-layout-test-port-staggering-and-self-loop ()
  "Multiple edges on the same node side use distinct Y ports; self-loops route outside box."
  (let* ((a (dbear-erd-node-create :name "a" :x 40 :y 40 :width 160 :height 120))
         (b (dbear-erd-node-create :name "b" :x 320 :y 40 :width 160 :height 120))
         (e1 (dbear-erd-edge-create :source a :target b :label "fk1"))
         (e2 (dbear-erd-edge-create :source a :target b :label "fk2"))
         (eself (dbear-erd-edge-create :source a :target a :label "parent_id"))
         (graph (dbear-erd-graph-create :nodes (list a b) :edges (list e1 e2 eself))))
    (dbear-erd-layout--calculate-edge-points graph)
    ;; e1 and e2 must not share identical start Y coordinates
    (should (/= (cdr (car (dbear-erd-edge-points e1)))
                (cdr (car (dbear-erd-edge-points e2)))))
    ;; Self-loop must extend strictly to the right of node a's right edge (40 + 160 = 200)
    (let ((pts (dbear-erd-edge-points eself)))
      (should (= (length pts) 4))
      (should (> (car (nth 1 pts)) 200))
      (should (/= (cdr (nth 0 pts)) (cdr (nth 3 pts)))))))

(ert-deftest dbear-erd-ascii-test-reverse-and-two-row-edge ()
  "ASCII edge routing handles right-to-left Z-paths and 2-row deltas without gaps."
  (require 'dbear-erd)
  (let* ((dbear-erd--ascii-grid-width 80)
         (dbear-erd--ascii-grid-height 30)
         (dbear-erd--ascii-node-char-bounds (make-hash-table :test 'equal))
         (dbear-erd--ascii-edge-regions nil)
         (dbear-erd--selected-edge nil)
         (dbear-erd--selected-entity nil)
         (grid (make-vector 30 nil))
         (src (dbear-erd-node-create :name "right_tbl"))
         (dst (dbear-erd-node-create :name "left_tbl"))
         (edge (dbear-erd-edge-create :source src :target dst :data '(:cardinality "1:N"))))
    (dotimes (y 30) (aset grid y (make-vector 80 ?\s)))
    ;; Place right_tbl at x=45, y=4 and left_tbl at x=5, y=6 (R->L with 2-row delta)
    (puthash "right_tbl" '(45 4 16 6) dbear-erd--ascii-node-char-bounds)
    (puthash "left_tbl"  '(5  6 16 6) dbear-erd--ascii-node-char-bounds)
    (dbear-erd--ascii-draw-edge-v2 grid edge 0)
    ;; Verify arrow points left (?◀) at target right edge + 1 (x=21) and vertical bridge exists
    (let ((pts (cdr (car dbear-erd--ascii-edge-regions))))
      (should (= (length pts) 4))
      (let* ((mid-x (car (nth 1 pts)))
             (y1 (cdr (nth 1 pts)))
             (y2 (cdr (nth 2 pts)))
             (end-x (car (nth 3 pts)))
             (end-y (cdr (nth 3 pts))))
        (should (eql (dbear-erd--ascii-get-char grid end-x end-y) ?◀))
        ;; Corner 1 (R->L going down) must be ?┌, NOT inverted ?┐
        (should (eql (dbear-erd--ascii-get-char grid mid-x y1) ?┌))
        ;; Corner 2 (coming down, going left) must be ?┘, NOT inverted ?└
        (should (eql (dbear-erd--ascii-get-char grid mid-x y2) ?┘))
        ;; Middle vertical cell between y1 and y2 (when diff=2) must be drawn (?│)
        (when (= (abs (- y2 y1)) 2)
          (should (eql (dbear-erd--ascii-get-char grid mid-x (/ (+ y1 y2) 2)) ?│)))))))

(provide 'dbear-erd-layout-test)
;;; dbear-erd-layout-test.el ends here
