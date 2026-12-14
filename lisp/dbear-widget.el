;;; dbear-widget.el --- DBear Widget Form Components -*- lexical-binding: t; -*-

;; Copyright (C) 2024 DBear Team

;;; Commentary:
;;
;; Reusable widget.el form components for DBear.
;; Provides labeled form fields, buttons, and form buffer management.
;;
;; Usage:
;;   (dbear-widget-form-create "*My Form*" "Form Title"
;;     (lambda ()
;;       (dbear-widget-text-field "Name" "default" nil nil 'name)
;;       (dbear-widget-password-field "Password" nil nil 'password)
;;       (dbear-widget-checkbox "Save" nil nil 'save)
;;       (dbear-widget-button "Submit" (lambda () (message "submitted!")))))

;;; Code:

(require 'widget)
(require 'wid-edit)
(require 'cl-lib)
(require 'dbear-faces)

;;; Customization

(defgroup dbear-widget nil
  "DBear widget form settings."
  :group 'dbear
  :prefix "dbear-widget-")

(defcustom dbear-widget-label-width 14
  "Default label width for right-aligned form labels."
  :type 'integer
  :group 'dbear-widget)

(defcustom dbear-widget-field-width 40
  "Default field width for text input fields."
  :type 'integer
  :group 'dbear-widget)

;;; Buffer-local Variables

(defvar-local dbear-widget-form--fields nil
  "Hash table mapping field-id symbols to widget objects.")

(defvar-local dbear-widget-form--on-submit nil
  "Callback function called when the form is submitted.")

(defvar-local dbear-widget-form--on-cancel nil
  "Callback function called when the form is cancelled.")

(defvar-local dbear-widget-form--label-width nil
  "Label width override for this form buffer.")

;;; Major Mode

(defvar dbear-widget-form-mode-map
  (let ((map (make-sparse-keymap)))
    (set-keymap-parent map widget-keymap)
    (define-key map (kbd "TAB") #'widget-forward)
    (define-key map (kbd "<tab>") #'widget-forward)
    (define-key map (kbd "S-TAB") #'widget-backward)
    (define-key map (kbd "<backtab>") #'widget-backward)
    (define-key map (kbd "C-c C-c") #'dbear-widget-form-submit)
    (define-key map (kbd "C-c C-k") #'dbear-widget-form-cancel)
    map)
  "Keymap for `dbear-widget-form-mode'.")

(define-derived-mode dbear-widget-form-mode fundamental-mode "DBear-Form"
  "Major mode for DBear widget forms.

\\{dbear-widget-form-mode-map}"
  :group 'dbear-widget
  (setq-local dbear-widget-form--fields (make-hash-table :test 'eq))
  (setq truncate-lines t))

;;; Label Helpers

(defun dbear-widget--label-width ()
  "Return the effective label width."
  (or dbear-widget-form--label-width dbear-widget-label-width))

(defun dbear-widget--insert-label (label)
  "Insert right-aligned LABEL with padding."
  (let* ((width (dbear-widget--label-width))
         (padded (format (format "%%%ds: " width) label)))
    (insert (propertize padded 'face 'dbear-form-label))))

(defun dbear-widget--insert-label-spacer ()
  "Insert blank space matching label width."
  (let ((width (dbear-widget--label-width)))
    (insert (make-string (+ width 2) ?\s))))

;;; Component Functions

(defun dbear-widget-text-field (label value &optional size notify-fn field-id)
  "Insert a labeled text field.
LABEL is displayed left of the field.
VALUE is the initial value string.
SIZE is the field width (default `dbear-widget-field-width').
NOTIFY-FN is called with (FIELD-ID NEW-VALUE) on change.
FIELD-ID is a symbol identifying this field.
Returns the widget object."
  (dbear-widget--insert-label label)
  (let* ((sz (or size dbear-widget-field-width))
         (id (or field-id (intern (downcase (replace-regexp-in-string "[^a-zA-Z0-9]" "-" label)))))
         (w (widget-create 'editable-field
                           :size sz
                           :format "%v"
                           :notify (lambda (widget &rest _args)
                                     (when notify-fn
                                       (funcall notify-fn id (widget-value widget))))
                           (or value ""))))
    (insert "\n")
    (when dbear-widget-form--fields
      (puthash id w dbear-widget-form--fields))
    w))

(defun dbear-widget-password-field (label &optional size notify-fn field-id)
  "Insert a labeled password field with secret masking.
LABEL is displayed left of the field.
SIZE is the field width (default `dbear-widget-field-width').
NOTIFY-FN is called with (FIELD-ID NEW-VALUE) on change.
FIELD-ID is a symbol identifying this field.
Returns the widget object."
  (dbear-widget--insert-label label)
  (let* ((sz (or size dbear-widget-field-width))
         (id (or field-id (intern (concat (downcase (replace-regexp-in-string "[^a-zA-Z0-9]" "-" label))))))
         (w (widget-create 'editable-field
                           :size sz
                           :format "%v"
                           :secret ?*
                           :notify (lambda (widget &rest _args)
                                     (when notify-fn
                                       (funcall notify-fn id (widget-value widget))))
                           "")))
    (insert "\n")
    (when dbear-widget-form--fields
      (puthash id w dbear-widget-form--fields))
    w))

(defun dbear-widget-number-field (label value &optional size notify-fn field-id min-val max-val)
  "Insert a labeled number field.
LABEL is displayed left of the field.
VALUE should be a number (displayed as string).
SIZE is the field width (default 10).
NOTIFY-FN is called with (FIELD-ID NEW-VALUE) on change.
FIELD-ID is a symbol identifying this field.
MIN-VAL and MAX-VAL optionally enforce an inclusive integer range.
Returns the widget object."
  (dbear-widget--insert-label label)
  (let* ((sz (or size 10))
         (id (or field-id (intern (downcase (replace-regexp-in-string "[^a-zA-Z0-9]" "-" label)))))
         (w (widget-create 'editable-field
                           :size sz
                           :format "%v"
                           :validate (lambda (widget)
                                       (let ((value (widget-value widget)))
                                         (cond
                                          ((string-empty-p value) nil)
                                          ((not (string-match-p "\\`[0-9]+\\'" value))
                                           (widget-put widget :error "Must be a number")
                                           widget)
                                          ((or (and min-val (< (string-to-number value) min-val))
                                               (and max-val (> (string-to-number value) max-val)))
                                           (widget-put widget :error
                                                       (format "Must be between %s and %s"
                                                               (or min-val 0) (or max-val "∞")))
                                           widget)
                                          (t nil))))
                           :notify (lambda (widget &rest _args)
                                     (when notify-fn
                                       (funcall notify-fn id (widget-value widget))))
                           (if value (format "%s" value) ""))))
    (insert "\n")
    (when dbear-widget-form--fields
      (puthash id w dbear-widget-form--fields))
    w))

(defun dbear-widget-file-field (label value &optional directory notify-fn field-id)
  "Insert a labeled file picker field.
LABEL is displayed left of the field.
VALUE is the initial file path string.
DIRECTORY is the starting directory for the file browser.
NOTIFY-FN is called with (FIELD-ID NEW-VALUE) on change.
FIELD-ID is a symbol identifying this field.
Returns the widget object."
  (dbear-widget--insert-label label)
  (let* ((id (or field-id (intern (downcase (replace-regexp-in-string "[^a-zA-Z0-9]" "-" label)))))
         (w (widget-create 'editable-field
                           :size 30
                           :format "%v"
                           :notify (lambda (widget &rest _args)
                                     (when notify-fn
                                       (funcall notify-fn id (widget-value widget))))
                           (or value ""))))
    (insert " ")
    (widget-create 'push-button
                   :notify (lambda (&rest _args)
                             (let ((file (read-file-name "Select file: "
                                                        (or directory default-directory))))
                               (when file
                                 (widget-value-set w file)
                                 (widget-setup)
                                 (when notify-fn
                                   (funcall notify-fn id file)))))
                   "Browse")
    (insert "\n")
    (when dbear-widget-form--fields
      (puthash id w dbear-widget-form--fields))
    w))

(defun dbear-widget-checkbox (label checked &optional notify-fn field-id)
  "Insert a checkbox.
LABEL is displayed next to the checkbox.
CHECKED is non-nil for initially checked.
NOTIFY-FN is called with (FIELD-ID NEW-VALUE) on change.
FIELD-ID is a symbol identifying this field.
Returns the widget object."
  (dbear-widget--insert-label-spacer)
  (let* ((id (or field-id (intern (downcase (replace-regexp-in-string "[^a-zA-Z0-9]" "-" label)))))
         (w (widget-create 'checkbox
                           :notify (lambda (widget &rest _args)
                                     (when notify-fn
                                       (funcall notify-fn id (widget-value widget))))
                           checked)))
    (insert " ")
    (insert (propertize label 'face 'dbear-form-label))
    (insert "\n")
    (when dbear-widget-form--fields
      (puthash id w dbear-widget-form--fields))
    w))

(defun dbear-widget-dropdown (label choices value &optional notify-fn field-id)
  "Insert a labeled dropdown selector.
LABEL is displayed left of the dropdown.
CHOICES is a list of strings.
VALUE is the initially selected choice string.
NOTIFY-FN is called with (FIELD-ID NEW-VALUE) on change.
FIELD-ID is a symbol identifying this field.
Returns the widget object."
  (dbear-widget--insert-label label)
  (let* ((id (or field-id (intern (downcase (replace-regexp-in-string "[^a-zA-Z0-9]" "-" label)))))
         (items (mapcar (lambda (c)
                          (list 'item :tag c :value c))
                        choices))
         (w (apply #'widget-create 'menu-choice
                   :tag (or value (car choices) "")
                   :value (or value (car choices) "")
                   :notify (lambda (widget &rest _args)
                             (when notify-fn
                               (funcall notify-fn id (widget-value widget))))
                   items)))
    (insert "\n")
    (when dbear-widget-form--fields
      (puthash id w dbear-widget-form--fields))
    w))

(defun dbear-widget-button (label action &optional face-name)
  "Insert a push-button.
LABEL is the button text.
ACTION is a function called on click (no args).
FACE-NAME overrides the default button face."
  (widget-create 'push-button
                 :notify (lambda (&rest _args)
                           (when action (funcall action)))
                 :button-face (or face-name 'dbear-form-button)
                 label))

(defun dbear-widget-separator ()
  "Insert a horizontal separator line."
  (insert "\n")
  (insert (propertize (make-string 50 ?-) 'face 'dbear-form-status))
  (insert "\n\n"))

(defun dbear-widget-section-header (title)
  "Insert a section header with TITLE."
  (insert "\n")
  (insert (propertize title 'face 'dbear-form-title))
  (insert "\n")
  (insert (propertize (make-string (length title) ?-) 'face 'dbear-form-status))
  (insert "\n\n"))

(defun dbear-widget-status-line (label value &optional face-name)
  "Insert a read-only status display line.
LABEL is the status label, VALUE is the current status text.
FACE-NAME overrides the face for the value."
  (dbear-widget--insert-label-spacer)
  (insert (propertize (format "%s: " label) 'face 'dbear-form-status))
  (insert (propertize (or value "") 'face (or face-name 'dbear-form-status)))
  (insert "\n"))

(defun dbear-widget-blank-line ()
  "Insert a blank line."
  (insert "\n"))

(defun dbear-widget-button-row (&rest buttons)
  "Insert a row of BUTTONS.
Each element in BUTTONS is a (LABEL ACTION &optional FACE) list."
  (dbear-widget--insert-label-spacer)
  (let ((first t))
    (dolist (btn buttons)
      (unless first (insert "  "))
      (setq first nil)
      (let ((label (nth 0 btn))
            (action (nth 1 btn))
            (face (nth 2 btn)))
        (dbear-widget-button label action face))))
  (insert "\n"))

;;; Form Management

(defun dbear-widget-form-create (buffer-name title fields-fn &optional on-submit on-cancel label-width)
  "Create a form buffer named BUFFER-NAME with TITLE header.
FIELDS-FN is called with no args to insert widgets into the buffer.
ON-SUBMIT is called when C-c C-c is pressed (receives values alist).
ON-CANCEL is called when C-c C-k or q is pressed.
LABEL-WIDTH overrides the label column width.
Returns the buffer."
  (let ((buf (get-buffer-create buffer-name)))
    (with-current-buffer buf
      (let ((inhibit-read-only t))
        (erase-buffer))
      (remove-overlays)
      (dbear-widget-form-mode)
      (setq dbear-widget-form--fields (make-hash-table :test 'eq))
      (setq dbear-widget-form--on-submit on-submit)
      (setq dbear-widget-form--on-cancel on-cancel)
      (when label-width
        (setq dbear-widget-form--label-width label-width))
      ;; Insert title
      (insert "\n")
      (insert (propertize (format "  %s" title) 'face 'dbear-form-title))
      (insert "\n")
      (insert (propertize (format "  %s" (make-string (length title) ?-)) 'face 'dbear-form-status))
      (insert "\n\n")
      ;; Insert fields
      (funcall fields-fn)
      ;; Finalize
      (widget-setup)
      (goto-char (point-min))
      ;; Move to first editable field
      (ignore-errors (widget-forward 1)))
    (pop-to-buffer buf)
    buf))

(defun dbear-widget-form-read (buffer)
  "Read all field values from form BUFFER.
Returns an alist of (FIELD-ID . value) pairs."
  (when (buffer-live-p buffer)
    (with-current-buffer buffer
      (let ((result nil))
        (maphash (lambda (id widget)
                   (when (and widget (dbear-widget-live-p widget))
                     (push (cons id (widget-value widget)) result)))
                 dbear-widget-form--fields)
        (nreverse result)))))

(defun dbear-widget-form-set (buffer values-alist)
  "Set field values in form BUFFER from VALUES-ALIST.
Keys are field-id symbols, values are the new values."
  (when (buffer-live-p buffer)
    (with-current-buffer buffer
      (dolist (pair values-alist)
        (let* ((id (car pair))
               (val (cdr pair))
               (widget (gethash id dbear-widget-form--fields)))
          (when (and widget (dbear-widget-live-p widget))
            (widget-value-set widget (if val (format "%s" val) "")))))
      (widget-setup))))

(defun dbear-widget-form-get (field-id)
  "Get the current value of FIELD-ID in the current form buffer."
  (let ((widget (gethash field-id dbear-widget-form--fields)))
    (when (and widget (dbear-widget-live-p widget))
      (widget-value widget))))

(defun dbear-widget-form-submit ()
  "Submit the current form after validating all fields."
  (interactive)
  (when dbear-widget-form--on-submit
    (let ((errors nil))
      (maphash (lambda (_id widget)
                 (when (and (dbear-widget-live-p widget)
                            (widget-get widget :validate)
                            (widget-apply widget :validate))
                   (push (or (widget-get widget :error) "Validation failed") errors)))
               dbear-widget-form--fields)
      (if errors
          (message "Form has errors: %s" (string-join (nreverse errors) ", "))
        (let ((values (dbear-widget-form-read (current-buffer))))
          (funcall dbear-widget-form--on-submit values))))))

(defun dbear-widget-form-cancel ()
  "Cancel the current form."
  (interactive)
  (if dbear-widget-form--on-cancel
      (funcall dbear-widget-form--on-cancel)
    (kill-buffer)))

(defun dbear-widget-form-kill ()
  "Kill the form buffer."
  (kill-buffer))

;;; Utility

(defun dbear-widget-live-p (widget)
  "Return non-nil if WIDGET is alive and usable."
  (and widget
       (widgetp widget)
       (let ((from (widget-get widget :from))
             (to (widget-get widget :to)))
         (and from to
              (markerp from) (markerp to)
              (marker-buffer from)
              (marker-buffer to)))))

(provide 'dbear-widget)
;;; dbear-widget.el ends here
