;;; dbear-erd.el --- Interactive ERD diagram viewer for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2025

;; Author: DBear Team
;; Keywords: database, erd, diagram

;; This file is part of DBear.

;; This program is free software; you can redistribute it and/or modify
;; it under the terms of the GNU General Public License as published by
;; the Free Software Foundation, either version 3 of the License, or
;; (at your option) any later version.

;;; Commentary:

;; This module provides an interactive ERD (Entity-Relationship Diagram)
;; viewer for DBear. It displays database schemas as visual diagrams
;; with support for:
;;
;; - Pan and zoom navigation
;; - Click-to-select entities
;; - Keyboard navigation between entities
;; - Context menus for entity actions
;; - Export to SVG/PNG
;;
;; Usage:
;;   M-x dbear-erd-show    ; Show ERD for current connection
;;   M-x dbear-erd-demo    ; Show demo ERD with sample data

;;; Code:

(require 'cl-lib)
(require 'svg)
(require 'dbear-erd-layout)
(require 'dbear-erd-render)

(declare-function dbear-core-metadata "dbear-core")
(declare-function dbear-core-quote-identifier "dbear-core" (ident &optional driver))
(declare-function dbear-connect-list-active "dbear-connect")
(declare-function dbear-async-barrier-create "dbear-async")
(declare-function dbear-async-barrier-cb "dbear-async" (barrier key))
(declare-function dbear-async-barrier-err "dbear-async" (barrier key))
(declare-function dbear-async-barrier-report-errors "dbear-async" (errors &optional context))
(declare-function dbear-query-execute-sql "dbear-query" (conn-id sql))

;;; Customization

(defgroup dbear-erd nil
  "ERD diagram viewer settings."
  :group 'dbear)

(defcustom dbear-erd-zoom-step 0.1
  "Zoom increment/decrement step."
  :type 'number
  :group 'dbear-erd)

(defcustom dbear-erd-pan-step 50
  "Pan distance in pixels."
  :type 'number
  :group 'dbear-erd)

(defcustom dbear-erd-default-zoom 1.0
  "Default zoom level."
  :type 'number
  :group 'dbear-erd)

(defcustom dbear-erd-min-zoom 0.25
  "Minimum zoom level."
  :type 'number
  :group 'dbear-erd)

(defcustom dbear-erd-max-zoom 4.0
  "Maximum zoom level."
  :type 'number
  :group 'dbear-erd)

(defcustom dbear-erd-prefer-ascii t
  "If non-nil, prefer aligned text/ASCII rendering even when GUI is available.
Press `a' in `dbear-erd-mode' to toggle between text and SVG modes."
  :type 'boolean
  :group 'dbear-erd)

;;; Faces for ASCII mode

(defface dbear-erd-table-name
  '((t :weight bold))
  "Face for table names in ERD ASCII mode."
  :group 'dbear-erd)

(defface dbear-erd-pk-field
  '((((class color) (background light)) :foreground "goldenrod4")
    (((class color) (background dark)) :foreground "gold"))
  "Face for primary key fields in ERD ASCII mode."
  :group 'dbear-erd)

(defface dbear-erd-fk-field
  '((((class color) (background light)) :foreground "blue4")
    (((class color) (background dark)) :foreground "dodger blue"))
  "Face for foreign key fields in ERD ASCII mode."
  :group 'dbear-erd)

(defface dbear-erd-field
  '((((class color) (background light)) :foreground "gray50")
    (((class color) (background dark)) :foreground "gray60"))
  "Face for regular fields in ERD ASCII mode."
  :group 'dbear-erd)

(defface dbear-erd-border
  '((t :foreground "gray40"))
  "Face for box borders in ERD ASCII mode."
  :group 'dbear-erd)

(defface dbear-erd-selected
  '((((class color) (background light)) :foreground "dark orange" :weight bold)
    (((class color) (background dark)) :foreground "orange" :weight bold))
  "Face for selected entity in ERD ASCII mode."
  :group 'dbear-erd)

(defface dbear-erd-edge
  '((t :foreground "gray50"))
  "Face for relationship edges in ERD ASCII mode."
  :group 'dbear-erd)

;;; Buffer-local Variables

(defvar-local dbear-erd--graph nil
  "Current ERD graph object.")

(defvar-local dbear-erd--entities nil
  "Original entity data.")

(defvar-local dbear-erd--associations nil
  "Original association data.")

(defvar-local dbear-erd--zoom 1.0
  "Current zoom level.")

(defvar-local dbear-erd--pan-x 0
  "Current horizontal pan offset.")

(defvar-local dbear-erd--pan-y 0
  "Current vertical pan offset.")

(defvar-local dbear-erd--selected-entity nil
  "Currently selected entity name.")

(defvar-local dbear-erd--connection-id nil
  "Database connection ID for this ERD.")

(defvar-local dbear-erd--schema-name nil
  "Schema name for this ERD.")

(defvar-local dbear-erd--drag-start nil
  "Mouse drag start position for panning.")

(defvar-local dbear-erd--drag-pan-start nil
  "Pan position at drag start for smooth dragging.")

(defvar-local dbear-erd--selected-edge nil
  "Currently selected edge/relationship.")

(defvar-local dbear-erd--window-size nil
  "Cached window size for resize detection.")

(defvar-local dbear-erd--cached-svg nil
  "Cached SVG for fast redraw during drag operations.")

(defvar-local dbear-erd--render-offset-x 0
  "X offset applied during rendering (for coordinate conversion).")

(defvar-local dbear-erd--render-offset-y 0
  "Y offset applied during rendering (for coordinate conversion).")

(defvar-local dbear-erd--ascii-mode nil
  "If non-nil, render in ASCII mode instead of SVG.")

(defvar-local dbear-erd--resize-timer nil
  "Timer for debouncing window resize events.")

;;; Mode Definition

(defvar dbear-erd-mode-map
  (let ((map (make-sparse-keymap)))
    ;; Zoom
    (define-key map (kbd "+") #'dbear-erd-zoom-in)
    (define-key map (kbd "=") #'dbear-erd-zoom-in)
    (define-key map (kbd "-") #'dbear-erd-zoom-out)
    (define-key map (kbd "0") #'dbear-erd-zoom-reset)
    (define-key map (kbd "f") #'dbear-erd-zoom-fit)
    
    ;; Pan
    (define-key map (kbd "h") #'dbear-erd-pan-left)
    (define-key map (kbd "l") #'dbear-erd-pan-right)
    (define-key map (kbd "j") #'dbear-erd-pan-down)
    (define-key map (kbd "k") #'dbear-erd-pan-up)
    (define-key map (kbd "<left>") #'dbear-erd-pan-left)
    (define-key map (kbd "<right>") #'dbear-erd-pan-right)
    (define-key map (kbd "<down>") #'dbear-erd-pan-down)
    (define-key map (kbd "<up>") #'dbear-erd-pan-up)
    (define-key map (kbd "c") #'dbear-erd-center)
    
    ;; Navigation - entities
    (define-key map (kbd "n") #'dbear-erd-next-entity)
    (define-key map (kbd "p") #'dbear-erd-prev-entity)
    (define-key map (kbd "TAB") #'dbear-erd-next-entity)
    (define-key map (kbd "<backtab>") #'dbear-erd-prev-entity)
    (define-key map (kbd "RET") #'dbear-erd-select-entity)
    (define-key map (kbd "N") #'dbear-erd-filter-neighborhood)
    (define-key map (kbd "S") #'dbear-erd-save-layout)
    (define-key map (kbd "L") #'dbear-erd-load-layout)
    (define-key map (kbd "m") #'dbear-menu)
    (define-key map (kbd "SPC") #'dbear-erd-show-entity-info)
    ;; Navigation - edges/relationships
    (define-key map (kbd "N") #'dbear-erd-next-edge)
    (define-key map (kbd "P") #'dbear-erd-prev-edge)
    (define-key map (kbd "ESC") #'dbear-erd-clear-selection)
    
    ;; Actions
    (define-key map (kbd "g") #'dbear-erd-refresh)
    (define-key map (kbd "R") #'dbear-erd-reset-layout)
    (define-key map (kbd "a") #'dbear-erd-toggle-ascii)
    (define-key map (kbd "e") #'dbear-erd-export)
    (define-key map (kbd "t") #'dbear-erd-toggle-theme)
    (define-key map (kbd "M") #'dbear-erd-toggle-notation)
    (define-key map (kbd "s") #'dbear-erd-toggle-shadow)
    (define-key map (kbd "?") #'dbear-erd-help)
    (define-key map (kbd "q") #'quit-window)
    
    ;; Mouse
    (define-key map [mouse-1] #'dbear-erd-mouse-click)
    (define-key map [double-mouse-1] #'dbear-erd-mouse-double-click)
    (define-key map [down-mouse-1] #'dbear-erd-mouse-drag-start)
    (define-key map [drag-mouse-1] #'dbear-erd-mouse-drag)
    (define-key map [up-mouse-1] #'dbear-erd-mouse-drag-end)
    ;; Scroll = Pan (up/down)
    (define-key map [mouse-4] #'dbear-erd-scroll-up)
    (define-key map [mouse-5] #'dbear-erd-scroll-down)
    (define-key map [wheel-up] #'dbear-erd-scroll-up)
    (define-key map [wheel-down] #'dbear-erd-scroll-down)
    ;; Ctrl+Scroll = Zoom
    (define-key map [C-mouse-4] #'dbear-erd-zoom-in)
    (define-key map [C-mouse-5] #'dbear-erd-zoom-out)
    (define-key map [C-wheel-up] #'dbear-erd-zoom-in)
    (define-key map [C-wheel-down] #'dbear-erd-zoom-out)
    ;; Shift+Scroll = Pan left/right
    (define-key map [S-mouse-4] #'dbear-erd-scroll-left)
    (define-key map [S-mouse-5] #'dbear-erd-scroll-right)
    (define-key map [S-wheel-up] #'dbear-erd-scroll-left)
    (define-key map [S-wheel-down] #'dbear-erd-scroll-right)
    ;; Context menu
    (define-key map [mouse-3] #'dbear-erd-context-menu)
    
    map)
  "Keymap for `dbear-erd-mode'.")

(define-derived-mode dbear-erd-mode special-mode "DBear-ERD"
  "Major mode for viewing ERD diagrams.

\\{dbear-erd-mode-map}"
  :group 'dbear-erd
  (setq-local revert-buffer-function #'dbear-erd--revert)
  (setq-local cursor-type nil)
  (setq-local truncate-lines t)
  (setq-local buffer-read-only t)
  (setq-local dbear-erd--zoom dbear-erd-default-zoom)
  (setq-local dbear-erd--pan-x 0)
  (setq-local dbear-erd--pan-y 0)
  (setq-local dbear-erd--selected-edge nil)
  ;; Use ASCII mode if GUI or SVG image support is unavailable or user prefers it
  (setq-local dbear-erd--ascii-mode
              (or dbear-erd-prefer-ascii
                  (not (display-graphic-p))
                  (not (image-type-available-p 'svg))))
  ;; Window resize handler - use window-state-change-hook for better tracking
  (add-hook 'window-state-change-hook #'dbear-erd--on-window-state-change nil t))

;;; Core Functions

(defun dbear-erd-show (entities associations &optional connection-id schema-name)
  "Show ERD diagram for ENTITIES and ASSOCIATIONS.
Optional CONNECTION-ID and SCHEMA-NAME for context."
  (let ((buf (get-buffer-create "*DBear ERD*")))
    (with-current-buffer buf
      (dbear-erd-mode)
      (setq dbear-erd--entities entities
            dbear-erd--associations associations
            dbear-erd--connection-id connection-id
            dbear-erd--schema-name schema-name)
      (dbear-erd--render)
      (when (and schema-name (file-exists-p (dbear-erd--layout-file schema-name)))
        (dbear-erd-load-layout schema-name)))
    (require 'dbear-layout)
    (dbear-layout-pop-to-buffer buf 'main connection-id)))

(defun dbear-erd--render (&optional rebuild-layout)
  "Render the ERD diagram in current buffer.
If REBUILD-LAYOUT is non-nil, rebuild graph and recalculate layout.
Otherwise, reuse existing graph layout (faster for selection changes)."
  (let ((inhibit-read-only t))
    (erase-buffer)
    ;; Build and layout graph only if needed
    (when (or rebuild-layout (null dbear-erd--graph))
      (setq dbear-erd--graph 
            (dbear-erd-graph-build dbear-erd--entities dbear-erd--associations))
      (dbear-erd-layout-graph dbear-erd--graph)
      (when (and (null dbear-erd--pinned-positions)
                 (boundp 'dbear-erd--connection-id)
                 dbear-erd--connection-id)
        (ignore-errors (dbear-erd-load-pinned-positions)))
      (dbear-erd-apply-pinned-positions dbear-erd--graph))
    
    ;; Insert header
    (dbear-erd--insert-header)
    
    ;; Render based on mode
    (if dbear-erd--ascii-mode
        (dbear-erd--insert-ascii)
      (dbear-erd--insert-svg))
    
    (goto-char (point-min))
    ;; Force display update for image changes
    (redisplay t)))

(defun dbear-erd--insert-header ()
  "Insert the ERD header with status info."
  (insert (propertize 
           (format " ERD: %s%s  [%s]  [%d entities, %d relations]\n"
                   (or dbear-erd--schema-name "Diagram")
                   (cond
                    (dbear-erd--selected-entity
                     (format " - Selected: %s" dbear-erd--selected-entity))
                    (dbear-erd--selected-edge
                     (format " - Relation: %s → %s"
                             (dbear-erd-node-name (dbear-erd-edge-source dbear-erd--selected-edge))
                             (dbear-erd-node-name (dbear-erd-edge-target dbear-erd--selected-edge))))
                    (t ""))
                   (if dbear-erd--ascii-mode "ASCII" (format "Zoom: %.0f%%" (* dbear-erd--zoom 100)))
                   (length (dbear-erd-graph-nodes dbear-erd--graph))
                   (length (dbear-erd-graph-edges dbear-erd--graph)))
           'face '(:weight bold :height 1.1)))
  (insert (propertize 
           (if dbear-erd--ascii-mode
               " [n/p] navigate  [a] GUI mode  [R] reset layout  [?] help\n"
             " [+/-] zoom  [hjkl] pan  [n/p] navigate  [a] ASCII  [R] reset  [?] help\n")
           'face 'font-lock-comment-face)))

(defun dbear-erd--insert-svg (&optional use-cache)
  "Render and insert the SVG image, sized to fit window.
If USE-CACHE is non-nil and cached SVG exists, reuse it (for pan-only updates)."
  ;; Calculate render offset (same as in dbear-erd-render-graph)
  (let* ((bounds (dbear-erd-layout-get-bounds dbear-erd--graph))
         (offset-x (- dbear-erd-render-padding (plist-get bounds :x)))
         (offset-y (- dbear-erd-render-padding (plist-get bounds :y))))
    ;; Store offsets for coordinate conversion
    (setq dbear-erd--render-offset-x offset-x
          dbear-erd--render-offset-y offset-y))
  ;; Render SVG (or use cache)
  (let* ((svg (if (and use-cache dbear-erd--cached-svg)
                  (copy-tree dbear-erd--cached-svg t)
                (let ((new-svg (dbear-erd-render-graph dbear-erd--graph
                                                       :selected-entity dbear-erd--selected-entity
                                                       :selected-edge dbear-erd--selected-edge)))
                  (setq dbear-erd--cached-svg (copy-tree new-svg t))
                  new-svg)))
         ;; Get window dimensions
         (win-width (window-body-width nil t))
         (win-height (- (window-body-height nil t) 40)))  ; Reserve space for header
    ;; Resize SVG to fit window
    (dom-set-attribute svg 'width (number-to-string win-width))
    (dom-set-attribute svg 'height (number-to-string win-height))
    ;; Apply pan transformation via viewBox
    (dbear-erd--apply-transform svg win-width win-height)
    ;; Insert image when SVG display is supported
    (if (image-type-available-p 'svg)
        (let ((image (svg-image svg)))
          (insert-image image "[ERD Diagram]")
          (put-text-property (1- (point)) (point) 'dbear-erd-image t))
      (insert "[ERD Diagram (SVG unavailable)]\n"))))

(defun dbear-erd--apply-transform (svg win-width win-height)
  "Apply zoom and pan transformations to SVG.
WIN-WIDTH and WIN-HEIGHT are the target display dimensions."
  ;; viewBox controls what portion of the diagram is visible
  ;; Format: min-x min-y width height
  (let ((view-width (round (/ win-width dbear-erd--zoom)))
        (view-height (round (/ win-height dbear-erd--zoom))))
    (dom-set-attribute svg 'viewBox 
                       (format "%d %d %d %d"
                               dbear-erd--pan-x
                               dbear-erd--pan-y
                               view-width
                               view-height))))

;;; ASCII Rendering - Grid-based with box-drawing characters

;; Scale factors: pixel coordinates -> character coordinates
(defvar dbear-erd--ascii-scale-x 6
  "Pixels per character horizontally.")
(defvar dbear-erd--ascii-scale-y 12
  "Pixels per character vertically.")

;; Grid storage for coordinate-based interaction
(defvar-local dbear-erd--ascii-grid nil
  "2D grid of characters for ASCII rendering.")
(defvar-local dbear-erd--ascii-grid-width 0
  "Width of ASCII grid.")
(defvar-local dbear-erd--ascii-grid-height 0
  "Height of ASCII grid.")
(defvar-local dbear-erd--ascii-node-regions nil
  "Alist of (node-name . (x1 y1 x2 y2)) for click detection.")
(defvar-local dbear-erd--ascii-edge-regions nil
  "List of (edge . ((x . y) ...)) for click detection.")
(defvar-local dbear-erd--ascii-start-line 1
  "Line number where ASCII grid starts in buffer.")
(defvar-local dbear-erd--ascii-node-char-bounds nil
  "Hash table: node-name -> (cx cy cw ch) in character coordinates.")

(defun dbear-erd--insert-ascii ()
  "Render ERD as ASCII art using grid-based layout."
  (insert "\n")
  (if (null dbear-erd--graph)
      (insert "No graph data available.\n")
    (let* ((nodes (dbear-erd-graph-nodes dbear-erd--graph))
           (edges (dbear-erd-graph-edges dbear-erd--graph)))
      ;; Reset state
      (setq dbear-erd--ascii-node-regions nil
            dbear-erd--ascii-edge-regions nil
            dbear-erd--ascii-node-char-bounds (make-hash-table :test 'equal))
      ;; First pass: calculate character bounds for each node
      (dolist (node nodes)
        (dbear-erd--ascii-calc-node-bounds node))
      ;; Resolve any box overlaps with clean routing gutters
      (dbear-erd--ascii-resolve-overlaps nodes)
      ;; Calculate grid dimensions from character bounds
      (let* ((bounds (dbear-erd--ascii-calc-grid-bounds))
             (grid-width (+ (nth 0 bounds) 5))
             (grid-height (+ (nth 1 bounds) 3))
             (grid (make-vector grid-height nil)))
        ;; Initialize grid with spaces
        (dotimes (y grid-height)
          (aset grid y (make-vector grid-width ?\s)))
        ;; Store grid info
        (setq dbear-erd--ascii-grid grid
              dbear-erd--ascii-grid-width grid-width
              dbear-erd--ascii-grid-height grid-height)
        ;; Draw edges first (so nodes draw over them)
        ;; Draw non-highlighted edges first, then highlighted edges on top
        (let ((edge-index 0)
              (highlighted-edges nil)
              (normal-edges nil))
          ;; Separate edges into highlighted and normal
          (dolist (edge edges)
            (let* ((source-name (dbear-erd-node-name (dbear-erd-edge-source edge)))
                   (target-name (dbear-erd-node-name (dbear-erd-edge-target edge)))
                   (is-highlighted (or (eq edge dbear-erd--selected-edge)
                                       (and dbear-erd--selected-entity
                                            (or (equal source-name dbear-erd--selected-entity)
                                                (equal target-name dbear-erd--selected-entity))))))
              (if is-highlighted
                  (push (cons edge edge-index) highlighted-edges)
                (push (cons edge edge-index) normal-edges)))
            (cl-incf edge-index))
          ;; Draw normal edges first
          (dolist (edge-pair (nreverse normal-edges))
            (dbear-erd--ascii-draw-edge-v2 grid (car edge-pair) (cdr edge-pair)))
          ;; Draw highlighted edges last (on top)
          (dolist (edge-pair (nreverse highlighted-edges))
            (dbear-erd--ascii-draw-edge-v2 grid (car edge-pair) (cdr edge-pair))))
        ;; Draw nodes (will overwrite edge lines inside boxes)
        (dolist (node nodes)
          (dbear-erd--ascii-draw-node-v2 grid node))
        ;; Output grid to buffer
        (dbear-erd--ascii-output-grid grid)))))

(defun dbear-erd--ascii-calc-node-bounds (node)
  "Calculate and store character bounds for NODE."
  (let* ((name (dbear-erd-node-name node))
         (data (dbear-erd-node-data node))
         (attrs (plist-get data :attributes))
         ;; Calculate box width based on visual display width - include full data type
         (name-width (+ 4 (string-width name)))
         (max-attr-width (apply #'max 0
                                (mapcar (lambda (a)
                                          (+ 4  ; icon + spaces + colon
                                             (string-width (or (plist-get a :name) ""))
                                             (string-width (or (plist-get a :dataType) ""))))
                                        attrs)))
         (box-width (+ 2 (max 28 (max name-width max-attr-width))))  ; +2 for borders
         ;; Height: top + name + separator + attrs + bottom
         (box-height (+ 4 (length attrs)))
         ;; Convert pixel position to character position (ensure integers)
         (cx (max 1 (truncate (dbear-erd-node-x node) dbear-erd--ascii-scale-x)))
         (cy (max 1 (truncate (dbear-erd-node-y node) dbear-erd--ascii-scale-y))))
    ;; Store bounds
    (puthash name (list cx cy box-width box-height) dbear-erd--ascii-node-char-bounds)))

(defun dbear-erd--ascii-resolve-overlaps (nodes)
  "Push apart any overlapping ASCII boxes in `dbear-erd--ascii-node-char-bounds'
so entity boxes never collide and edges have clean gutters."
  (let* ((min-h-gap 8)
         (min-v-gap 4)
         (sorted (sort (copy-sequence nodes)
                       (lambda (a b)
                         (let ((ba (gethash (dbear-erd-node-name a) dbear-erd--ascii-node-char-bounds))
                               (bb (gethash (dbear-erd-node-name b) dbear-erd--ascii-node-char-bounds)))
                           (if (= (nth 1 ba) (nth 1 bb))
                               (< (nth 0 ba) (nth 0 bb))
                             (< (nth 1 ba) (nth 1 bb)))))))
         (placed nil))
    (dolist (node sorted)
      (let* ((name (dbear-erd-node-name node))
             (b (copy-sequence (gethash name dbear-erd--ascii-node-char-bounds)))
             (cx (nth 0 b))
             (cy (nth 1 b))
             (bw (nth 2 b))
             (bh (nth 3 b))
             (changed t)
             (guard 0))
        (while (and changed (< guard 50))
          (setq changed nil
                guard (1+ guard))
          (dolist (pb placed)
            (cl-destructuring-bind (px py pw ph) pb
              (let ((ov-x (and (< cx (+ px pw min-h-gap))
                               (> (+ cx bw min-h-gap) px)))
                    (ov-y (and (< cy (+ py ph min-v-gap))
                               (> (+ cy bh min-v-gap) py))))
                (when (and ov-x ov-y)
                  ;; Prefer shifting horizontally if same row band, else vertically
                  (if (< (abs (- cy py)) (max 2 (/ (min bh ph) 2)))
                      (setq cx (+ px pw min-h-gap))
                    (setq cy (+ py ph min-v-gap)))
                  (setq changed t))))))
        (let ((final (list cx cy bw bh)))
          (puthash name final dbear-erd--ascii-node-char-bounds)
          (push final placed))))))

(defun dbear-erd--ascii-calc-grid-bounds ()
  "Calculate required grid dimensions. Returns (width height)."
  (let ((max-x 0) (max-y 0))
    (maphash (lambda (_name bounds)
               (let ((cx (nth 0 bounds))
                     (cy (nth 1 bounds))
                     (cw (nth 2 bounds))
                     (ch (nth 3 bounds)))
                 (setq max-x (max max-x (+ cx cw))
                       max-y (max max-y (+ cy ch)))))
             dbear-erd--ascii-node-char-bounds)
    (list max-x max-y)))

(defun dbear-erd--ascii-draw-node-v2 (grid node)
  "Draw NODE onto GRID using pre-calculated character bounds."
  (let* ((name (dbear-erd-node-name node))
         (data (dbear-erd-node-data node))
         (attrs (plist-get data :attributes))
         (is-selected (equal name dbear-erd--selected-entity))
         (bounds (gethash name dbear-erd--ascii-node-char-bounds))
         (cx (nth 0 bounds))
         (cy (nth 1 bounds))
         (box-width (nth 2 bounds))
         (box-height (nth 3 bounds))
         ;; Box drawing chars
         (tl (if is-selected ?╔ ?┌))
         (tr (if is-selected ?╗ ?┐))
         (bl (if is-selected ?╚ ?└))
         (br (if is-selected ?╝ ?┘))
         (hz (if is-selected ?═ ?─))
         (vt (if is-selected ?║ ?│))
         (sep-l (if is-selected ?╠ ?├))
         (sep-r (if is-selected ?╣ ?┤)))
    ;; Store region for click detection
    (push (list name cx cy (+ cx box-width -1) (+ cy box-height -1))
          dbear-erd--ascii-node-regions)
    ;; Draw top border
    (dbear-erd--ascii-set-char grid cx cy tl)
    (dotimes (i (- box-width 2))
      (dbear-erd--ascii-set-char grid (+ cx 1 i) cy hz))
    (dbear-erd--ascii-set-char grid (+ cx box-width -1) cy tr)
    ;; Draw entity name row
    (let ((name-y (1+ cy))
          (padded-name (dbear-erd--ascii-center name (- box-width 2))))
      (dbear-erd--ascii-set-char grid cx name-y vt)
      (dotimes (i (min (- box-width 2) (length padded-name)))
        (dbear-erd--ascii-set-char grid (+ cx 1 i) name-y (aref padded-name i)))
      (dbear-erd--ascii-set-char grid (+ cx box-width -1) name-y vt))
    ;; Draw separator
    (let ((sep-y (+ cy 2)))
      (dbear-erd--ascii-set-char grid cx sep-y sep-l)
      (dotimes (i (- box-width 2))
        (dbear-erd--ascii-set-char grid (+ cx 1 i) sep-y hz))
      (dbear-erd--ascii-set-char grid (+ cx box-width -1) sep-y sep-r))
    ;; Draw attributes
    (let ((attr-y (+ cy 3))
          (inner-width (- box-width 2)))
      (dolist (attr attrs)
        (when (< attr-y (+ cy box-height -1))
          (let* ((attr-name (plist-get attr :name))
                 (attr-type (or (plist-get attr :dataType) ""))
                 (is-pk (plist-get attr :isPrimaryKey))
                 (is-fk (plist-get attr :isForeignKey))
                 (icon (cond (is-pk "*") (is-fk "+") (t " ")))
                 (line (format " %s %s: %s" icon attr-name attr-type))
                 (padded (dbear-erd--ascii-pad-right line inner-width)))
            (dbear-erd--ascii-set-char grid cx attr-y vt)
            (dotimes (i (min inner-width (length padded)))
              (dbear-erd--ascii-set-char grid (+ cx 1 i) attr-y (aref padded i)))
            (dbear-erd--ascii-set-char grid (+ cx box-width -1) attr-y vt)
            (cl-incf attr-y)))))
    ;; Draw bottom border
    (let ((bot-y (+ cy box-height -1)))
      (dbear-erd--ascii-set-char grid cx bot-y bl)
      (dotimes (i (- box-width 2))
        (dbear-erd--ascii-set-char grid (+ cx 1 i) bot-y hz))
      (dbear-erd--ascii-set-char grid (+ cx box-width -1) bot-y br))))

(defun dbear-erd--ascii-point-in-node-p (x y)
  "Return non-nil if grid cell (X, Y) lies inside any rendered entity box."
  (let ((hit nil))
    (when (hash-table-p dbear-erd--ascii-node-char-bounds)
      (maphash (lambda (_name bounds)
                 (unless hit
                   (let ((nx (nth 0 bounds))
                         (ny (nth 1 bounds))
                         (nw (nth 2 bounds))
                         (nh (nth 3 bounds)))
                     (when (and (>= x nx) (< x (+ nx nw))
                                (>= y ny) (< y (+ ny nh)))
                       (setq hit t)))))
               dbear-erd--ascii-node-char-bounds))
    hit))

(defun dbear-erd--ascii-safe-set-edge-char (grid x y char)
  "Set edge CHAR on GRID at (X, Y) unless it would overwrite an entity box."
  (unless (dbear-erd--ascii-point-in-node-p x y)
    (dbear-erd--ascii-set-char grid x y char)))

(defun dbear-erd--ascii-corner-for-arms (horiz-arm vert-arm is-selected)
  "Return box-drawing corner connecting HORIZ-ARM (`left'|`right') and VERT-ARM (`up'|`down')."
  (pcase (cons horiz-arm vert-arm)
    ('(left  . down) (if is-selected ?┓ ?┐))
    ('(left  . up)   (if is-selected ?┛ ?┘))
    ('(right . down) (if is-selected ?┏ ?┌))
    ('(right . up)   (if is-selected ?┗ ?└))
    (_               (if is-selected ?╋ ?┼))))

(defun dbear-erd--ascii-draw-edge-v2 (grid edge &optional edge-index)
  "Draw EDGE onto GRID connecting source and target nodes.
EDGE-INDEX is used to offset the routing path to avoid overlaps."
  (let* ((source (dbear-erd-edge-source edge))
         (target (dbear-erd-edge-target edge))
         (source-name (dbear-erd-node-name source))
         (target-name (dbear-erd-node-name target))
         (source-bounds (gethash source-name dbear-erd--ascii-node-char-bounds))
         (target-bounds (gethash target-name dbear-erd--ascii-node-char-bounds))
         ;; Highlight if edge is selected OR connected to selected entity
         (is-selected (or (eq edge dbear-erd--selected-edge)
                          (and dbear-erd--selected-entity
                               (or (equal source-name dbear-erd--selected-entity)
                                   (equal target-name dbear-erd--selected-entity)))))
         (idx (or edge-index 0))
         (is-self-ref (equal source-name target-name))
         ;; Get cardinality from edge data
         (edge-data (dbear-erd-edge-data edge))
         (cardinality (or (plist-get edge-data :cardinality) "1:N")))
    (when (and source-bounds target-bounds)
      (let* ((sx (nth 0 source-bounds))
             (sy (nth 1 source-bounds))
             (sw (nth 2 source-bounds))
             (sh (nth 3 source-bounds))
             (tx (nth 0 target-bounds))
             (ty (nth 1 target-bounds))
             (tw (nth 2 target-bounds))
             (th (nth 3 target-bounds))
             (h-char (if is-selected ?━ ?─))
             (v-char (if is-selected ?┃ ?│))
             (edge-points nil))
        (if is-self-ref
            ;; Self-reference: draw loop on right side of box
            (let* ((loop-x (+ sx sw 2 (mod idx 3)))
                   (start-y (+ sy (min 2 (max 1 (/ sh 3)))))
                   (end-y (max (+ start-y 2) (+ sy sh -2)))
                   (corner-tr (if is-selected ?┓ ?┐))
                   (corner-br (if is-selected ?┛ ?┘)))
              (dbear-erd--ascii-draw-h-line grid (+ sx sw) (1- loop-x) start-y h-char is-selected)
              (dbear-erd--ascii-safe-set-edge-char grid loop-x start-y corner-tr)
              (when (> (- end-y start-y) 1)
                (dbear-erd--ascii-draw-v-line grid (1+ start-y) (1- end-y) loop-x v-char is-selected))
              (dbear-erd--ascii-safe-set-edge-char grid loop-x end-y corner-br)
              (when (> (- loop-x (+ sx sw)) 1)
                (dbear-erd--ascii-draw-h-line grid (+ sx sw 1) (1- loop-x) end-y h-char is-selected))
              (dbear-erd--ascii-safe-set-edge-char grid (+ sx sw) end-y ?◀)
              (push (cons (+ sx sw) start-y) edge-points)
              (push (cons loop-x start-y) edge-points)
              (push (cons loop-x end-y) edge-points)
              (push (cons (+ sx sw) end-y) edge-points))
          ;; Normal edge
          (let* ((conn (dbear-erd--ascii-calc-connection sx sy sw sh tx ty tw th idx))
                 (start-x (nth 0 conn))
                 (start-y (nth 1 conn))
                 (end-x (nth 2 conn))
                 (end-y (nth 3 conn))
                 (mid-x (truncate (+ start-x end-x) 2))
                 (arrow ?▶))
            (cond
             ;; Exact horizontal connection (same row)
             ((= start-y end-y)
              (let ((dx (if (> end-x start-x) 1 -1)))
                (when (> (abs (- end-x start-x)) 0)
                  (dbear-erd--ascii-draw-h-line grid start-x (- end-x dx) start-y h-char is-selected))
                (setq arrow (if (> end-x start-x) ?▶ ?◀))
                (push (cons start-x start-y) edge-points)
                (push (cons end-x end-y) edge-points)))
             ;; Exact vertical connection (same column)
             ((= start-x end-x)
              (let ((dy (if (> end-y start-y) 1 -1)))
                (when (> (abs (- end-y start-y)) 0)
                  (dbear-erd--ascii-draw-v-line grid start-y (- end-y dy) start-x v-char is-selected))
                (setq arrow (if (> end-y start-y) ?▼ ?▲))
                (push (cons start-x start-y) edge-points)
                (push (cons end-x end-y) edge-points)))
             ;; 1-column horizontal delta: clean L-path turning at (start-x, end-y)
             ((= (abs (- end-x start-x)) 1)
              (let ((dy (if (> end-y start-y) 1 -1)))
                (when (> (abs (- end-y start-y)) 1)
                  (dbear-erd--ascii-draw-v-line grid start-y (- end-y dy) start-x v-char is-selected))
                (let* ((h-arm (if (> end-x start-x) 'right 'left))
                       (v-arm (if (< start-y end-y) 'up 'down))
                       (corner (dbear-erd--ascii-corner-for-arms h-arm v-arm is-selected))
                       (existing (dbear-erd--ascii-get-char grid start-x end-y))
                       (merged (dbear-erd--ascii-merge-corner existing corner is-selected)))
                  (dbear-erd--ascii-safe-set-edge-char grid start-x end-y merged))
                (setq mid-x start-x
                      arrow (if (> end-x start-x) ?▶ ?◀))
                (push (cons start-x start-y) edge-points)
                (push (cons start-x end-y) edge-points)
                (push (cons end-x end-y) edge-points)))
             ;; General bidirectional Z-shaped orthogonal path (supports both L->R and R->L)
             (t
              (let* ((lo (1+ (min start-x end-x)))
                     (hi (1- (max start-x end-x)))
                     (raw-mid (+ (truncate (+ start-x end-x) 2)
                                 (if (> (- hi lo) 2) (- (mod idx 3) 1) 0)))
                     (clamped-mid (max lo (min hi raw-mid)))
                     (dx1 (if (< start-x clamped-mid) 1 -1))
                     (dx2 (if (< clamped-mid end-x) 1 -1))
                     (dy (if (< start-y end-y) 1 -1)))
                (setq mid-x clamped-mid)
                ;; First horizontal segment: start-x -> (mid-x - dx1)
                (when (> (abs (- clamped-mid start-x)) 0)
                  (dbear-erd--ascii-draw-h-line grid start-x (- clamped-mid dx1) start-y h-char is-selected))
                ;; First corner at (mid-x, start-y): horizontal arm toward start-x, vertical arm toward end-y
                (let* ((corner1 (dbear-erd--ascii-corner-for-arms
                                 (if (< start-x clamped-mid) 'left 'right)
                                 (if (> end-y start-y) 'down 'up)
                                 is-selected))
                       (existing1 (dbear-erd--ascii-get-char grid clamped-mid start-y))
                       (merged1 (dbear-erd--ascii-merge-corner existing1 corner1 is-selected)))
                  (dbear-erd--ascii-safe-set-edge-char grid clamped-mid start-y merged1))
                ;; Vertical segment at mid-x (covers 1-cell vertical bridge when abs(dy)==2 too!)
                (when (> (abs (- end-y start-y)) 1)
                  (dbear-erd--ascii-draw-v-line grid (+ start-y dy) (- end-y dy) clamped-mid v-char is-selected))
                ;; Second corner at (mid-x, end-y): horizontal arm toward end-x, vertical arm toward start-y
                (let* ((corner2 (dbear-erd--ascii-corner-for-arms
                                 (if (> end-x clamped-mid) 'right 'left)
                                 (if (< start-y end-y) 'up 'down)
                                 is-selected))
                       (existing2 (dbear-erd--ascii-get-char grid clamped-mid end-y))
                       (merged2 (dbear-erd--ascii-merge-corner existing2 corner2 is-selected)))
                  (dbear-erd--ascii-safe-set-edge-char grid clamped-mid end-y merged2))
                ;; Second horizontal segment: (mid-x + dx2) -> (end-x - dx2)
                (when (> (abs (- end-x clamped-mid)) 1)
                  (dbear-erd--ascii-draw-h-line grid (+ clamped-mid dx2) (- end-x dx2) end-y h-char is-selected))
                (setq arrow (if (> end-x clamped-mid) ?▶ ?◀))
                (push (cons start-x start-y) edge-points)
                (push (cons clamped-mid start-y) edge-points)
                (push (cons clamped-mid end-y) edge-points)
                (push (cons end-x end-y) edge-points))))
            ;; Draw arrow at exact end coordinate
            (dbear-erd--ascii-safe-set-edge-char grid end-x end-y arrow)
            ;; Draw cardinality and FK labels near source and target
            (dbear-erd--ascii-draw-edge-labels grid start-x start-y end-x end-y
                                                cardinality edge mid-x)))
        ;; Store edge points for click detection
        (push (cons edge (nreverse edge-points)) dbear-erd--ascii-edge-regions)))))

(defun dbear-erd--ascii-draw-edge-labels (grid start-x start-y end-x end-y cardinality edge mid-x)
  "Draw cardinality and FK labels on the edge.
CARDINALITY is the full string like \"1:N\".
EDGE is the edge object containing the FK label.
MID-X is the middle X coordinate for Z-shaped paths."
  (let* ((card-parts (split-string cardinality ":"))
         (source-card (or (car card-parts) "1"))
         (target-card (or (cadr card-parts) "N"))
         ;; Get FK label and shorten it
         (fk-label (dbear-erd-edge-label edge))
         (short-fk (dbear-erd--ascii-shorten-fk-label fk-label))
         ;; Determine edge direction
         (is-horizontal (< (abs (- start-y end-y)) 2))
         (is-vertical (< (abs (- start-x end-x)) 2)))
    (cond
     ;; Horizontal edge: labels above the line
     (is-horizontal
      (let ((label-y (1- start-y)))
        ;; Source cardinality (near start)
        (dbear-erd--ascii-draw-label grid (1+ start-x) label-y source-card)
        ;; FK label in the middle
        (when short-fk
          (let ((fk-x (+ start-x (/ (- end-x start-x (length short-fk)) 2))))
            (dbear-erd--ascii-draw-label grid fk-x label-y short-fk)))
        ;; Target cardinality (near end)
        (dbear-erd--ascii-draw-label grid (- end-x (length target-card) 1) label-y target-card)))
     ;; Vertical edge: labels to the side
     (is-vertical
      (let ((label-x (1+ start-x))
            (mid-y (/ (+ start-y end-y) 2)))
        ;; Source cardinality (near start)
        (dbear-erd--ascii-draw-label grid label-x (1+ start-y) source-card)
        ;; FK label in the middle
        (when short-fk
          (dbear-erd--ascii-draw-label grid label-x mid-y short-fk))
        ;; Target cardinality (near end)
        (dbear-erd--ascii-draw-label grid label-x (1- end-y) target-card)))
     ;; Z-shaped path
     (t
      ;; Source cardinality: above/below the first horizontal segment
      (let ((src-label-y (if (> end-y start-y) (1- start-y) (1+ start-y))))
        (dbear-erd--ascii-draw-label grid (1+ start-x) src-label-y source-card))
      ;; FK label near the vertical segment
      (when short-fk
        (let ((fk-y (/ (+ start-y end-y) 2)))
          (dbear-erd--ascii-draw-label grid (1+ mid-x) fk-y short-fk)))
      ;; Target cardinality: above/below the last horizontal segment
      (let ((tgt-label-y (if (> end-y start-y) (1+ end-y) (1- end-y))))
        (dbear-erd--ascii-draw-label grid (- end-x (length target-card) 1) tgt-label-y target-card))))))

(defun dbear-erd--ascii-shorten-fk-label (label)
  "Shorten FK LABEL for ASCII display.
Removes common prefixes like 'fk_' and truncates if too long."
  (when label
    (let* ((short (replace-regexp-in-string "^\\(fk_\\|FK_\\)" "" label))
           ;; Truncate to max 15 chars
           (max-len 15))
      (if (> (length short) max-len)
          (concat (substring short 0 (- max-len 2)) "..")
        short))))

(defun dbear-erd--ascii-draw-label (grid x y label)
  "Draw LABEL string at position (X, Y) on GRID.
Only draws if the position is within grid bounds and doesn't overwrite nodes."
  (when (and (>= y 0) (< y (length grid))
             (>= x 0))
    (let ((grid-width (length (aref grid 0))))
      (dotimes (i (length label))
        (let ((cx (+ x i)))
          (when (and (< cx grid-width)
                     ;; Only draw on empty space
                     (= (dbear-erd--ascii-get-char grid cx y) ?\s))
            (dbear-erd--ascii-set-char grid cx y (aref label i))))))))

(defun dbear-erd--ascii-merge-corner (existing new is-selected)
  "Merge EXISTING char with NEW corner char.
When IS-SELECTED is non-nil, use bold box-drawing characters.
Bold characters are never overwritten by non-bold characters."
  (let* ((bold-chars '(?━ ?┃ ?┏ ?┓ ?┗ ?┛ ?┣ ?┫ ?┳ ?┻ ?╋))
         (existing-is-bold (memq existing bold-chars))
         (cross (if (or is-selected existing-is-bold) ?╋ ?┼))
         ;; Convert corner to bold version if selected
         (new-char (if is-selected
                       (pcase new
                         (?┐ ?┓) (?┘ ?┛) (?┌ ?┏) (?└ ?┗)
                         (_ new))
                     new)))
    ;; If existing is bold and new is not selected, keep existing bold
    (if (and existing-is-bold (not is-selected))
        existing
      (cond
       ((or (null existing) (= existing ?\s)) new-char)
       ((= existing new-char) existing)
       ;; Already a cross - keep it (upgrade to bold if selected)
       ((memq existing '(?┼ ?╋)) (if (or is-selected existing-is-bold) ?╋ existing))
       ;; T-junction + anything = cross
       ((memq existing '(?├ ?┤ ?┬ ?┴ ?┣ ?┫ ?┳ ?┻)) cross)
       ;; Two different corners meeting - create cross
       ((and (memq existing '(?┐ ?┘ ?┌ ?└ ?┓ ?┛ ?┏ ?┗)) 
             (memq new '(?┐ ?┘ ?┌ ?└)))
        cross)
       ;; Corner + vertical line
       ((and (memq existing '(?│ ?┃)) (memq new '(?┐ ?┘))) (if is-selected ?┫ ?┤))
       ((and (memq existing '(?│ ?┃)) (memq new '(?┌ ?└))) (if is-selected ?┣ ?├))
       ((and (memq new '(?│ ?┃)) (memq existing '(?┐ ?┘ ?┓ ?┛))) (if is-selected ?┫ ?┤))
       ((and (memq new '(?│ ?┃)) (memq existing '(?┌ ?└ ?┏ ?┗))) (if is-selected ?┣ ?├))
       ;; Corner + horizontal line
       ((and (memq existing '(?─ ?━)) (memq new '(?┌ ?┐))) (if is-selected ?┳ ?┬))
       ((and (memq existing '(?─ ?━)) (memq new '(?└ ?┘))) (if is-selected ?┻ ?┴))
       ((and (memq new '(?─ ?━)) (memq existing '(?┌ ?┐ ?┏ ?┓))) (if is-selected ?┳ ?┬))
       ((and (memq new '(?─ ?━)) (memq existing '(?└ ?┘ ?┗ ?┛))) (if is-selected ?┻ ?┴))
       ;; Lines crossing
       ((and (memq existing '(?─ ?━)) (memq new '(?│ ?┃))) cross)
       ((and (memq existing '(?│ ?┃)) (memq new '(?─ ?━))) cross)
       (t new-char)))))

(defun dbear-erd--ascii-corner-char (prev-x prev-y next-x next-y is-selected)
  "Return corner character for turn at current position.
PREV-X,PREV-Y is where we came from, NEXT-X,NEXT-Y is where we're going."
  (let ((from-left (< prev-x next-x))   ; came from left side
        (from-right (> prev-x next-x))  ; came from right side
        (from-above (< prev-y next-y))  ; came from above
        (from-below (> prev-y next-y))  ; came from below
        (going-right (> next-x prev-x))
        (going-down (> next-y prev-y)))
    (cond
     ;; Horizontal to vertical turns
     ;; ─┐ : came from left, going down
     ((and from-left going-down)
      (if is-selected ?┓ ?┐))
     ;; ─┘ : came from left, going up  
     ((and from-left (not going-down))
      (if is-selected ?┛ ?┘))
     ;; ┌─ : came from right, going down
     ((and from-right going-down)
      (if is-selected ?┏ ?┌))
     ;; └─ : came from right, going up
     ((and from-right (not going-down))
      (if is-selected ?┗ ?└))
     ;; Vertical to horizontal turns
     ;; │ going right at bottom: └
     ;;   ─
     ((and from-above going-right)
      (if is-selected ?┗ ?└))
     ;; │ going left at bottom: ┘
     ;; ─
     ((and from-above (not going-right))
      (if is-selected ?┛ ?┘))
     ;; ─ going right at top: ┌
     ;; │
     ((and from-below going-right)
      (if is-selected ?┏ ?┌))
     ;; ─ going left at top: ┐
     ;; │
     ((and from-below (not going-right))
      (if is-selected ?┓ ?┐))
     ;; Default
     (t (if is-selected ?╋ ?┼)))))

(defun dbear-erd--ascii-calc-connection (sx sy sw sh tx ty tw th &optional edge-idx)
  "Calculate connection points between source and target boxes.
EDGE-IDX is used to offset connection points to avoid overlaps.
Returns (start-x start-y end-x end-y)."
  (let* ((idx (or edge-idx 0))
         ;; Clamp y-offset to stay within box (leave 1 row margin from top/bottom)
         (max-y-offset (max 1 (- (truncate (min sh th) 2) 2)))
         (y-offset (- (mod idx (1+ (* 2 max-y-offset))) max-y-offset))
         (s-cx (+ sx (truncate sw 2)))  ; source center x
         (s-cy (+ sy (truncate sh 2)))  ; source center y
         (t-cx (+ tx (truncate tw 2)))  ; target center x
         (t-cy (+ ty (truncate th 2))) ; target center y
         start-x start-y end-x end-y)
    (cond
     ;; Target is to the right
     ((> tx (+ sx sw))
      (setq start-x (+ sx sw)  ; Start at right edge of source
            start-y (max (1+ sy) (min (+ sy sh -2) (+ s-cy y-offset)))
            end-x (- tx 1)     ; End 1 char before target border (arrow position)
            end-y (max (1+ ty) (min (+ ty th -2) (+ t-cy y-offset)))))
     ;; Target is to the left
     ((< (+ tx tw) sx)
      (setq start-x (1- sx)    ; Start at left edge of source
            start-y (max (1+ sy) (min (+ sy sh -2) (+ s-cy y-offset)))
            end-x (+ tx tw)    ; End at target right edge (arrow position)
            end-y (max (1+ ty) (min (+ ty th -2) (+ t-cy y-offset)))))
     ;; Target is below - vertical connection anchored inside horizontal overlap
     ((> ty (+ sy sh))
      (let* ((ov-left (max (+ sx 2) (+ tx 2)))
             (ov-right (min (+ sx sw -3) (+ tx tw -3)))
             (base-x (if (<= ov-left ov-right)
                         (/ (+ ov-left ov-right) 2)
                       s-cx))
             (x-offset (mod idx 3))
             (x-pos (max (+ sx 1) (min (+ sx sw -2) (+ base-x x-offset)))))
        (setq start-x x-pos
              start-y (+ sy sh)  ; Start at bottom of source
              end-x (max (+ tx 1) (min (+ tx tw -2) (if (<= ov-left ov-right) x-pos t-cx)))
              end-y (- ty 1))))  ; End 1 row before target (arrow position)
     ;; Target is above - vertical connection anchored inside horizontal overlap
     ((< (+ ty th) sy)
      (let* ((ov-left (max (+ sx 2) (+ tx 2)))
             (ov-right (min (+ sx sw -3) (+ tx tw -3)))
             (base-x (if (<= ov-left ov-right)
                         (/ (+ ov-left ov-right) 2)
                       s-cx))
             (x-offset (mod idx 3))
             (x-pos (max (+ sx 1) (min (+ sx sw -2) (+ base-x x-offset)))))
        (setq start-x x-pos
              start-y (1- sy)    ; Start at top of source
              end-x (max (+ tx 1) (min (+ tx tw -2) (if (<= ov-left ov-right) x-pos t-cx)))
              end-y (+ ty th)))) ; End at target bottom (arrow position)
     ;; Overlapping (self-reference) - loop around
     (t
      ;; For self-reference, go right then down then left
      (setq start-x (+ sx sw)
            start-y (+ sy 2)   ; Start near top
            end-x (+ sx sw)    ; End at same x
            end-y (+ sy sh -2)))) ; End near bottom
    (list start-x start-y end-x end-y)))

(defun dbear-erd--ascii-draw-h-line (grid x1 x2 y char is-selected)
  "Draw horizontal line from X1 to X2 at Y without overwriting entity boxes."
  (let ((start (min x1 x2))
        (end (max x1 x2)))
    (cl-loop for x from start to end do
             (unless (dbear-erd--ascii-point-in-node-p x y)
               (let ((current (dbear-erd--ascii-get-char grid x y)))
                 (dbear-erd--ascii-set-char
                  grid x y
                  (dbear-erd--ascii-merge-line-char current char 'horizontal is-selected)))))))

(defun dbear-erd--ascii-draw-v-line (grid y1 y2 x char is-selected)
  "Draw vertical line from Y1 to Y2 at X without overwriting entity boxes."
  (let ((start (min y1 y2))
        (end (max y1 y2)))
    (cl-loop for y from start to end do
             (unless (dbear-erd--ascii-point-in-node-p x y)
               (let ((current (dbear-erd--ascii-get-char grid x y)))
                 (dbear-erd--ascii-set-char
                  grid x y
                  (dbear-erd--ascii-merge-line-char current char 'vertical is-selected)))))))

(defun dbear-erd--ascii-merge-line-char (existing new direction is-selected)
  "Merge EXISTING char with NEW line char.
Bold characters are never overwritten by non-bold characters."
  (let* ((bold-chars '(?━ ?┃ ?┏ ?┓ ?┗ ?┛ ?┣ ?┫ ?┳ ?┻ ?╋))
         (existing-is-bold (memq existing bold-chars))
         (cross (if (or is-selected existing-is-bold) ?╋ ?┼)))
    ;; If existing is bold and new is not selected, keep existing
    (if (and existing-is-bold (not is-selected))
        existing
      (cond
       ((or (null existing) (= existing ?\s)) new)
       ((= existing new) existing)
       ;; Crossing lines - horizontal meets vertical
       ((and (eq direction 'horizontal) (memq existing '(?│ ?┃))) cross)
       ((and (eq direction 'vertical) (memq existing '(?─ ?━))) cross)
       ;; Corner meets line - create T-junction or cross
       ((and (eq direction 'horizontal) (memq existing '(?┐ ?┘ ?┓ ?┛))) (if is-selected ?┫ ?┤))
       ((and (eq direction 'horizontal) (memq existing '(?┌ ?└ ?┏ ?┗))) (if is-selected ?┣ ?├))
       ((and (eq direction 'vertical) (memq existing '(?┌ ?┐ ?┏ ?┓))) (if is-selected ?┳ ?┬))
       ((and (eq direction 'vertical) (memq existing '(?└ ?┘ ?┗ ?┛))) (if is-selected ?┻ ?┴))
       ;; T-junction meets line - create cross
       ((memq existing '(?├ ?┤ ?┬ ?┴ ?┣ ?┫ ?┳ ?┻)) cross)
       ;; Already a cross - keep it
       ((memq existing '(?┼ ?╋)) (if (or is-selected existing-is-bold) ?╋ existing))
       ;; Box border chars - keep them
       ((memq existing '(?╔ ?╗ ?╚ ?╝ ?╠ ?╣ ?╦ ?╩)) existing)
       (t new)))))



(defun dbear-erd--ascii-set-char (grid x y char)
  "Set character at (X, Y) in GRID to CHAR."
  (when (and (>= y 0) (< y (length grid))
             (>= x 0) (< x (length (aref grid 0))))
    (aset (aref grid y) x char)))

(defun dbear-erd--ascii-get-char (grid x y)
  "Get character at (X, Y) in GRID."
  (if (and (>= y 0) (< y (length grid))
           (>= x 0) (< x (length (aref grid 0))))
      (aref (aref grid y) x)
    ?\s))

(defun dbear-erd--ascii-output-grid (grid)
  "Output GRID to current buffer with proper formatting."
  (let ((start-line (line-number-at-pos))
        (grid-start (point)))
    (dotimes (y (length grid))
      (let ((row (aref grid y))
            (line-start (point)))
        ;; Convert vector to string and insert
        (insert (concat (mapcar #'identity row)))
        ;; Add text properties for the line
        (put-text-property line-start (point) 'dbear-ascii-line y)
        (insert "\n")))
    ;; Store start line for coordinate calculation
    (setq-local dbear-erd--ascii-start-line start-line)
    ;; Apply colors to the rendered grid
    (dbear-erd--ascii-apply-colors grid-start)))

(defun dbear-erd--ascii-apply-colors (grid-start)
  "Apply faces to ASCII ERD starting at GRID-START position.
Uses node regions and graph data to colorize table names, fields, and borders."
  (when (and dbear-erd--graph dbear-erd--ascii-node-regions)
    (let ((nodes (dbear-erd-graph-nodes dbear-erd--graph)))
      ;; Apply colors to each node
      (dolist (region dbear-erd--ascii-node-regions)
        (let* ((name (car region))
               (x1 (nth 1 region))
               (y1 (nth 2 region))
               (x2 (nth 3 region))
               (y2 (nth 4 region))
               (node (cl-find name nodes
                              :key #'dbear-erd-node-name
                              :test #'equal))
               (is-selected (equal name dbear-erd--selected-entity)))
          (when node
            (let* ((data (dbear-erd-node-data node))
                   (attrs (plist-get data :attributes)))
              ;; Apply colors line by line within the node region
              (dbear-erd--ascii-colorize-node
               grid-start name x1 y1 x2 y2 attrs is-selected))))))))

(defun dbear-erd--ascii-colorize-node (grid-start name x1 y1 x2 y2 attrs is-selected)
  "Colorize a single node in the ASCII grid.
GRID-START is buffer position where grid begins.
NAME is the table name.
X1, Y1, X2, Y2 are the node bounds in character coordinates.
ATTRS is the list of attributes.
IS-SELECTED indicates if this node is currently selected."
  (save-excursion
    (let ((box-width (1+ (- x2 x1))))
      ;; Line 0: Top border
      (dbear-erd--ascii-apply-face-at-line
       grid-start y1 x1 box-width
       (if is-selected 'dbear-erd-selected 'dbear-erd-border))
      ;; Line 1: Table name row
      (dbear-erd--ascii-apply-face-at-line
       grid-start (1+ y1) x1 box-width
       (if is-selected 'dbear-erd-selected 'dbear-erd-table-name))
      ;; Line 2: Separator
      (dbear-erd--ascii-apply-face-at-line
       grid-start (+ y1 2) x1 box-width
       (if is-selected 'dbear-erd-selected 'dbear-erd-border))
      ;; Lines 3+: Attributes
      (let ((attr-y (+ y1 3)))
        (dolist (attr attrs)
          (when (<= attr-y y2)
            (let* ((is-pk (plist-get attr :isPrimaryKey))
                   (is-fk (plist-get attr :isForeignKey))
                   (face (cond
                          (is-selected 'dbear-erd-selected)
                          (is-pk 'dbear-erd-pk-field)
                          (is-fk 'dbear-erd-fk-field)
                          (t 'dbear-erd-field))))
              ;; Apply face to the attribute line (inner content)
              (dbear-erd--ascii-apply-face-at-line
               grid-start attr-y (1+ x1) (- box-width 2) face)
              ;; Apply border face to the vertical bars
              (dbear-erd--ascii-apply-face-at-line
               grid-start attr-y x1 1
               (if is-selected 'dbear-erd-selected 'dbear-erd-border))
              (dbear-erd--ascii-apply-face-at-line
               grid-start attr-y x2 1
               (if is-selected 'dbear-erd-selected 'dbear-erd-border)))
            (cl-incf attr-y))))
      ;; Bottom border
      (dbear-erd--ascii-apply-face-at-line
       grid-start y2 x1 box-width
       (if is-selected 'dbear-erd-selected 'dbear-erd-border)))))

(defun dbear-erd--ascii-apply-face-at-line (grid-start line-y col-x width face)
  "Apply FACE to WIDTH characters at LINE-Y, COL-X relative to GRID-START."
  (save-excursion
    (goto-char grid-start)
    (forward-line line-y)
    (let* ((line-start (point))
           (start-pos (+ line-start col-x))
           (end-pos (+ start-pos width)))
      ;; Ensure we don't go past end of line
      (end-of-line)
      (setq end-pos (min end-pos (point)))
      (when (< start-pos end-pos)
        (put-text-property start-pos end-pos 'face face)))))

(defun dbear-erd--ascii-center (str width)
  "Center STR in WIDTH display columns."
  (let* ((vis (string-width str))
         (trimmed (if (> vis width) (truncate-string-to-width str width) str))
         (len (string-width trimmed))
         (padding (max 0 (/ (- width len) 2)))
         (right-pad (max 0 (- width len padding))))
    (concat (make-string padding ?\s) trimmed (make-string right-pad ?\s))))

(defun dbear-erd--ascii-pad-right (str width)
  "Pad STR to WIDTH display columns on the right."
  (let* ((vis (string-width str)))
    (if (>= vis width)
        (truncate-string-to-width str width)
      (concat str (make-string (- width vis) ?\s)))))

(defun dbear-erd--ascii-show-entity-info (node)
  "Show detailed info for NODE in minibuffer/echo area."
  (let* ((name (dbear-erd-node-name node))
         (data (dbear-erd-node-data node))
         (attrs (plist-get data :attributes))
         (incoming (dbear-erd-node-incoming node))
         (outgoing (dbear-erd-node-outgoing node))
         (pk-count (cl-count-if (lambda (a) (plist-get a :isPrimaryKey)) attrs))
         (fk-count (cl-count-if (lambda (a) (plist-get a :isForeignKey)) attrs)))
    (message "[%s] %d columns (PK:%d FK:%d) | %d incoming, %d outgoing relations"
             name (length attrs) pk-count fk-count
             (length incoming) (length outgoing))))

(defun dbear-erd--ascii-show-edge-info (edge)
  "Show detailed info for EDGE in minibuffer/echo area."
  (let* ((source (dbear-erd-edge-source edge))
         (target (dbear-erd-edge-target edge))
         (label (or (dbear-erd-edge-label edge) "FK"))
         (data (dbear-erd-edge-data edge))
         (cardinality (or (plist-get data :cardinality) "1:N")))
    (message "[%s] %s --%s--> %s"
             cardinality
             (dbear-erd-node-name source)
             label
             (dbear-erd-node-name target))))

(defun dbear-erd--revert (_ignore-auto _noconfirm)
  "Revert buffer function for ERD mode."
  (dbear-erd--render t))

(defun dbear-erd--render-fast (&optional pan-only)
  "Fast render for drag operations - reuses existing graph layout.
Preserves scroll position to prevent screen jumping.
If PAN-ONLY is non-nil, reuse cached SVG (only viewBox changes)."
  (when dbear-erd--graph
    (let ((inhibit-read-only t)
          (inhibit-redisplay t)
          ;; Save scroll position
          (saved-window-start (window-start))
          (saved-point (point))
          (saved-col (current-column))
          (saved-line (line-number-at-pos)))
      (erase-buffer)
      ;; Keep header stable
      (dbear-erd--insert-header)
      ;; Render based on mode
      (if dbear-erd--ascii-mode
          (dbear-erd--insert-ascii)
        (dbear-erd--insert-svg pan-only))
      ;; Restore scroll position
      (goto-char (point-min))
      (forward-line (1- saved-line))
      (move-to-column saved-col)
      (set-window-start (selected-window) 
                        (min saved-window-start (point-max))))))

(defun dbear-erd--on-window-state-change ()
  "Handle window state change for current buffer."
  (when (eq major-mode 'dbear-erd-mode)
    (let* ((window (get-buffer-window (current-buffer)))
           (new-size (when window
                       (cons (window-body-width window t)
                             (window-body-height window t)))))
      (when (and new-size (not (equal new-size dbear-erd--window-size)))
        (setq dbear-erd--window-size new-size)
        ;; Debounce: only re-render after resize settles
        (when dbear-erd--resize-timer
          (cancel-timer dbear-erd--resize-timer))
        (setq dbear-erd--resize-timer
              (run-with-idle-timer 0.1 nil
                                   (lambda (buf)
                                     (when (buffer-live-p buf)
                                       (with-current-buffer buf
                                         (setq dbear-erd--resize-timer nil)
                                         (dbear-erd--render))))
                                   (current-buffer)))))))

;;; Zoom Commands

(defun dbear-erd-zoom-in ()
  "Zoom in the ERD diagram."
  (interactive)
  (if dbear-erd--ascii-mode
      (message "Zoom not available in ASCII mode")
    (setq dbear-erd--zoom (min dbear-erd-max-zoom 
                               (+ dbear-erd--zoom dbear-erd-zoom-step)))
    (dbear-erd--render)
    (message "Zoom: %.0f%%" (* dbear-erd--zoom 100))))

(defun dbear-erd-zoom-out ()
  "Zoom out the ERD diagram."
  (interactive)
  (if dbear-erd--ascii-mode
      (message "Zoom not available in ASCII mode")
    (setq dbear-erd--zoom (max dbear-erd-min-zoom 
                               (- dbear-erd--zoom dbear-erd-zoom-step)))
    (dbear-erd--render)
    (message "Zoom: %.0f%%" (* dbear-erd--zoom 100))))

(defun dbear-erd-zoom-reset ()
  "Reset zoom to default level."
  (interactive)
  (setq dbear-erd--zoom dbear-erd-default-zoom
        dbear-erd--pan-x 0
        dbear-erd--pan-y 0)
  (dbear-erd--render)
  (message "Zoom reset to %.0f%%" (* dbear-erd--zoom 100)))

(defun dbear-erd-zoom-fit ()
  "Fit diagram to window."
  (interactive)
  (when dbear-erd--graph
    (let* ((bounds (dbear-erd-layout-get-bounds dbear-erd--graph))
           (diagram-width (+ (plist-get bounds :width) 100))
           (diagram-height (+ (plist-get bounds :height) 100))
           (window-width (window-body-width nil t))
           (window-height (- (window-body-height nil t) 60)) ; account for header
           (zoom-x (/ (float window-width) diagram-width))
           (zoom-y (/ (float window-height) diagram-height)))
      (setq dbear-erd--zoom (max dbear-erd-min-zoom 
                                 (min dbear-erd-max-zoom
                                      (min zoom-x zoom-y)))
            dbear-erd--pan-x 0
            dbear-erd--pan-y 0)
      (dbear-erd--render)
      (message "Zoom fit: %.0f%%" (* dbear-erd--zoom 100)))))

;;; Pan Commands

(defun dbear-erd-pan-left ()
  "Pan diagram left."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-right 10)
    (setq dbear-erd--pan-x (- dbear-erd--pan-x dbear-erd-pan-step))
    (dbear-erd--render)))

(defun dbear-erd-pan-right ()
  "Pan diagram right."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-left 10)
    (setq dbear-erd--pan-x (+ dbear-erd--pan-x dbear-erd-pan-step))
    (dbear-erd--render)))

(defun dbear-erd-pan-up ()
  "Pan diagram up."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-down 3)
    (setq dbear-erd--pan-y (- dbear-erd--pan-y dbear-erd-pan-step))
    (dbear-erd--render)))

(defun dbear-erd-pan-down ()
  "Pan diagram down."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-up 3)
    (setq dbear-erd--pan-y (+ dbear-erd--pan-y dbear-erd-pan-step))
    (dbear-erd--render)))

;;; Scroll Commands (Mouse wheel)

(defcustom dbear-erd-scroll-step 30
  "Scroll distance in pixels for mouse wheel."
  :type 'number
  :group 'dbear-erd)

(defun dbear-erd-scroll-up ()
  "Scroll diagram up (pan down)."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-down 3)
    (setq dbear-erd--pan-y (- dbear-erd--pan-y dbear-erd-scroll-step))
    (dbear-erd--render-fast)))

(defun dbear-erd-scroll-down ()
  "Scroll diagram down (pan up)."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-up 3)
    (setq dbear-erd--pan-y (+ dbear-erd--pan-y dbear-erd-scroll-step))
    (dbear-erd--render-fast)))

(defun dbear-erd-scroll-left ()
  "Scroll diagram left."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-right 10)
    (setq dbear-erd--pan-x (- dbear-erd--pan-x dbear-erd-scroll-step))
    (dbear-erd--render-fast)))

(defun dbear-erd-scroll-right ()
  "Scroll diagram right."
  (interactive)
  (if dbear-erd--ascii-mode
      (scroll-left 10)
    (setq dbear-erd--pan-x (+ dbear-erd--pan-x dbear-erd-scroll-step))
    (dbear-erd--render-fast)))

(defun dbear-erd-center ()
  "Center diagram in window."
  (interactive)
  (if dbear-erd--ascii-mode
      (goto-char (point-min))
    (setq dbear-erd--pan-x 0
          dbear-erd--pan-y 0)
    (dbear-erd--render)
    (message "Diagram centered")))

;;; Navigation Commands

(defun dbear-erd-next-entity ()
  "Select next entity in diagram."
  (interactive)
  (when dbear-erd--graph
    (let* ((nodes (dbear-erd-graph-nodes dbear-erd--graph))
           (names (mapcar #'dbear-erd-node-name nodes))
           (current-idx (if dbear-erd--selected-entity
                           (cl-position dbear-erd--selected-entity names :test #'equal)
                         -1))
           (next-idx (mod (1+ current-idx) (length names))))
      (setq dbear-erd--selected-entity (nth next-idx names))
      (dbear-erd--center-on-entity dbear-erd--selected-entity)
      (message "Selected: %s" dbear-erd--selected-entity))))

(defun dbear-erd-prev-entity ()
  "Select previous entity in diagram."
  (interactive)
  (when dbear-erd--graph
    (let* ((nodes (dbear-erd-graph-nodes dbear-erd--graph))
           (names (mapcar #'dbear-erd-node-name nodes))
           (current-idx (if dbear-erd--selected-entity
                           (cl-position dbear-erd--selected-entity names :test #'equal)
                         0))
           (prev-idx (mod (1- current-idx) (length names))))
      (setq dbear-erd--selected-entity (nth prev-idx names))
      (dbear-erd--center-on-entity dbear-erd--selected-entity)
      (message "Selected: %s" dbear-erd--selected-entity))))

(defun dbear-erd--center-on-entity (entity-name)
  "Center view on ENTITY-NAME."
  (when-let* ((node (dbear-erd-graph-get-node dbear-erd--graph entity-name)))
    ;; Clear edge selection when selecting entity
    (setq dbear-erd--selected-edge nil)
    (if dbear-erd--ascii-mode
        ;; In ASCII mode, re-render and show entity info
        (progn
          (dbear-erd--render)
          (dbear-erd--ascii-show-entity-info node))
      ;; In GUI mode, center the entity in view
      (let* ((x (dbear-erd-node-x node))
             (y (dbear-erd-node-y node))
             (w (dbear-erd-node-width node))
             (h (dbear-erd-node-height node)))
        (setq dbear-erd--pan-x (- (+ x (/ w 2)) 200)
              dbear-erd--pan-y (- (+ y (/ h 2)) 150))
        (dbear-erd--render)))))

(defun dbear-erd-next-edge ()
  "Select next edge/relationship in diagram."
  (interactive)
  (when dbear-erd--graph
    (let* ((edges (dbear-erd-graph-edges dbear-erd--graph)))
      (when (and edges (> (length edges) 0))
        (let* ((current-idx (or (and dbear-erd--selected-edge
                                     (cl-position dbear-erd--selected-edge edges :test #'eq))
                                -1))
               (next-idx (mod (1+ current-idx) (length edges)))
               (edge (nth next-idx edges)))
          ;; Clear entity selection when selecting edge
          (setq dbear-erd--selected-entity nil
                dbear-erd--selected-edge edge)
          (dbear-erd--center-on-edge edge)
          (message "Relationship: %s → %s"
                   (dbear-erd-node-name (dbear-erd-edge-source edge))
                   (dbear-erd-node-name (dbear-erd-edge-target edge))))))))

(defun dbear-erd-prev-edge ()
  "Select previous edge/relationship in diagram."
  (interactive)
  (when dbear-erd--graph
    (let* ((edges (dbear-erd-graph-edges dbear-erd--graph)))
      (when (and edges (> (length edges) 0))
        (let* ((current-idx (or (and dbear-erd--selected-edge
                                     (cl-position dbear-erd--selected-edge edges :test #'eq))
                                0))
               (prev-idx (mod (1- current-idx) (length edges)))
               (edge (nth prev-idx edges)))
          ;; Clear entity selection when selecting edge
          (setq dbear-erd--selected-entity nil
                dbear-erd--selected-edge edge)
          (dbear-erd--center-on-edge edge)
          (message "Relationship: %s → %s"
                   (dbear-erd-node-name (dbear-erd-edge-source edge))
                   (dbear-erd-node-name (dbear-erd-edge-target edge))))))))

(defun dbear-erd--center-on-edge (edge)
  "Center view on EDGE midpoint."
  (if dbear-erd--ascii-mode
      ;; In ASCII mode, re-render and show edge info
      (progn
        (dbear-erd--render)
        (dbear-erd--ascii-show-edge-info edge))
    ;; In GUI mode, center on edge midpoint
    (when-let* ((points (dbear-erd-edge-points edge)))
      (let* ((mid-idx (/ (length points) 2))
             (mid-point (nth mid-idx points))
             (x (car mid-point))
             (y (cdr mid-point)))
        (setq dbear-erd--pan-x (- x 200)
              dbear-erd--pan-y (- y 150))
        (dbear-erd--render)))))

(defun dbear-erd-clear-selection ()
  "Clear current selection (entity or edge)."
  (interactive)
  (setq dbear-erd--selected-entity nil
        dbear-erd--selected-edge nil)
  (dbear-erd--render)
  (message "Selection cleared"))

(defun dbear-erd-select-entity ()
  "Open selected entity (e.g., show table data)."
  (interactive)
  (if dbear-erd--selected-entity
      (dbear-erd-open-entity dbear-erd--selected-entity)
    (message "No entity selected. Use n/p to navigate.")))

(defun dbear-erd-open-entity (entity-name)
  "Open table data for ENTITY-NAME.
If a database connection is available, execute SELECT query.
Otherwise, show entity information."
  (interactive
   (list (or dbear-erd--selected-entity
             (completing-read "Entity: "
                              (mapcar #'dbear-erd-node-name
                                      (dbear-erd-graph-nodes dbear-erd--graph))
                              nil t))))
  (if dbear-erd--connection-id
      ;; Connected to database - execute safely quoted query
      (let* ((node (dbear-erd-graph-get-node dbear-erd--graph entity-name))
             (data (and node (dbear-erd-node-data node)))
             (raw-cat (plist-get data :catalog))
             (raw-schema (or (plist-get data :schema)
                             (and (not (plist-member data :table)) dbear-erd--schema-name)))
             (raw-table (or (plist-get data :table) entity-name))
             (driver (when (fboundp 'dbear-connect-get-active)
                       (alist-get 'driver (dbear-connect-get-active dbear-erd--connection-id))))
             (quote-fn (if (progn (require 'dbear-core nil t)
                                  (fboundp 'dbear-core-quote-identifier))
                           (lambda (s) (dbear-core-quote-identifier s driver))
                         (lambda (s) (format "\"%s\"" (replace-regexp-in-string "\"" "\"\"" s t t)))))
             (parts (delq nil
                          (list (when (and raw-cat (not (string-empty-p raw-cat)))
                                  (funcall quote-fn raw-cat))
                                (when (and raw-schema (not (string-empty-p raw-schema)))
                                  (funcall quote-fn raw-schema))
                                (funcall quote-fn raw-table))))
             (full-name (mapconcat #'identity parts "."))
             (sql (if (progn (require 'dbear-browser nil t)
                             (fboundp 'dbear-browser--select-preview-sql))
                      (dbear-browser--select-preview-sql
                       full-name dbear-erd--connection-id 100
                       (plist-get data :table-type))
                    (format "SELECT * FROM %s LIMIT 100" full-name))))
        (require 'dbear-query)
        (dbear-query-execute-sql dbear-erd--connection-id sql)
        (message "Opening %s..." entity-name))
    ;; Demo mode - show entity info
    (dbear-erd--show-entity-details entity-name)))

(defun dbear-erd--show-entity-details (entity-name)
  "Show detailed information about ENTITY-NAME in a popup buffer."
  (when-let* ((node (dbear-erd-graph-get-node dbear-erd--graph entity-name)))
    (let* ((data (dbear-erd-node-data node))
           (attrs (plist-get data :attributes))
           (incoming (dbear-erd-node-incoming node))
           (outgoing (dbear-erd-node-outgoing node))
           (buf (get-buffer-create (format "*DBear Entity: %s*" entity-name))))
      (with-current-buffer buf
        (let ((inhibit-read-only t))
          (erase-buffer)
          (insert (propertize (format "Entity: %s\n" entity-name)
                              'face '(:weight bold :height 1.2)))
          (insert (make-string 40 ?─) "\n\n")
          ;; Columns
          (insert (propertize "Columns:\n" 'face '(:weight bold)))
          (dolist (attr attrs)
            (let ((name (plist-get attr :name))
                  (type (plist-get attr :dataType))
                  (pk (plist-get attr :isPrimaryKey))
                  (fk (plist-get attr :isForeignKey))
                  (nullable (plist-get attr :isNullable)))
              (insert (format "  %s%s %s %s%s\n"
                              (if pk "🔑 " (if fk "🔗 " "   "))
                              (propertize name 'face 'font-lock-variable-name-face)
                              (propertize (or type "") 'face 'font-lock-type-face)
                              (if nullable "" "NOT NULL")
                              (if fk " (FK)" "")))))
          (insert "\n")
          ;; Relationships
          (when (or incoming outgoing)
            (insert (propertize "Relationships:\n" 'face '(:weight bold)))
            (dolist (edge incoming)
              (insert (format "  ← %s (incoming)\n"
                              (dbear-erd-node-name (dbear-erd-edge-source edge)))))
            (dolist (edge outgoing)
              (insert (format "  → %s (outgoing)\n"
                              (dbear-erd-node-name (dbear-erd-edge-target edge))))))
          (insert "\n")
          ;; Note for demo mode
          (insert (propertize "Note: " 'face 'font-lock-comment-face))
          (insert (propertize "Connect to a database to view actual data.\n"
                              'face 'font-lock-comment-face))
          (goto-char (point-min)))
        (special-mode)
        (local-set-key "q" #'quit-window))
      (require 'dbear-layout)
      (dbear-layout-pop-to-buffer buf 'bottom dbear-erd--connection-id))))

(defun dbear-erd-show-entity-info ()
  "Show information about selected entity."
  (interactive)
  (if dbear-erd--selected-entity
      (when-let* ((node (dbear-erd-graph-get-node dbear-erd--graph 
                                                  dbear-erd--selected-entity)))
        (let* ((data (dbear-erd-node-data node))
               (attrs (plist-get data :attributes))
               (incoming (dbear-erd-node-incoming node))
               (outgoing (dbear-erd-node-outgoing node)))
          (message "Entity: %s | Columns: %d | Incoming FK: %d | Outgoing FK: %d"
                   dbear-erd--selected-entity
                   (length attrs)
                   (length incoming)
                   (length outgoing))))
    (message "No entity selected")))

;;; Mouse Commands

(defun dbear-erd--mouse-to-diagram-coords (event)
  "Convert mouse EVENT position to diagram coordinates.
Returns (x . y) in diagram space, accounting for pan, zoom, and render offset."
  (let* ((posn (event-start event))
         (pos (posn-object-x-y posn))  ; Position within the image
         (win-width (window-body-width nil t))
         (win-height (- (window-body-height nil t) 40)))
    (if pos
        ;; Click was on the image - convert to diagram coords
        (let* ((img-x (car pos))
               (img-y (cdr pos))
               ;; Convert from image pixels to SVG viewBox coordinates
               (view-width (/ win-width dbear-erd--zoom))
               (view-height (/ win-height dbear-erd--zoom))
               ;; SVG coordinate (in viewBox space)
               (svg-x (+ dbear-erd--pan-x (* (/ (float img-x) win-width) view-width)))
               (svg-y (+ dbear-erd--pan-y (* (/ (float img-y) win-height) view-height)))
               ;; Convert to diagram coordinate by removing render offset
               (diagram-x (- svg-x dbear-erd--render-offset-x))
               (diagram-y (- svg-y dbear-erd--render-offset-y)))
          (cons diagram-x diagram-y))
      ;; Click was not on image
      nil)))

(defun dbear-erd-mouse-click (event)
  "Handle mouse click EVENT on ERD diagram.
Note: In GUI mode, clicks are primarily handled by `dbear-erd-mouse-drag-start'
which uses track-mouse. This function serves as a fallback."
  (interactive "e")
  (if dbear-erd--ascii-mode
      ;; ASCII mode - try to find entity/edge at click line
      (dbear-erd--ascii-mouse-click event)
    ;; GUI mode - use coordinate-based detection
    (when-let* ((coords (dbear-erd--mouse-to-diagram-coords event)))
      (dbear-erd--handle-click (car coords) (cdr coords)))))

(defun dbear-erd--ascii-mouse-click (event)
  "Handle mouse click in ASCII mode using grid coordinates."
  (let* ((posn (event-start event))
         (pos (posn-point posn))
         grid-x grid-y found-node found-edge)
    (when pos
      ;; Calculate grid coordinates from buffer position (without save-excursion)
      (goto-char pos)
      (setq grid-x (current-column)
            grid-y (- (line-number-at-pos) (or dbear-erd--ascii-start-line 1)))
      ;; Check node regions
      (dolist (region dbear-erd--ascii-node-regions)
        (let ((name (car region))
              (x1 (nth 1 region))
              (y1 (nth 2 region))
              (x2 (nth 3 region))
              (y2 (nth 4 region)))
          (when (and (>= grid-x x1) (<= grid-x x2)
                     (>= grid-y y1) (<= grid-y y2))
            (setq found-node name))))
      ;; Check edge regions if no node found
      (unless found-node
        (dolist (edge-region dbear-erd--ascii-edge-regions)
          (let ((edge (car edge-region))
                (points (cdr edge-region)))
            (dolist (point points)
              (when (and (= grid-x (car point))
                         (= grid-y (cdr point)))
                (setq found-edge edge)))
            ;; Also check nearby points (tolerance of 1)
            (unless found-edge
              (dolist (point points)
                (when (and (<= (abs (- grid-x (car point))) 1)
                           (<= (abs (- grid-y (cdr point))) 1))
                  (setq found-edge edge)))))))
      ;; Handle selection - re-render for visual feedback
      (cond
       (found-node
        (let ((changed (not (equal dbear-erd--selected-entity found-node))))
          (setq dbear-erd--selected-entity found-node
                dbear-erd--selected-edge nil)
          (when changed
            (dbear-erd--render-fast))
          (when-let* ((node (dbear-erd-graph-get-node dbear-erd--graph found-node)))
            (dbear-erd--ascii-show-entity-info node))))
       (found-edge
        (let ((changed (not (eq dbear-erd--selected-edge found-edge))))
          (setq dbear-erd--selected-edge found-edge
                dbear-erd--selected-entity nil)
          (when changed
            (dbear-erd--render-fast))
          (dbear-erd--ascii-show-edge-info found-edge)))
       ;; Clear selection
       (t
        (when (or dbear-erd--selected-entity dbear-erd--selected-edge)
          (setq dbear-erd--selected-entity nil
                dbear-erd--selected-edge nil)
          (dbear-erd--render-fast)))))))

(defun dbear-erd-mouse-double-click (event)
  "Handle mouse double-click EVENT to open entity data."
  (interactive "e")
  (if dbear-erd--ascii-mode
      ;; In ASCII mode, find entity at click position directly
      (let* ((posn (event-start event))
             (pos (posn-point posn)))
        (when pos
          (save-excursion
            (goto-char pos)
            (let* ((col (current-column))
                   (line (line-number-at-pos))
                   (grid-y (- line (or dbear-erd--ascii-start-line 1)))
                   (grid-x col)
                   (found-node nil))
              ;; Find node at click position
              (dolist (region dbear-erd--ascii-node-regions)
                (let ((name (car region))
                      (x1 (nth 1 region))
                      (y1 (nth 2 region))
                      (x2 (nth 3 region))
                      (y2 (nth 4 region)))
                  (when (and (>= grid-x x1) (<= grid-x x2)
                             (>= grid-y y1) (<= grid-y y2))
                    (setq found-node name))))
              (when found-node
                (setq dbear-erd--selected-entity found-node)
                (dbear-erd-open-entity found-node))))))
    ;; GUI mode
    (when-let* ((coords (dbear-erd--mouse-to-diagram-coords event)))
      (let ((x (car coords))
            (y (cdr coords)))
        ;; Find entity at click position and open it
        (when-let* ((entity (dbear-erd--entity-at-position x y)))
          (setq dbear-erd--selected-entity entity)
          (dbear-erd-open-entity entity))))))

(defun dbear-erd--handle-click (x y)
  "Handle click at diagram coordinates X, Y.
Selects entity or edge at position, or clears selection if empty space."
  (if-let* ((entity (dbear-erd--entity-at-position x y)))
      (progn
        (setq dbear-erd--selected-entity entity
              dbear-erd--selected-edge nil
              dbear-erd--cached-svg nil)  ; Invalidate cache on selection change
        (dbear-erd--render)
        (redisplay t)
        (message "Selected: %s" entity))
    (if-let* ((edge (dbear-erd--edge-at-position x y)))
        (progn
          (setq dbear-erd--selected-edge edge
                dbear-erd--selected-entity nil
                dbear-erd--cached-svg nil)  ; Invalidate cache on selection change
          (dbear-erd--render)
          (redisplay t)
          (message "Relationship: %s → %s"
                   (dbear-erd-node-name (dbear-erd-edge-source edge))
                   (dbear-erd-node-name (dbear-erd-edge-target edge))))
      ;; Click on empty space - clear selection
      (when (or dbear-erd--selected-entity dbear-erd--selected-edge)
        (setq dbear-erd--selected-entity nil
              dbear-erd--selected-edge nil
              dbear-erd--cached-svg nil)  ; Invalidate cache on selection change
        (dbear-erd--render)
        (redisplay t)))))

(defun dbear-erd--entity-at-position (x y)
  "Find entity at position X, Y."
  (when dbear-erd--graph
    (cl-loop for node in (dbear-erd-graph-nodes dbear-erd--graph)
             when (dbear-erd--point-in-node-p x y node)
             return (dbear-erd-node-name node))))

(defun dbear-erd--point-in-node-p (x y node)
  "Check if point X, Y is inside NODE."
  (let ((nx (dbear-erd-node-x node))
        (ny (dbear-erd-node-y node))
        (nw (dbear-erd-node-width node))
        (nh (dbear-erd-node-height node)))
    (and (>= x nx) (<= x (+ nx nw))
         (>= y ny) (<= y (+ ny nh)))))

(defcustom dbear-erd-edge-click-tolerance 8
  "Distance in pixels for edge click detection."
  :type 'number
  :group 'dbear-erd)

(defun dbear-erd--edge-at-position (x y)
  "Find edge at position X, Y."
  (when dbear-erd--graph
    (cl-loop for edge in (dbear-erd-graph-edges dbear-erd--graph)
             when (dbear-erd--point-near-edge-p x y edge)
             return edge)))

(defun dbear-erd--point-near-edge-p (x y edge)
  "Check if point X, Y is near EDGE path or its label."
  (let ((points (dbear-erd-edge-points edge))
        (label (dbear-erd-edge-label edge)))
    (or
     ;; Check if near the label (FK constraint name)
     (when (and label (not (string-empty-p label)) points (>= (length points) 2))
       (let* ((mid-idx (/ (length points) 2))
              (mid-point (nth mid-idx points))
              (label-x (car mid-point))
              (label-y (- (cdr mid-point) 8))  ; Label is offset up by 8
              (label-half-width 40)
              (label-half-height 10))
         (and (>= x (- label-x label-half-width))
              (<= x (+ label-x label-half-width))
              (>= y (- label-y label-half-height))
              (<= y (+ label-y label-half-height)))))
     ;; Check each segment of the edge path
     (when (and points (>= (length points) 2))
       (cl-loop for i from 0 below (1- (length points))
                for p1 = (nth i points)
                for p2 = (nth (1+ i) points)
                when (dbear-erd--point-near-segment-p x y
                                                      (car p1) (cdr p1)
                                                      (car p2) (cdr p2)
                                                      dbear-erd-edge-click-tolerance)
                return t)))))

(defun dbear-erd--point-near-segment-p (px py x1 y1 x2 y2 tolerance)
  "Check if point PX,PY is within TOLERANCE of line segment from X1,Y1 to X2,Y2."
  (let* ((dx (- x2 x1))
         (dy (- y2 y1))
         (len-sq (+ (* dx dx) (* dy dy))))
    (if (zerop len-sq)
        ;; Segment is a point
        (<= (sqrt (+ (expt (- px x1) 2) (expt (- py y1) 2))) tolerance)
      ;; Calculate projection
      (let* ((t-val (max 0 (min 1 (/ (+ (* (- px x1) dx) (* (- py y1) dy))
                                     (float len-sq)))))
             (proj-x (+ x1 (* t-val dx)))
             (proj-y (+ y1 (* t-val dy)))
             (dist (sqrt (+ (expt (- px proj-x) 2) (expt (- py proj-y) 2)))))
        (<= dist tolerance)))))

(defcustom dbear-erd-drag-throttle-ms 16
  "Minimum milliseconds between drag renders (~60fps)."
  :type 'number
  :group 'dbear-erd)

(defun dbear-erd--pixel-to-diagram-delta (dx dy)
  "Convert pixel delta DX, DY to diagram coordinate delta.
Accounts for current zoom level."
  (let* ((win-width (window-body-width nil t))
         (win-height (- (window-body-height nil t) 40))
         (view-width (/ win-width dbear-erd--zoom))
         (view-height (/ win-height dbear-erd--zoom)))
    (cons (* (/ (float dx) win-width) view-width)
          (* (/ (float dy) win-height) view-height))))

(defun dbear-erd-mouse-drag-start (event)
  "Start mouse drag for panning or node moving at EVENT.
Uses `track-mouse' for real-time updates during drag."
  (interactive "e")
  ;; In ASCII mode, treat down-mouse-1 as a click instead of drag
  (if dbear-erd--ascii-mode
      (dbear-erd--ascii-mouse-click event)
    (let* ((start-coords (dbear-erd--mouse-to-diagram-coords event))
           (start-img-pos (posn-object-x-y (event-start event))))
      (when (and start-coords start-img-pos)
      (let* ((start-x (car start-coords))
             (start-y (cdr start-coords))
             (node (dbear-erd--node-at-position start-x start-y))
             (pan-start-x dbear-erd--pan-x)
             (pan-start-y dbear-erd--pan-y)
             (node-start-x (when node (dbear-erd-node-x node)))
             (node-start-y (when node (dbear-erd-node-y node)))
             (img-start-x (car start-img-pos))
             (img-start-y (cdr start-img-pos))
             (last-render-time 0)
             (moved nil)
             (dragging t))
        ;; Select node if dragging one
        (when node
          (setq dbear-erd--selected-entity (dbear-erd-node-name node)
                dbear-erd--selected-edge nil))
        ;; Track mouse movement
        (track-mouse
          (while dragging
            (let ((ev (read-event nil nil 0.016)))
              (cond
               ((null ev) nil)
               ((mouse-movement-p ev)
                (let* ((current-img-pos (posn-object-x-y (event-start ev)))
                       (now (float-time)))
                  (when current-img-pos
                    (let* ((img-dx (- (car current-img-pos) img-start-x))
                           (img-dy (- (cdr current-img-pos) img-start-y))
                           (delta (dbear-erd--pixel-to-diagram-delta img-dx img-dy))
                           (diagram-dx (car delta))
                           (diagram-dy (cdr delta)))
                      (when (and (or (/= img-dx 0) (/= img-dy 0))
                                 (> (- now last-render-time) (/ dbear-erd-drag-throttle-ms 1000.0)))
                        (setq last-render-time now
                              moved t)
                        (if node
                            ;; Moving a node - need full re-render
                            (progn
                              (setf (dbear-erd-node-x node) (+ node-start-x diagram-dx))
                              (setf (dbear-erd-node-y node) (+ node-start-y diagram-dy))
                              (dbear-erd--recalculate-node-edges node)
                              (setq dbear-erd--cached-svg nil)  ; Invalidate cache
                              (dbear-erd--render-fast))
                          ;; Panning - use cached SVG (only viewBox changes)
                          (setq dbear-erd--pan-x (- pan-start-x diagram-dx)
                                dbear-erd--pan-y (- pan-start-y diagram-dy))
                          (dbear-erd--render-fast t)))))))
               ((memq (car-safe ev) '(mouse-1 drag-mouse-1 up-mouse-1))
                (setq dragging nil))
               ((not (mouse-event-p ev))
                (setq dragging nil)
                (when ev (push ev unread-command-events)))))))
        ;; Final action
        (if moved
            ;; Dragged - render final position
            (progn
              (dbear-erd--render)
              (when node
                (message "Moved: %s" (dbear-erd-node-name node))))
          ;; Not moved - treat as click (select entity/edge)
          (dbear-erd--handle-click start-x start-y)))))))

(defun dbear-erd--node-at-position (x y)
  "Find node at position X, Y. Returns node struct or nil."
  (when dbear-erd--graph
    (cl-loop for node in (dbear-erd-graph-nodes dbear-erd--graph)
             when (dbear-erd--point-in-node-p x y node)
             return node)))

(defun dbear-erd--recalculate-node-edges (node)
  "Recalculate edge paths for all edges connected to NODE.
This includes both incoming and outgoing edges."
  ;; Incoming edges: other nodes → this node
  (dolist (edge (dbear-erd-node-incoming node))
    (dbear-erd-layout--route-edge edge))
  ;; Outgoing edges: this node → other nodes  
  (dolist (edge (dbear-erd-node-outgoing node))
    (dbear-erd-layout--route-edge edge)))

(defvar-local dbear-erd--pinned-positions nil
  "Hash table mapping node name to manually pinned (X . Y) coordinates.")

(defun dbear-erd-pin-node-position (node-name x y)
  "Pin NODE-NAME at diagram coordinates (X, Y) across re-renders."
  (unless (hash-table-p dbear-erd--pinned-positions)
    (setq dbear-erd--pinned-positions (make-hash-table :test 'equal)))
  (puthash node-name (cons x y) dbear-erd--pinned-positions))

(defun dbear-erd--layout-file (conn-id)
  "Return JSON file path for persisted ERD node positions of CONN-ID."
  (let ((dir (expand-file-name "~/.dbear/erd-layouts")))
    (unless (file-directory-p dir)
      (make-directory dir t))
    (expand-file-name (format "%s.json" (replace-regexp-in-string "[^A-Za-z0-9_.-]" "_" (or conn-id "default"))) dir)))

(defun dbear-erd-save-pinned-positions (&optional file)
  "Persist pinned ERD node positions to FILE (or connection default JSON)."
  (interactive)
  (let* ((path (or file (dbear-erd--layout-file (and (boundp 'dbear-erd--connection-id)
                                                     dbear-erd--connection-id))))
         (alist nil))
    (when (hash-table-p dbear-erd--pinned-positions)
      (maphash (lambda (k v)
                 (push (cons k (list (cons 'x (car v)) (cons 'y (cdr v)))) alist))
               dbear-erd--pinned-positions))
    (with-temp-file path
      (insert (json-encode alist)))
    (message "Saved ERD pinned layout (%d nodes) to %s" (length alist) path)
    path))

(defun dbear-erd-load-pinned-positions (&optional file)
  "Load persisted pinned ERD node positions from FILE (or connection default)."
  (interactive)
  (let ((path (or file (dbear-erd--layout-file (and (boundp 'dbear-erd--connection-id)
                                                    dbear-erd--connection-id)))))
    (when (file-exists-p path)
      (let ((data (json-read-file path)))
        (setq dbear-erd--pinned-positions (make-hash-table :test 'equal))
        (dolist (entry data)
          (let ((name (if (symbolp (car entry)) (symbol-name (car entry)) (car entry)))
                (x (alist-get 'x (cdr entry)))
                (y (alist-get 'y (cdr entry))))
            (when (and x y)
              (puthash name (cons x y) dbear-erd--pinned-positions))))
        (hash-table-count dbear-erd--pinned-positions)))))

(defun dbear-erd-apply-pinned-positions (graph)
  "Apply pinned coordinates from `dbear-erd--pinned-positions' onto GRAPH nodes."
  (when (and graph (hash-table-p dbear-erd--pinned-positions))
    (dolist (node (dbear-erd-graph-nodes graph))
      (when-let* ((pos (gethash (dbear-erd-node-name node) dbear-erd--pinned-positions)))
        (setf (dbear-erd-node-x node) (car pos)
              (dbear-erd-node-y node) (cdr pos))))))

(defun dbear-erd-reset-pinned-positions ()
  "Clear all manually pinned ERD node positions and re-render."
  (interactive)
  (setq dbear-erd--pinned-positions nil)
  (when (fboundp 'dbear-erd--render)
    (dbear-erd--render))
  (message "Cleared pinned ERD positions"))

(defun dbear-erd-mouse-drag (event)
  "Handle mouse drag EVENT by updating the dragged node position."
  (interactive "e")
  (when (and (boundp 'dbear-erd--selected-entity) dbear-erd--selected-entity
             (boundp 'dbear-erd--graph) dbear-erd--graph)
    (let ((coords (dbear-erd--mouse-to-diagram-coords event)))
      (when coords
        (dbear-erd-pin-node-position dbear-erd--selected-entity (car coords) (cdr coords))))))

(defun dbear-erd-mouse-drag-end (event)
  "Handle mouse drag end EVENT by finalizing pinned node coordinates."
  (interactive "e")
  (dbear-erd-mouse-drag event)
  (when (fboundp 'dbear-erd--render)
    (dbear-erd--render)))

(defun dbear-erd-context-menu (event)
  "Show context menu at EVENT position."
  (interactive "e")
  (let* ((coords (dbear-erd--mouse-to-diagram-coords event))
         (x (if coords (car coords) 0))
         (y (if coords (cdr coords) 0))
         (entity (dbear-erd--entity-at-position x y)))
    (if entity
        (progn
          ;; Select the entity first
          (setq dbear-erd--selected-entity entity)
          (dbear-erd--render)
          (popup-menu
           `("Entity Actions"
             [,(format "View %s Data" entity) 
              (lambda () (interactive) (dbear-erd-open-entity ,entity))]
             [,(format "Show %s Details" entity)
              (lambda () (interactive) (dbear-erd--show-entity-details ,entity))]
             "---"
             ["Show Related Tables" 
              (lambda () (interactive) (dbear-erd--show-related ,entity))]
             ["Center on Entity"
              (lambda () (interactive) (dbear-erd--center-on-entity ,entity))]
             "---"
             ["Copy Name" 
              (lambda () (interactive) (kill-new ,entity) (message "Copied: %s" ,entity))])))
      (popup-menu
       '("ERD Actions"
         ["Zoom In" dbear-erd-zoom-in]
         ["Zoom Out" dbear-erd-zoom-out]
         ["Fit to Window" dbear-erd-zoom-fit]
         ["Reset View" dbear-erd-zoom-reset]
         "---"
         ["Toggle Theme" dbear-erd-toggle-theme]
         ["Toggle Notation" dbear-erd-toggle-notation]
         "---"
         ["Export SVG" (lambda () (interactive) (dbear-erd-export "svg"))]
         ["Refresh" dbear-erd-refresh])))))

(defun dbear-erd--show-related (entity-name)
  "Show tables related to ENTITY-NAME."
  (when-let* ((node (dbear-erd-graph-get-node dbear-erd--graph entity-name)))
    (let ((related '()))
      (dolist (edge (dbear-erd-node-incoming node))
        (push (dbear-erd-node-name (dbear-erd-edge-source edge)) related))
      (dolist (edge (dbear-erd-node-outgoing node))
        (push (dbear-erd-node-name (dbear-erd-edge-target edge)) related))
      (message "Related to %s: %s" entity-name 
               (if related (string-join (delete-dups related) ", ") "none")))))

;;; Action Commands

(defun dbear-erd-refresh ()
  "Refresh the ERD diagram (keeps current layout)."
  (interactive)
  (dbear-erd--render)
  (message "ERD refreshed"))

(defun dbear-erd-reset-layout ()
  "Reset the ERD layout to automatic positions.
This recalculates all node positions from scratch."
  (interactive)
  (setq dbear-erd--graph nil)  ; Force rebuild
  (dbear-erd--render t)
  (message "Layout reset"))

(defun dbear-erd-toggle-ascii ()
  "Toggle between ASCII and GUI (SVG) rendering mode."
  (interactive)
  (if (and dbear-erd--ascii-mode
           (or (not (display-graphic-p))
               (not (image-type-available-p 'svg))))
      (message "GUI (SVG) mode not available in this environment")
    (setq dbear-erd--ascii-mode (not dbear-erd--ascii-mode))
    (dbear-erd--render)
    (message "Render mode: %s" (if dbear-erd--ascii-mode "ASCII" "GUI"))))

(defun dbear-erd-toggle-theme ()
  "Toggle between light and dark theme."
  (interactive)
  (setq dbear-erd-render-theme 
        (if (eq dbear-erd-render-theme 'dark) 'light 'dark))
  (dbear-erd--render)
  (message "Theme: %s" dbear-erd-render-theme))

(defun dbear-erd-toggle-notation ()
  "Toggle between IDEF1X and Crow's Foot notation."
  (interactive)
  (setq dbear-erd-render-notation
        (if (eq dbear-erd-render-notation 'crowsfoot) 'idef1x 'crowsfoot))
  (dbear-erd--render)
  (message "Notation: %s" dbear-erd-render-notation))

(defun dbear-erd-toggle-shadow ()
  "Toggle drop shadow effect."
  (interactive)
  (setq dbear-erd-render-shadow-enabled (not dbear-erd-render-shadow-enabled))
  (dbear-erd--render)
  (message "Shadow: %s" (if dbear-erd-render-shadow-enabled "on" "off")))

(defun dbear-erd-export (format)
  "Export ERD diagram to FORMAT.
Supported formats: svg, plantuml, mermaid, dbml, ascii."
  (interactive
   (list (completing-read "Export format: " 
                          '("svg" "plantuml" "mermaid" "dbml" "ascii") nil t)))
  (let* ((ext (pcase format
                ("plantuml" "puml")
                ("mermaid" "mmd")
                ("dbml" "dbml")
                (_ format)))
         (default-name (format "%s-erd.%s" 
                               (or dbear-erd--schema-name "diagram")
                               ext))
         (filename (read-file-name "Export to: " nil nil nil default-name)))
    (pcase format
      ("svg"
       (let ((svg (dbear-erd-render-graph dbear-erd--graph
                                          :selected-entity dbear-erd--selected-entity
                                          :selected-edge dbear-erd--selected-edge)))
         (dbear-erd-render-to-file svg filename)
         (message "Exported to %s" filename)))
      ("plantuml"
       (dbear-erd--export-plantuml filename)
       (message "Exported to %s" filename))
      ("mermaid"
       (dbear-erd--export-mermaid filename)
       (message "Exported to %s" filename))
      ("dbml"
       (dbear-erd--export-dbml filename)
       (message "Exported to %s" filename))
      ("ascii"
       (dbear-erd--export-ascii filename)
       (message "Exported to %s" filename)))))

(defun dbear-erd--export-plantuml (filename)
  "Export ERD to PlantUML format."
  (let ((graph dbear-erd--graph))
    (with-temp-file filename
      (insert "@startuml\n")
      (insert "!theme plain\n")
      (insert "hide circle\n")
      (insert "skinparam linetype ortho\n\n")
      ;; Export entities
      (dolist (node (dbear-erd-graph-nodes graph))
      (let* ((name (dbear-erd-node-name node))
             (data (dbear-erd-node-data node))
             (attrs (plist-get data :attributes)))
        (insert (format "entity \"%s\" {\n" name))
        (dolist (attr attrs)
          (let ((attr-name (plist-get attr :name))
                (attr-type (or (plist-get attr :dataType) ""))
                (is-pk (plist-get attr :isPrimaryKey))
                (is-fk (plist-get attr :isForeignKey)))
            (insert (format "  %s%s : %s%s\n"
                            (if is-pk "*" (if is-fk "#" ""))
                            attr-name
                            attr-type
                            (if is-pk " <<PK>>" (if is-fk " <<FK>>" ""))))))
        (insert "}\n\n")))
      ;; Export relationships
      (dolist (edge (dbear-erd-graph-edges graph))
        (let* ((source (dbear-erd-node-name (dbear-erd-edge-source edge)))
               (target (dbear-erd-node-name (dbear-erd-edge-target edge)))
               (label (or (dbear-erd-edge-label edge) ""))
               (data (dbear-erd-edge-data edge))
               (card (or (plist-get data :cardinality) "1:N")))
          (insert (format "%s ||--o{ %s : \"%s\"\n" target source label))))
      (insert "\n@enduml\n"))))

(defun dbear-erd--export-mermaid (filename)
  "Export ERD to Mermaid format."
  (let ((graph dbear-erd--graph))
    (with-temp-file filename
      (insert "erDiagram\n")
      ;; Export entities with attributes
      (dolist (node (dbear-erd-graph-nodes graph))
      (let* ((name (dbear-erd-node-name node))
             (data (dbear-erd-node-data node))
             (attrs (plist-get data :attributes)))
        (insert (format "    %s {\n" name))
        (dolist (attr attrs)
          (let ((attr-name (plist-get attr :name))
                (attr-type (or (plist-get attr :dataType) "string"))
                (is-pk (plist-get attr :isPrimaryKey))
                (is-fk (plist-get attr :isForeignKey)))
            ;; Mermaid format: type name PK/FK "comment"
            (insert (format "        %s %s%s\n"
                            (replace-regexp-in-string "[^a-zA-Z0-9]" "_" attr-type)
                            attr-name
                            (cond (is-pk " PK")
                                  (is-fk " FK")
                                  (t ""))))))
        (insert "    }\n")))
      ;; Export relationships
      (dolist (edge (dbear-erd-graph-edges graph))
        (let* ((source (dbear-erd-node-name (dbear-erd-edge-source edge)))
               (target (dbear-erd-node-name (dbear-erd-edge-target edge)))
               (label (or (dbear-erd-edge-label edge) "has"))
               (data (dbear-erd-edge-data edge))
               (card (or (plist-get data :cardinality) "1:N"))
               ;; Convert cardinality to Mermaid notation
               (mermaid-rel (pcase card
                              ("1:1" "||--||")
                              ("1:N" "||--o{")
                              ("N:1" "}o--||")
                              ("N:N" "}o--o{")
                              (_ "||--o{"))))
          (insert (format "    %s %s %s : \"%s\"\n" 
                          target mermaid-rel source label)))))))

(defun dbear-erd--export-dbml (filename)
  "Export ERD to DBML (Database Markup Language) format."
  (let ((graph dbear-erd--graph))
    (with-temp-file filename
      ;; Export tables
      (dolist (node (dbear-erd-graph-nodes graph))
      (let* ((name (dbear-erd-node-name node))
             (data (dbear-erd-node-data node))
             (attrs (plist-get data :attributes)))
        (insert (format "Table %s {\n" name))
        (dolist (attr attrs)
          (let ((attr-name (plist-get attr :name))
                (attr-type (or (plist-get attr :dataType) "varchar"))
                (is-pk (plist-get attr :isPrimaryKey))
                (is-fk (plist-get attr :isForeignKey))
                (is-nullable (plist-get attr :isNullable)))
            (insert (format "  %s %s" attr-name attr-type))
            (when is-pk (insert " [pk]"))
            (when (not is-nullable) (insert " [not null]"))
            (insert "\n")))
        (insert "}\n\n")))
      ;; Export references
      (dolist (edge (dbear-erd-graph-edges graph))
        (let* ((source (dbear-erd-node-name (dbear-erd-edge-source edge)))
               (target (dbear-erd-node-name (dbear-erd-edge-target edge)))
               (label (or (dbear-erd-edge-label edge) ""))
               (data (dbear-erd-edge-data edge))
               (card (or (plist-get data :cardinality) "1:N"))
               ;; Find FK column
               (source-node (dbear-erd-edge-source edge))
               (source-attrs (plist-get (dbear-erd-node-data source-node) :attributes))
               (fk-attr (cl-find-if (lambda (a) (plist-get a :isForeignKey)) source-attrs))
               (fk-col (if fk-attr (plist-get fk-attr :name) "id")))
          (insert (format "Ref: %s.%s > %s.id // %s\n" source fk-col target label)))))))

(defun dbear-erd--export-ascii (filename)
  "Export current ASCII ERD to file."
  (with-temp-file filename
    (let ((content (with-current-buffer (current-buffer)
                     (buffer-substring-no-properties (point-min) (point-max)))))
      (insert content))))

(defun dbear-erd-help ()
  "Show help for ERD mode."
  (interactive)
  (let ((help-buffer (get-buffer-create "*DBear ERD Help*")))
    (with-current-buffer help-buffer
      (erase-buffer)
      (insert "DBear ERD Viewer - Keyboard Shortcuts\n")
      (insert "======================================\n\n")
      (insert "ZOOM:\n")
      (insert "  +/=     Zoom in\n")
      (insert "  -       Zoom out\n")
      (insert "  0       Reset zoom\n")
      (insert "  f       Fit to window\n\n")
      (insert "PAN:\n")
      (insert "  h/Left  Pan left\n")
      (insert "  l/Right Pan right\n")
      (insert "  k/Up    Pan up\n")
      (insert "  j/Down  Pan down\n")
      (insert "  c       Center diagram\n\n")
      (insert "NAVIGATION:\n")
      (insert "  n/TAB   Next entity\n")
      (insert "  p/S-TAB Previous entity\n")
      (insert "  N       Next relationship\n")
      (insert "  P       Previous relationship\n")
      (insert "  ESC     Clear selection\n")
      (insert "  RET     Open selected entity\n")
      (insert "  SPC     Show entity info\n\n")
      (insert "ACTIONS:\n")
      (insert "  g       Refresh diagram (keep layout)\n")
      (insert "  R       Reset layout (recalculate positions)\n")
      (insert "  a       Toggle ASCII/GUI mode\n")
      (insert "  e       Export diagram\n")
      (insert "  t       Toggle theme (light/dark)\n")
      (insert "  M       Toggle notation (IDEF1X/Crow's Foot)\n")
      (insert "  s       Toggle shadow effect\n")
      (insert "  ?       Show this help\n")
      (insert "  q       Quit\n\n")
      (insert "MOUSE:\n")
      (insert "  Click         Select entity or relationship\n")
      (insert "  Double-click  Open entity data\n")
      (insert "  Drag entity   Move entity (edges follow)\n")
      (insert "  Drag empty    Pan diagram\n")
      (insert "  Scroll        Pan up/down\n")
      (insert "  Shift+Scroll  Pan left/right\n")
      (insert "  Ctrl+Scroll   Zoom in/out\n")
      (insert "  Right-click   Context menu\n")
      (goto-char (point-min))
      (special-mode))
    (display-buffer help-buffer)))

;;; Demo/Mock Data

(defun dbear-erd--mock-ecommerce-schema ()
  "Generate mock e-commerce schema data."
  (list
   :entities
   (list
    (list :name "users"
          :isPrimary t
          :schemaIndex 0
          :attributes 
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "email" :dataType "VARCHAR(255)" :isNullable nil)
                (list :name "username" :dataType "VARCHAR(50)" :isNullable nil)
                (list :name "password_hash" :dataType "VARCHAR(255)" :isNullable nil)
                (list :name "created_at" :dataType "TIMESTAMP" :isNullable nil)
                (list :name "updated_at" :dataType "TIMESTAMP" :isNullable t)))
    
    (list :name "user_profiles"
          :schemaIndex 0
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "user_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "first_name" :dataType "VARCHAR(100)" :isNullable t)
                (list :name "last_name" :dataType "VARCHAR(100)" :isNullable t)
                (list :name "phone" :dataType "VARCHAR(20)" :isNullable t)
                (list :name "avatar_url" :dataType "TEXT" :isNullable t)))
    
    (list :name "addresses"
          :schemaIndex 0
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "user_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "street" :dataType "VARCHAR(255)" :isNullable nil)
                (list :name "city" :dataType "VARCHAR(100)" :isNullable nil)
                (list :name "state" :dataType "VARCHAR(50)" :isNullable t)
                (list :name "postal_code" :dataType "VARCHAR(20)" :isNullable nil)
                (list :name "country" :dataType "VARCHAR(50)" :isNullable nil)
                (list :name "is_default" :dataType "BOOLEAN" :isNullable nil)))
    
    (list :name "categories"
          :schemaIndex 1
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "name" :dataType "VARCHAR(100)" :isNullable nil)
                (list :name "slug" :dataType "VARCHAR(100)" :isNullable nil)
                (list :name "parent_id" :dataType "BIGINT" :isForeignKey t :isNullable t)
                (list :name "description" :dataType "TEXT" :isNullable t)))
    
    (list :name "products"
          :schemaIndex 1
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "name" :dataType "VARCHAR(200)" :isNullable nil)
                (list :name "slug" :dataType "VARCHAR(200)" :isNullable nil)
                (list :name "description" :dataType "TEXT" :isNullable t)
                (list :name "price" :dataType "DECIMAL(10,2)" :isNullable nil)
                (list :name "category_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "stock_quantity" :dataType "INT" :isNullable nil)
                (list :name "is_active" :dataType "BOOLEAN" :isNullable nil)))
    
    (list :name "product_images"
          :schemaIndex 1
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "product_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "url" :dataType "TEXT" :isNullable nil)
                (list :name "alt_text" :dataType "VARCHAR(255)" :isNullable t)
                (list :name "sort_order" :dataType "INT" :isNullable nil)))
    
    (list :name "orders"
          :schemaIndex 2
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "user_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "shipping_address_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "status" :dataType "VARCHAR(20)" :isNullable nil)
                (list :name "total_amount" :dataType "DECIMAL(12,2)" :isNullable nil)
                (list :name "created_at" :dataType "TIMESTAMP" :isNullable nil)
                (list :name "shipped_at" :dataType "TIMESTAMP" :isNullable t)))
    
    (list :name "order_items"
          :schemaIndex 2
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "order_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "product_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "quantity" :dataType "INT" :isNullable nil)
                (list :name "unit_price" :dataType "DECIMAL(10,2)" :isNullable nil)
                (list :name "subtotal" :dataType "DECIMAL(12,2)" :isNullable nil)))
    
    (list :name "payments"
          :schemaIndex 2
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "order_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "method" :dataType "VARCHAR(50)" :isNullable nil)
                (list :name "amount" :dataType "DECIMAL(12,2)" :isNullable nil)
                (list :name "status" :dataType "VARCHAR(20)" :isNullable nil)
                (list :name "transaction_id" :dataType "VARCHAR(100)" :isNullable t)
                (list :name "paid_at" :dataType "TIMESTAMP" :isNullable t)))
    
    (list :name "reviews"
          :schemaIndex 3
          :attributes
          (list (list :name "id" :dataType "BIGINT" :isPrimaryKey t)
                (list :name "product_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "user_id" :dataType "BIGINT" :isForeignKey t :isNullable nil)
                (list :name "rating" :dataType "INT" :isNullable nil)
                (list :name "title" :dataType "VARCHAR(200)" :isNullable t)
                (list :name "content" :dataType "TEXT" :isNullable t)
                (list :name "created_at" :dataType "TIMESTAMP" :isNullable nil))))
   
   :associations
   (list
    (list :sourceTable "user_profiles" :targetTable "users" 
          :constraintName "fk_profiles_users"
          :cardinality "1:1")  ; One user has one profile
    (list :sourceTable "addresses" :targetTable "users"
          :constraintName "fk_addresses_users"
          :cardinality "N:1")  ; Many addresses per user
    (list :sourceTable "categories" :targetTable "categories"
          :constraintName "fk_categories_parent"
          :cardinality "N:1")  ; Self-referencing hierarchy
    (list :sourceTable "products" :targetTable "categories"
          :constraintName "fk_products_categories"
          :cardinality "N:1")  ; Many products per category
    (list :sourceTable "product_images" :targetTable "products"
          :constraintName "fk_images_products"
          :cardinality "N:1")  ; Many images per product
    (list :sourceTable "orders" :targetTable "users"
          :constraintName "fk_orders_users"
          :cardinality "N:1")  ; Many orders per user
    (list :sourceTable "orders" :targetTable "addresses"
          :constraintName "fk_orders_addresses"
          :cardinality "N:1")  ; Many orders to one address
    (list :sourceTable "order_items" :targetTable "orders"
          :constraintName "fk_items_orders"
          :cardinality "N:1")  ; Many items per order
    (list :sourceTable "order_items" :targetTable "products"
          :constraintName "fk_items_products"
          :cardinality "N:1")  ; Many order items per product
    (list :sourceTable "payments" :targetTable "orders"
          :constraintName "fk_payments_orders"
          :cardinality "1:1")  ; One payment per order
    (list :sourceTable "reviews" :targetTable "products"
          :constraintName "fk_reviews_products"
          :cardinality "N:1")  ; Many reviews per product
    (list :sourceTable "reviews" :targetTable "users"
          :constraintName "fk_reviews_users"
          :cardinality "N:1"))))

;;; Live Database Schema Loader

(defun dbear-erd--normalize-seq (seq)
  "Convert vector or list SEQ into a list."
  (if (vectorp seq) (append seq nil) seq))

(defun dbear-erd--table-key (catalog schema table)
  "Return composite key (CATALOG SCHEMA TABLE) for unambiguous table lookup."
  (list (or catalog "") (or schema "") (or table "")))

(defun dbear-erd--quote-id-part (part)
  "Quote PART with double quotes when it contains `.' or `\"' to avoid ID collisions."
  (if (string-match-p "[.\"]" part)
      (format "\"%s\"" (replace-regexp-in-string "\"" "\"\"" part t t))
    part))

(defun dbear-erd--entity-id (catalog schema table multi-catalog-p multi-schema-p)
  "Return canonical collision-free entity ID for TABLE in CATALOG/SCHEMA.
Escapes components containing `.' or `\"', and preserves empty namespace slots
when both catalog and schema namespaces vary so `(sales, \"\", orders)' and
`(\"\", sales, orders)' never produce the same ID."
  (let ((has-cat (and catalog (not (string-empty-p catalog))))
        (has-sch (and schema (not (string-empty-p schema))))
        (qc (if (and catalog (not (string-empty-p catalog)))
                (dbear-erd--quote-id-part catalog)
              "\"\""))
        (qs (if (and schema (not (string-empty-p schema)))
                (dbear-erd--quote-id-part schema)
              "\"\""))
        (qt (dbear-erd--quote-id-part table)))
    (cond
     ((and multi-catalog-p multi-schema-p)
      (format "%s.%s.%s" qc qs qt))
     ((and multi-catalog-p has-cat)
      (format "%s.%s" qc qt))
     ((and multi-schema-p has-sch)
      (format "%s.%s" qs qt))
     (t qt))))

(defun dbear-erd--build-schema-data (tables table-details)
  "Transform structured metadata TABLES and TABLE-DETAILS into ERD data.
TABLES is a list of table alists with `name' and optional `schema'/`catalog'.
TABLE-DETAILS is an alist mapping composite key or table name to a plist
containing `:columns', `:primary-keys', and `:foreign-keys'.
Returns a plist `(:entities ... :associations ...)' suitable for `dbear-erd-show'."
  (let* ((entities nil)
         (associations nil)
         (seen-fks (make-hash-table :test 'equal))
         (schema-indices (make-hash-table :test 'equal))
         (next-schema-idx 0)
         (norm-tables (dbear-erd--normalize-seq tables))
         (distinct-catalogs (let ((s (make-hash-table :test 'equal)))
                              (dolist (tbl norm-tables)
                                (puthash (or (alist-get 'catalog tbl) "") t s))
                              (hash-table-count s)))
         (distinct-schemas (let ((s (make-hash-table :test 'equal)))
                             (dolist (tbl norm-tables)
                               (puthash (or (alist-get 'schema tbl) "") t s))
                             (hash-table-count s)))
         (multi-catalog-p (> distinct-catalogs 1))
         (multi-schema-p (> distinct-schemas 1))
         (entity-key-set (let ((s (make-hash-table :test 'equal)))
                           (dolist (tbl norm-tables)
                             (puthash (dbear-erd--table-key
                                       (or (alist-get 'catalog tbl) "")
                                       (or (alist-get 'schema tbl) "")
                                       (alist-get 'name tbl))
                                      t s))
                           s)))
    (dolist (tbl norm-tables)
      (let* ((tbl-name (alist-get 'name tbl))
             (tbl-schema (or (alist-get 'schema tbl) ""))
             (tbl-cat (or (alist-get 'catalog tbl) ""))
             (tbl-key (dbear-erd--table-key tbl-cat tbl-schema tbl-name))
             (entity-id (dbear-erd--entity-id tbl-cat tbl-schema tbl-name multi-catalog-p multi-schema-p))
             (schema-key (if multi-catalog-p (format "%s.%s" tbl-cat tbl-schema) tbl-schema))
             (schema-idx (or (gethash schema-key schema-indices)
                             (let ((idx next-schema-idx))
                               (puthash schema-key idx schema-indices)
                               (setq next-schema-idx (1+ next-schema-idx))
                               idx)))
             (detail (or (cdr (assoc tbl-key table-details))
                         (cdr (assoc tbl-name table-details))))
             (raw-cols (dbear-erd--normalize-seq (plist-get detail :columns)))
             (raw-pks (dbear-erd--normalize-seq (plist-get detail :primary-keys)))
             (raw-fks (dbear-erd--normalize-seq (plist-get detail :foreign-keys)))
             (pk-set (make-hash-table :test 'equal))
             (fk-set (make-hash-table :test 'equal))
             (attrs nil))
        ;; Collect PK column names
        (dolist (pk raw-pks)
          (when-let* ((col (alist-get 'column pk)))
            (puthash col t pk-set)))
        ;; Collect FK column names and deduplicated associations
        (dolist (fk raw-fks)
          (let* ((fk-col (alist-get 'fk_column fk))
                 (pk-table (alist-get 'pk_table fk))
                 (pk-schema (or (alist-get 'pk_schema fk) tbl-schema))
                 (pk-cat (or (alist-get 'pk_catalog fk) tbl-cat))
                 (target-key (and pk-table (dbear-erd--table-key pk-cat pk-schema pk-table)))
                 (target-present-p (and target-key (gethash target-key entity-key-set)))
                 (cross-schema-p (and pk-schema (not (string-empty-p pk-schema))
                                      (not (string= pk-schema tbl-schema))))
                 (cross-cat-p (and pk-cat (not (string-empty-p pk-cat))
                                   (not (string= pk-cat tbl-cat))))
                 (target-id (and pk-table
                                 (dbear-erd--entity-id
                                  pk-cat pk-schema pk-table
                                  (or multi-catalog-p cross-cat-p (and (not target-present-p) (not (string-empty-p pk-cat))))
                                  (or multi-schema-p cross-schema-p (and (not target-present-p) (not (string-empty-p pk-schema)))))))
                 (fk-name (or (alist-get 'fk_name fk)
                              (format "fk_%s_%s" entity-id (or target-id ""))))
                 (dedup-key (list entity-id fk-name target-id)))
            (when fk-col
              (puthash fk-col t fk-set))
            (when (and target-id (not (gethash dedup-key seen-fks)))
              (puthash dedup-key t seen-fks)
              (push (list :sourceTable entity-id
                          :targetTable target-id
                          :constraintName fk-name
                          :cardinality "N:1")
                    associations))))
        ;; Build attributes (MsgPack decodes JSON false as `:false', which is truthy in Elisp!)
        (dolist (col raw-cols)
          (let* ((col-name (alist-get 'name col))
                 (col-type (or (alist-get 'type col)
                               (alist-get 'data_type col)
                               ""))
                 (nullable (eq (alist-get 'nullable col) t))
                 (is-pk (or (gethash col-name pk-set)
                            (eq (alist-get 'primary_key col) t)))
                 (is-fk (and (gethash col-name fk-set) t)))
            (when col-name
              (push (list :name col-name
                          :dataType col-type
                          :isPrimaryKey (and is-pk t)
                          :isForeignKey is-fk
                          :isNullable nullable)
                    attrs))))
        (when tbl-name
          (push (list :name entity-id
                      :catalog tbl-cat
                      :schema tbl-schema
                      :table tbl-name
                      :table-type (or (alist-get 'table_type tbl) (alist-get 'type tbl))
                      :schemaIndex schema-idx
                      :attributes (nreverse attrs))
                entities))))
    (list :entities (nreverse entities)
          :associations (nreverse associations))))

;;;###autoload
(defun dbear-erd-open (&optional connection-id schema-name catalog-name)
  "Fetch live schema metadata for CONNECTION-ID and open the ERD viewer.
Optional SCHEMA-NAME and CATALOG-NAME filter the tables included."
  (interactive)
  (require 'dbear-core)
  (require 'dbear-async)
  (let ((conn-id (or connection-id
                     (progn
                       (require 'dbear-connect)
                       (let ((active (dbear-connect-list-active)))
                         (cond
                          ((null active)
                           (user-error "No active DBear connections"))
                          ((= (length active) 1)
                           (car active))
                          (t
                           (completing-read "Connection for ERD: " active nil t))))))))
    (message "Loading ERD schema for %s..." (or schema-name conn-id))
    (dbear-core-metadata
     conn-id "tables"
     :catalog catalog-name
     :schema schema-name
     :callback
     (lambda (response)
       (let* ((data (alist-get 'data response))
              (tables (dbear-erd--normalize-seq (and data (alist-get 'tables data)))))
         (if (null tables)
             (message "No tables found for ERD (%s)" (or schema-name conn-id))
           (let* ((table-count (length tables))
                  (barrier (dbear-async-barrier-create
                            :count (* 3 table-count)
                            :timeout 30
                            :callback
                            (lambda (results errors)
                              (dbear-async-barrier-report-errors errors "erd-schema")
                              (let ((details nil))
                                (dolist (tbl tables)
                                  (let* ((tname (alist-get 'name tbl))
                                         (tschema (or schema-name (alist-get 'schema tbl)))
                                         (tcat (or catalog-name (alist-get 'catalog tbl)))
                                         (tkey (dbear-erd--table-key tcat tschema tname))
                                         (col-resp (alist-get (cons tkey 'columns) results nil nil #'equal))
                                         (pk-resp (alist-get (cons tkey 'primary-keys) results nil nil #'equal))
                                         (fk-resp (alist-get (cons tkey 'foreign-keys) results nil nil #'equal))
                                         (cols (and col-resp (alist-get 'columns (alist-get 'data col-resp))))
                                         (pks (and pk-resp (alist-get 'primary_keys (alist-get 'data pk-resp))))
                                         (fks (and fk-resp (alist-get 'foreign_keys (alist-get 'data fk-resp)))))
                                    (push (cons tkey (list :columns cols
                                                           :primary-keys pks
                                                           :foreign-keys fks))
                                          details)))
                                (let ((erd-data (dbear-erd--build-schema-data tables details)))
                                  (dbear-erd-show (plist-get erd-data :entities)
                                                  (plist-get erd-data :associations)
                                                  conn-id
                                                  (or schema-name
                                                      (alist-get 'schema (car tables))
                                                      conn-id))))))))
             (dolist (tbl tables)
               (let* ((tname (alist-get 'name tbl))
                      (tschema (or schema-name (alist-get 'schema tbl)))
                      (tcat (or catalog-name (alist-get 'catalog tbl)))
                      (tkey (dbear-erd--table-key tcat tschema tname)))
                 (dbear-core-metadata
                  conn-id "columns" :catalog tcat :schema tschema :table tname
                  :callback (dbear-async-barrier-cb barrier (cons tkey 'columns))
                  :error-callback (dbear-async-barrier-err barrier (cons tkey 'columns)))
                 (dbear-core-metadata
                  conn-id "primary_keys" :catalog tcat :schema tschema :table tname
                  :callback (dbear-async-barrier-cb barrier (cons tkey 'primary-keys))
                  :error-callback (dbear-async-barrier-err barrier (cons tkey 'primary-keys)))
                 (dbear-core-metadata
                  conn-id "foreign_keys" :catalog tcat :schema tschema :table tname
                  :callback (dbear-async-barrier-cb barrier (cons tkey 'foreign-keys))
                  :error-callback (dbear-async-barrier-err barrier (cons tkey 'foreign-keys)))))))))
     :error-callback
     (lambda (err)
       (message "Failed to load tables for ERD: %s" err)))))

;;; Neighborhood Depth Filter (Sub-ERD)

(defun dbear-erd--subgraph-by-depth (entities associations root-table depth)
  "Return `(:entities ... :associations ...)' within DEPTH FK hops of ROOT-TABLE."
  (let ((adj (make-hash-table :test 'equal))
        (visited (make-hash-table :test 'equal))
        (frontier (list root-table)))
    (dolist (a associations)
      (let ((src (plist-get a :sourceTable))
            (tgt (plist-get a :targetTable)))
        (push tgt (gethash src adj))
        (push src (gethash tgt adj))))
    (puthash root-table 0 visited)
    (dotimes (step (max 0 depth))
      (let ((next-frontier nil))
        (dolist (node frontier)
          (dolist (nbr (gethash node adj))
            (unless (gethash nbr visited)
              (puthash nbr (1+ step) visited)
              (push nbr next-frontier))))
        (setq frontier next-frontier)))
    (list :entities (cl-remove-if-not
                     (lambda (e) (gethash (plist-get e :name) visited))
                     entities)
          :associations (cl-remove-if-not
                         (lambda (a)
                           (and (gethash (plist-get a :sourceTable) visited)
                                (gethash (plist-get a :targetTable) visited)))
                         associations))))

;;;###autoload
(defun dbear-erd-filter-neighborhood (root-table depth)
  "Display a focused sub-ERD containing tables within DEPTH FK hops of ROOT-TABLE."
  (interactive
   (let ((names (mapcar (lambda (e) (plist-get e :name)) dbear-erd--entities)))
     (unless names
       (user-error "No ERD entities loaded in this buffer"))
     (list (completing-read "Center table for sub-ERD: " names nil t)
           (read-number "FK hop depth (1 or 2): " 1))))
  (let ((sub (dbear-erd--subgraph-by-depth
              dbear-erd--entities dbear-erd--associations root-table depth)))
    (dbear-erd-show (plist-get sub :entities)
                    (plist-get sub :associations)
                    dbear-erd--connection-id
                    (format "%s (%s +%d)" (or dbear-erd--schema-name "ERD") root-table depth))))

;;; ERD Layout Persistence (save/restore custom node positions per schema)

(defcustom dbear-erd-layouts-dir (expand-file-name "~/.dbear/erd-layouts")
  "Directory for persisted custom ERD node coordinates."
  :type 'directory
  :group 'dbear-erd)

(defun dbear-erd--layout-file (schema-name)
  "Return persisted layout file path for SCHEMA-NAME."
  (let ((safe (replace-regexp-in-string "[^A-Za-z0-9._-]+" "_" (or schema-name "default"))))
    (expand-file-name (concat safe ".eld") dbear-erd-layouts-dir)))

(defun dbear-erd-save-layout (&optional schema-name)
  "Save current ERD node coordinates for SCHEMA-NAME to `dbear-erd-layouts-dir'."
  (interactive)
  (unless dbear-erd--graph
    (user-error "No ERD graph loaded"))
  (let* ((sname (or schema-name dbear-erd--schema-name "default"))
         (file (dbear-erd--layout-file sname))
         (coords (mapcar (lambda (n)
                           (list (dbear-erd-node-name n)
                                 (dbear-erd-node-x n)
                                 (dbear-erd-node-y n)))
                         (dbear-erd-graph-nodes dbear-erd--graph))))
    (make-directory (file-name-directory file) t)
    (with-temp-file file
      (prin1 coords (current-buffer))
      (insert "\n"))
    (message "Saved ERD layout (%d nodes) to %s" (length coords) file)
    file))

(defun dbear-erd-load-layout (&optional schema-name)
  "Restore saved ERD node coordinates for SCHEMA-NAME if available."
  (interactive)
  (let* ((sname (or schema-name dbear-erd--schema-name "default"))
         (file (dbear-erd--layout-file sname)))
    (when (and dbear-erd--graph (file-exists-p file))
      (let ((coords (with-temp-buffer
                      (insert-file-contents file)
                      (unless (zerop (buffer-size)) (read (current-buffer))))))
        (dolist (entry coords)
          (when-let* ((node (cl-find-if (lambda (n) (equal (dbear-erd-node-name n) (nth 0 entry)))
                                        (dbear-erd-graph-nodes dbear-erd--graph))))
            (setf (dbear-erd-node-x node) (nth 1 entry))
            (setf (dbear-erd-node-y node) (nth 2 entry))))
        (dbear-erd--render nil)
        (message "Restored ERD layout from %s" file)
        coords))))

;;;###autoload
(defun dbear-erd-demo ()
  "Show a demo ERD with mock e-commerce schema."
  (interactive)
  (let* ((mock-data (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock-data :entities))
         (associations (plist-get mock-data :associations)))
    (dbear-erd-show entities associations nil "E-Commerce Demo")))

(provide 'dbear-erd)
;;; dbear-erd.el ends here
