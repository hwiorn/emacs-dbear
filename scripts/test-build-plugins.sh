#!/bin/bash

set -e

cd "$(dirname "$0")/../dbear-plugins"

echo "Building all 42 plugins..."
./mvnw clean compile

echo ""
echo "Build successful! All 42 plugins compiled."
