;;; dbear-erd-render.el --- SVG rendering for ERD diagrams -*- lexical-binding: t; -*-

;; Copyright (C) 2025

;; Author: DBear Team
;; Keywords: database, erd, svg, rendering

;; This file is part of DBear.

;; This program is free software; you can redistribute it and/or modify
;; it under the terms of the GNU General Public License as published by
;; the Free Software Foundation, either version 3 of the License, or
;; (at your option) any later version.

;;; Commentary:

;; This module provides SVG rendering for ERD diagrams.
;; It takes a laid-out graph (from dbear-erd-layout) and produces
;; an SVG image that can be displayed in Emacs.
;;
;; Features:
;; - Entity boxes with header and attribute list
;; - Relationship lines with orthogonal routing
;; - Crow's foot notation for cardinality
;; - Customizable colors and styles
;; - Interactive elements (clickable entities)

;;; Code:

(require 'svg)
(require 'dom)
(require 'dbear-erd-layout)

;;; Customization

(defgroup dbear-erd-render nil
  "ERD rendering settings."
  :group 'dbear)

;;; Theme Support - DBeaver-style color schemes

(defcustom dbear-erd-render-theme 'light
  "Color theme for ERD diagrams.
Available themes: `light' (default), `dark', or `auto' (match Emacs frame)."
  :type '(choice (const :tag "Light" light)
                 (const :tag "Dark" dark)
                 (const :tag "Auto (match Emacs frame)" auto))
  :group 'dbear-erd-render)

(defun dbear-erd-render--effective-theme ()
  "Resolve `dbear-erd-render-theme' to `light' or `dark'."
  (if (eq dbear-erd-render-theme 'auto)
      (if (fboundp 'dbear-faces-theme-mode)
          (dbear-faces-theme-mode)
        (or (frame-parameter nil 'background-mode) 'light))
    dbear-erd-render-theme))

;; DBeaver Light Theme Colors (from plugin.xml defaults)
(defconst dbear-erd-theme-light
  '(:background "#FFFFFF"
    :entity-header "#008FCF"           ; DBeaver default blue (0,143,207)
    :entity-header-primary "#FF8040"   ; Primary entity (255,128,64)
    :entity-body "#FFFEF0"             ; Light cream (INFO_BACKGROUND)
    :entity-stroke "#008FCF"           ; Same as header
    :entity-name-fg "#333333"          ; Dark text
    :attr-background "#FFFFFF"         ; White
    :attr-foreground "#333333"         ; Dark text
    :attr-type-color "#666666"         ; Gray for types
    :lines-foreground "#008FCF"        ; Blue lines (0,143,207)
    :search-highlight "#FFE664"        ; Yellow (255,230,100)
    :fk-highlight "#A5E187"            ; Green (165,225,135)
    :note-background "#FFFEF0"
    :note-foreground "#333333"
    ;; Multi-schema border colors
    :border-colors ["#77CE82"          ; Green (119,206,130)
                    "#CE3F22"          ; Red (206,63,34)
                    "#F28423"          ; Orange (242,132,35)
                    "#7C2613"          ; Dark red (124,38,19)
                    "#9DD6F5"          ; Light blue (157,214,245)
                    "#AD8C7F"          ; Brown (173,140,127)
                    "#F9D6CD"]         ; Pink (249,214,205)
    ;; Multi-schema header colors
    :header-colors ["#CCC0B8"          ; Beige (204,192,184)
                    "#E4FFB5"          ; Light green (228,255,181)
                    "#FFFFFF"          ; White
                    "#DBE5F1"          ; Light blue (219,229,241)
                    "#F8D6CD"          ; Pink (248,214,205)
                    "#FBD8A6"          ; Peach (251,216,166)
                    "#E1DDFC"])        ; Lavender (225,221,252)
  "DBeaver-style light theme colors.")

;; DBeaver Dark Theme Colors (from e4-dark-erd-editor.css)
(defconst dbear-erd-theme-dark
  '(:background "#2F2F2F"              ; Dark gray (47,47,47)
    :entity-header "#202020"           ; Darker (32,32,32)
    :entity-header-primary "#804020"   ; Orange-brown (128,64,32)
    :entity-body "#404040"             ; Medium gray (64,64,64)
    :entity-stroke "#0064AE"           ; Blue (0,100,174)
    :entity-name-fg "#C4C4C4"          ; Light gray (196,196,196)
    :attr-background "#404040"         ; Medium gray
    :attr-foreground "#C4C4C4"         ; Light gray
    :attr-type-color "#888888"         ; Lighter gray for types
    :lines-foreground "#0064AE"        ; Blue (0,100,174)
    :search-highlight "#9B8200"        ; Dark yellow (155,130,0)
    :fk-highlight "#417D23"            ; Dark green (65,125,35)
    :note-background "#404040"
    :note-foreground "#C4C4C4"
    ;; Same border/header colors work for dark theme
    :border-colors ["#77CE82" "#CE3F22" "#F28423" "#7C2613" "#9DD6F5" "#AD8C7F" "#F9D6CD"]
    :header-colors ["#4A4540" "#3A4A30" "#505050" "#3A4050" "#4A3A38" "#4A4030" "#3A3850"])
  "DBeaver-style dark theme colors.")

(defun dbear-erd-render--get-theme ()
  "Get current theme colors."
  (if (eq (dbear-erd-render--effective-theme) 'dark)
      dbear-erd-theme-dark
    dbear-erd-theme-light))

(defun dbear-erd-render--color (key)
  "Get color for KEY from current theme."
  (plist-get (dbear-erd-render--get-theme) key))

;;; Entity Styling

(defcustom dbear-erd-render-entity-stroke-width 2
  "Stroke width for entity boxes (DBeaver default: 2)."
  :type 'number
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-entity-corner-radius 0
  "Corner radius for entity boxes (DBeaver uses 0 - sharp corners)."
  :type 'number
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-header-height 26
  "Height of entity header."
  :type 'number
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-header-font-size 12
  "Font size for entity header."
  :type 'number
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-attr-font-size 11
  "Font size for attributes."
  :type 'number
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-attr-line-height 20
  "Line height for attributes."
  :type 'number
  :group 'dbear-erd-render)

;;; Edge Styling

(defcustom dbear-erd-render-edge-stroke-width 1
  "Stroke width for relationship lines."
  :type 'number
  :group 'dbear-erd-render)

;;; Icons (using Unicode symbols like DBeaver)

(defcustom dbear-erd-render-pk-icon "🔑"
  "Icon for primary key columns."
  :type 'string
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-fk-icon "🔗"
  "Icon for foreign key columns."
  :type 'string
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-column-icon "○"
  "Icon for regular columns."
  :type 'string
  :group 'dbear-erd-render)

;;; Layout

(defcustom dbear-erd-render-padding 40
  "Padding around the diagram."
  :type 'number
  :group 'dbear-erd-render)

;;; Shadow Effect (DBeaver-style)

(defcustom dbear-erd-render-shadow-enabled t
  "Enable drop shadow on entity boxes."
  :type 'boolean
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-shadow-offset 3
  "Shadow offset in pixels."
  :type 'number
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-shadow-color "rgba(0,0,0,0.15)"
  "Shadow color."
  :type 'string
  :group 'dbear-erd-render)

;;; Selection Highlight Colors

(defcustom dbear-erd-render-selection-color "#FF6B35"
  "Color for selected entity border."
  :type 'string
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-selection-stroke-width 4
  "Stroke width for selected entity border."
  :type 'number
  :group 'dbear-erd-render)

(defcustom dbear-erd-render-edge-selected-width 3
  "Stroke width for selected edge."
  :type 'number
  :group 'dbear-erd-render)

;;; Main Rendering Function

(cl-defun dbear-erd-render-graph (graph &key selected-entity selected-edge)
  "Render GRAPH as SVG.
GRAPH should be a laid-out `dbear-erd-graph' structure.
SELECTED-ENTITY is the name of the currently selected entity.
SELECTED-EDGE is the currently selected edge object.
Returns an SVG object that can be inserted with `svg-insert-image'."
  (let* ((bounds (dbear-erd-layout-get-bounds graph))
         (shadow-extra (if dbear-erd-render-shadow-enabled 
                          dbear-erd-render-shadow-offset 0))
         (width (+ (plist-get bounds :width) 
                   (* 2 dbear-erd-render-padding)
                   shadow-extra))
         (height (+ (plist-get bounds :height)
                    (* 2 dbear-erd-render-padding)
                    shadow-extra))
         (offset-x (- dbear-erd-render-padding (plist-get bounds :x)))
         (offset-y (- dbear-erd-render-padding (plist-get bounds :y)))
         (svg (svg-create width height)))
    
    ;; Background
    (svg-rectangle svg 0 0 width height
                   :fill (dbear-erd-render--color :background))
    
    ;; Define markers and filters
    (dbear-erd-render--define-markers svg)
    (when dbear-erd-render-shadow-enabled
      (dbear-erd-render--define-shadow-filter svg))
    
    ;; Render edges first (behind nodes)
    (dolist (edge (dbear-erd-graph-edges graph))
      (let* ((source-name (dbear-erd-node-name (dbear-erd-edge-source edge)))
             (target-name (dbear-erd-node-name (dbear-erd-edge-target edge)))
             (is-connected (and selected-entity
                                (or (equal source-name selected-entity)
                                    (equal target-name selected-entity)))))
        (dbear-erd-render--edge svg edge offset-x offset-y
                                :selected (or (eq edge selected-edge) is-connected))))
    
    ;; Render nodes
    (let ((node-index 0))
      (dolist (node (dbear-erd-graph-nodes graph))
        (dbear-erd-render--node svg node offset-x offset-y node-index
                                :selected (equal (dbear-erd-node-name node) selected-entity))
        (setq node-index (1+ node-index))))
    
    svg))

;;; Marker Definitions

(defun dbear-erd-render--define-shadow-filter (svg)
  "Define drop shadow filter for entity boxes."
  (let* ((defs (or (dom-by-tag svg 'defs)
                   (let ((d (dom-node 'defs)))
                     (dom-append-child svg d)
                     d)))
         (filter (dom-node 'filter
                           `((id . "shadow")
                             (x . "-20%")
                             (y . "-20%")
                             (width . "140%")
                             (height . "140%")))))
    (dom-append-child
     filter
     (dom-node 'feDropShadow
               `((dx . ,(number-to-string dbear-erd-render-shadow-offset))
                 (dy . ,(number-to-string dbear-erd-render-shadow-offset))
                 (stdDeviation . "2")
                 (flood-color . "#000000")
                 (flood-opacity . "0.15"))))
    (dom-append-child defs filter)))

(defun dbear-erd-render--define-markers (svg)
  "Define SVG markers for arrows in SVG."
  (let ((defs (dom-node 'defs))
        (line-color (dbear-erd-render--color :lines-foreground)))
    ;; Arrow marker (IDEF1X style - filled triangle)
    (dom-append-child
     defs
     (dom-node 'marker
               `((id . "arrow")
                 (markerWidth . "10")
                 (markerHeight . "10")
                 (refX . "9")
                 (refY . "3")
                 (orient . "auto")
                 (markerUnits . "strokeWidth"))
               (dom-node 'path
                         `((d . "M0,0 L0,6 L9,3 z")
                           (fill . ,line-color)))))
    
    ;; Crow's foot - many (three lines spreading out)
    (dom-append-child
     defs
     (dom-node 'marker
               `((id . "crowsfoot-many")
                 (markerWidth . "12")
                 (markerHeight . "12")
                 (refX . "0")
                 (refY . "6")
                 (orient . "auto")
                 (markerUnits . "strokeWidth"))
               (dom-node 'path
                         `((d . "M0,6 L12,0 M0,6 L12,6 M0,6 L12,12")
                           (stroke . ,line-color)
                           (stroke-width . "1.5")
                           (fill . "none")))))
    
    ;; Crow's foot - one (single vertical line)
    (dom-append-child
     defs
     (dom-node 'marker
               `((id . "crowsfoot-one")
                 (markerWidth . "12")
                 (markerHeight . "12")
                 (refX . "0")
                 (refY . "6")
                 (orient . "auto")
                 (markerUnits . "strokeWidth"))
               (dom-node 'line
                         `((x1 . "0")
                           (y1 . "0")
                           (x2 . "0")
                           (y2 . "12")
                           (stroke . ,line-color)
                           (stroke-width . "1.5")))))
    
    ;; IDEF1X - identifying relationship (solid dot)
    (dom-append-child
     defs
     (dom-node 'marker
               `((id . "idef1x-identifying")
                 (markerWidth . "8")
                 (markerHeight . "8")
                 (refX . "4")
                 (refY . "4")
                 (orient . "auto"))
               (dom-node 'circle
                         `((cx . "4")
                           (cy . "4")
                           (r . "3")
                           (fill . ,line-color)))))
    
    ;; IDEF1X - non-identifying relationship (diamond)
    (dom-append-child
     defs
     (dom-node 'marker
               `((id . "idef1x-non-identifying")
                 (markerWidth . "10")
                 (markerHeight . "10")
                 (refX . "5")
                 (refY . "5")
                 (orient . "auto"))
               (dom-node 'path
                         `((d . "M5,0 L10,5 L5,10 L0,5 Z")
                           (fill . ,(dbear-erd-render--color :background))
                           (stroke . ,line-color)
                           (stroke-width . "1")))))
    
    (dom-append-child svg defs)))

;;; Node Rendering

(cl-defun dbear-erd-render--node (svg node offset-x offset-y &optional node-index &key selected)
  "Render NODE on SVG with OFFSET-X and OFFSET-Y.
NODE-INDEX is used for multi-schema color assignment.
SELECTED indicates if this node is currently selected."
  (let* ((x (+ (dbear-erd-node-x node) offset-x))
         (y (+ (dbear-erd-node-y node) offset-y))
         (width (dbear-erd-node-width node))
         (height (dbear-erd-node-height node))
         (name (dbear-erd-node-name node))
         (data (dbear-erd-node-data node))
         (attributes (plist-get data :attributes))
         (is-primary (plist-get data :isPrimary))
         (schema-index (or (plist-get data :schemaIndex) 0))
         ;; Get colors based on entity type
         (header-color (dbear-erd-render--get-header-color is-primary schema-index))
         (border-color (if selected
                          dbear-erd-render-selection-color
                        (dbear-erd-render--get-border-color schema-index)))
         (stroke-width (if selected
                          dbear-erd-render-selection-stroke-width
                        dbear-erd-render-entity-stroke-width))
         (body-color (dbear-erd-render--color :attr-background))
         (group (dom-node 'g `((id . ,(format "entity-%s" name))
                               (class . ,(if selected "erd-entity selected" "erd-entity"))
                               ,@(when dbear-erd-render-shadow-enabled
                                   '((filter . "url(#shadow)")))))))
    
    ;; Selection glow effect (behind entity)
    (when selected
      (dom-append-child
       group
       (dom-node 'rect
                 `((x . ,(number-to-string (- x 3)))
                   (y . ,(number-to-string (- y 3)))
                   (width . ,(number-to-string (+ width 6)))
                   (height . ,(number-to-string (+ height 6)))
                   (fill . "none")
                   (stroke . ,dbear-erd-render-selection-color)
                   (stroke-width . "2")
                   (stroke-opacity . "0.4")
                   (rx . ,(number-to-string (+ dbear-erd-render-entity-corner-radius 2)))
                   (ry . ,(number-to-string (+ dbear-erd-render-entity-corner-radius 2)))))))
    
    ;; Entity box background (body area)
    (dom-append-child
     group
     (dom-node 'rect
               `((x . ,(number-to-string x))
                 (y . ,(number-to-string y))
                 (width . ,(number-to-string width))
                 (height . ,(number-to-string height))
                 (fill . ,body-color)
                 (stroke . ,border-color)
                 (stroke-width . ,(number-to-string stroke-width))
                 (rx . ,(number-to-string dbear-erd-render-entity-corner-radius))
                 (ry . ,(number-to-string dbear-erd-render-entity-corner-radius)))))
    
    ;; Header background (DBeaver style - full width colored header)
    (dom-append-child
     group
     (dom-node 'rect
               `((x . ,(number-to-string (1+ x)))
                 (y . ,(number-to-string (1+ y)))
                 (width . ,(number-to-string (- width 2)))
                 (height . ,(number-to-string (- dbear-erd-render-header-height 1)))
                 (fill . ,header-color)
                 (rx . ,(number-to-string (max 0 (1- dbear-erd-render-entity-corner-radius))))
                 (ry . ,(number-to-string (max 0 (1- dbear-erd-render-entity-corner-radius)))))))
    
    ;; Cover bottom corners of header (make it square at bottom)
    (when (> dbear-erd-render-entity-corner-radius 0)
      (dom-append-child
       group
       (dom-node 'rect
                 `((x . ,(number-to-string (1+ x)))
                   (y . ,(number-to-string (+ y (- dbear-erd-render-header-height 
                                                   dbear-erd-render-entity-corner-radius))))
                   (width . ,(number-to-string (- width 2)))
                   (height . ,(number-to-string dbear-erd-render-entity-corner-radius))
                   (fill . ,header-color)))))
    
    ;; Header text (centered vertically, left-aligned with padding)
    (let ((text-color (dbear-erd-render--contrast-color header-color)))
      (dom-append-child
       group
       (dom-node 'text
                 `((x . ,(number-to-string (+ x 8)))
                   (y . ,(number-to-string (+ y (/ dbear-erd-render-header-height 2) 4)))
                   (font-family . "Segoe UI, Arial, sans-serif")
                   (font-size . ,(number-to-string dbear-erd-render-header-font-size))
                   (font-weight . "bold")
                   (fill . ,text-color))
                 name)))
    
    ;; Separator line between header and attributes
    (dom-append-child
     group
     (dom-node 'line
               `((x1 . ,(number-to-string x))
                 (y1 . ,(number-to-string (+ y dbear-erd-render-header-height)))
                 (x2 . ,(number-to-string (+ x width)))
                 (y2 . ,(number-to-string (+ y dbear-erd-render-header-height)))
                 (stroke . ,border-color)
                 (stroke-width . "1"))))
    
    ;; Separate PK and regular attributes (DBeaver style)
    (let* ((pk-attrs (cl-remove-if-not (lambda (a) (plist-get a :isPrimaryKey)) attributes))
           (other-attrs (cl-remove-if (lambda (a) (plist-get a :isPrimaryKey)) attributes))
           (attr-y (+ y dbear-erd-render-header-height 3)))
      
      ;; Render PK attributes first
      (dolist (attr pk-attrs)
        (dbear-erd-render--attribute group attr x attr-y width)
        (setq attr-y (+ attr-y dbear-erd-render-attr-line-height)))
      
      ;; Separator between PK and other attributes (if both exist)
      (when (and pk-attrs other-attrs)
        (dom-append-child
         group
         (dom-node 'line
                   `((x1 . ,(number-to-string (+ x 5)))
                     (y1 . ,(number-to-string (- attr-y 2)))
                     (x2 . ,(number-to-string (+ x width -5)))
                     (y2 . ,(number-to-string (- attr-y 2)))
                     (stroke . ,(dbear-erd-render--color :lines-foreground))
                     (stroke-width . "0.5")
                     (stroke-dasharray . "2,2")))))
      
      ;; Render other attributes
      (dolist (attr other-attrs)
        (dbear-erd-render--attribute group attr x attr-y width)
        (setq attr-y (+ attr-y dbear-erd-render-attr-line-height))))
    
    (dom-append-child svg group)))

(defun dbear-erd-render--get-header-color (is-primary schema-index)
  "Get header color based on IS-PRIMARY and SCHEMA-INDEX."
  (cond
   (is-primary (dbear-erd-render--color :entity-header-primary))
   ((and schema-index (> schema-index 0))
    (let ((colors (dbear-erd-render--color :header-colors)))
      (aref colors (mod (1- schema-index) (length colors)))))
   (t (dbear-erd-render--color :entity-header))))

(defun dbear-erd-render--get-border-color (schema-index)
  "Get border color based on SCHEMA-INDEX."
  (if (and schema-index (> schema-index 0))
      (let ((colors (dbear-erd-render--color :border-colors)))
        (aref colors (mod (1- schema-index) (length colors))))
    (dbear-erd-render--color :entity-stroke)))

(defun dbear-erd-render--contrast-color (bg-color)
  "Return black or white depending on BG-COLOR brightness."
  (if (string-prefix-p "#" bg-color)
      (let* ((r (string-to-number (substring bg-color 1 3) 16))
             (g (string-to-number (substring bg-color 3 5) 16))
             (b (string-to-number (substring bg-color 5 7) 16))
             ;; Relative luminance formula
             (luminance (+ (* 0.299 r) (* 0.587 g) (* 0.114 b))))
        (if (> luminance 128) "#333333" "#FFFFFF"))
    "#333333"))

(defun dbear-erd-render--attribute (group attr x y width)
  "Render ATTR in GROUP at position X, Y with WIDTH."
  (let* ((attr-name (plist-get attr :name))
         (attr-type (or (plist-get attr :dataType) ""))
         (is-pk (plist-get attr :isPrimaryKey))
         (is-fk (plist-get attr :isForeignKey))
         (is-nullable (plist-get attr :isNullable))
         (icon (cond (is-pk dbear-erd-render-pk-icon)
                     (is-fk dbear-erd-render-fk-icon)
                     (t dbear-erd-render-column-icon)))
         (text-y (+ y 14))
         (attr-fg (dbear-erd-render--color :attr-foreground))
         (type-fg (dbear-erd-render--color :attr-type-color)))
    
    ;; Icon (with color coding)
    (dom-append-child
     group
     (dom-node 'text
               `((x . ,(number-to-string (+ x 6)))
                 (y . ,(number-to-string text-y))
                 (font-family . "Segoe UI, Arial, sans-serif")
                 (font-size . ,(number-to-string (1- dbear-erd-render-attr-font-size)))
                 (fill . ,(cond (is-pk "#D4AF37")  ; Gold for PK
                               (is-fk "#4A90D9")  ; Blue for FK
                               (t type-fg))))     ; Gray for regular
               icon))
    
    ;; Attribute name
    (dom-append-child
     group
     (dom-node 'text
               `((x . ,(number-to-string (+ x 22)))
                 (y . ,(number-to-string text-y))
                 (font-family . "Segoe UI, Arial, sans-serif")
                 (font-size . ,(number-to-string dbear-erd-render-attr-font-size))
                 (font-weight . ,(if is-pk "bold" "normal"))
                 (fill . ,attr-fg))
               attr-name))
    
    ;; Attribute type (right-aligned, smaller font)
    (dom-append-child
     group
     (dom-node 'text
               `((x . ,(number-to-string (+ x width -8)))
                 (y . ,(number-to-string text-y))
                 (font-family . "Segoe UI, Arial, sans-serif")
                 (font-size . ,(number-to-string (- dbear-erd-render-attr-font-size 1)))
                 (fill . ,type-fg)
                 (text-anchor . "end"))
               (concat attr-type
                       (unless is-nullable " NOT NULL"))))))

;;; Edge Rendering

(defcustom dbear-erd-render-notation 'idef1x
  "ERD notation style.
Available: `idef1x' (default), `crowsfoot'."
  :type '(choice (const :tag "IDEF1X" idef1x)
                 (const :tag "Crow's Foot" crowsfoot))
  :group 'dbear-erd-render)

(cl-defun dbear-erd-render--edge (svg edge offset-x offset-y &key selected)
  "Render EDGE on SVG with OFFSET-X and OFFSET-Y.
SELECTED indicates if this edge is currently selected."
  (let* ((points (dbear-erd-edge-points edge))
         (label (dbear-erd-edge-label edge))
         (source (dbear-erd-edge-source edge))
         (target (dbear-erd-edge-target edge))
         (data (dbear-erd-edge-data edge))
         (cardinality (or (plist-get data :cardinality) "1:N"))
         (line-color (if selected
                        dbear-erd-render-selection-color
                      (dbear-erd-render--color :lines-foreground)))
         (stroke-width (if selected
                          dbear-erd-render-edge-selected-width
                        dbear-erd-render-edge-stroke-width)))
    
    (when (and points (>= (length points) 2))
      ;; Shorten path to not overlap with entity boxes
      (let* ((shortened-points (dbear-erd-render--shorten-path points 5))
             (path-data (dbear-erd-render--points-to-path shortened-points offset-x offset-y))
             (marker-end (if (eq dbear-erd-render-notation 'crowsfoot)
                            "url(#crowsfoot-many)"
                          "url(#idef1x-identifying)"))
             (marker-start (when (eq dbear-erd-render-notation 'crowsfoot)
                            "url(#crowsfoot-one)")))
        
        ;; Selection glow effect (behind edge)
        (when selected
          (dom-append-child
           svg
           (dom-node 'path
                     `((d . ,path-data)
                       (stroke . ,dbear-erd-render-selection-color)
                       (stroke-width . "6")
                       (stroke-opacity . "0.3")
                       (fill . "none")
                       (stroke-linejoin . "round")
                       (class . "erd-edge-glow")))))
        
        ;; Main line (DBeaver style - clean orthogonal lines)
        (dom-append-child
         svg
         (dom-node 'path
                   `((d . ,path-data)
                     (stroke . ,line-color)
                     (stroke-width . ,(number-to-string stroke-width))
                     (fill . "none")
                     (stroke-linejoin . "round")
                     ,@(when marker-start `((marker-start . ,marker-start)))
                     (marker-end . ,marker-end)
                     (class . ,(if selected "erd-edge selected" "erd-edge")))))
        
        ;; Cardinality labels at both ends
        (dbear-erd-render--cardinality-labels svg shortened-points offset-x offset-y 
                                              cardinality line-color selected)
        
        ;; FK constraint label (at midpoint, with background for readability)
        (when (and label (not (string-empty-p label)))
          (let* ((best-p1 (car shortened-points))
                 (best-p2 (cadr shortened-points))
                 (best-len -1)
                 (_ (let ((pts shortened-points))
                      (while (cdr pts)
                        (let* ((a (car pts))
                               (b (cadr pts))
                               (seg-len (+ (abs (- (car b) (car a)))
                                           (abs (- (cdr b) (cdr a))))))
                          (when (> seg-len best-len)
                            (setq best-len seg-len
                                  best-p1 a
                                  best-p2 b)))
                        (setq pts (cdr pts)))))
                 (mid-x (+ (/ (+ (car best-p1) (car best-p2)) 2) offset-x))
                 (mid-y (+ (/ (+ (cdr best-p1) (cdr best-p2)) 2) offset-y -6))
                 (font-size (if selected 10 9))
                 ;; Estimate text width: ~6px per char for 9pt, ~7px for 10pt
                 (char-width (if selected 7 6))
                 (text-width (* (length label) char-width))
                 (padding 10)
                 (bg-width (+ text-width padding))
                 (bg-height 15)
                 (label-bg-color (if selected
                                     dbear-erd-render-selection-color
                                   (dbear-erd-render--color :bg-color)))
                 (label-border-color (if selected
                                         dbear-erd-render-selection-color
                                       (dbear-erd-render--color :border-color))))
            ;; Label background
            (dom-append-child
             svg
             (dom-node 'rect
                       `((x . ,(number-to-string (- mid-x (/ bg-width 2))))
                         (y . ,(number-to-string (- mid-y 11)))
                         (width . ,(number-to-string bg-width))
                         (height . ,(number-to-string bg-height))
                         (fill . ,label-bg-color)
                         (fill-opacity . "0.94")
                         (stroke . ,label-border-color)
                         (stroke-width . "0.75")
                         (rx . "3")
                         (ry . "3"))))
            ;; Label text
            (dom-append-child
             svg
             (dom-node 'text
                       `((x . ,(number-to-string mid-x))
                         (y . ,(number-to-string mid-y))
                         (font-family . "Segoe UI, Arial, sans-serif")
                         (font-size . ,(number-to-string font-size))
                         (font-weight . ,(if selected "bold" "normal"))
                         (fill . ,(if selected "#FFFFFF" (dbear-erd-render--color :attr-color)))
                         (text-anchor . "middle"))
                       label))))))))

(defun dbear-erd-render--shorten-path (points amount)
  "Shorten POINTS path by AMOUNT pixels at both ends.
Returns a new list without modifying the original POINTS."
  (when (>= (length points) 2)
    ;; Make a deep copy to avoid modifying original edge points
    (let* ((result (mapcar (lambda (p) (cons (car p) (cdr p))) points))
           (first (car result))
           (second (cadr result))
           (last-cell (last result))
           (last-pt (car last-cell))
           (second-last (car (last result 2))))
      ;; Shorten start
      (let* ((dx1 (- (car second) (car first)))
             (dy1 (- (cdr second) (cdr first)))
             (len1 (sqrt (+ (* dx1 dx1) (* dy1 dy1)))))
        (when (> len1 amount)
          (setcar result (cons (+ (car first) (round (* amount (/ dx1 len1))))
                               (+ (cdr first) (round (* amount (/ dy1 len1))))))))
      ;; Shorten end
      (let* ((dx2 (- (car second-last) (car last-pt)))
             (dy2 (- (cdr second-last) (cdr last-pt)))
             (len2 (sqrt (+ (* dx2 dx2) (* dy2 dy2)))))
        (when (> len2 amount)
          (setcar last-cell (cons (+ (car last-pt) (round (* amount (/ dx2 len2))))
                                  (+ (cdr last-pt) (round (* amount (/ dy2 len2))))))))
      result)))

(defun dbear-erd-render--cardinality-labels (svg points offset-x offset-y cardinality line-color selected)
  "Render cardinality labels for edge.
SVG is the target, POINTS are edge points, OFFSET-X/Y are offsets.
CARDINALITY is like \"1:N\", LINE-COLOR is the text color, SELECTED for highlight."
  (when (and points (>= (length points) 2))
    (let* ((parts (split-string cardinality ":"))
           (source-card (or (car parts) "1"))
           (target-card (or (cadr parts) "N"))
           ;; Source label position (near first point)
           (first (car points))
           (second (cadr points))
           (src-x (+ (car first) offset-x))
           (src-y (+ (cdr first) offset-y))
           ;; Offset label based on direction
           (dx1 (- (car second) (car first)))
           (dy1 (- (cdr second) (cdr first)))
           (src-label-x (+ src-x (if (> (abs dx1) (abs dy1)) 
                                    (if (> dx1 0) 20 -20) 
                                  0)))
           (src-label-y (+ src-y (if (<= (abs dx1) (abs dy1))
                                    (if (> dy1 0) 15 -10)
                                  -5)))
           ;; Target label position (near last point)
           (last-pt (car (last points)))
           (second-last (car (last points 2)))
           (tgt-x (+ (car last-pt) offset-x))
           (tgt-y (+ (cdr last-pt) offset-y))
           (dx2 (- (car second-last) (car last-pt)))
           (dy2 (- (cdr second-last) (cdr last-pt)))
           (tgt-label-x (+ tgt-x (if (> (abs dx2) (abs dy2))
                                    (if (> dx2 0) 20 -20)
                                  0)))
           (tgt-label-y (+ tgt-y (if (<= (abs dx2) (abs dy2))
                                    (if (> dy2 0) 15 -10)
                                  -5)))
           (font-size (if selected "11" "10"))
           (font-weight (if selected "bold" "normal")))
      ;; Source cardinality (e.g., "1")
      (dom-append-child
       svg
       (dom-node 'text
                 `((x . ,(number-to-string src-label-x))
                   (y . ,(number-to-string src-label-y))
                   (font-family . "Segoe UI, Arial, sans-serif")
                   (font-size . ,font-size)
                   (font-weight . ,font-weight)
                   (fill . ,line-color)
                   (text-anchor . "middle"))
                 source-card))
      ;; Target cardinality (e.g., "N")
      (dom-append-child
       svg
       (dom-node 'text
                 `((x . ,(number-to-string tgt-label-x))
                   (y . ,(number-to-string tgt-label-y))
                   (font-family . "Segoe UI, Arial, sans-serif")
                   (font-size . ,font-size)
                   (font-weight . ,font-weight)
                   (fill . ,line-color)
                   (text-anchor . "middle"))
                 target-card)))))

(defun dbear-erd-render--points-to-path (points offset-x offset-y)
  "Convert POINTS to SVG path data with OFFSET-X and OFFSET-Y."
  (let ((first (car points))
        (rest (cdr points)))
    (concat
     (format "M %d,%d"
             (+ (car first) offset-x)
             (+ (cdr first) offset-y))
     (mapconcat (lambda (p)
                  (format " L %d,%d"
                          (+ (car p) offset-x)
                          (+ (cdr p) offset-y)))
                rest ""))))

;;; Utility Functions

(defun dbear-erd-render-to-string (svg)
  "Convert SVG to string representation."
  (with-temp-buffer
    (svg-print svg)
    (buffer-string)))

(defun dbear-erd-render-to-file (svg filename)
  "Save SVG to FILENAME."
  (with-temp-file filename
    (insert "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    (svg-print svg)))

(defun dbear-erd-render-insert-image (svg)
  "Insert SVG as an image at point."
  (let ((image (svg-image svg)))
    (insert-image image)))

;;; High-Level API

(defun dbear-erd-render-diagram (entities associations)
  "Build, layout, and render an ERD diagram.
ENTITIES is a list of entity plists.
ASSOCIATIONS is a list of association plists.
Returns an SVG object."
  (let ((graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    (dbear-erd-render-graph graph)))

(provide 'dbear-erd-render)
;;; dbear-erd-render.el ends here
