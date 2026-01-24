#!/bin/bash
# run_vanilla.sh - Run DBear in vanilla Emacs environment
#
# This script starts Emacs with no user configuration, loading only DBear
# and its required dependencies (magit-section, transient).
#
# Usage:
#   ./scripts/run_vanilla.sh           # Run in GUI mode
#   ./scripts/run_vanilla.sh -nw       # Run in terminal mode
#   ./scripts/run_vanilla.sh --debug   # Run with debug output

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

echo -e "${GREEN}DBear - Modern Database Manager for Emacs${NC}"
echo "=========================================="
echo ""

# Parse arguments
EMACS_ARGS=""
DEBUG_MODE=""
for arg in "$@"; do
	case $arg in
	--debug)
		DEBUG_MODE="1"
		;;
	*)
		EMACS_ARGS="$EMACS_ARGS $arg"
		;;
	esac
done
EMACS_ARGS="--debug-init $EMACS_ARGS"

# Check for Emacs
if ! command -v emacs &>/dev/null; then
	echo -e "${RED}Error: Emacs not found in PATH${NC}"
	exit 1
fi

EMACS_VERSION=$(emacs --version | head -1)
echo -e "Emacs: ${EMACS_VERSION}"

# Check Emacs version (need 29+ for vtable)
EMACS_MAJOR=$(emacs --version | head -1 | grep -oE '[0-9]+' | head -1)
if [ "$EMACS_MAJOR" -lt 29 ]; then
	echo -e "${YELLOW}Warning: DBear requires Emacs 29+ for vtable support${NC}"
	echo -e "${YELLOW}Current version: $EMACS_MAJOR${NC}"
fi

# Check for required dependencies
echo ""
echo "Checking dependencies..."

# Check for magit-section
MAGIT_SECTION_PATH=$(emacs --batch --eval "(progn (require 'package) (package-initialize) (print (locate-library \"magit-section\")))" 2>/dev/null | grep -v "^nil$" | tr -d '"' || echo "")
if [ -z "$MAGIT_SECTION_PATH" ] || [ "$MAGIT_SECTION_PATH" = "nil" ]; then
	echo -e "${YELLOW}magit-section not found. Installing...${NC}"
	emacs --batch --eval "(progn (require 'package) (add-to-list 'package-archives '(\"melpa\" . \"https://melpa.org/packages/\") t) (package-initialize) (package-refresh-contents) (package-install 'magit-section))" 2>/dev/null
	echo -e "${GREEN}magit-section installed${NC}"
else
	echo -e "${GREEN}✓ magit-section found${NC}"
fi

# Check for transient
TRANSIENT_PATH=$(emacs --batch --eval "(progn (require 'package) (package-initialize) (print (locate-library \"transient\")))" 2>/dev/null | grep -v "^nil$" | tr -d '"' || echo "")
if [ -z "$TRANSIENT_PATH" ] || [ "$TRANSIENT_PATH" = "nil" ]; then
	echo -e "${YELLOW}transient not found. Installing...${NC}"
	emacs --batch --eval "(progn (require 'package) (add-to-list 'package-archives '(\"melpa\" . \"https://melpa.org/packages/\") t) (package-initialize) (package-refresh-contents) (package-install 'transient))" 2>/dev/null
	echo -e "${GREEN}transient installed${NC}"
else
	echo -e "${GREEN}✓ transient found${NC}"
fi

# Check for lsp-mode
LSP_MODE_PATH=$(emacs --batch --eval "(progn (require 'package) (package-initialize) (print (locate-library \"lsp-mode\")))" 2>/dev/null | grep -v "^nil$" | tr -d '"' || echo "")
if [ -z "$LSP_MODE_PATH" ] || [ "$LSP_MODE_PATH" = "nil" ]; then
	echo -e "${YELLOW}lsp-mode not found. Installing...${NC}"
	emacs --batch --eval "(progn (require 'package) (add-to-list 'package-archives '(\"melpa\" . \"https://melpa.org/packages/\") t) (package-initialize) (package-refresh-contents) (package-install 'lsp-mode))" 2>/dev/null
	echo -e "${GREEN}lsp-mode installed${NC}"
else
	echo -e "${GREEN}✓ lsp-mode found${NC}"
fi

# Check for Rust binary
RUST_BINARY="$PROJECT_ROOT/dbear-core/target/release/dbear"
if [ ! -f "$RUST_BINARY" ]; then
	RUST_BINARY="$PROJECT_ROOT/dbear-core/target/debug/dbear"
fi

if [ -f "$RUST_BINARY" ]; then
	echo -e "${GREEN}✓ Rust binary found: $RUST_BINARY${NC}"
else
	echo -e "${YELLOW}⚠ Rust binary not found. Build with: cd dbear-core && cargo build --release${NC}"
fi

