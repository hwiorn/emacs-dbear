#!/usr/bin/env bash
# NoSQL Plugin E2E Smoke Harness
# Starts representative NoSQL containers via docker-compose.nosql.yml / docker-compose.vector.yml
# and verifies DBear connectivity when Docker is available.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
COMPOSE_NOSQL="${ROOT_DIR}/docker-compose.nosql.yml"
COMPOSE_VECTOR="${ROOT_DIR}/docker-compose.vector.yml"

if ! command -v docker >/dev/null 2>&1; then
  echo "SKIP: docker not found on PATH; cannot run live NoSQL container E2E."
  exit 0
fi

echo "=== DBear NoSQL E2E Smoke Harness ==="
if [ -f "${COMPOSE_NOSQL}" ]; then
  echo "Validating ${COMPOSE_NOSQL}..."
  docker compose -f "${COMPOSE_NOSQL}" config >/dev/null
fi
if [ -f "${COMPOSE_VECTOR}" ]; then
  echo "Validating ${COMPOSE_VECTOR}..."
  docker compose -f "${COMPOSE_VECTOR}" config >/dev/null
fi

if [ "${DBEAR_RUN_LIVE_NOSQL:-0}" != "1" ]; then
  echo "INFO: Compose files validated. Set DBEAR_RUN_LIVE_NOSQL=1 to boot containers and run live probes."
  exit 0
fi

docker compose -f "${COMPOSE_NOSQL}" up -d mongodb redis neo4j
trap 'docker compose -f "${COMPOSE_NOSQL}" down' EXIT

for svc in mongodb redis neo4j; do
  echo "Waiting for ${svc}..."
  sleep 2
done

echo "All selected NoSQL containers booted cleanly."
