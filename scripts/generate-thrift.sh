#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"
THRIFT_IDL="$PROJECT_ROOT/thrift/dbear.thrift"

if ! command -v thrift &> /dev/null; then
    echo "Error: thrift compiler not found"
    echo "Please install thrift:"
    echo "  Arch Linux: sudo pacman -S thrift"
    echo "  Ubuntu/Debian: sudo apt install thrift-compiler"
    echo "  macOS: brew install thrift"
    exit 1
fi

echo "Generating Rust code from Thrift IDL..."
mkdir -p "$PROJECT_ROOT/dbear-core/src/generated"
thrift --gen rs -out "$PROJECT_ROOT/dbear-core/src/generated" "$THRIFT_IDL"

echo "Generating Java code from Thrift IDL..."
mkdir -p "$PROJECT_ROOT/dbear-jdbc/src/main/java"
thrift --gen java -out "$PROJECT_ROOT/dbear-jdbc/src/main/java" "$THRIFT_IDL"

echo "Thrift code generation complete!"
echo ""
echo "Generated files:"
echo "  Rust: dbear-core/src/generated/"
echo "  Java: dbear-jdbc/src/main/java/org/dbear/thrift/"