# Check for Java JAR
JAVA_JAR="$PROJECT_ROOT/dbear-jdbc/target/dbear-jdbc-0.1.0-SNAPSHOT.jar"
if [ -f "$JAVA_JAR" ]; then
	echo -e "${GREEN}✓ Java JAR found: $JAVA_JAR${NC}"
else
	echo -e "${YELLOW}⚠ Java JAR not found. Build with: cd dbear-jdbc && mvn package -DskipTests${NC}"
fi

# Check for plugins (use plugins/ directory for PF4J)
PLUGIN_PATH="$PROJECT_ROOT/plugins"
if [ -d "$PLUGIN_PATH" ]; then
	PLUGIN_COUNT=$(ls "$PLUGIN_PATH"/dbear-plugin-*.jar 2>/dev/null | wc -l)
	if [ "$PLUGIN_COUNT" -gt 0 ]; then
		echo -e "${GREEN}✓ Plugins found: $PLUGIN_COUNT plugin JARs in $PLUGIN_PATH${NC}"
	else
		echo -e "${YELLOW}⚠ No plugins in $PLUGIN_PATH. Copy with:${NC}"
		echo -e "${YELLOW}  mkdir -p plugins && find dbear-plugins -name 'dbear-plugin-*.jar' -path '*/target/*' -exec cp {} plugins/ \\;${NC}"
	fi
else
	echo -e "${YELLOW}⚠ plugins/ directory not found. Create and copy JARs:${NC}"
	echo -e "${YELLOW}  mkdir -p plugins && find dbear-plugins -name 'dbear-plugin-*.jar' -path '*/target/*' -exec cp {} plugins/ \\;${NC}"
fi

echo ""
echo "Starting DBear..."
echo ""

# Create temporary init file
INIT_FILE=$(mktemp /tmp/dbear-init.XXXXXX.el)
trap "rm -f $INIT_FILE" EXIT

cat >"$INIT_FILE" <<'ELISP'
;;; DBear Vanilla Init -*- lexical-binding: t; -*-

;; Disable startup messages
(setq inhibit-startup-message t)
(setq inhibit-startup-echo-area-message t)
(setq initial-scratch-message nil)
;; Enable backtraces on errors
(setq debug-on-error t)

;; Basic UI cleanup
(when (fboundp 'menu-bar-mode) (menu-bar-mode -1))
(when (fboundp 'tool-bar-mode) (tool-bar-mode -1))
(when (fboundp 'scroll-bar-mode) (scroll-bar-mode -1))

;; Enable packages
(require 'package)
(add-to-list 'package-archives '("melpa" . "https://melpa.org/packages/") t)
(package-initialize)

;; Load DBear
(add-to-list 'load-path "DBEAR_LISP_PATH")

;; Set environment for Rust binary and plugins
(setenv "DBEAR_JDBC_JAR" "DBEAR_JDBC_JAR_VALUE")
(setenv "DBEAR_DRIVER_PATH" "DBEAR_DRIVER_PATH_VALUE")
(setenv "DBEAR_PLUGIN_PATH" "DBEAR_PLUGIN_PATH_VALUE")

;; Set binary path explicitly for development
(setq dbear-core-binary-path "DBEAR_BINARY_PATH")

;; Load DBear
(require 'dbear)
;; Load LSP integration
(require 'dbear-lsp)
(dbear-lsp-setup)

;; Start DBear on launch
(add-hook 'emacs-startup-hook #'dbear)

;; Keybinding for quick access
(global-set-key (kbd "C-c d") #'dbear)

;; Display welcome message
(message "DBear loaded. Press C-c d to open DBear, or it will open automatically.")
ELISP

# Replace placeholders with actual paths
sed -i.bak "s|DBEAR_LISP_PATH|$PROJECT_ROOT/lisp|g" "$INIT_FILE"
sed -i.bak "s|DBEAR_JDBC_JAR_VALUE|$JAVA_JAR|g" "$INIT_FILE"
# Use ~/.dbear/drivers if it exists, otherwise project drivers/
if [ -d "$HOME/.dbear/drivers" ]; then
	DRIVER_PATH="$HOME/.dbear/drivers"
else
	DRIVER_PATH="$PROJECT_ROOT/drivers"
fi
sed -i.bak "s|DBEAR_DRIVER_PATH_VALUE|$DRIVER_PATH|g" "$INIT_FILE"
sed -i.bak "s|DBEAR_PLUGIN_PATH_VALUE|$PLUGIN_PATH|g" "$INIT_FILE"
sed -i.bak "s|DBEAR_BINARY_PATH|$RUST_BINARY|g" "$INIT_FILE"
rm -f "$INIT_FILE.bak"

# Debug mode
if [ -n "$DEBUG_MODE" ]; then
	echo "Debug mode enabled"
	echo "Init file contents:"
	echo "---"
	cat "$INIT_FILE"
	echo "---"
	echo ""
	export RUST_LOG=debug
fi

# Run Emacs
exec emacs -Q -l "$INIT_FILE" $EMACS_ARGS
