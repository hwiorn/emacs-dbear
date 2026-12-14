#!/bin/bash

set -e

cd "$(dirname "$0")/../dbear-plugins"

echo "Building all plugins..."
if [ -x ./mvnw ] && [ -f .mvn/wrapper/maven-wrapper.properties ]; then
    ./mvnw clean compile
else
    mvn clean compile
fi

echo ""
echo "Build successful! All plugins compiled."
