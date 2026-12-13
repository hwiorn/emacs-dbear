#!/bin/bash
# Run DBear ERD Demo
# This script launches Emacs with the ERD demo to test layout and rendering

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
LISP_DIR="$PROJECT_DIR/lisp"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

echo -e "${BLUE}========================================${NC}"
echo -e "${BLUE}  DBear ERD Demo Launcher${NC}"
echo -e "${BLUE}========================================${NC}"
echo ""

# Check if Emacs is available
if ! command -v emacs &>/dev/null; then
	echo -e "${RED}Error: Emacs is not installed or not in PATH${NC}"
	exit 1
fi

EMACS_VERSION=$(emacs --version | head -n1)
echo -e "${GREEN}Found: $EMACS_VERSION${NC}"
echo ""

# Parse arguments
THEME="light"
NOTATION="idef1x"
EXPORT_SVG=""
BATCH_MODE=""

while [[ $# -gt 0 ]]; do
	case $1 in
	--dark)
		THEME="dark"
		shift
		;;
	--light)
		THEME="light"
		shift
		;;
	--crowsfoot)
		NOTATION="crowsfoot"
		shift
		;;
	--idef1x)
		NOTATION="idef1x"
		shift
		;;
	--export)
		EXPORT_SVG="$2"
		shift 2
		;;
	--batch)
		BATCH_MODE="--batch"
		shift
		;;
	--help | -h)
		echo "Usage: $0 [OPTIONS]"
		echo ""
		echo "Options:"
		echo "  --dark        Use dark theme"
		echo "  --light       Use light theme (default)"
		echo "  --crowsfoot   Use Crow's Foot notation"
		echo "  --idef1x      Use IDEF1X notation (default)"
		echo "  --export FILE Export SVG to FILE (batch mode)"
		echo "  --batch       Run in batch mode (no GUI)"
		echo "  --help, -h    Show this help"
		echo ""
		echo "Interactive Mode Keybindings:"
		echo "  +/-       Zoom in/out"
		echo "  0         Reset zoom"
		echo "  f         Fit to window"
		echo "  h/j/k/l   Pan left/down/up/right"
		echo "  n/p       Navigate entities"
		echo "  t         Toggle theme"
		echo "  N         Toggle notation"
		echo "  e         Export diagram"
		echo "  ?         Show help"
		echo "  q         Quit"
		exit 0
		;;
	*)
		echo -e "${RED}Unknown option: $1${NC}"
		exit 1
		;;
	esac
done

# Build Elisp code
ELISP_CODE="
(progn
  ;; Add lisp directory to load path
  (add-to-list 'load-path \"$LISP_DIR\")
  
  ;; Load ERD modules
  (require 'dbear-erd-layout)
  (require 'dbear-erd-render)
  (require 'dbear-erd)
  
  ;; Set theme and notation
  (setq dbear-erd-render-theme '$THEME)
  (setq dbear-erd-render-notation '$NOTATION)
"

if [ -n "$EXPORT_SVG" ]; then
	# Batch export mode
	ELISP_CODE+="
  ;; Export to SVG
  (let* ((mock-data (dbear-erd--mock-ecommerce-schema))
         (entities (plist-get mock-data :entities))
         (associations (plist-get mock-data :associations))
         (graph (dbear-erd-graph-build entities associations)))
    (dbear-erd-layout-graph graph)
    (let ((svg (dbear-erd-render-graph graph)))
      (dbear-erd-render-to-file svg \"$EXPORT_SVG\")
      (message \"Exported ERD to: $EXPORT_SVG\")))
)"
	echo -e "${YELLOW}Exporting ERD to: $EXPORT_SVG${NC}"
	echo -e "  Theme: $THEME"
	echo -e "  Notation: $NOTATION"
	echo ""

	emacs --batch -L "$LISP_DIR" --eval "$ELISP_CODE" 2>&1

	if [ -f "$EXPORT_SVG" ]; then
		echo -e "${GREEN}Successfully exported to: $EXPORT_SVG${NC}"
		ls -la "$EXPORT_SVG"
	else
		echo -e "${RED}Export failed${NC}"
		exit 1
	fi
else
	# Interactive mode
	ELISP_CODE+="
  ;; Show demo
  (dbear-erd-demo)
  
  ;; Print welcome message
  (message \"DBear ERD Demo loaded. Press ? for help, q to quit.\")
)"

	echo -e "${YELLOW}Launching interactive ERD demo...${NC}"
	echo -e "  Theme: $THEME"
	echo -e "  Notation: $NOTATION"
	echo ""
	echo -e "${GREEN}Keybindings:${NC}"
	echo "  +/-       Zoom in/out"
	echo "  h/j/k/l   Pan"
	echo "  n/p       Navigate entities"
	echo "  t         Toggle theme"
	echo "  ?         Help"
	echo "  q         Quit"
	echo ""

	if [ -n "$BATCH_MODE" ]; then
		# Batch mode - just verify it loads
		emacs --batch -L "$LISP_DIR" --eval "$ELISP_CODE" 2>&1
	else
		# Interactive mode
		emacs -Q -L "$LISP_DIR" --eval "$ELISP_CODE"
	fi
fi
