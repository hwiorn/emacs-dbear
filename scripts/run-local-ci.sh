#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

EMACS_BIN="${EMACS:-$(command -v /home/linuxbrew/.linuxbrew/bin/emacs || command -v emacs)}"
echo "=== 1. Emacs Lisp ERT Test Suites ($EMACS_BIN) ==="
PASS_SUITES=0
for f in test/*.el; do
  if ! out=$("$EMACS_BIN" --batch --eval "(progn (require 'package) (package-initialize))" \
    -L lisp -L test -l ert -l "$f" -f ert-run-tests-batch-and-exit 2>&1); then
    printf '  FAIL: %s\n%s\n' "$f" "$out" >&2
    exit 1
  fi
  if ! summary=$(grep -E '^Ran [1-9][0-9]* tests?,' <<<"$out" | tail -n 1); then
    printf '  No ERT tests reported: %s\n%s\n' "$f" "$out" >&2
    exit 1
  fi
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
