;;; dbear-evil.el --- Evil (Vim) Keymap Integration for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, evil, vim

;; This file is part of DBear.

;;; Commentary:
;;
;; Provides consistent Evil normal-state keybindings across DBear modes
;; (`dbear-home-mode', `dbear-browser-mode', `dbear-result-mode',
;; `dbear-erd-mode', `dbear-history-mode', `dbear-query-mode').
;; Safe to load even when `evil' is not installed.

;;; Code:

(declare-function evil-define-key* "evil-core")
(declare-function evil-set-initial-state "evil-core")

(defconst dbear-evil--bindings
  '((dbear-home-mode-map
     ("j" . dbear-home-section-forward)
     ("k" . dbear-home-section-backward)
     ("E" . dbear-home-open-erd)
     ("gr" . dbear-home-refresh)
     ("?" . dbear-menu)
     ("q" . dbear-home-quit))
    (dbear-browser-mode-map
     ("j" . dbear-browser-section-forward)
     ("k" . dbear-browser-section-backward)
     ("E" . dbear-browser-open-erd)
     ("gr" . dbear-browser-refresh)
     ("?" . dbear-menu)
     ("q" . dbear-browser-quit))
    (dbear-result-mode-map
     ("j" . dbear-result-next-row)
     ("k" . dbear-result-previous-row)
     ("l" . dbear-result-next-column)
     ("h" . dbear-result-previous-column)
     ("G" . dbear-result-follow-fk)
     ("P" . dbear-result-toggle-masking)
     ("T" . dbear-result-toggle-watch)
     ("=" . dbear-result-column-stats)
     ("*" . dbear-result-filter-by-cell)
     ("K" . dbear-result-copy-as-markdown)
     ("J" . dbear-result-view-json)
     ("X" . dbear-result-pivot)
     ("z" . dbear-result-chart)
     ("v" . dbear-result-view-record-vertical)
     ("Y" . dbear-result-copy-as-tsv)
     ("a" . dbear-result-insert-row)
     ("[" . dbear-result-prev-resultset)
     ("]" . dbear-result-next-resultset)
     ("B" . dbear-result-inspect-blob)
     ("m" . dbear-menu)
     ("?" . dbear-menu))
    (dbear-erd-mode-map
     ("+" . dbear-erd-zoom-in)
     ("-" . dbear-erd-zoom-out)
     ("0" . dbear-erd-zoom-reset)
     ("a" . dbear-erd-toggle-ascii)
     ("N" . dbear-erd-filter-neighborhood)
     ("S" . dbear-erd-save-layout)
     ("L" . dbear-erd-load-layout)
     ("P" . dbear-erd-save-pinned-positions)
     ("m" . dbear-menu)
     ("?" . dbear-menu))
    (dbear-history-mode-map
     ("RET" . dbear-history-replay-at-point)
     ("y" . dbear-history-copy-at-point)
     ("b" . dbear-history-bookmark-at-point)
     ("gr" . dbear-history-open)
     ("q" . quit-window)))
  "Declarative Evil normal-state keymap table for DBear modes.")

;;;###autoload
(defun dbear-evil-setup ()
  "Install Evil normal-state keybindings for DBear when `evil' is loaded."
  (interactive)
  (with-eval-after-load 'evil
    (dolist (mode '(dbear-home-mode dbear-browser-mode dbear-result-mode
                    dbear-erd-mode dbear-history-mode))
      (when (fboundp 'evil-set-initial-state)
        (evil-set-initial-state mode 'normal)))
    (dolist (spec dbear-evil--bindings)
      (let ((map-sym (car spec))
            (pairs (cdr spec)))
        (when (boundp map-sym)
          (dolist (kv pairs)
            (evil-define-key* 'normal (symbol-value map-sym)
                              (kbd (car kv)) (cdr kv))))))))

(provide 'dbear-evil)
;;; dbear-evil.el ends here
