;;; dbear-erd-layout.el --- Graph layout algorithm for ERD diagrams -*- lexical-binding: t; -*-

;; Copyright (C) 2025

;; Author: DBear Team
;; Keywords: database, erd, graph, layout

;; This file is part of DBear.

;; This program is free software; you can redistribute it and/or modify
;; it under the terms of the GNU General Public License as published by
;; the Free Software Foundation, either version 3 of the License, or
;; (at your option) any later version.

;;; Commentary:

;; This module implements a directed graph layout algorithm for ERD diagrams.
;; The algorithm is based on a layered/hierarchical approach:
;;
;; 1. Find root nodes (nodes with no incoming edges)
;; 2. Assign nodes to layers based on edge traversal
;; 3. Calculate coordinates with dynamic spacing based on edge count
;; 4. Handle isolated nodes and missed nodes separately
;;
;; The layout can be reused for any directed graph visualization.

;;; Code:

(require 'cl-lib)

;;; Compatibility

(defun dbear-erd-layout--hash-table-values (hash-table)
  "Return a list of all values in HASH-TABLE."
  (let ((values '()))
    (maphash (lambda (_k v) (push v values)) hash-table)
    (nreverse values)))

;;; Data Structures

(cl-defstruct (dbear-erd-node (:constructor dbear-erd-node-create))
  "A node in the ERD graph."
  name          ; Node identifier (string)
  x y           ; Calculated coordinates
  width height  ; Node dimensions
  incoming      ; List of incoming edges
  outgoing      ; List of outgoing edges
  data)         ; Additional data (plist)

(cl-defstruct (dbear-erd-edge (:constructor dbear-erd-edge-create))
  "An edge connecting two nodes."
  source        ; Source node (dbear-erd-node)
  target        ; Target node (dbear-erd-node)
  label         ; Edge label (string)
  points        ; Calculated bend points (list of (x . y))
  data)         ; Additional data (plist, e.g., :cardinality)

(cl-defstruct (dbear-erd-graph (:constructor dbear-erd-graph-create))
  "A directed graph for ERD layout."
  nodes         ; List of all nodes
  edges         ; List of all edges
  node-map)     ; Hash table: name -> node

;;; Layout Constants

(defgroup dbear-erd-layout nil
  "ERD layout settings."
  :group 'dbear)

(defcustom dbear-erd-layout-offset-top 30
  "Top margin offset."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-offset-left 50
  "Left margin offset."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-distance-x 75
  "Base horizontal distance between nodes."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-distance-y 40
  "Base vertical distance between nodes."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-distance-per-edge-x 7
  "Additional horizontal distance per edge."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-distance-per-edge-y 10
  "Additional vertical distance per edge."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-column-max 8
  "Maximum columns for grid layout of isolated nodes."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-island-column-max 3
  "Maximum columns for island pairs."
  :type 'integer
  :group 'dbear-erd-layout)

(defcustom dbear-erd-layout-max-depth 2
  "Maximum depth for layer distance calculation."
  :type 'integer
  :group 'dbear-erd-layout)

;;; Graph Construction

(defun dbear-erd-graph-build (entities associations)
  "Build a graph from ENTITIES and ASSOCIATIONS.
ENTITIES is a list of plists with :name, :attributes, :width, :height.
ASSOCIATIONS is a list of plists with :sourceTable, :targetTable, :constraintName."
  (let ((graph (dbear-erd-graph-create
                :nodes '()
                :edges '()
                :node-map (make-hash-table :test 'equal))))
    ;; Create nodes
    (dolist (entity entities)
      (let* ((name (plist-get entity :name))
             (width (or (plist-get entity :width)
                        (dbear-erd-layout--calculate-entity-width entity)))
             (height (or (plist-get entity :height)
                         (dbear-erd-layout--calculate-entity-height entity)))
             (node (dbear-erd-node-create
                    :name name
                    :x 0 :y 0
                    :width width :height height
                    :incoming '()
                    :outgoing '()
                    :data entity)))
        (push node (dbear-erd-graph-nodes graph))
        (puthash name node (dbear-erd-graph-node-map graph))))
    
    ;; Reverse to maintain order
    (setf (dbear-erd-graph-nodes graph)
          (nreverse (dbear-erd-graph-nodes graph)))
    
    ;; Create edges
    (dolist (assoc associations)
      (let* ((source-name (plist-get assoc :sourceTable))
             (target-name (plist-get assoc :targetTable))
             (source-node (gethash source-name (dbear-erd-graph-node-map graph)))
             (target-node (gethash target-name (dbear-erd-graph-node-map graph))))
        (when (and source-node target-node)
          (let ((edge (dbear-erd-edge-create
                       :source source-node
                       :target target-node
                       :label (plist-get assoc :constraintName)
                       :points '()
                       :data (list :cardinality (or (plist-get assoc :cardinality) "1:N")))))
            (push edge (dbear-erd-node-outgoing source-node))
            (push edge (dbear-erd-node-incoming target-node))
            (push edge (dbear-erd-graph-edges graph))))))
    
    ;; Reverse edges to maintain order
    (setf (dbear-erd-graph-edges graph)
          (nreverse (dbear-erd-graph-edges graph)))
    
    graph))

(defun dbear-erd-layout--calculate-entity-width (entity)
  "Calculate width for ENTITY based on content."
  (let* ((name (plist-get entity :name))
         (attrs (plist-get entity :attributes))
         (name-width (* (length name) 9))
         (max-attr-width 0))
    (dolist (attr attrs)
      (let* ((attr-name (plist-get attr :name))
             (attr-type (plist-get attr :dataType))
             (attr-width (+ (* (length attr-name) 7)
                           (* (length (or attr-type "")) 6)
                           30)))
        (when (> attr-width max-attr-width)
          (setq max-attr-width attr-width))))
    (max 150 (+ (max name-width max-attr-width) 40))))

(defun dbear-erd-layout--calculate-entity-height (entity)
  "Calculate height for ENTITY based on content."
  (let ((attrs (plist-get entity :attributes)))
    (+ 35 (* (length attrs) 18) 10)))

;;; Main Layout Algorithm

(defun dbear-erd-layout-graph (graph)
  "Calculate layout for GRAPH.
Modifies node x, y coordinates in place and returns GRAPH."
  (let* ((nodes-by-levels (dbear-erd-layout--compute-root-nodes graph))
         (single-connected (dbear-erd-layout--compute-single-connected graph))
         (nodes-by-levels (dbear-erd-layout--remove-islands 
                          single-connected nodes-by-levels))
         (nodes-by-levels (dbear-erd-layout--recompute-graph nodes-by-levels))
         (nodes-by-levels (dbear-erd-layout--verify-nodes graph nodes-by-levels)))
    
    ;; Calculate coordinates for main graph
    (dbear-erd-layout--draw-graph-nodes nodes-by-levels)
    
    ;; Calculate coordinates for isolated pairs
    (dbear-erd-layout--draw-isolated-nodes single-connected nodes-by-levels)
    
    ;; Find and place missed nodes
    (let ((missed (dbear-erd-layout--find-missed-nodes 
                   graph nodes-by-levels single-connected)))
      (dbear-erd-layout--draw-missed-nodes 
       single-connected missed nodes-by-levels))
    
    ;; Calculate edge points
    (dbear-erd-layout--calculate-edge-points graph)
    
    graph))

;;; Step 1: Find Root Nodes

(defun dbear-erd-layout--compute-root-nodes (graph)
  "Find root nodes (nodes with outgoing but no incoming edges).
Returns alist: ((level . nodes-list) ...)."
  (let ((roots '()))
    (dolist (node (dbear-erd-graph-nodes graph))
      (when (and (dbear-erd-node-outgoing node)
                 (null (dbear-erd-node-incoming node)))
        (push node roots)))
    (if roots
        (list (cons 0 (nreverse roots)))
      '())))

;;; Step 2: Find Single-Connected Nodes (Island Pairs)

(defun dbear-erd-layout--compute-single-connected (graph)
  "Find isolated pairs: nodes with one outgoing edge to a leaf node."
  (let ((isolated '()))
    (dolist (node (dbear-erd-graph-nodes graph))
      (when (and (= (length (dbear-erd-node-outgoing node)) 1)
                 (null (dbear-erd-node-incoming node)))
        (let* ((edge (car (dbear-erd-node-outgoing node)))
               (target (dbear-erd-edge-target edge)))
          (when (and target
                     (null (dbear-erd-node-outgoing target))
                     (= (length (dbear-erd-node-incoming target)) 1))
            (push node isolated)))))
    (nreverse isolated)))

;;; Step 3: Remove Islands from Root Level

(defun dbear-erd-layout--remove-islands (islands nodes-by-levels)
  "Remove ISLANDS from root level in NODES-BY-LEVELS."
  (let ((level-0 (cdr (assoc 0 nodes-by-levels))))
    (when level-0
      (setq level-0 (cl-remove-if (lambda (n) (memq n islands)) level-0))
      (if level-0
          (setf (alist-get 0 nodes-by-levels) level-0)
        (setq nodes-by-levels (assq-delete-all 0 nodes-by-levels)))))
  nodes-by-levels)

;;; Step 4: Recompute Graph Layers

(defun dbear-erd-layout--recompute-graph (nodes-by-levels)
  "Recompute graph layers by traversing edges."
  (if (null nodes-by-levels)
      nodes-by-levels
    (let ((idx 0)
          (max-iterations 100))  ; Prevent infinite loops
      (while (and (< idx max-iterations)
                  (alist-get idx nodes-by-levels))
        (setq nodes-by-levels 
              (dbear-erd-layout--create-graph-layers nodes-by-levels idx))
        ;; Handle empty levels
        (let ((current-level (alist-get idx nodes-by-levels))
              (next-level (alist-get (1+ idx) nodes-by-levels)))
          (when (and (null current-level) next-level)
            (setf (alist-get idx nodes-by-levels) next-level)
            (setq nodes-by-levels (assq-delete-all (1+ idx) nodes-by-levels))))
        (setq idx (1+ idx)))
      nodes-by-levels)))

(defun dbear-erd-layout--create-graph-layers (nodes-by-levels idx)
  "Create graph layers at level IDX."
  (let ((nodes-line (alist-get idx nodes-by-levels))
        (seen (make-hash-table :test 'eq))
        (duplication-map (make-hash-table :test 'eq)))
    
    ;; Mark all nodes already in levels
    (dolist (level-entry nodes-by-levels)
      (dolist (node (cdr level-entry))
        (puthash node (car level-entry) seen)))
    
    (dolist (in-node nodes-line)
      (dolist (edge (dbear-erd-node-outgoing in-node))
        (let ((target (dbear-erd-edge-target edge)))
          (when (and target (not (eq target in-node)))
            (let ((existing-level (gethash target seen)))
              (cond
               ;; Node not yet placed
               ((null existing-level)
                (let ((next-level (alist-get (1+ idx) nodes-by-levels)))
                  (unless (memq target next-level)
                    (push target next-level)
                    (setf (alist-get (1+ idx) nodes-by-levels) next-level)
                    (puthash target (1+ idx) seen))))
               
               ;; Node in earlier level - might need to move
               ((and existing-level 
                     (< existing-level idx)
                     (< (- idx existing-level) dbear-erd-layout-max-depth))
                ;; Skip - keep in earlier level
                nil)))))))
    
    nodes-by-levels))

;;; Step 5: Verify All Nodes Are Placed

(defun dbear-erd-layout--verify-nodes (graph nodes-by-levels)
  "Ensure all nodes are in NODES-BY-LEVELS."
  (if (and (null nodes-by-levels)
           (dbear-erd-graph-nodes graph))
      ;; No roots found - put all nodes in level 0
      (list (cons 0 (copy-sequence (dbear-erd-graph-nodes graph))))
    nodes-by-levels))

;;; Step 6: Draw Main Graph Nodes

(defun dbear-erd-layout--draw-graph-nodes (nodes-by-levels)
  "Calculate coordinates for main graph nodes in NODES-BY-LEVELS."
  (when nodes-by-levels
    (let* ((current-x dbear-erd-layout-offset-left)
           (height-map (dbear-erd-layout--compute-height-map nodes-by-levels))
           (max-height (apply #'max (cons 0 (dbear-erd-layout--hash-table-values height-map))))
           (middle (/ max-height 2))
           (sorted-levels (sort (copy-sequence nodes-by-levels)
                                (lambda (a b) (< (car a) (car b))))))
      (dolist (level-entry sorted-levels)
        (let* ((level (car level-entry))
               (nodes (cdr level-entry))
               (level-height (gethash level height-map 0))
               (current-y (if (> (/ level-height 2) middle)
                              dbear-erd-layout-offset-top
                            (+ dbear-erd-layout-offset-top
                               (- middle (/ level-height 2)))))
               (node-width-max 0))
          (dolist (node nodes)
            (setf (dbear-erd-node-x node) current-x)
            (setf (dbear-erd-node-y node) current-y)
            ;; Calculate next Y position
            (let ((y-spacing (if (= level 0)
                                 dbear-erd-layout-distance-y
                               (+ (/ dbear-erd-layout-distance-y 
                                     (max 1 (length nodes)))
                                  (dbear-erd-layout--compute-distance-y node)))))
              (setq current-y (+ current-y 
                                 (dbear-erd-node-height node)
                                 y-spacing)))
            ;; Track max width
            (when (> (dbear-erd-node-width node) node-width-max)
              (setq node-width-max (dbear-erd-node-width node))))
          ;; Move to next column
          (when nodes
            (setq current-x (+ current-x 
                               node-width-max
                               (dbear-erd-layout--compute-distance-x nodes)))))))))

;;; Step 7: Draw Isolated Nodes (Island Pairs)

(defun dbear-erd-layout--draw-isolated-nodes (islands nodes-by-levels)
  "Calculate coordinates for ISLANDS below main graph."
  (when islands
    (let* ((current-x dbear-erd-layout-offset-left)
           (current-y (+ (dbear-erd-layout--find-bottom-position nodes-by-levels)
                         dbear-erd-layout-distance-y))
           (distance-x (dbear-erd-layout--compute-distance-x islands))
           (offset-y 0)
           (col-count 0))
      (dolist (node islands)
        (setf (dbear-erd-node-x node) current-x)
        (setf (dbear-erd-node-y node) current-y)
        ;; Place target node next to source
        (dolist (edge (dbear-erd-node-outgoing node))
          (let ((target (dbear-erd-edge-target edge)))
            (when target
              (setf (dbear-erd-node-x target)
                    (+ current-x (dbear-erd-node-width node) distance-x))
              (setf (dbear-erd-node-y target) current-y)
              ;; Track max height
              (setq offset-y (max offset-y
                                  (dbear-erd-node-height node)
                                  (dbear-erd-node-height target))))))
        (setq col-count (1+ col-count))
        ;; Move to next row or column
        (if (zerop (mod col-count dbear-erd-layout-island-column-max))
            (progn
              (setq current-x dbear-erd-layout-offset-left)
              (setq current-y (+ current-y offset-y 
                                 (/ dbear-erd-layout-distance-y 2)))
              (setq offset-y 0))
          (let ((target (dbear-erd-edge-target (car (dbear-erd-node-outgoing node)))))
            (setq current-x (+ current-x
                               (dbear-erd-node-width node)
                               (if target (dbear-erd-node-width target) 0)
                               distance-x
                               dbear-erd-layout-distance-x))))))))

;;; Step 8: Find and Draw Missed Nodes

(defun dbear-erd-layout--find-missed-nodes (graph nodes-by-levels single-connected)
  "Find nodes not yet placed in layout."
  (let ((placed (make-hash-table :test 'eq))
        (missed '()))
    
    ;; Mark placed nodes from levels
    (dolist (level-entry nodes-by-levels)
      (dolist (node (cdr level-entry))
        (puthash node t placed)))
    
    ;; Mark single-connected nodes and their targets
    (dolist (node single-connected)
      (puthash node t placed)
      (dolist (edge (dbear-erd-node-outgoing node))
        (puthash (dbear-erd-edge-target edge) t placed)))
    
    ;; Find missed nodes
    (dolist (node (dbear-erd-graph-nodes graph))
      (unless (gethash node placed)
        (push node missed)))
    
    ;; Sort by name for consistent layout
    (sort (nreverse missed)
          (lambda (a b)
            (string< (dbear-erd-node-name a) (dbear-erd-node-name b))))))

(defun dbear-erd-layout--draw-missed-nodes (islands missed nodes-by-levels)
  "Calculate coordinates for MISSED nodes in a grid."
  (when missed
    (let* ((current-x dbear-erd-layout-offset-left)
           (base-y (+ (dbear-erd-layout--find-bottom-position nodes-by-levels)
                      (dbear-erd-layout--get-islands-height islands)
                      dbear-erd-layout-distance-y))
           (offset-x current-x)
           (offset-y base-y)
           (row-height 0)
           (col-count 0))
      (dolist (node missed)
        (setf (dbear-erd-node-x node) offset-x)
        (setf (dbear-erd-node-y node) offset-y)
        ;; Track row height
        (when (> (dbear-erd-node-height node) row-height)
          (setq row-height (dbear-erd-node-height node)))
        (setq col-count (1+ col-count))
        ;; Move to next row or column
        (if (zerop (mod col-count dbear-erd-layout-column-max))
            (progn
              (setq offset-y (+ offset-y row-height dbear-erd-layout-distance-y))
              (setq offset-x current-x)
              (setq row-height 0))
          (setq offset-x (+ offset-x
                            (dbear-erd-node-width node)
                            (/ dbear-erd-layout-distance-x 2))))))))

;;; Edge Point Calculation

(defun dbear-erd-layout--edge-sides (source target)
  "Return (SOURCE-SIDE . TARGET-SIDE) symbols (`right', `left', `bottom', `top') for SOURCE->TARGET."
  (if (eq source target)
      '(right . right)
    (let ((sx (dbear-erd-node-x source))
          (sy (dbear-erd-node-y source))
          (sw (dbear-erd-node-width source))
          (sh (dbear-erd-node-height source))
          (tx (dbear-erd-node-x target))
          (ty (dbear-erd-node-y target))
          (tw (dbear-erd-node-width target))
          (th (dbear-erd-node-height target)))
      (cond
       ((> tx (+ sx sw)) '(right . left))
       ((< (+ tx tw) sx) '(left . right))
       ((> ty (+ sy sh)) '(bottom . top))
       ((< (+ ty th) sy) '(top . bottom))
       (t '(right . left))))))

(defun dbear-erd-layout--calculate-edge-points (graph)
  "Calculate orthogonal bend points for all edges in GRAPH with port staggering."
  (let ((edges (dbear-erd-graph-edges graph))
        (side-totals (make-hash-table :test 'equal))
        (side-seen (make-hash-table :test 'equal)))
    ;; Pass 1: count how many edges attach to each (node-name . side)
    (dolist (edge edges)
      (let* ((source (dbear-erd-edge-source edge))
             (target (dbear-erd-edge-target edge))
             (sides (dbear-erd-layout--edge-sides source target))
             (sk (cons (dbear-erd-node-name source) (car sides)))
             (tk (cons (dbear-erd-node-name target) (cdr sides))))
        (puthash sk (1+ (gethash sk side-totals 0)) side-totals)
        (unless (eq source target)
          (puthash tk (1+ (gethash tk side-totals 0)) side-totals))))
    ;; Pass 2: route each edge with evenly staggered ports and channel index
    (let ((idx 0))
      (dolist (edge edges)
        (let* ((source (dbear-erd-edge-source edge))
               (target (dbear-erd-edge-target edge))
               (sides (dbear-erd-layout--edge-sides source target))
               (sk (cons (dbear-erd-node-name source) (car sides)))
               (tk (cons (dbear-erd-node-name target) (cdr sides)))
               (s-idx (1+ (gethash sk side-seen 0)))
               (s-tot (max 1 (gethash sk side-totals 1)))
               (t-idx (if (eq source target) s-idx (1+ (gethash tk side-seen 0))))
               (t-tot (max 1 (gethash tk side-totals 1))))
          (puthash sk s-idx side-seen)
          (unless (eq source target)
            (puthash tk t-idx side-seen))
          (dbear-erd-layout--route-edge
           edge
           (/ (float s-idx) (float (1+ s-tot)))
           (/ (float t-idx) (float (1+ t-tot)))
           idx)
          (setq idx (1+ idx)))))))

(defun dbear-erd-layout--route-edge (edge &optional source-frac target-frac edge-idx)
  "Calculate orthogonal route for a single EDGE.
Updates the edge's points slot based on current source/target positions.
Optional SOURCE-FRAC and TARGET-FRAC (0.0..1.0, default 0.5) stagger port positions.
Optional EDGE-IDX offsets parallel midpoint channels."
  (let* ((source (dbear-erd-edge-source edge))
         (target (dbear-erd-edge-target edge))
         (source-x (dbear-erd-node-x source))
         (source-y (dbear-erd-node-y source))
         (source-w (dbear-erd-node-width source))
         (source-h (dbear-erd-node-height source))
         (target-x (dbear-erd-node-x target))
         (target-y (dbear-erd-node-y target))
         (target-w (dbear-erd-node-width target))
         (target-h (dbear-erd-node-height target))
         (sf (or source-frac 0.5))
         (tf (or target-frac 0.5))
         (idx (or edge-idx 0))
         (margin-y (min 18 (/ source-h 4)))
         (margin-ty (min 18 (/ target-h 4)))
         (margin-x (min 18 (/ source-w 4)))
         (margin-tx (min 18 (/ target-w 4)))
         (source-px (round (+ source-x margin-x (* sf (max 0 (- source-w (* 2 margin-x)))))))
         (source-py (round (+ source-y margin-y (* sf (max 0 (- source-h (* 2 margin-y)))))))
         (target-px (round (+ target-x margin-tx (* tf (max 0 (- target-w (* 2 margin-tx)))))))
         (target-py (round (+ target-y margin-ty (* tf (max 0 (- target-h (* 2 margin-ty))))))))
    (if (or (eq source target)
            (equal (dbear-erd-node-name source) (dbear-erd-node-name target)))
        ;; Clean right-side self-referencing loop outside the box
        (let* ((right-x (+ source-x source-w))
               (loop-x (+ right-x 36 (* (mod idx 3) 14)))
               (y1 (round (+ source-y (max 24 (* 0.30 source-h)))))
               (y2 (round (+ source-y (min (- source-h 12) (max (+ y1 20) (* 0.72 source-h)))))))
          (setf (dbear-erd-edge-points edge)
                (list (cons right-x y1)
                      (cons loop-x y1)
                      (cons loop-x y2)
                      (cons right-x y2))))
      ;; Determine which sides to connect based on relative positions
      (let (sx sy tx ty horizontal-first)
        (cond
         ;; Target is to the right of source
         ((> target-x (+ source-x source-w))
          (setq sx (+ source-x source-w)
                sy source-py
                tx target-x
                ty target-py
                horizontal-first t))
         ;; Target is to the left of source
         ((< (+ target-x target-w) source-x)
          (setq sx source-x
                sy source-py
                tx (+ target-x target-w)
                ty target-py
                horizontal-first t))
         ;; Target is below source (overlapping horizontally)
         ((> target-y (+ source-y source-h))
          (setq sx source-px
                sy (+ source-y source-h)
                tx target-px
                ty target-y
                horizontal-first nil))
         ;; Target is above source (overlapping horizontally)
         ((< (+ target-y target-h) source-y)
          (setq sx source-px
                sy source-y
                tx target-px
                ty (+ target-y target-h)
                horizontal-first nil))
         ;; Overlapping or same position - default to right-to-left
         (t
          (setq sx (+ source-x source-w)
                sy source-py
                tx target-x
                ty target-py
                horizontal-first t)))
        ;; Create orthogonal path with staggered midpoint channel
        (let* ((gap-x (abs (- tx sx)))
               (gap-y (abs (- ty sy)))
               (channel-off (* (- (mod idx 5) 2) 10))
               (mid-x (if (> gap-x 40)
                          (max (+ (min sx tx) 16)
                               (min (- (max sx tx) 16)
                                    (+ (/ (+ sx tx) 2) channel-off)))
                        (/ (+ sx tx) 2)))
               (mid-y (if (> gap-y 40)
                          (max (+ (min sy ty) 16)
                               (min (- (max sy ty) 16)
                                    (+ (/ (+ sy ty) 2) channel-off)))
                        (/ (+ sy ty) 2))))
          (if (or (= sx tx) (= sy ty))
              ;; Straight line (horizontal or vertical)
              (setf (dbear-erd-edge-points edge)
                    (list (cons sx sy) (cons tx ty)))
            ;; Orthogonal routing with bend
            (if horizontal-first
                ;; Horizontal first, then vertical
                (setf (dbear-erd-edge-points edge)
                      (list (cons sx sy)
                            (cons mid-x sy)
                            (cons mid-x ty)
                            (cons tx ty)))
              ;; Vertical first, then horizontal
              (setf (dbear-erd-edge-points edge)
                    (list (cons sx sy)
                          (cons sx mid-y)
                          (cons tx mid-y)
                          (cons tx ty))))))))))

;;; Helper Functions

(defun dbear-erd-layout--compute-distance-x (nodes)
  "Compute horizontal distance based on edge count in NODES."
  (let ((max-edges 0)
        (distance dbear-erd-layout-distance-x))
    (dolist (node nodes)
      (setq max-edges (+ max-edges
                        (length (dbear-erd-node-incoming node))
                        (length (dbear-erd-node-outgoing node)))))
    (when (> max-edges 0)
      (setq distance (+ distance
                       (* max-edges dbear-erd-layout-distance-per-edge-x))))
    distance))

(defun dbear-erd-layout--compute-distance-y (node)
  "Compute vertical distance based on edge count for NODE."
  (let ((edge-count (+ (length (dbear-erd-node-outgoing node))
                      (length (dbear-erd-node-incoming node)))))
    (max dbear-erd-layout-distance-y
         (* edge-count dbear-erd-layout-distance-per-edge-y))))

(defun dbear-erd-layout--compute-height-map (nodes-by-levels)
  "Compute total height for each level in NODES-BY-LEVELS."
  (let ((height-map (make-hash-table :test 'eq)))
    (dolist (level-entry nodes-by-levels)
      (let ((level (car level-entry))
            (nodes (cdr level-entry))
            (height 0))
        (dolist (node nodes)
          (setq height (+ height
                         (dbear-erd-node-height node)
                         dbear-erd-layout-distance-y)))
        (puthash level height height-map)))
    height-map))

(defun dbear-erd-layout--find-bottom-position (nodes-by-levels)
  "Find the bottom Y position of the main graph."
  (if (null nodes-by-levels)
      dbear-erd-layout-offset-top
    (let ((height-map (dbear-erd-layout--compute-height-map nodes-by-levels)))
      (+ dbear-erd-layout-offset-top
         dbear-erd-layout-distance-y
         (apply #'max (cons 0 (dbear-erd-layout--hash-table-values height-map)))))))

(defun dbear-erd-layout--get-islands-height (islands)
  "Calculate total height of ISLANDS section."
  (if (null islands)
      0
    (let ((position-y 0)
          (offset-y 0)
          (col-count 0))
      (dolist (node islands)
        (dolist (edge (dbear-erd-node-outgoing node))
          (let ((target (dbear-erd-edge-target edge)))
            (setq offset-y (max offset-y
                               (dbear-erd-node-height node)
                               (if target (dbear-erd-node-height target) 0)))))
        
        (setq col-count (1+ col-count))
        (when (zerop (mod col-count dbear-erd-layout-island-column-max))
          (setq position-y (+ position-y offset-y
                             (/ dbear-erd-layout-distance-y 2)))
          (setq offset-y 0)))
      
      (when (> offset-y 0)
        (setq offset-y (+ offset-y dbear-erd-layout-distance-y)))
      
      (+ position-y offset-y))))

;;; Utility Functions

(defun dbear-erd-layout-get-bounds (graph)
  "Get bounding box for GRAPH as plist (:x :y :width :height)."
  (let ((min-x most-positive-fixnum)
        (min-y most-positive-fixnum)
        (max-x 0)
        (max-y 0))
    (dolist (node (dbear-erd-graph-nodes graph))
      (let ((x (dbear-erd-node-x node))
            (y (dbear-erd-node-y node))
            (w (dbear-erd-node-width node))
            (h (dbear-erd-node-height node)))
        (when (< x min-x) (setq min-x x))
        (when (< y min-y) (setq min-y y))
        (when (> (+ x w) max-x) (setq max-x (+ x w)))
        (when (> (+ y h) max-y) (setq max-y (+ y h)))))
    
    (if (= min-x most-positive-fixnum)
        (list :x 0 :y 0 :width 100 :height 100)
      (list :x min-x
            :y min-y
            :width (- max-x min-x)
            :height (- max-y min-y)))))

(defun dbear-erd-graph-get-node (graph name)
  "Get node by NAME from GRAPH."
  (gethash name (dbear-erd-graph-node-map graph)))

(provide 'dbear-erd-layout)
;;; dbear-erd-layout.el ends here
