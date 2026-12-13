;;; dbear-faces.el --- DBear Face Definitions -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;; Author: DBear Team
;; Keywords: database, faces

;;; Commentary:
;;
;; This file defines all faces used by DBear for consistent styling.

;;; Code:

(defgroup dbear-faces nil
  "Faces used by DBear."
  :group 'dbear
  :group 'faces)

;;; Title and Header Faces

(defface dbear-title
  '((((class color) (background light))
     :foreground "DarkBlue" :weight bold :height 1.3)
    (((class color) (background dark))
     :foreground "SkyBlue" :weight bold :height 1.3))
  "Face for main titles."
  :group 'dbear-faces)

(defface dbear-header
  '((((class color) (background light))
     :foreground "DarkSlateGray" :weight bold :height 1.1)
    (((class color) (background dark))
     :foreground "LightSteelBlue" :weight bold :height 1.1))
  "Face for section headers."
  :group 'dbear-faces)

(defface dbear-subheader
  '((((class color) (background light))
     :foreground "SlateGray" :weight semi-bold)
    (((class color) (background dark))
     :foreground "LightSlateGray" :weight semi-bold))
  "Face for sub-headers."
  :group 'dbear-faces)

;;; Connection Status Faces

(defface dbear-connected
  '((((class color) (background light))
     :foreground "DarkGreen" :weight bold)
    (((class color) (background dark))
     :foreground "LightGreen" :weight bold))
  "Face for connected status."
  :group 'dbear-faces)

(defface dbear-disconnected
  '((((class color) (background light))
     :foreground "DarkRed" :weight bold)
    (((class color) (background dark))
     :foreground "IndianRed" :weight bold))
  "Face for disconnected status."
  :group 'dbear-faces)

(defface dbear-connecting
  '((((class color) (background light))
     :foreground "DarkOrange" :weight bold)
    (((class color) (background dark))
     :foreground "Orange" :weight bold))
  "Face for connecting status."
  :group 'dbear-faces)

;;; Database Object Faces

(defface dbear-database-name
  '((((class color) (background light))
     :foreground "DarkBlue" :weight bold)
    (((class color) (background dark))
     :foreground "CornflowerBlue" :weight bold))
  "Face for database names."
  :group 'dbear-faces)

(defface dbear-schema-name
  '((((class color) (background light))
     :foreground "DarkCyan")
    (((class color) (background dark))
     :foreground "Cyan"))
  "Face for schema names."
  :group 'dbear-faces)

(defface dbear-table-name
  '((((class color) (background light))
     :foreground "DarkGreen")
    (((class color) (background dark))
     :foreground "LightGreen"))
  "Face for table names."
  :group 'dbear-faces)

(defface dbear-view-name
  '((((class color) (background light))
     :foreground "DarkMagenta")
    (((class color) (background dark))
     :foreground "Orchid"))
  "Face for view names."
  :group 'dbear-faces)

(defface dbear-procedure-name
  '((((class color) (background light))
     :foreground "DarkOrange")
    (((class color) (background dark))
     :foreground "Orange"))
  "Face for procedure/function names."
  :group 'dbear-faces)

(defface dbear-column-name
  '((((class color) (background light))
     :foreground "SaddleBrown")
    (((class color) (background dark))
     :foreground "BurlyWood"))
  "Face for column names."
  :group 'dbear-faces)

(defface dbear-column-type
  '((((class color) (background light))
     :foreground "SlateGray" :slant italic)
    (((class color) (background dark))
     :foreground "LightSlateGray" :slant italic))
  "Face for column types."
  :group 'dbear-faces)

(defface dbear-primary-key
  '((((class color) (background light))
     :foreground "DarkGoldenrod" :weight bold)
    (((class color) (background dark))
     :foreground "Gold" :weight bold))
  "Face for primary key indicators."
  :group 'dbear-faces)

(defface dbear-foreign-key
  '((((class color) (background light))
     :foreground "DarkSlateBlue")
    (((class color) (background dark))
     :foreground "MediumSlateBlue"))
  "Face for foreign key indicators."
  :group 'dbear-faces)

(defface dbear-nullable
  '((((class color) (background light))
     :foreground "Gray50")
    (((class color) (background dark))
     :foreground "Gray60"))
  "Face for nullable indicators."
  :group 'dbear-faces)

(defface dbear-not-null
  '((((class color) (background light))
     :foreground "DarkRed")
    (((class color) (background dark))
     :foreground "Salmon"))
  "Face for NOT NULL indicators."
  :group 'dbear-faces)

;;; Query Result Faces

