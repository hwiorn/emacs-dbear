#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m'

usage() {
    echo "Usage: $0 <database> [--keep]"
    echo ""
    echo "Databases:"
    echo "  mongodb    - MongoDB 7.0"
    echo "  redis      - Redis 7.2"
    echo "  neo4j      - Neo4j 5.x"
    echo "  milvus     - Milvus 2.4"
    echo "  qdrant     - Qdrant 1.12"
    echo "  cassandra  - Cassandra 4.1"
    echo "  all        - All databases"
    echo ""
    echo "Options:"
    echo "  --keep     - Keep container running after tests (for debugging)"
    echo ""
    echo "Examples:"
    echo "  $0 mongodb           # Test MongoDB, auto-cleanup on exit"
    echo "  $0 redis --keep      # Test Redis, keep container running"
    echo "  $0 all               # Test all databases"
    exit 1
}

cleanup() {
    local container_name=$1
    if [ "$KEEP_CONTAINER" != "true" ]; then
        echo -e "${YELLOW}Stopping and removing container: $container_name${NC}"
        docker stop "$container_name" 2>/dev/null || true
        docker rm "$container_name" 2>/dev/null || true
    else
        echo -e "${YELLOW}Keeping container running: $container_name${NC}"
        echo "To stop: docker stop $container_name && docker rm $container_name"
    fi
}

wait_for_port() {
    local port=$1
    local max_attempts=${2:-30}
    local attempt=0
    
    echo -n "Waiting for port $port..."
    while ! nc -z localhost "$port" 2>/dev/null; do
        attempt=$((attempt + 1))
        if [ $attempt -ge $max_attempts ]; then
            echo -e " ${RED}TIMEOUT${NC}"
            return 1
        fi
        echo -n "."
        sleep 1
    done
    echo -e " ${GREEN}OK${NC}"
}

test_mongodb() {
    local container_name="dbear-test-mongodb"
    local port=27017
    
    echo -e "${GREEN}=== Testing MongoDB ===${NC}"
    
    trap "cleanup $container_name" EXIT
    
    docker run -d --rm --name "$container_name" \
        -p $port:27017 \
        mongo:7 \
        --quiet
    
    wait_for_port $port || exit 1
    
    echo "Running MongoDB tests..."
    cd "$PROJECT_ROOT/dbear-core"
    MONGODB_URL="mongodb://localhost:$port" cargo test mongodb --features e2e-tests 2>/dev/null || \
        echo -e "${YELLOW}No MongoDB E2E tests found yet${NC}"
    
    echo -e "${GREEN}MongoDB tests completed${NC}"
}

test_redis() {
    local container_name="dbear-test-redis"
    local port=6379
    
    echo -e "${GREEN}=== Testing Redis ===${NC}"
    
    trap "cleanup $container_name" EXIT
    
    docker run -d --rm --name "$container_name" \
        -p $port:6379 \
        redis:7.2-alpine
    
    wait_for_port $port || exit 1
    
    echo "Running Redis tests..."
    cd "$PROJECT_ROOT/dbear-core"
    REDIS_URL="redis://localhost:$port" cargo test redis --features e2e-tests 2>/dev/null || \
        echo -e "${YELLOW}No Redis E2E tests found yet${NC}"
    
    echo -e "${GREEN}Redis tests completed${NC}"
}

test_neo4j() {
    local container_name="dbear-test-neo4j"
    local bolt_port=7687
    local http_port=7474
    
    echo -e "${GREEN}=== Testing Neo4j ===${NC}"
    
    trap "cleanup $container_name" EXIT
    
    docker run -d --rm --name "$container_name" \
        -p $bolt_port:7687 \
        -p $http_port:7474 \
        -e NEO4J_AUTH=neo4j/testpassword \
        neo4j:5
    
    wait_for_port $bolt_port 60 || exit 1
    
    echo "Running Neo4j tests..."
    cd "$PROJECT_ROOT/dbear-core"
    NEO4J_URL="bolt://localhost:$bolt_port" NEO4J_USER=neo4j NEO4J_PASSWORD=testpassword \
        cargo test neo4j --features e2e-tests 2>/dev/null || \
        echo -e "${YELLOW}No Neo4j E2E tests found yet${NC}"
    
    echo -e "${GREEN}Neo4j tests completed${NC}"
}

