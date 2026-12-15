#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

EMACS_BIN="${EMACS:-$(command -v /home/linuxbrew/.linuxbrew/bin/emacs || command -v emacs)}"
echo "=== 1. Emacs Lisp ERT Test Suites ($EMACS_BIN) ==="
PASS_SUITES=0
for f in \
  test/dbear-test.el \
  test/test-entity-model.el \
  test/dbear-core-request-id-test.el \
  test/dbear-core-msgpack-test.el \
  test/dbear-async-error-test.el \
  test/dbear-connect-transient-test.el \
  test/dbear-lsp-test.el \
  test/dbear-query-params-test.el \
  test/dbear-result-test.el \
  test/dbear-nosql-result-test.el \
  test/dbear-nosql-connect-test.el \
  test/dbear-explain-test.el \
  test/dbear-layout-test.el \
  test/dbear-setup-test.el \
  test/dbear-safety-test.el \
  test/dbear-tools-test.el \
  test/ob-dbear-test.el \
  test/dbear-monitor-test.el \
  test/dbear-backup-test.el \
  test/dbear-bookmarks-test.el \
  test/dbear-history-test.el \
  test/dbear-pro-features-test.el \
  test/dbear-storage-test.el \
  test/dbear-m14-m16-test.el \
  test/dbear-final-parity-test.el \
  test/dbear-deep-gaps-test.el \
  test/dbear-erd-layout-test.el \
  test/dbear-erd-render-test.el \
  test/dbear-erd-test.el \
  test/dbear-plugin-resource-test.el; do
  out=$("$EMACS_BIN" -Q --batch -L lisp -L test -l ert -l "$f" -f ert-run-tests-batch-and-exit 2>&1)
  summary=$(echo "$out" | grep -E "Ran [0-9]+ tests" | tail -n 1)
  echo "  PASS: $f -> $summary"
  PASS_SUITES=$((PASS_SUITES + 1))
done
echo "All $PASS_SUITES ERT suites passed."

echo "=== 1.5. All Emacs Lisp Files Syntax Check ==="
"$EMACS_BIN" --batch --eval '
(let ((files (sort (directory-files "lisp" t "\\.el\\'\''") (function string<))))
  (dolist (f files)
    (with-temp-buffer
      (insert-file-contents f)
      (goto-char (point-min))
      (condition-case nil
          (while t (read (current-buffer)))
        (end-of-file nil))))
  (princ (format "  OK: syntax-checked %d Emacs Lisp files\n" (length files))))'

echo "=== 2. SQL Plugin XML Integrity ==="
python3 - <<'PY'
import glob, xml.etree.ElementTree as ET
xmls = sorted(glob.glob("dbear-plugins/dbear-plugin-*/src/main/resources/plugin.xml"))
for x in xmls:
    ET.parse(x)
ET.parse("dbear-plugins/pom.xml")
print(f"  OK: validated {len(xmls)} SQL plugin.xml files + dbear-plugins/pom.xml")
PY

echo "=== 3. Rust Core Unit Tests ==="
(cd dbear-core && cargo test --no-fail-fast --quiet)
echo "=== Local CI PASSED ==="
