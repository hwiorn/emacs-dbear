#!/bin/bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$(dirname "$SCRIPT_DIR")")"

cd "$SCRIPT_DIR"
docker compose up -d

cleanup() {
  docker compose down
}
trap cleanup EXIT

sleep 5

export DBEAR_JDBC_JAR="$PROJECT_ROOT/dbear-jdbc/target/dbear-jdbc-0.1.0-SNAPSHOT.jar"
export DBEAR_DRIVER_PATH="$PROJECT_ROOT/drivers"
export DBEAR_TEST_DRIVER="postgresql"
export DBEAR_TEST_JDBC_URL="jdbc:postgresql://localhost:55432/dbear"
export DBEAR_TEST_USER="dbear"
export DBEAR_TEST_PASSWORD="dbear"
export DBEAR_TEST_CANCEL_SQL="select pg_sleep(30)"

cd "$PROJECT_ROOT/dbear-core"
cargo test -q cancel_inflight -- --ignored
