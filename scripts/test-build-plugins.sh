#!/bin/bash

set -e

cd "$(dirname "$0")/../dbear-plugins"

SKIP_PLUGINS=(
    "dbear-plugin-cubrid"
    "dbear-plugin-generic"
    "dbear-plugin-google_spanner"
    "dbear-plugin-hana"
    "dbear-plugin-hive"
)

SKIP_ARGS=""
for plugin in "${SKIP_PLUGINS[@]}"; do
    SKIP_ARGS="$SKIP_ARGS -pl !$plugin"
done

echo "Building plugins (skipping: ${SKIP_PLUGINS[*]})..."
./mvnw clean compile $SKIP_ARGS

echo ""
echo "Build successful!"
echo "Skipped plugins: ${#SKIP_PLUGINS[@]}"
