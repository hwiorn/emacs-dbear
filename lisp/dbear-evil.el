;;; dbear-evil.el --- Evil (Vim) Keymap Integration for DBear -*- lexical-binding: t; -*-

;; Copyright (C) 2026 DBear Team

;; Author: DBear Team
;; Keywords: database, evil, vim

;; This file is part of DBear.

;;; Commentary:
;;
;; Provides consistent, lazy-load-safe Evil normal-state keybindings across all
;; DBear modes (`dbear-home-mode', `dbear-browser-mode', `dbear-result-mode',
;; `dbear-erd-mode', `dbear-history-mode', `dbear-plugin-mode',
;; `dbear-tabledef-mode', `dbear-explain-mode', `dbear-tree-mode',
;; `dbear-connections-mode', `dbear-nosql-browser-mode',
;; `dbear-nosql-result-mode').
;; Safe to load even when `evil' is not installed.

;;; Code:

(declare-function evil-define-key* "evil-core")
(declare-function evil-set-initial-state "evil-core")

(defconst dbear-evil--mode-features
  '((dbear-home-mode-map . dbear-home)
    (dbear-browser-mode-map . dbear-browser)
    (dbear-result-mode-map . dbear-result)
    (dbear-erd-mode-map . dbear-erd)
    (dbear-history-mode-map . dbear-history)
    (dbear-plugin-mode-map . dbear-plugin)
    (dbear-tabledef-mode-map . dbear-tabledef)
    (dbear-explain-mode-map . dbear-explain)
    (dbear-tree-mode-map . dbear-tree)
    (dbear-connections-mode-map . dbear-connections)
    (dbear-nosql-browser-mode-map . dbear-nosql-browser)
    (dbear-nosql-result-mode-map . dbear-nosql-result))
  "Alist mapping each DBear keymap symbol to the feature that defines it.")

(defconst dbear-evil--normal-modes
  '(dbear-home-mode
    dbear-browser-mode
    dbear-result-mode
    dbear-erd-mode
    dbear-history-mode
    dbear-plugin-mode
    dbear-tabledef-mode
    dbear-explain-mode
    dbear-tree-mode
    dbear-connections-mode
    dbear-nosql-browser-mode
    dbear-nosql-result-mode)
  "DBear major modes that should start in Evil normal state.")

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
     ("gt" . dbear-layout-next-tab)
     ("gT" . dbear-layout-prev-tab)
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
     ("gt" . dbear-layout-next-tab)
     ("gT" . dbear-layout-prev-tab)
     ("m" . dbear-menu)
     ("?" . dbear-menu)
     ("q" . quit-window))
    (dbear-erd-mode-map
     ("+" . dbear-erd-zoom-in)
     ("-" . dbear-erd-zoom-out)
     ("0" . dbear-erd-zoom-reset)
     ("a" . dbear-erd-toggle-ascii)
     ("N" . dbear-erd-filter-neighborhood)
     ("S" . dbear-erd-save-layout)
     ("L" . dbear-erd-load-layout)
     ("P" . dbear-erd-save-pinned-positions)
     ("gt" . dbear-layout-next-tab)
     ("gT" . dbear-layout-prev-tab)
     ("m" . dbear-menu)
     ("?" . dbear-menu)
     ("q" . quit-window))
    (dbear-history-mode-map
     ("RET" . dbear-history-replay-at-point)
     ("y" . dbear-history-copy-at-point)
     ("b" . dbear-history-bookmark-at-point)
     ("gr" . dbear-history-open)
     ("q" . quit-window))
    (dbear-plugin-mode-map
     ("i" . dbear-plugin-install)
     ("L" . dbear-plugin-install-local)
     ("d" . dbear-plugin-uninstall)
     ("x" . dbear-plugin-disable)
     ("e" . dbear-plugin-enable)
     ("u" . dbear-driver-unload)
     ("C" . dbear-plugin-cleanup-unused)
     ("M" . dbear-plugin-resource-status)
     ("A" . dbear-resource-auto-unload-mode)
     ("r" . dbear-plugin-reinstall)
     ("U" . dbear-plugin-update-all)
     ("R" . dbear-plugin-rollback)
     ("b" . dbear-plugin-list-backups)
     ("s" . dbear-plugin-search)
     ("/" . dbear-plugin-search)
     ("f" . dbear-plugin-filter-status)
     ("c" . dbear-plugin-clear-filter)
     ("gr" . dbear-plugin-refresh)
     ("?" . dbear-plugin-transient)
     ("q" . quit-window))
    (dbear-tabledef-mode-map
     ("gt" . dbear-layout-next-tab)
     ("gT" . dbear-layout-prev-tab)
     ("?" . dbear-menu)
     ("q" . quit-window))
    (dbear-explain-mode-map
     ("gt" . dbear-layout-next-tab)
     ("gT" . dbear-layout-prev-tab)
     ("?" . dbear-menu)
     ("q" . quit-window))
    (dbear-tree-mode-map
     ("?" . dbear-menu)
     ("q" . quit-window))
    (dbear-connections-mode-map
     ("q" . quit-window))
    (dbear-nosql-browser-mode-map
     ("gt" . dbear-layout-next-tab)
     ("gT" . dbear-layout-prev-tab)
     ("?" . dbear-menu)
     ("q" . quit-window))
    (dbear-nosql-result-mode-map
     ("gt" . dbear-layout-next-tab)
     ("gT" . dbear-layout-prev-tab)
     ("?" . dbear-menu)
     ("q" . quit-window)))
  "Declarative Evil normal-state keymap table for DBear modes.")

(defun dbear-evil--apply-map-bindings (map-sym pairs)
  "Install Evil normal-state PAIRS into MAP-SYM when bound."
  (when (and (boundp map-sym) (fboundp 'evil-define-key*))
    (let ((keymap (symbol-value map-sym)))
      (dolist (kv pairs)
        (evil-define-key* 'normal keymap (kbd (car kv)) (cdr kv))))))

;;;###autoload
(defun dbear-evil-setup ()
  "Install Evil normal-state keybindings for DBear when `evil' is loaded.
Uses `with-eval-after-load' per DBear feature so bindings are installed even
when `dbear-evil-setup' runs before individual DBear modules are loaded."
  (interactive)
  (with-eval-after-load 'evil
    (dolist (mode dbear-evil--normal-modes)
      (when (fboundp 'evil-set-initial-state)
        (evil-set-initial-state mode 'normal)))
    (dolist (spec dbear-evil--bindings)
      (let* ((map-sym (car spec))
             (pairs (cdr spec))
             (feat (alist-get map-sym dbear-evil--mode-features)))
        (if (boundp map-sym)
            (dbear-evil--apply-map-bindings map-sym pairs)
          (when feat
            (with-eval-after-load feat
              (dbear-evil--apply-map-bindings map-sym pairs))))))))

(provide 'dbear-evil)
;;; dbear-evil.el ends here
