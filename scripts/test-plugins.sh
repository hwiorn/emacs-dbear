#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"

cd "$PROJECT_ROOT"

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m'

log_info() { echo -e "${GREEN}[INFO]${NC} $1"; }
log_warn() { echo -e "${YELLOW}[WARN]${NC} $1"; }
log_error() { echo -e "${RED}[ERROR]${NC} $1"; }

usage() {
    cat <<EOF
Usage: $0 [command] [options]

Commands:
    build       Build all Java modules (dbear-jdbc + plugins)
    start       Start test database containers
    stop        Stop test database containers
    test        Run plugin integration tests
    all         Run full test cycle (build -> start -> test -> stop)
    status      Show container status

Options:
    --plugins   Comma-separated list of plugins to test (default: sqlite,postgresql,mysql)
    --keep      Keep containers running after tests
    --verbose   Enable verbose output

Examples:
    $0 build
    $0 start
    $0 test --plugins postgresql,mysql
    $0 all --keep
    $0 stop
EOF
}

build() {
    log_info "Building dbear-jdbc..."
    mvn -f dbear-jdbc/pom.xml clean package -DskipTests -q
    
    log_info "Building dbear-plugins..."
    mvn -f dbear-plugins/pom.xml clean package -DskipTests -q
    
    log_info "Build complete."
}

start_containers() {
    log_info "Starting test database containers..."
    docker-compose -f docker-compose.test.yml up -d
    
    log_info "Waiting for databases to be ready..."
    
    local max_attempts=30
    local attempt=1
    
    while [ $attempt -le $max_attempts ]; do
        local all_healthy=true
        
        for service in postgres mysql mariadb oracle mssql clickhouse; do
            local status=$(docker-compose -f docker-compose.test.yml ps -q $service 2>/dev/null)
            if [ -z "$status" ]; then
                all_healthy=false
                break
            fi
            
            local health=$(docker inspect --format='{{.State.Health.Status}}' "dbear-test-$service" 2>/dev/null || echo "unknown")
            if [ "$health" != "healthy" ]; then
                all_healthy=false
                break
            fi
        done
        
        if [ "$all_healthy" = true ]; then
            log_info "All databases are ready."
            return 0
        fi
        
        echo -n "."
        sleep 2
        attempt=$((attempt + 1))
    done
    
    echo ""
    log_warn "Some databases may not be fully ready. Proceeding anyway..."
}

stop_containers() {
    log_info "Stopping test database containers..."
    docker-compose -f docker-compose.test.yml down -v
    log_info "Containers stopped."
}

show_status() {
    log_info "Container status:"
    docker-compose -f docker-compose.test.yml ps
}