(defface dbear-result-header
  '((((class color) (background light))
     :background "LightSteelBlue" :foreground "Black" :weight bold)
    (((class color) (background dark))
     :background "SteelBlue4" :foreground "White" :weight bold))
  "Face for result table headers."
  :group 'dbear-faces)

(defface dbear-result-row-even
  '((((class color) (background light))
     :background "gray95")
    (((class color) (background dark))
     :background "gray20"))
  "Face for even result rows."
  :group 'dbear-faces)

(defface dbear-result-row-odd
  '((((class color) (background light))
     :background "white")
    (((class color) (background dark))
     :background "gray15"))
  "Face for odd result rows."
  :group 'dbear-faces)

(defface dbear-null-value
  '((((class color) (background light))
     :foreground "Gray60" :slant italic)
    (((class color) (background dark))
     :foreground "Gray50" :slant italic))
  "Face for NULL values."
  :group 'dbear-faces)

(defface dbear-number-value
  '((((class color) (background light))
     :foreground "DarkBlue")
    (((class color) (background dark))
     :foreground "LightSkyBlue"))
  "Face for numeric values."
  :group 'dbear-faces)

(defface dbear-string-value
  '((((class color) (background light))
     :foreground "DarkGreen")
    (((class color) (background dark))
     :foreground "LightGreen"))
  "Face for string values."
  :group 'dbear-faces)

(defface dbear-date-value
  '((((class color) (background light))
     :foreground "DarkMagenta")
    (((class color) (background dark))
     :foreground "Plum"))
  "Face for date/time values."
  :group 'dbear-faces)

;;; Error and Warning Faces

(defface dbear-error
  '((((class color) (background light))
     :foreground "Red" :weight bold)
    (((class color) (background dark))
     :foreground "Red1" :weight bold))
  "Face for error messages."
  :group 'dbear-faces)

(defface dbear-warning
  '((((class color) (background light))
     :foreground "DarkOrange" :weight bold)
    (((class color) (background dark))
     :foreground "Orange" :weight bold))
  "Face for warning messages."
  :group 'dbear-faces)

(defface dbear-success
  '((((class color) (background light))
     :foreground "DarkGreen" :weight bold)
    (((class color) (background dark))
     :foreground "LightGreen" :weight bold))
  "Face for success messages."
  :group 'dbear-faces)

(defface dbear-info
  '((((class color) (background light))
     :foreground "DarkBlue")
    (((class color) (background dark))
     :foreground "LightBlue"))
  "Face for info messages."
  :group 'dbear-faces)

;;; SQL Completion Faces

(defface dbear-completion-table
  '((((class color) (background light))
     :background "LightCyan" :foreground "DarkCyan")
    (((class color) (background dark))
     :background "DarkCyan" :foreground "White"))
  "Face for table name completions."
  :group 'dbear-faces)

(defface dbear-completion-column
  '((((class color) (background light))
     :background "LightGoldenrod" :foreground "DarkGoldenrod")
    (((class color) (background dark))
     :background "DarkGoldenrod" :foreground "White"))
  "Face for column name completions."
  :group 'dbear-faces)

(defface dbear-completion-keyword
  '((((class color) (background light))
     :background "LavenderBlush" :foreground "DarkMagenta")
    (((class color) (background dark))
     :background "DarkMagenta" :foreground "White"))
  "Face for SQL keyword completions."
  :group 'dbear-faces)

(defface dbear-completion-type
  '((((class color) (background light))
     :background "Honeydew" :foreground "DarkOliveGreen")
    (((class color) (background dark))
     :background "DarkOliveGreen" :foreground "White"))
  "Face for SQL type completions."
  :group 'dbear-faces)

;;; Icon Characters (for terminals without icon fonts)

(defvar dbear-icon-database "🗄"
  "Icon for database.")

(defvar dbear-icon-schema "📁"
  "Icon for schema.")

(defvar dbear-icon-table "📋"
  "Icon for table.")

(defvar dbear-icon-view "👁"
  "Icon for view.")

(defvar dbear-icon-procedure "⚙"
  "Icon for procedure/function.")

(defvar dbear-icon-column "•"
  "Icon for column.")

(defvar dbear-icon-primary-key "🔑"
  "Icon for primary key.")

(defvar dbear-icon-foreign-key "🔗"
  "Icon for foreign key.")

(defvar dbear-icon-index "📇"
  "Icon for index.")

(defvar dbear-icon-connected "●"
  "Icon for connected status.")

(defvar dbear-icon-disconnected "○"
  "Icon for disconnected status.")

(defvar dbear-icon-connecting "◐"
  "Icon for connecting status.")

;;; Aliases for backward compatibility