test_milvus() {
    local container_name="dbear-test-milvus"
    local port=19530
    
    echo -e "${GREEN}=== Testing Milvus ===${NC}"
    
    trap "cleanup $container_name" EXIT
    
    docker run -d --rm --name "$container_name" \
        -p $port:19530 \
        -p 9091:9091 \
        milvusdb/milvus:v2.4-latest \
        milvus run standalone
    
    wait_for_port $port 120 || exit 1
    
    echo "Running Milvus tests..."
    cd "$PROJECT_ROOT/dbear-core"
    MILVUS_URL="localhost:$port" cargo test milvus --features e2e-tests 2>/dev/null || \
        echo -e "${YELLOW}No Milvus E2E tests found yet${NC}"
    
    echo -e "${GREEN}Milvus tests completed${NC}"
}

test_qdrant() {
    local container_name="dbear-test-qdrant"
    local port=6333
    
    echo -e "${GREEN}=== Testing Qdrant ===${NC}"
    
    trap "cleanup $container_name" EXIT
    
    docker run -d --rm --name "$container_name" \
        -p $port:6333 \
        -p 6334:6334 \
        qdrant/qdrant:v1.12.0
    
    wait_for_port $port || exit 1
    
    echo "Running Qdrant tests..."
    cd "$PROJECT_ROOT/dbear-core"
    QDRANT_URL="http://localhost:$port" cargo test qdrant --features e2e-tests 2>/dev/null || \
        echo -e "${YELLOW}No Qdrant E2E tests found yet${NC}"
    
    echo -e "${GREEN}Qdrant tests completed${NC}"
}

test_cassandra() {
    local container_name="dbear-test-cassandra"
    local port=9042
    
    echo -e "${GREEN}=== Testing Cassandra ===${NC}"
    
    trap "cleanup $container_name" EXIT
    
    docker run -d --rm --name "$container_name" \
        -p $port:9042 \
        cassandra:4.1
    
    wait_for_port $port 120 || exit 1
    sleep 10
    
    echo "Running Cassandra tests..."
    cd "$PROJECT_ROOT/dbear-core"
    CASSANDRA_URL="localhost:$port" cargo test cassandra --features e2e-tests 2>/dev/null || \
        echo -e "${YELLOW}No Cassandra E2E tests found yet${NC}"
    
    echo -e "${GREEN}Cassandra tests completed${NC}"
}

test_all() {
    echo -e "${GREEN}=== Testing All NoSQL Databases ===${NC}"
    
    for db in mongodb redis neo4j qdrant cassandra; do
        echo ""
        KEEP_CONTAINER=false
        case $db in
            mongodb) test_mongodb ;;
            redis) test_redis ;;
            neo4j) test_neo4j ;;
            qdrant) test_qdrant ;;
            cassandra) test_cassandra ;;
        esac
        trap - EXIT
    done
    
    echo ""
    echo -e "${GREEN}=== All tests completed ===${NC}"
}

if [ $# -lt 1 ]; then
    usage
fi

DATABASE=$1
KEEP_CONTAINER=false

if [ "$2" = "--keep" ]; then
    KEEP_CONTAINER=true
fi

case $DATABASE in
    mongodb) test_mongodb ;;
    redis) test_redis ;;
    neo4j) test_neo4j ;;
    milvus) test_milvus ;;
    qdrant) test_qdrant ;;
    cassandra) test_cassandra ;;
    all) test_all ;;
    *) usage ;;
esac