run_tests() {
    local plugins="${1:-sqlite,postgresql,mysql,oracle,mssql}"
    
    log_info "Running plugin tests for: $plugins"
    
    local jdbc_jar=$(find dbear-jdbc/target -name "dbear-jdbc-*.jar" -not -name "*-sources.jar" | head -1)
    if [ -z "$jdbc_jar" ]; then
        log_error "dbear-jdbc JAR not found. Run '$0 build' first."
        exit 1
    fi
    
    local plugin_dir="dbear-plugins/target/plugins"
    if [ ! -d "$plugin_dir" ]; then
        mkdir -p "$plugin_dir"
        for plugin_jar in dbear-plugins/dbear-plugin-*/target/*.jar; do
            if [ -f "$plugin_jar" ] && [[ ! "$plugin_jar" == *"-sources.jar" ]]; then
                cp "$plugin_jar" "$plugin_dir/"
            fi
        done
    fi
    
    IFS=',' read -ra PLUGIN_ARRAY <<< "$plugins"
    local failed=0
    
    for plugin in "${PLUGIN_ARRAY[@]}"; do
        plugin=$(echo "$plugin" | xargs)
        log_info "Testing plugin: $plugin"
        
        case "$plugin" in
            sqlite)
                test_sqlite "$jdbc_jar" "$plugin_dir"
                ;;
            postgresql)
                test_postgresql "$jdbc_jar" "$plugin_dir"
                ;;
            mysql)
                test_mysql "$jdbc_jar" "$plugin_dir"
                ;;
            mariadb)
                test_mariadb "$jdbc_jar" "$plugin_dir"
                ;;
            oracle)
                test_oracle "$jdbc_jar" "$plugin_dir"
                ;;
            mssql)
                test_mssql "$jdbc_jar" "$plugin_dir"
                ;;
            clickhouse)
                test_clickhouse "$jdbc_jar" "$plugin_dir"
                ;;
            *)
                log_warn "Unknown plugin: $plugin"
                ;;
        esac
        
        if [ $? -ne 0 ]; then
            failed=$((failed + 1))
        fi
    done
    
    if [ $failed -gt 0 ]; then
        log_error "$failed plugin test(s) failed."
        return 1
    fi
    
    log_info "All plugin tests passed."
}

test_sqlite() {
    local jdbc_jar="$1"
    local plugin_dir="$2"
    
    log_info "  Testing SQLite (in-memory)..."
    
    java -jar "$jdbc_jar" \
        --plugin-path "$plugin_dir" \
        --test-connection "jdbc:sqlite::memory:" \
        --test-query "SELECT sqlite_version()" \
        2>&1 | while read line; do echo "    $line"; done
    
    return ${PIPESTATUS[0]}
}

test_postgresql() {
    local jdbc_jar="$1"
    local plugin_dir="$2"
    
    log_info "  Testing PostgreSQL..."
    
    java -jar "$jdbc_jar" \
        --plugin-path "$plugin_dir" \
        --test-connection "jdbc:postgresql://localhost:5432/dbear_test" \
        --test-user "dbear" \
        --test-password "dbear_test" \
        --test-query "SELECT version()" \
        2>&1 | while read line; do echo "    $line"; done
    
    return ${PIPESTATUS[0]}
}

test_mysql() {
    local jdbc_jar="$1"
    local plugin_dir="$2"
    
    log_info "  Testing MySQL..."
    
    java -jar "$jdbc_jar" \
        --plugin-path "$plugin_dir" \
        --test-connection "jdbc:mysql://localhost:3306/dbear_test?allowPublicKeyRetrieval=true&useSSL=false" \
        --test-user "dbear" \
        --test-password "dbear_test" \
        --test-query "SELECT VERSION()" \
        2>&1 | while read line; do echo "    $line"; done
    
    return ${PIPESTATUS[0]}
}

test_mariadb() {
    local jdbc_jar="$1"
    local plugin_dir="$2"
    
    log_info "  Testing MariaDB..."
    
    java -jar "$jdbc_jar" \
        --plugin-path "$plugin_dir" \
        --test-connection "jdbc:mariadb://localhost:3307/dbear_test" \
        --test-user "dbear" \
        --test-password "dbear_test" \
        --test-query "SELECT VERSION()" \
        2>&1 | while read line; do echo "    $line"; done
    
    return ${PIPESTATUS[0]}
}

test_oracle() {
    local jdbc_jar="$1"
    local plugin_dir="$2"
    
    log_info "  Testing Oracle..."
    
    java -jar "$jdbc_jar" \
        --plugin-path "$plugin_dir" \
        --test-connection "jdbc:oracle:thin:@localhost:1521/FREEPDB1" \
        --test-user "dbear" \
        --test-password "dbear_test" \
        --test-query "SELECT * FROM V\$VERSION WHERE ROWNUM = 1" \
        2>&1 | while read line; do echo "    $line"; done
    
    return ${PIPESTATUS[0]}
}

test_mssql() {
    local jdbc_jar="$1"
    local plugin_dir="$2"
    
    log_info "  Testing SQL Server..."
    
    java -jar "$jdbc_jar" \
        --plugin-path "$plugin_dir" \
        --test-connection "jdbc:sqlserver://localhost:1433;databaseName=master;encrypt=false;trustServerCertificate=true" \
        --test-user "sa" \
        --test-password "DBear_Test123!" \
        --test-query "SELECT @@VERSION" \
        2>&1 | while read line; do echo "    $line"; done
    
    return ${PIPESTATUS[0]}
}

test_clickhouse() {
    local jdbc_jar="$1"
    local plugin_dir="$2"
    
    log_info "  Testing ClickHouse..."
    
    java -jar "$jdbc_jar" \
        --plugin-path "$plugin_dir" \
        --test-connection "jdbc:clickhouse://localhost:8123/dbear_test" \
        --test-user "dbear" \
        --test-password "dbear_test" \
        --test-query "SELECT version()" \
        2>&1 | while read line; do echo "    $line"; done
    
    return ${PIPESTATUS[0]}
}

PLUGINS="sqlite,postgresql,mysql,oracle,mssql,clickhouse"
KEEP_CONTAINERS=false
VERBOSE=false

while [[ $# -gt 0 ]]; do
    case $1 in
        --plugins)
            PLUGINS="$2"
            shift 2
            ;;
        --keep)
            KEEP_CONTAINERS=true
            shift
            ;;
        --verbose)
            VERBOSE=true
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        build|start|stop|test|all|status)
            COMMAND="$1"
            shift
            ;;
        *)
            log_error "Unknown option: $1"
            usage
            exit 1
            ;;
    esac
done

COMMAND="${COMMAND:-all}"

case "$COMMAND" in
    build)
        build
        ;;
    start)
        start_containers
        ;;
    stop)
        stop_containers
        ;;
    test)
        run_tests "$PLUGINS"
        ;;
    status)
        show_status
        ;;
    all)
        build
        start_containers
        run_tests "$PLUGINS"
        if [ "$KEEP_CONTAINERS" = false ]; then
            stop_containers
        else
            log_info "Containers kept running. Use '$0 stop' to stop them."
        fi
        ;;
    *)
        log_error "Unknown command: $COMMAND"
        usage
        exit 1
        ;;
esac