(defface dbear-header-face
  '((t :inherit dbear-header))
  "Alias for dbear-header."
  :group 'dbear-faces)

(defface dbear-success-face
  '((t :inherit dbear-success))
  "Alias for dbear-success."
  :group 'dbear-faces)

(defface dbear-error-face
  '((t :inherit dbear-error))
  "Alias for dbear-error."
  :group 'dbear-faces)

(defface dbear-connection-id-face
  '((((class color) (background light))
     :foreground "DarkSlateGray")
    (((class color) (background dark))
     :foreground "LightGray"))
  "Face for connection IDs."
  :group 'dbear-faces)

(defface dbear-driver-face
  '((((class color) (background light))
     :foreground "DarkBlue" :weight semi-bold)
    (((class color) (background dark))
     :foreground "CornflowerBlue" :weight semi-bold))
  "Face for driver names."
  :group 'dbear-faces)

;;; Form Faces

(defface dbear-form-title
  '((((class color) (background light))
     :foreground "DarkSlateGray" :weight bold :height 1.2)
    (((class color) (background dark))
     :foreground "LightSteelBlue" :weight bold :height 1.2))
  "Face for form titles."
  :group 'dbear-faces)

(defface dbear-form-label
  '((((class color) (background light))
     :foreground "DarkSlateGray" :weight semi-bold)
    (((class color) (background dark))
     :foreground "LightGray" :weight semi-bold))
  "Face for form field labels."
  :group 'dbear-faces)

(defface dbear-form-required
  '((((class color) (background light))
     :foreground "DarkRed" :weight bold)
    (((class color) (background dark))
     :foreground "IndianRed" :weight bold))
  "Face for required field markers."
  :group 'dbear-faces)

(defface dbear-form-status
  '((((class color) (background light))
     :foreground "SlateGray")
    (((class color) (background dark))
     :foreground "DarkGray"))
  "Face for form status lines."
  :group 'dbear-faces)

(defface dbear-form-button
  '((((class color) (background light))
     :foreground "DarkBlue" :weight bold :box (:line-width -1 :style released-button))
    (((class color) (background dark))
     :foreground "CornflowerBlue" :weight bold :box (:line-width -1 :style released-button)))
  "Face for form buttons."
  :group 'dbear-faces)

(defface dbear-form-button-primary
  '((((class color) (background light))
     :foreground "White" :background "DarkBlue" :weight bold :box (:line-width -1 :style released-button))
    (((class color) (background dark))
     :foreground "White" :background "SteelBlue" :weight bold :box (:line-width -1 :style released-button)))
  "Face for primary form buttons."
  :group 'dbear-faces)

;;; Grid Line Faces

(defface dbear-result-grid-divider
  '((((class color) (background light))
     :foreground "gray75")
    (((class color) (background dark))
     :foreground "gray35"))
  "Face for vertical column dividers in full grid mode."
  :group 'dbear-faces)

(defface dbear-result-row-number
  '((((class color) (background light))
     :foreground "gray50" :weight light)
    (((class color) (background dark))
     :foreground "gray55" :weight light))
  "Face for row number column in result grid."
  :group 'dbear-faces)

(defface dbear-result-edited-cell
  '((((class color) (background light))
     :background "LightYellow" :underline (:color "orange" :style wave))
    (((class color) (background dark))
     :background "gray20" :underline (:color "goldenrod" :style wave)))
  "Face applied to cells with pending (not yet submitted) edits."
  :group 'dbear-faces)

(defface dbear-null-value-bg
  '((((class color) (background light))
     :foreground "Gray60" :slant italic :background "LavenderBlush")
    (((class color) (background dark))
     :foreground "Gray50" :slant italic :background "gray18"))
  "Face for NULL values with distinct background."
  :group 'dbear-faces)

;;; Theme-Adaptive Palette (Light / Dark)

(defun dbear-faces-theme-mode (&optional frame)
  "Return `dark' or `light' based on FRAME background mode."
  (or (frame-parameter (or frame (selected-frame)) 'background-mode) 'light))

(defun dbear-erd-theme-palette (&optional mode)
  "Return contrast-calibrated ERD SVG color plist for MODE (`light' or `dark')."
  (let ((m (or mode (dbear-faces-theme-mode))))
    (if (eq m 'dark)
        '(:bg "#1e222a" :surface "#282c34" :header "#323846"
          :border "#4b5263" :text "#abb2bf" :pk "#e5c07b" :fk "#61afef" :edge "#7f848e")
      '(:bg "#ffffff" :surface "#f8fafc" :header "#e2e8f0"
        :border "#94a3b8" :text "#0f172a" :pk "#b45309" :fk "#1d4ed8" :edge "#475569"))))

(provide 'dbear-faces)
;;; dbear-faces.el ends here
